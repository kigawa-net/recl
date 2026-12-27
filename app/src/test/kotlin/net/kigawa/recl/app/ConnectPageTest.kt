package net.kigawa.recl.app

import java.net.HttpURLConnection
import java.net.URL
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

class ConnectPageTest {
    private data class Response(
        val status: Int,
        val contentType: String,
        val body: String,
        val allow: String?,
        val cacheControl: String?,
        val referrerPolicy: String?,
    )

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
                cacheControl = connection.getHeaderField("Cache-Control"),
                referrerPolicy = connection.getHeaderField("Referrer-Policy"),
            )
        } finally {
            connection.disconnect()
        }
    }

    @Test
    fun `connect guide explains the browser sign-in flow`() {
        ReclHttpServer(host = "127.0.0.1", port = 0, publicUrl = "https://recl.kigawa.net").use { server ->
            server.start()
            val response = request(server, "/connect")
            assertEquals(200, response.status)
            assertTrue(response.contentType.startsWith("text/html"))
            assertEquals("no-store", response.cacheControl)
            assertEquals("no-referrer", response.referrerPolicy)
            assertTrue(response.body.contains("https://recl.kigawa.net/connect/callback"), "callback URL in config")
            assertTrue(response.body.contains("recl-opencode"), "pre-registered public client")
            assertTrue(response.body.contains("Sign in"), "OpenCode sign-in entry")
            assertTrue(response.body.contains("/mcps"), "TUI entry")
            assertTrue(response.body.contains("Extensions"), "web UI path")
        }
    }

    @Test
    fun `callback page shows the redirect URL for pasting into OpenCode`() {
        ReclHttpServer(host = "127.0.0.1", port = 0, publicUrl = "https://recl.kigawa.net").use { server ->
            server.start()
            val response = request(server, "/connect/callback?code=abc123&state=xyz789&session_state=s1")
            assertEquals(200, response.status)
            assertTrue(response.contentType.startsWith("text/html"))
            assertEquals("no-store", response.cacheControl)
            assertEquals("no-referrer", response.referrerPolicy)
            assertTrue(
                response.body.contains("https://recl.kigawa.net/connect/callback?code=abc123&amp;state=xyz789&amp;session_state=s1"),
                "full redirect URL in the textarea",
            )
            assertTrue(response.body.contains("URL をコピー"), "copy button")
            assertTrue(response.body.contains("code"), "code parameter shown")
            assertTrue(response.body.contains("state"), "state parameter shown")
        }
    }

    @Test
    fun `callback page escapes query parameters`() {
        ReclHttpServer(host = "127.0.0.1", port = 0).use { server ->
            server.start()
            val injected = "%22%3E%3Cscript%3Ealert(1)%3C%2Fscript%3E"
            val response = request(server, "/connect/callback?code=$injected&state=$injected")
            assertEquals(200, response.status)
            assertFalse(response.body.contains("<script>alert(1)"), "raw script tag must not be rendered")
            assertTrue(response.body.contains("&lt;script&gt;alert(1)&lt;/script&gt;"), "escaped value is shown")
            assertTrue(response.body.contains("&quot;&gt;"), "quotes are escaped")
        }
    }

    @Test
    fun `callback page reports oauth errors safely`() {
        ReclHttpServer(host = "127.0.0.1", port = 0).use { server ->
            server.start()
            val response = request(server, "/connect/callback?error=access_denied&error_description=User%20denied%20%3Cb%3E")
            assertEquals(400, response.status)
            assertTrue(response.contentType.startsWith("text/html"))
            assertTrue(response.body.contains("access_denied"), "error code")
            assertTrue(response.body.contains("User denied &lt;b&gt;"), "escaped description")
            assertFalse(response.body.contains("User denied <b>"), "raw description must not be rendered")
            assertEquals("no-store", response.cacheControl)
        }
    }

    @Test
    fun `callback without code is a bad request`() {
        ReclHttpServer(host = "127.0.0.1", port = 0).use { server ->
            server.start()
            val response = request(server, "/connect/callback?state=only-state")
            assertEquals(400, response.status)
            assertTrue(response.contentType.startsWith("text/html"))
            assertTrue(response.body.contains("認可コードがありません"), "missing code explanation")
        }
    }

    @Test
    fun `connect pages reject non get methods`() {
        ReclHttpServer(host = "127.0.0.1", port = 0).use { server ->
            server.start()
            for (path in listOf("/connect", "/connect/callback?code=x")) {
                val response = request(server, path, "POST")
                assertEquals(405, response.status, path)
                assertEquals("GET, HEAD", response.allow, path)
            }
        }
    }

    @Test
    fun `unknown connect subpaths return not found json`() {
        ReclHttpServer(host = "127.0.0.1", port = 0).use { server ->
            server.start()
            val response = request(server, "/connect/nope")
            assertEquals(404, response.status)
            assertTrue(response.contentType.startsWith("application/json"))
            assertEquals("{\"error\":\"not_found\"}", response.body)
        }
    }

    @Test
    fun `callback page falls back to the request host when public url is unset`() {
        ReclHttpServer(host = "127.0.0.1", port = 0).use { server ->
            server.start()
            val port = server.address().port
            val response = request(server, "/connect/callback?code=abc&state=xyz")
            assertEquals(200, response.status)
            assertTrue(
                response.body.contains("http://127.0.0.1:$port/connect/callback?code=abc&amp;state=xyz"),
                "host-derived callback URL",
            )
        }
    }
}
