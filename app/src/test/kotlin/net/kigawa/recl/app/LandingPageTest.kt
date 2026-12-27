package net.kigawa.recl.app

import com.sun.net.httpserver.HttpHandler
import java.net.HttpURLConnection
import java.net.URL
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

class LandingPageTest {
    private fun request(server: ReclHttpServer, path: String, method: String = "GET"): Response {
        val connection = URL("http://127.0.0.1:${server.address().port}$path").openConnection() as HttpURLConnection
        connection.requestMethod = method
        try {
            return Response(
                status = connection.responseCode,
                contentType = connection.contentType ?: "",
                body = (if (connection.responseCode < 400) connection.inputStream else connection.errorStream)
                    ?.bufferedReader()?.readText().orEmpty(),
                allow = connection.getHeaderField("Allow"),
            )
        } finally {
            connection.disconnect()
        }
    }

    private data class Response(val status: Int, val contentType: String, val body: String, val allow: String?)

    @Test
    fun `landing page documents the endpoint server setup and clients`() {
        ReclHttpServer(host = "127.0.0.1", port = 0).use { server ->
            server.start()
            val response = request(server, "/")
            assertEquals(200, response.status)
            assertTrue(response.contentType.startsWith("text/html"))
            assertTrue(response.body.contains("https://recl.kigawa.net/mcp"), "endpoint URL")
            assertTrue(response.body.contains("RECL_MCP_ENABLED"), "server gate")
            assertTrue(response.body.contains("mcpServers"), "Claude Code stdio config")
            assertTrue(response.body.contains("claude mcp add --transport http"), "Claude Code remote HTTP config")
            assertTrue(response.body.contains("カスタムコネクタ"), "claude.ai / ChatGPT connector instructions")
            assertTrue(response.body.contains("claude mcp add --transport http"), "Claude Code remote HTTP config")
            assertTrue(response.body.contains("カスタムコネクタ"), "claude.ai / ChatGPT connector instructions")
            assertTrue(response.body.contains("&quot;type&quot;: &quot;remote&quot;"), "OpenCode remote config")
            assertTrue(response.body.contains("save_context"), "tool catalog")
            assertTrue(response.body.contains("recall-context"), "proactive prompts")
            assertTrue(response.body.contains("https://recl.kigawa.net/connect/callback"), "browser OAuth callback")
            assertTrue(response.body.contains("href=\"/connect\""), "dedicated connect page link")
        }
    }

    @Test
    fun `landing page reports MCP as disabled by default`() {
        ReclHttpServer(host = "127.0.0.1", port = 0).use { server ->
            server.start()
            val response = request(server, "/")
            assertTrue(response.body.contains("MCP 無効"), "disabled badge")
            assertTrue(!response.body.contains("MCP 有効"), "no enabled badge")
        }
    }

    @Test
    fun `landing page reports MCP and storage mode when enabled`() {
        ReclHttpServer(host = "127.0.0.1", port = 0, mcp = HttpHandler { }).use { server ->
            server.start()
            val response = request(server, "/")
            assertTrue(response.body.contains("MCP 有効"), "enabled badge")
        }
    }

    @Test
    fun `unknown paths fall back to not found json`() {
        ReclHttpServer(host = "127.0.0.1", port = 0).use { server ->
            server.start()
            val response = request(server, "/nope")
            assertEquals(404, response.status)
            assertTrue(response.contentType.startsWith("application/json"))
            assertEquals("{\"error\":\"not_found\"}", response.body)
        }
    }

    @Test
    fun `landing page rejects non get methods`() {
        ReclHttpServer(host = "127.0.0.1", port = 0).use { server ->
            server.start()
            val response = request(server, "/", "POST")
            assertEquals(405, response.status)
            assertEquals("GET, HEAD", response.allow)
        }
    }
}
