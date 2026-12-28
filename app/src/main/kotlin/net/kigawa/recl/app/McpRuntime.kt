package net.kigawa.recl.app

import com.sun.net.httpserver.HttpHandler
import net.kigawa.recl.core.CapabilityGate
import net.kigawa.recl.core.ContextReader
import net.kigawa.recl.core.ContextService
import net.kigawa.recl.core.ContextStorage
import net.kigawa.recl.core.ContextTokenCounter
import net.kigawa.recl.core.OpenedStorage
import net.kigawa.recl.core.PinnedContextReader
import net.kigawa.recl.core.Principal
import net.kigawa.recl.core.SessionAuthenticator
import net.kigawa.recl.core.StorageProvider
import net.kigawa.recl.core.TrustedContextQueryGateway
import net.kigawa.recl.mcp.McpContextServer
import net.kigawa.recl.mcp.McpContextTools
import net.kigawa.recl.storage.memory.InMemoryContextStorage
import java.net.URI
import java.util.ServiceConfigurationError
import java.util.ServiceLoader

sealed interface McpRuntime {
    data object Disabled : McpRuntime
    data class Rejected(val reason: String) : McpRuntime
    data class Enabled(
        val handler: HttpHandler,
        val storage: ContextStorage,
        val storageMode: String,
        val authMode: String,
        val tenantId: String,
        val publicUrl: String? = null,
        val issuer: String? = null,
        val requiredScope: String? = null,
        /** Read-only Direct Get BFF for the console: GET /api/v1/contexts/{id} (recl #41/#24). */
        val contextApi: HttpHandler? = null,
        /** Read-only capability status BFF for the console: GET /api/v1/capabilities (recl #41/#46/#65). */
        val capabilities: HttpHandler? = null,
        private val openedStorage: OpenedStorage = OpenedStorage(storage, storageMode),
    ) : McpRuntime, AutoCloseable {
        override fun close() = openedStorage.close()

        val metadataHandler: OAuthProtectedResourceMetadata?
            get() = if (authMode == "oidc" && publicUrl != null && issuer != null)
                OAuthProtectedResourceMetadata(publicUrl, issuer, requiredScope) else null
    }

