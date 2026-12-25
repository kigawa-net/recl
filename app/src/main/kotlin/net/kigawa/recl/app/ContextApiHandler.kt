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
import net.kigawa.recl.core.ContextReadResult
import net.kigawa.recl.core.ContextSnapshot
import net.kigawa.recl.core.SourceCitation
import net.kigawa.recl.core.TrustedContextQueryGateway
import java.io.IOException

/**
 * Read-only Direct Get BFF for the Memory Console (recl #41/#24): `GET /api/v1/contexts/{id}`.
 *
 * The bearer credential is verified by the same authenticator the MCP transport uses
 * (`RECL_MCP_AUTH=token|oidc`); tenant is fixed at startup. The handler maps the core
 * read results honestly: unauthorized/missing/tombstoned are all `404 NOT_FOUND`,
 * storage failure is `503 UNAVAILABLE`, and a malformed id is `400 INVALID_ID`.
 * There is no enumeration endpoint: the collection path answers `404` with a distinct
 * message instead of fabricating a list (revision-pinned scan is still gated,
 * recl #14 / Fortis #45).
 *
 * Responses are the semantic fields only (`ContextSnapshot`), including `sources` as
 * public-safe citations (no attestation, provider identity, receipts, owner/tenant or
 * index bookkeeping). See docs/console-capability-matrix.md §4.
 */
class ContextApiHandler(
    private val gateway: TrustedContextQueryGateway,
) : HttpHandler {
    override fun handle(exchange: HttpExchange) {
        exchange.use {
            val method = exchange.requestMethod
            if (method != "GET" && method != "HEAD") {
                exchange.responseHeaders.set("Allow", "GET, HEAD")
                respond(exchange, 405, errorBody("METHOD_NOT_ALLOWED", "only GET is supported"))
                return
            }
            val path = exchange.requestURI.path
            val id = path.removePrefix("/api/v1/contexts").removePrefix("/")
            if (id.isBlank() || id.contains('/')) {
                // No enumeration capability is exposed: a collection request is an honest 404.
                respond(
                    exchange, 404,
                    errorBody("NOT_FOUND", "Context enumeration is not supported; use /api/v1/contexts/{contextId}"),
                )
                return
            }
            val credential = exchange.requestHeaders.getFirst("Authorization")
                ?.let { BEARER.matchEntire(it.trim())?.groupValues?.get(1) }
            if (credential.isNullOrBlank()) {
                exchange.responseHeaders.set("WWW-Authenticate", "Bearer")
                respond(exchange, 401, errorBody("UNAUTHENTICATED", "a valid bearer credential is required"))
                return
            }
            when (val result = gateway.get(credential, id)) {
                is ContextReadResult.Found -> respond(exchange, 200, contextJson(result.context), head = method == "HEAD")
                ContextReadResult.InvalidRequest ->
                    respond(exchange, 400, errorBody("INVALID_ID", "contextId must be a canonical UUIDv7"))
                ContextReadResult.Forbidden -> {
                    exchange.responseHeaders.set("WWW-Authenticate", "Bearer")
                    respond(exchange, 401, errorBody("UNAUTHENTICATED", "a valid bearer credential is required"))
                }
                // Missing, tombstoned, another tenant's and another owner's Context all answer
                // the same 404 so the endpoint never discloses existence.
                ContextReadResult.NotFound ->
                    respond(exchange, 404, errorBody("NOT_FOUND", "Context not found"))
                ContextReadResult.Unavailable ->
                    respond(exchange, 503, errorBody("UNAVAILABLE", "storage is unavailable"))
            }
        }
    }

    /** Semantic fields plus public-safe source citations; nothing internal. */
    private fun contextJson(context: ContextSnapshot): JsonObject = buildJsonObject {
        put("id", context.id)
        put("kind", context.kind.name.lowercase())
        put("status", context.status.name.lowercase())
        put("title", context.title)
        put("summary", context.summary)
        put("content", context.content)
        put("scopes", JsonArray(context.scopes.sorted().map { JsonPrimitive(it) }))
        put("contentRevision", context.contentRevision)
        put("sensitivity", context.sensitivity.name.lowercase())
        put("validFromEpochMillis", context.validFromEpochMillis)
        put("validUntilEpochMillis", context.validUntilEpochMillis)
        putJsonArray("sources") {
            context.sources.forEach { source -> add(sourceJson(source)) }
        }
    }

    private fun sourceJson(source: SourceCitation): JsonObject = buildJsonObject {
        put("sourceId", source.sourceId)
        put("type", source.type.name.lowercase())
        put("uri", source.uri)
        put("locator", source.locator)
        put("retrievedAtEpochMillis", source.retrievedAtEpochMillis)
        put("contentDigest", source.contentDigest)
        put("trust", source.trust.name.lowercase())
        put("verification", source.verification.name.lowercase())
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
        /** Same shape as the MCP transport accepts; scheme matching is case-insensitive. */
        val BEARER = Regex("Bearer (\\S+)", RegexOption.IGNORE_CASE)
    }
}
