package net.kigawa.recl.app

import com.sun.net.httpserver.HttpServer
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import net.kigawa.recl.core.CapabilityGate
import net.kigawa.recl.core.ProductionCapability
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

/**
 * Capability status BFF (`GET /api/v1/capabilities`): fail-closed defaults, metadata from
 * `ProductionCapability`, and bearer authentication.
 */
class CapabilityApiHandlerTest {
    private val http = HttpClient.newHttpClient()
    private val servers = mutableListOf<HttpServer>()

    @AfterTest
    fun stopServers() {
        servers.forEach { it.stop(0) }
        servers.clear()
    }

    private fun serve(gate: CapabilityGate = CapabilityGate()): HttpServer {
        val authenticator = object : McpRequestAuthenticator {
            override fun authenticate(credential: String): McpPrincipal? =
                if (credential == TOKEN) object : McpPrincipal { override val userId = "owner" } else null
        }
        val handler = CapabilityApiHandler(gate, authenticator)
        return HttpServer.create(InetSocketAddress(InetAddress.getLoopbackAddress(), 0), 0).apply {
            createContext("/", handler)
            executor = Executors.newSingleThreadExecutor { task -> Thread(task).apply { isDaemon = true } }
            start()
            servers += this
        }
    }

    private fun HttpServer.request(path: String, method: String = "GET", auth: String? = "Bearer $TOKEN"): HttpResponse<String> {
        val builder = HttpRequest.newBuilder(URI("http://${address.hostString}:${address.port}$path"))
        if (auth != null) builder.header("Authorization", auth)
        return http.send(builder.method(method, HttpRequest.BodyPublishers.noBody()).build(), HttpResponse.BodyHandlers.ofString())
    }

    @Test
    fun `every tracked capability is reported fail-closed with metadata`() {
        val response = serve().request("/api/v1/capabilities")
        assertEquals(200, response.statusCode())
        assertEquals("no-store", response.headers().firstValue("Cache-Control").orElse(""))
        val capabilities = Json.parseToJsonElement(response.body()).jsonObject["capabilities"]!!.jsonArray
        assertEquals(ProductionCapability.entries.size, capabilities.size)
        assertEquals(
            ProductionCapability.entries.map { it.wireName },
            capabilities.map { it.jsonObject["name"]!!.jsonPrimitive.content },
        )
        // Default gate has no production E2E evidence: nothing may be enabled.
        capabilities.forEach { entry ->
            assertEquals("disabled", entry.jsonObject["status"]!!.jsonPrimitive.content)
            assertTrue(entry.jsonObject["owner"]!!.jsonPrimitive.content.isNotBlank())
            assertTrue(entry.jsonObject["provider"]!!.jsonPrimitive.content.isNotBlank())
            assertTrue(entry.jsonObject["dependencyIssues"]!!.jsonArray.isNotEmpty())
            assertTrue(entry.jsonObject["minimalSupportedVersion"]!!.jsonPrimitive.content.isNotBlank())
        }
        val search = capabilities.first { it.jsonObject["name"]!!.jsonPrimitive.content == "searchIndexV1" }
        assertEquals("Qdrant", search.jsonObject["provider"]!!.jsonPrimitive.content)
    }

    @Test
    fun `unauthenticated and invalid credentials are 401 with a Bearer challenge`() {
        val server = serve()
        for (auth in listOf(null as String?, "Bearer wrong", "Bearer ")) {
            val response = server.request("/api/v1/capabilities", auth = auth)
            assertEquals(401, response.statusCode(), "auth=$auth")
            assertEquals("Bearer", response.headers().firstValue("WWW-Authenticate").orElse(""))
        }
    }

    @Test
    fun `write methods are 405 and unknown paths 404`() {
        val server = serve()
        val post = server.request("/api/v1/capabilities", method = "POST")
        assertEquals(405, post.statusCode())
        assertEquals("GET, HEAD", post.headers().firstValue("Allow").orElse(""))
        assertEquals(404, server.request("/api/v1/capability").statusCode())
    }

    @Test
    fun `head returns headers without a body`() {
        val response = serve().request("/api/v1/capabilities", method = "HEAD")
        assertEquals(200, response.statusCode())
        assertEquals("", response.body())
    }

    private companion object {
        const val TOKEN = "capability-test-token"
    }
}
