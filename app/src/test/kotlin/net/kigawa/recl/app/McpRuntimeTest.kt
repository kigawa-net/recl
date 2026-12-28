package net.kigawa.recl.app

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertIs
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue

internal fun mcpEnvironment(): Map<String, String> = mapOf(
    "RECL_MCP_ENABLED" to "1",
    "RECL_MCP_TOKEN" to "test-token-012345678901234567890123456789",
    "RECL_MCP_TENANT_ID" to "tenant",
    "RECL_MCP_OWNER_ID" to "owner",
    "RECL_MCP_ALLOW_EPHEMERAL" to "1",
)

internal fun oidcEnvironment(): Map<String, String> = mapOf(
    "RECL_MCP_ENABLED" to "1",
    "RECL_MCP_AUTH" to "oidc",
    "RECL_MCP_TENANT_ID" to "tenant",
    "RECL_MCP_ALLOW_EPHEMERAL" to "1",
    "RECL_OIDC_ISSUER" to "https://user.kigawa.net/realms/kigawa-net",
    "RECL_PUBLIC_URL" to "https://recl.kigawa.net",
)

class McpRuntimeTest {
    @Test
    fun `disabled unless explicitly enabled`() {
        assertEquals(McpRuntime.Disabled, McpRuntime.resolve(emptyMap()))
        assertEquals(McpRuntime.Disabled, McpRuntime.resolve(mapOf("RECL_MCP_ENABLED" to "true")))
    }

    @Test
    fun `enabled requires credentials and ephemeral acknowledgement`() {
        assertIs<McpRuntime.Rejected>(McpRuntime.resolve(mapOf("RECL_MCP_ENABLED" to "1")))
        val rejected = assertIs<McpRuntime.Rejected>(
            McpRuntime.resolve(mcpEnvironment() - "RECL_MCP_ALLOW_EPHEMERAL"),
        )
        assertTrue(rejected.reason.contains("in-memory storage is ephemeral; set RECL_MCP_ALLOW_EPHEMERAL=1 to acknowledge"))
        val enabled = assertIs<McpRuntime.Enabled>(McpRuntime.resolve(mcpEnvironment()))
        assertEquals("in-memory (ephemeral)", enabled.storageMode)
    }

    @Test
    fun `explicit memory requires the ephemeral acknowledgement`() {
        val env = mcpEnvironment() + ("RECL_STORAGE" to "memory")
        val rejected = assertIs<McpRuntime.Rejected>(McpRuntime.resolve(env - "RECL_MCP_ALLOW_EPHEMERAL"))
        assertTrue(rejected.reason.contains("RECL_MCP_ALLOW_EPHEMERAL=1"))
        assertIs<McpRuntime.Enabled>(McpRuntime.resolve(env)).use {
            assertEquals("in-memory (ephemeral)", it.storageMode)
        }
    }

    @Test
    fun `fortis requires a non-blank directory`() {
        val env = mcpEnvironment() - "RECL_MCP_ALLOW_EPHEMERAL" + ("RECL_STORAGE" to "fortis")
        for (settings in listOf(env, env + ("RECL_FORTIS_DIR" to " "))) {
            val rejected = assertIs<McpRuntime.Rejected>(McpRuntime.resolve(settings))
            assertTrue(rejected.reason.contains("RECL_FORTIS_DIR"))
        }
    }

    @Test
    fun `unknown storage mode is rejected`() {
        val rejected = assertIs<McpRuntime.Rejected>(
            McpRuntime.resolve(mcpEnvironment() + ("RECL_STORAGE" to "unknown")),
        )
        assertEquals("RECL_STORAGE must be memory, fortis or fortis-remote", rejected.reason)
    }

    @Test
    fun `fortis-remote requires nodes ca cert and key but not the ephemeral gate`() {
        // ALLOW_EPHEMERAL は memory 専用なので、fortis-remote では不要（外して通ることを確認）
        var env = mcpEnvironment() - "RECL_MCP_ALLOW_EPHEMERAL" + ("RECL_STORAGE" to "fortis-remote")
        for (key in listOf("RECL_FORTIS_NODES", "RECL_FORTIS_CA", "RECL_FORTIS_CLIENT_CERT", "RECL_FORTIS_CLIENT_KEY")) {
            val rejected = assertIs<McpRuntime.Rejected>(McpRuntime.resolve(env))
            assertTrue(rejected.reason.contains("$key is required"), rejected.reason)
            env = env + (key to "value")
        }
        val rejected = assertIs<McpRuntime.Rejected>(McpRuntime.resolve(env) { null })
        assertTrue(rejected.reason.contains("this build does not include Fortis remote storage"), rejected.reason)
    }

    @Test
    fun `missing fortis provider explains how to build it`() {
        val env = mcpEnvironment() - "RECL_MCP_ALLOW_EPHEMERAL" +
            mapOf("RECL_STORAGE" to "fortis", "RECL_FORTIS_DIR" to "unused")
        val rejected = assertIs<McpRuntime.Rejected>(McpRuntime.resolve(env) { null })
        assertEquals("this build does not include Fortis storage; rebuild with -Pfortis.dir=<path>", rejected.reason)
    }

