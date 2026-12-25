package net.kigawa.recl.app

import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import net.kigawa.recl.core.ContextAggregate
import net.kigawa.recl.core.ContextKind
import net.kigawa.recl.core.ContextReader
import net.kigawa.recl.core.ContextSource
import net.kigawa.recl.core.ContextStatus
import net.kigawa.recl.core.ContextStorage
import net.kigawa.recl.core.Principal
import net.kigawa.recl.core.ReadResult
import net.kigawa.recl.core.SessionAuthenticator
import net.kigawa.recl.core.SourceTrust
import net.kigawa.recl.core.SourceType
import net.kigawa.recl.core.StorageProvider
import net.kigawa.recl.core.TrustedContextQueryGateway
import net.kigawa.recl.core.WriteResult
import net.kigawa.recl.storage.memory.InMemoryContextStorage
import com.sun.net.httpserver.HttpExchange
import com.sun.net.httpserver.HttpHandler
import com.sun.net.httpserver.HttpServer
import java.net.InetAddress
import java.net.InetSocketAddress
import java.net.URI
import java.net.http.HttpClient
import java.net.http.HttpRequest
import java.net.http.HttpResponse
import java.util.concurrent.Executors
import kotlin.test.AfterTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

private const val TENANT = "tenant-a"
private const val OWNER = "owner-1"
private const val TOKEN = "test-credential-token"

/** Valid UUIDv7 fixtures (canonical lowercase). */
private const val ID_OWNED = "019a1a2b-3c4d-7e8f-8a9b-1c2d3e4f5a6b"
private const val ID_FOREIGN = "019a1a2b-3c4d-7e8f-8a9b-1c2d3e4f5a6c"
private const val ID_TOMBSTONED = "019a1a2b-3c4d-7e8f-8a9b-1c2d3e4f5a6d"
private const val ID_MISSING = "019a1a2b-3c4d-7e8f-8a9b-1c2d3e4f5a6e"

/**
 * Read-only Direct Get BFF (`GET /api/v1/contexts/{id}`) over an ephemeral loopback server.
 * Covers the honest state mapping from docs/console-capability-matrix.md §5: unauthenticated
 * 401, identical 404 for missing/foreign/tombstoned, 400 for malformed ids, 503 for storage
 * failure, and no enumeration endpoint.
 */
class ContextApiHandlerTest {

    private val http = HttpClient.newHttpClient()
    private val servers = mutableListOf<HttpServer>()

    @AfterTest
    fun stopServers() {
        servers.forEach { it.stop(0) }
        servers.clear()
    }

    // ---- fixture helpers ----------------------------------------------------------------------

    private fun storageWith(vararg contexts: ContextAggregate): InMemoryContextStorage =
        InMemoryContextStorage().also { storage -> contexts.forEach { check(storage.createIfAbsent(it) is WriteResult.Applied) } }

    private fun context(
        id: String,
        owner: String = OWNER,
        deleted: Boolean = false,
        sources: List<ContextSource> = emptyList(),
    ) = ContextAggregate(
        tenantId = TENANT, id = id, ownerId = owner,
        kind = ContextKind.DECISION, status = ContextStatus.CONFIRMED,
        title = "Use Fortis as source of truth", summary = "summary", content = "content body",
        scopes = setOf("project:recl", "topic:x"),
        deleted = deleted, sources = sources,
    )

    private fun commitSource() = ContextSource(
        sourceId = "s1", type = SourceType.GITHUB_COMMIT,
        uri = "https://github.com/some-org/some-repo/commit/a1b2c3d4e5f6a7b8c9d0e1f2a3b4c5d6a7b8c9d0",
        locator = null, retrievedAtEpochMillis = 1_766_300_000_000,
        contentDigest = null, trust = SourceTrust.PRIMARY_SOURCE,
    )

    private fun gatewayHandler(storage: ContextStorage): HttpHandler {
        val authenticator = SessionAuthenticator { credential ->
            if (credential == TOKEN) Principal(TENANT, OWNER) else null
        }
        return ContextApiHandler(TrustedContextQueryGateway(ContextReader(storage), authenticator))
    }

    private fun serve(handler: HttpHandler): HttpServer =
        HttpServer.create(InetSocketAddress(InetAddress.getLoopbackAddress(), 0), 0).apply {
            createContext("/", handler)
            executor = Executors.newSingleThreadExecutor { task -> Thread(task).apply { isDaemon = true } }
            start()
            servers += this
        }

    private fun HttpServer.request(path: String, method: String = "GET", auth: String? = "Bearer $TOKEN"): HttpResponse<String> {
        val builder = HttpRequest.newBuilder(URI("http://${address.hostString}:${address.port}$path"))
        if (auth != null) builder.header("Authorization", auth)
        return http.send(builder.method(method, HttpRequest.BodyPublishers.noBody()).build(), HttpResponse.BodyHandlers.ofString())
    }

    private fun json(response: HttpResponse<String>): JsonObject =
        Json.parseToJsonElement(response.body()).jsonObject

    // ---- tests ---------------------------------------------------------------------------------