    companion object {
        fun resolve(env: Map<String, String>): McpRuntime = resolve(env) { id ->
            ServiceLoader.load(StorageProvider::class.java).firstOrNull { it.id == id }
        }

        internal fun resolve(env: Map<String, String>, findProvider: (String) -> StorageProvider?): McpRuntime {
            if (env["RECL_MCP_ENABLED"] != "1") return Disabled
            val tenantId = env["RECL_MCP_TENANT_ID"]
            if (tenantId == null || !validId(tenantId)) return Rejected("RECL_MCP_TENANT_ID must be non-blank without whitespace")
            val selection = when (env["RECL_STORAGE"] ?: "memory") {
                "memory" -> {
                    if (env["RECL_MCP_ALLOW_EPHEMERAL"] != "1") {
                        return Rejected("in-memory storage is ephemeral; set RECL_MCP_ALLOW_EPHEMERAL=1 to acknowledge")
                    }
                    Selection.Memory
                }

                "fortis" -> Selection.Provider(
                    id = "fortis",
                    displayName = "Fortis storage",
                    settings = mapOf(
                        "dir" to (env["RECL_FORTIS_DIR"]?.takeIf { it.isNotBlank() }
                            ?: return Rejected("RECL_FORTIS_DIR is required when RECL_STORAGE=fortis")),
                    ),
                )

                "fortis-remote" -> remoteSelection(env) ?: return Rejected(
                    remoteSettingsError(env) ?: "RECL_STORAGE must be memory, fortis or fortis-remote",
                )

                else -> return Rejected("RECL_STORAGE must be memory, fortis or fortis-remote")
            }
            val mode = env["RECL_MCP_AUTH"] ?: "token"
            val authenticator: McpRequestAuthenticator
            var issuer: String? = null
            var publicUrl: String? = null
            var scope: String? = null
            when (mode) {
                "token" -> {
                    val token = env["RECL_MCP_TOKEN"]
                    if (token == null || token.length < 32 || token.any { it.isWhitespace() }) {
                        return Rejected("RECL_MCP_TOKEN must contain at least 32 characters without whitespace")
                    }
                    val ownerId = env["RECL_MCP_OWNER_ID"]
                    if (!validId(ownerId)) return Rejected("RECL_MCP_OWNER_ID must be non-blank without whitespace")
                    authenticator = TokenMcpAuthenticator(token, ownerId!!)
                }
                "oidc" -> {
                    issuer = env["RECL_OIDC_ISSUER"]
                    if (!validUrl(issuer)) return Rejected("RECL_OIDC_ISSUER must be an HTTPS URL (HTTP loopback allowed for tests)")
                    val jwksUri = env["RECL_OIDC_JWKS_URI"] ?: "${issuer!!.trimEnd('/')}/protocol/openid-connect/certs"
                    if (!validUrl(jwksUri)) return Rejected("RECL_OIDC_JWKS_URI must be an HTTPS URL (HTTP loopback allowed for tests)")
                    publicUrl = env["RECL_PUBLIC_URL"]?.trimEnd('/')
                    if (publicUrl != null && !validUrl(publicUrl)) return Rejected("RECL_PUBLIC_URL must be an HTTPS URL (HTTP loopback allowed for tests)")
                    scope = env["RECL_OIDC_REQUIRED_SCOPE"]
                    if (scope != null && !validId(scope)) return Rejected("RECL_OIDC_REQUIRED_SCOPE must be a single non-blank scope")
                    val rawAudience = env["RECL_OIDC_AUDIENCE"]
                    val audiences = rawAudience?.let { validAudiences(it) }
                    if (rawAudience != null && audiences == null) {
                        return Rejected("RECL_OIDC_AUDIENCE must be comma-separated non-blank values without whitespace")
                    }
                    authenticator = OidcTokenAuthenticator(issuer!!, jwksUri, tenantId, audiences.orEmpty(), scope)
                }
                else -> return Rejected("RECL_MCP_AUTH must be token or oidc")
            }
            val opened = when (selection) {
                Selection.Memory -> OpenedStorage(InMemoryContextStorage(), "in-memory (ephemeral)")
                is Selection.Provider -> try {
                    val provider = findProvider(selection.id)
                        ?: return Rejected(
                            "this build does not include ${selection.displayName}; rebuild with -Pfortis.dir=<path>",
                        )
                    provider.open(selection.settings)
                } catch (failure: ServiceConfigurationError) {
                    return Rejected("could not load ${selection.displayName} provider: ${failure.message}")
                } catch (failure: Exception) {
                    return Rejected(
                        "could not open ${selection.displayName}: ${failure.message ?: failure.javaClass.simpleName}",
                    )
                }
            }
            val storage = opened.storage
            val counter = ContextTokenCounter { it.title.length + it.summary.length + it.content.length }
            val service = ContextService(storage)
            val reader = ContextReader(storage)
            val pinnedReader = PinnedContextReader(storage, counter)
            val sessionAuthenticator = SessionAuthenticator { credential ->
                authenticator.authenticate(credential)?.let { Principal(tenantId = tenantId, id = it.userId) }
            }
            val factory = { credential: String ->
                McpContextServer(McpContextTools(service, reader, pinnedReader, sessionAuthenticator, credential))
            }
            val contextApi = ContextApiHandler(TrustedContextQueryGateway(reader, sessionAuthenticator))
            // Fail-closed default gate: no production E2E evidence is registered in code yet, so
            // every capability reports disabled until an evidence-registration change lands.
            val capabilities = CapabilityApiHandler(CapabilityGate(), authenticator)
            val metadataUrl = publicUrl?.let { "$it/.well-known/oauth-protected-resource" }
            return Enabled(
                handler = McpHttpHandler(factory, authenticator, metadataUrl),
                storage = storage,
                storageMode = opened.mode,
                authMode = mode,
                tenantId = tenantId,
                publicUrl = publicUrl,
                issuer = issuer,
                requiredScope = scope,
                contextApi = contextApi,
                capabilities = capabilities,
                openedStorage = opened,
            )
        }

        private sealed interface Selection {
            data object Memory : Selection

            data class Provider(
                val id: String,
                val displayName: String,
                val settings: Map<String, String>,
            ) : Selection
        }

        private val REMOTE_SETTINGS: Map<String, String> = linkedMapOf(
            "RECL_FORTIS_NODES" to "nodes",
            "RECL_FORTIS_CA" to "ca",
            "RECL_FORTIS_CLIENT_CERT" to "cert",
            "RECL_FORTIS_CLIENT_KEY" to "key",
        )

        /** `RECL_STORAGE=fortis-remote` の設定を組む。必須項目が欠けているなら null。 */
        private fun remoteSelection(env: Map<String, String>): Selection.Provider? {
            val settings = mutableMapOf<String, String>()
            for ((envKey, settingKey) in REMOTE_SETTINGS) {
                settings[settingKey] = env[envKey]?.takeIf { it.isNotBlank() } ?: return null
            }
            env["RECL_FORTIS_NODE_ID"]?.takeIf { it.isNotBlank() }?.let { settings["nodeId"] = it }
            env["RECL_FORTIS_CONNECT_TIMEOUT_MS"]?.let { settings["connectTimeoutMs"] = it }
            env["RECL_FORTIS_REQUEST_TIMEOUT_MS"]?.let { settings["requestTimeoutMs"] = it }
            return Selection.Provider("fortis-remote", "Fortis remote storage", settings)
        }

        private fun remoteSettingsError(env: Map<String, String>): String? =
            REMOTE_SETTINGS.keys.firstOrNull { key -> env[key]?.isNotBlank() != true }
                ?.let { "$it is required when RECL_STORAGE=fortis-remote" }

        private fun validId(value: String?): Boolean =
            value != null && value.isNotBlank() && value.none { it.isWhitespace() }

        private fun validAudiences(value: String): Set<String>? {
            if (!validId(value)) return null
            val audiences = value.split(',')
            return if (audiences.any { it.isBlank() }) null else audiences.toSet()
        }

        private fun validUrl(value: String?): Boolean = try {
            val uri = URI(value ?: "")
            value != null && value.none { it.isWhitespace() || it == '"' || it == '\\' } &&
                uri.host != null && uri.rawUserInfo == null && uri.rawQuery == null && uri.rawFragment == null &&
                (uri.scheme == "https" || uri.scheme == "http" && uri.host in setOf("127.0.0.1", "localhost"))
        } catch (_: Exception) { false }
    }
}