    @Test
    fun `invalid credentials are rejected without exposing their values`() {
        for ((key, value) in listOf(
            "RECL_MCP_TOKEN" to "short-secret",
            "RECL_MCP_TOKEN" to " ".repeat(32),
            "RECL_MCP_TOKEN" to "x".repeat(31),
            "RECL_MCP_TENANT_ID" to "tenant space",
            "RECL_MCP_TENANT_ID" to "",
            "RECL_MCP_OWNER_ID" to "owner\tspace",
            "RECL_MCP_OWNER_ID" to "",
        )) {
            val rejected = assertIs<McpRuntime.Rejected>(McpRuntime.resolve(mcpEnvironment() + (key to value)))
            assertTrue(rejected.reason.contains(key))
            if (value.isNotEmpty()) assertTrue(!rejected.reason.contains(value))
        }
        for (key in listOf("RECL_MCP_TOKEN", "RECL_MCP_TENANT_ID", "RECL_MCP_OWNER_ID")) {
            assertIs<McpRuntime.Rejected>(McpRuntime.resolve(mcpEnvironment() - key))
        }
    }

    @Test
    fun `oidc requires issuer and rejects insecure remote urls`() {
        assertIs<McpRuntime.Rejected>(McpRuntime.resolve(oidcEnvironment() - "RECL_OIDC_ISSUER"))
        for (issuer in listOf("http://user.kigawa.net/realms/kigawa-net", "https://", "not-a-url",
            "http://localhost.attacker.example/realm", "https://user:secret@example.com/realm")) {
            assertIs<McpRuntime.Rejected>(McpRuntime.resolve(oidcEnvironment() + ("RECL_OIDC_ISSUER" to issuer)))
        }
    }

    @Test
    fun `oidc enables without static credentials and retains metadata settings`() {
        val enabled = assertIs<McpRuntime.Enabled>(McpRuntime.resolve(oidcEnvironment() + mapOf(
            "RECL_OIDC_REQUIRED_SCOPE" to "openid",
            "RECL_OIDC_AUDIENCE" to "recl",
            "RECL_PUBLIC_URL" to "https://recl.kigawa.net/",
        )))
        assertEquals("oidc", enabled.authMode)
        assertEquals("in-memory (ephemeral)", enabled.storageMode)
        assertEquals("https://recl.kigawa.net", enabled.publicUrl)
        assertEquals("https://user.kigawa.net/realms/kigawa-net", enabled.issuer)
        assertEquals("openid", enabled.requiredScope)
        assertNotNull(enabled.metadataHandler)
    }

    @Test
    fun `oidc supports loopback http issuer and explicit jwks uri`() {
        for (issuer in listOf("http://127.0.0.1:12345/realm", "http://localhost:12345/realm")) {
            val enabled = assertIs<McpRuntime.Enabled>(McpRuntime.resolve(oidcEnvironment() + mapOf(
                "RECL_OIDC_ISSUER" to issuer,
                "RECL_OIDC_JWKS_URI" to "$issuer/jwks",
            )))
            assertEquals(issuer, enabled.issuer)
        }
    }

    @Test
    fun `oidc still requires tenant and ephemeral acknowledgement`() {
        for (key in listOf("RECL_MCP_TENANT_ID", "RECL_MCP_ALLOW_EPHEMERAL")) {
            assertIs<McpRuntime.Rejected>(McpRuntime.resolve(oidcEnvironment() - key))
        }
    }

    @Test
    fun `oidc accepts comma separated audiences for resource indicators`() {
        val enabled = assertIs<McpRuntime.Enabled>(McpRuntime.resolve(oidcEnvironment() + mapOf(
            "RECL_OIDC_AUDIENCE" to "recl,https://recl.kigawa.net,https://recl.kigawa.net/mcp",
        )))
        assertEquals("oidc", enabled.authMode)
    }

    @Test
    fun `oidc without public url enables authentication without metadata`() {
        val enabled = assertIs<McpRuntime.Enabled>(McpRuntime.resolve(oidcEnvironment() - "RECL_PUBLIC_URL"))
        assertEquals("oidc", enabled.authMode)
        assertNull(enabled.publicUrl)
        assertNull(enabled.metadataHandler)
    }

    @Test
    fun `invalid optional oidc settings are rejected`() {
        for ((key, value) in listOf(
            "RECL_OIDC_JWKS_URI" to "http://remote.example/jwks",
            "RECL_OIDC_JWKS_URI" to "not-a-url",
            "RECL_PUBLIC_URL" to "https://recl.example/#fragment",
            "RECL_PUBLIC_URL" to "https://recl.example/?query=value",
            "RECL_OIDC_REQUIRED_SCOPE" to "openid profile",
            "RECL_OIDC_REQUIRED_SCOPE" to "",
            "RECL_OIDC_AUDIENCE" to "",
            "RECL_OIDC_AUDIENCE" to "recl,",
            "RECL_OIDC_AUDIENCE" to "recl,,https://recl.kigawa.net",
            "RECL_OIDC_AUDIENCE" to "recl, https://recl.kigawa.net",
        )) {
            val rejected = assertIs<McpRuntime.Rejected>(McpRuntime.resolve(oidcEnvironment() + (key to value)))
            assertTrue(rejected.reason.contains(key))
        }
    }

    @Test
    fun `unknown auth mode is rejected and explicit token preserves existing behavior`() {
        assertIs<McpRuntime.Rejected>(McpRuntime.resolve(mcpEnvironment() + ("RECL_MCP_AUTH" to "unknown")))
        val enabled = assertIs<McpRuntime.Enabled>(McpRuntime.resolve(mcpEnvironment() + ("RECL_MCP_AUTH" to "token")))
        assertEquals("token", enabled.authMode)
        assertNull(enabled.metadataHandler)
        assertEquals("token", assertIs<McpRuntime.Enabled>(McpRuntime.resolve(mcpEnvironment())).authMode)
    }
}
