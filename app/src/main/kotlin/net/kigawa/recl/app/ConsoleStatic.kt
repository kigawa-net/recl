package net.kigawa.recl.app

import com.sun.net.httpserver.HttpExchange
import java.io.IOException

/**
 * Serves the Memory Console static distribution that :console builds into resources under
 * `/console` (docs/adr/0001-console-frontend.md). Only files packaged at build time are served;
 * there is no directory listing and no write path.
 */
internal object ConsoleStatic {
    private val contentTypes = mapOf(
        ".html" to "text/html; charset=utf-8",
        ".js" to "application/javascript; charset=utf-8",
        ".css" to "text/css; charset=utf-8",
        ".svg" to "image/svg+xml",
        ".png" to "image/png",
        ".ico" to "image/x-icon",
        ".json" to "application/json; charset=utf-8",
        ".woff2" to "font/woff2",
    )

    fun handle(ex: HttpExchange) {
        if (ex.requestMethod != "GET" && ex.requestMethod != "HEAD") {
            ex.responseHeaders.set("Allow", "GET, HEAD")
            ex.sendResponseHeaders(405, -1)
            ex.close()
            return
        }
        val rawPath = ex.requestURI.path.removePrefix("/console").ifBlank { "/" }
        val normalized = if (rawPath == "/" || rawPath == "") "/index.html" else rawPath
        // Reject traversal attempts before touching the classpath.
        if (normalized.contains("..") || normalized.contains("\\")) {
            ex.sendResponseHeaders(400, -1)
            ex.close()
            return
        }
        val resourcePath = "/console$normalized"
        val stream = ConsoleStatic::class.java.getResourceAsStream(resourcePath)
        if (stream == null) {
            sendNotFound(ex)
            return
        }
        stream.use { body ->
            val bytes = body.readAllBytes()
            val extension = ".${normalized.substringAfterLast('.', "")}"
            ex.responseHeaders.set("Content-Type", contentTypes[extension] ?: "application/octet-stream")
            ex.responseHeaders.set("X-Content-Type-Options", "nosniff")
            if (ex.requestMethod == "HEAD") {
                ex.sendResponseHeaders(200, -1)
                ex.close()
            } else {
                ex.sendResponseHeaders(200, bytes.size.toLong())
                ex.responseBody.use { it.write(bytes) }
            }
        }
    }

    private fun sendNotFound(ex: HttpExchange) {
        val body = "console asset not packaged".toByteArray(Charsets.UTF_8)
        ex.responseHeaders.set("Content-Type", "text/plain; charset=utf-8")
        try {
            ex.sendResponseHeaders(404, body.size.toLong())
            ex.responseBody.use { it.write(body) }
        } catch (_: IOException) {
            // Client vanished; nothing to do.
        } finally {
            ex.close()
        }
    }
}