    @Test
    fun `owned context returns semantic fields and public source citations`() {
        val server = serve(gatewayHandler(storageWith(context(ID_OWNED, sources = listOf(commitSource())))))
        val response = server.request("/api/v1/contexts/$ID_OWNED")
        assertEquals(200, response.statusCode())
        assertEquals("application/json; charset=utf-8", response.headers().firstValue("Content-Type").orElse(""))
        assertEquals("no-store", response.headers().firstValue("Cache-Control").orElse(""))

        val body = json(response)
        assertEquals(ID_OWNED, body["id"]!!.jsonPrimitive.content)
        assertEquals("decision", body["kind"]!!.jsonPrimitive.content)
        assertEquals("confirmed", body["status"]!!.jsonPrimitive.content)
        assertEquals("internal", body["sensitivity"]!!.jsonPrimitive.content)
        assertEquals(1L, body["contentRevision"]!!.jsonPrimitive.content.toLong())
        assertEquals(listOf("project:recl", "topic:x"), body["scopes"]!!.jsonArray.map { it.jsonPrimitive.content })

        val source = body["sources"]!!.jsonArray.single().jsonObject
        assertEquals("s1", source["sourceId"]!!.jsonPrimitive.content)
        assertEquals("github_commit", source["type"]!!.jsonPrimitive.content)
        assertEquals("primary_source", source["trust"]!!.jsonPrimitive.content)
        // Client-submitted citations are never verified by the read path.
        assertEquals("unverified", source["verification"]!!.jsonPrimitive.content)
        // Internal attestation fields must not leak through the public citation.
        assertTrue(!source.containsKey("evidence"))
        assertTrue(!source.containsKey("attestationId"))
        assertTrue(!body.containsKey("ownerId"))
        assertTrue(!body.containsKey("storageRevision"))
    }

    @Test
    fun `missing foreign-owner and tombstoned contexts share one identical 404`() {
        val storage = storageWith(
            context(ID_OWNED),
            context(ID_FOREIGN, owner = "someone-else"),
            context(ID_TOMBSTONED, deleted = true),
        )
        val server = serve(gatewayHandler(storage))
        val missing = server.request("/api/v1/contexts/$ID_MISSING")
        val foreign = server.request("/api/v1/contexts/$ID_FOREIGN")
        val tombstoned = server.request("/api/v1/contexts/$ID_TOMBSTONED")

        for (response in listOf(missing, foreign, tombstoned)) {
            assertEquals(404, response.statusCode())
        }
        assertEquals(missing.body(), foreign.body())
        assertEquals(missing.body(), tombstoned.body())
        assertEquals("NOT_FOUND", json(missing)["error"]!!.jsonPrimitive.content)
    }

    @Test
    fun `unauthenticated requests are 401 with a Bearer challenge`() {
        val server = serve(gatewayHandler(storageWith(context(ID_OWNED))))
        for (auth in listOf(null as String?, "Bearer wrong-token", "Bearer ")) {
            val response = server.request("/api/v1/contexts/$ID_OWNED", auth = auth)
            assertEquals(401, response.statusCode(), "auth=$auth")
            assertEquals("Bearer", response.headers().firstValue("WWW-Authenticate").orElse(""))
            assertEquals("UNAUTHENTICATED", json(response)["error"]!!.jsonPrimitive.content)
        }
    }

    @Test
    fun `malformed contextId is 400 before any storage access`() {
        val server = serve(gatewayHandler(storageWith(context(ID_OWNED))))
        val response = server.request("/api/v1/contexts/not-a-uuid")
        assertEquals(400, response.statusCode())
        assertEquals("INVALID_ID", json(response)["error"]!!.jsonPrimitive.content)
    }

    @Test
    fun `storage failure is 503 unavailable and never serves a stale copy`() {
        val unavailable = object : ContextStorage {
            override fun get(tenantId: String, id: String) = ReadResult.Unavailable
            override fun createIfAbsent(value: ContextAggregate) = WriteResult.Unavailable
            override fun compareAndSwap(tenantId: String, id: String, expectedStorageRevision: Long, value: ContextAggregate) =
                WriteResult.Unavailable
        }
        val server = serve(gatewayHandler(unavailable))
        val response = server.request("/api/v1/contexts/$ID_OWNED")
        assertEquals(503, response.statusCode())
        assertEquals("UNAVAILABLE", json(response)["error"]!!.jsonPrimitive.content)
    }

    @Test
    fun `write methods are rejected with Allow GET HEAD`() {
        val server = serve(gatewayHandler(storageWith(context(ID_OWNED))))
        val response = server.request("/api/v1/contexts/$ID_OWNED", method = "POST")
        assertEquals(405, response.statusCode())
        assertEquals("GET, HEAD", response.headers().firstValue("Allow").orElse(""))
    }

    @Test
    fun `head requests return headers without a body`() {
        val server = serve(gatewayHandler(storageWith(context(ID_OWNED))))
        val response = server.request("/api/v1/contexts/$ID_OWNED", method = "HEAD")
        assertEquals(200, response.statusCode())
        assertEquals("", response.body())
    }

    @Test
    fun `collection paths answer 404 instead of fabricating enumeration`() {
        val server = serve(gatewayHandler(storageWith(context(ID_OWNED))))
        for (path in listOf("/api/v1/contexts", "/api/v1/contexts/", "/api/v1/contexts/$ID_OWNED/extra")) {
            val response = server.request(path)
            assertEquals(404, response.statusCode(), path)
            assertEquals("NOT_FOUND", json(response)["error"]!!.jsonPrimitive.content)
            assertTrue(json(response)["message"]!!.jsonPrimitive.content.contains("enumeration", ignoreCase = true), path)
        }
    }
}
