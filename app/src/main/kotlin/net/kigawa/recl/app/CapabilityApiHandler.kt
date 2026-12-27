package net.kigawa.recl.app

import com.sun.net.httpserver.HttpExchange
import com.sun.net.httpserver.HttpHandler
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.add
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put
import kotlinx.serialization.json.putJsonArray
import net.kigawa.recl.core.CapabilityGate
import net.kigawa.recl.core.ProductionCapability
import java.io.IOException

/**
 * Read-only capability status BFF for the Memory Console (recl #41/#46/#65):
 * `GET /api/v1/capabilities`.
 *
 * Reports the fail-closed [CapabilityGate] status of every tracked production capability with
 * its `ProductionCapability` metadata. Nothing here probes a provider or enables anything; a
 * capability is `enabled` only when production E2E evidence is registered in the gate.
 * Requires the same verified bearer credential as the Context read BFF.
 */
class CapabilityApiHandler(
    private val gate: CapabilityGate,
    private val authenticator: McpRequestAuthenticator,
) : HttpHandler {
    override fun handle(exchange: HttpExchange) {
        exchange.use {
            if (exchange.requestURI.path != "/api/v1/capabilities") {
                respond(exchange, 404, errorBody("NOT_FOUND", "unknown resource"))
                return
            }
            val method = exchange.requestMethod
            if (method != "GET" && method != "HEAD") {
                exchange.responseHeaders.set("Allow", "GET, HEAD")
                respond(exchange, 405, errorBody("METHOD_NOT_ALLOWED", "only GET is supported"))
                return
            }
            val credential = exchange.requestHeaders.getFirst("Authorization")
                ?.let { BEARER.matchEntire(it.trim())?.groupValues?.get(1) }
            if (credential.isNullOrBlank() || authenticator.authenticate(credential) == null) {
                exchange.responseHeaders.set("WWW-Authenticate", "Bearer")
                respond(exchange, 401, errorBody("UNAUTHENTICATED", "a valid bearer credential is required"))
                return
            }
            respond(exchange, 200, capabilitiesJson(), head = method == "HEAD")
        }
    }

    private fun capabilitiesJson(): JsonObject = buildJsonObject {
        putJsonArray("capabilities") {
            ProductionCapability.entries.forEach { capability ->
                add(buildJsonObject {
                    put("name", capability.wireName)
                    put("status", gate.statusOf(capability).name.lowercase())
                    put("owner", capability.owner)
                    put("provider", capability.provider)
                    put("dependencyIssues", JsonArray(capability.dependencyIssues.map { JsonPrimitive(it) }))
                    put("minimalSupportedVersion", capability.minimalSupportedVersion)
                })
            }
        }
    }

    private fun errorBody(code: String, message: String): JsonObject = buildJsonObject {
        put("error", code)
        put("message", message)
    }

    private fun respond(exchange: HttpExchange, status: Int, body: JsonObject, head: Boolean = false) {
        val bytes = body.toString().toByteArray(Charsets.UTF_8)
        exchange.responseHeaders.set("Content-Type", "application/json; charset=utf-8")
        exchange.responseHeaders.set("Cache-Control", "no-store")
        try {
            exchange.sendResponseHeaders(status, if (head) -1 else bytes.size.toLong())
            if (!head) exchange.responseBody.use { it.write(bytes) }
        } catch (_: IOException) {
            // Client vanished; nothing sensible to do.
        }
    }

    private companion object {
        val BEARER = Regex("Bearer (\\S+)", RegexOption.IGNORE_CASE)
    }
}
