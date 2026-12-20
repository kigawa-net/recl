package net.kigawa.recl.app

import java.net.HttpURLConnection
import java.net.URL
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue

class ConsoleStaticTest {
    private fun withServer(block: (Int) -> Unit) {
        ReclHttpServer(host = "127.0.0.1", port = 0, mcp = null, mcpStorageMode = null).use { server ->
            server.start()
            block(server.address().port)
        }
    }

    private fun get(port: Int, path: String): HttpURLConnection =
        URL("http://127.0.0.1:$port$path").openConnection() as HttpURLConnection

    @Test
    fun `console index and bundle are served under console prefix`() = withServer { port ->
        val index = get(port, "/console/")
        try {
            assertEquals(200, index.responseCode)
            assertTrue(index.contentType.startsWith("text/html"), "contentType=${index.contentType}")
            val body = index.inputStream.bufferedReader().readText()
            assertTrue(body.contains("/console/recl-console.js"), "script must be prefixed; body=${body.take(400)}")
            assertTrue(body.contains("_kobweb-root"), "kobweb mount point; body=${body.take(400)}")
        } finally {
            index.disconnect()
        }

        val bundle = get(port, "/console/recl-console.js")
        try {
            assertEquals(200, bundle.responseCode)
            assertTrue(bundle.contentType.startsWith("application/javascript"))
        } finally {
            bundle.disconnect()
        }
    }

    @Test
    fun `missing console asset returns 404 not a directory listing`() = withServer { port ->
        val missing = get(port, "/console/no-such-asset.js")
        try {
            assertEquals(404, missing.responseCode)
        } finally {
            missing.disconnect()
        }
    }

    @Test
    fun `path traversal is rejected before touching the classpath`() = withServer { port ->
        val traversal = get(port, "/console/../../etc/passwd")
        try {
            assertTrue(traversal.responseCode in 400..499, "expected rejection, got ${traversal.responseCode}")
        } finally {
            traversal.disconnect()
        }
    }

    @Test
    fun `console rejects non get methods`() = withServer { port ->
        val post = get(port, "/console/")
        post.requestMethod = "POST"
        try {
            assertEquals(405, post.responseCode)
            assertEquals("GET, HEAD", post.getHeaderField("Allow"))
        } finally {
            post.disconnect()
        }
    }

    @Test
    fun `oidc bootstrap script requires both issuer and client id`() {
        assertNull(ConsoleStatic.oidcBootstrapScript(null, "recl-console"))
        assertNull(ConsoleStatic.oidcBootstrapScript("https://user.kigawa.net/realms/kigawa-net", null))
        assertNull(ConsoleStatic.oidcBootstrapScript("   ", "recl-console"))
        assertNull(ConsoleStatic.oidcBootstrapScript("https://user.kigawa.net/realms/kigawa-net", "  "))
    }

    @Test
    fun `oidc bootstrap script carries endpoints without double slashes`() {
        val script = ConsoleStatic.oidcBootstrapScript("https://user.kigawa.net/realms/kigawa-net/", "recl-console")
        assertNotNull(script)
        assertTrue(script!!.contains("window.__RECL_OIDC__"))
        assertTrue(script.contains("\"clientId\":\"recl-console\""))
        assertTrue(script.contains("/realms/kigawa-net/protocol/openid-connect/auth"))
        assertTrue(script.contains("/realms/kigawa-net/protocol/openid-connect/token"))
        assertTrue(script.contains("/realms/kigawa-net/protocol/openid-connect/logout"))
        assertFalse(script.contains("kigawa-net//protocol"), "issuer trailing slash must be trimmed")
    }
}
