package net.kigawa.recl.app

import com.sun.net.httpserver.HttpExchange
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put
import java.io.IOException

/**
 * Serves the Memory Console static distribution that :console builds into resources under
 * `/console` (docs/adr/0001-console-frontend.md). Only files packaged at build time are served;
 * there is no directory listing and no write path.
 *
 * The OIDC endpoints used by the console's Code + PKCE flow are injected into index.html at
 * serve time from `RECL_OIDC_ISSUER` / `RECL_OIDC_CLIENT_ID`, so the static bundle carries no
 * deployment-specific configuration.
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

    /** Builds the bootstrap script; null unless both issuer and client id are configured. */
    internal fun oidcBootstrapScript(issuer: String?, clientId: String?): String? {
        val base = issuer?.trim()?.trimEnd('/')?.takeIf { it.isNotBlank() } ?: return null
        val id = clientId?.trim()?.takeIf { it.isNotBlank() } ?: return null
        val config = buildJsonObject {
            put("issuer", base)
            put("clientId", id)
            put("authorizationEndpoint", "$base/protocol/openid-connect/auth")
            put("tokenEndpoint", "$base/protocol/openid-connect/token")
            put("endSessionEndpoint", "$base/protocol/openid-connect/logout")
        }
        return "<script>window.__RECL_OIDC__=" + config + ";</script>"
    }

    private fun currentOidcScript(): String? =
        oidcBootstrapScript(System.getenv("RECL_OIDC_ISSUER"), System.getenv("RECL_OIDC_CLIENT_ID"))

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
        // SPA fallback: extension-less paths (deep links like /console/operations) resolve to
        // index.html so a reload keeps working; asset requests still 404 honestly.
        val stream = ConsoleStatic::class.java.getResourceAsStream(resourcePath)
            ?: if (!normalized.substringAfterLast('/').contains('.')) {
                ConsoleStatic::class.java.getResourceAsStream("/console/index.html")
            } else {
                null
            }
        if (stream == null) {
            sendNotFound(ex)
            return
        }
        stream.use { body ->
            val extension = ".${normalized.substringAfterLast('.', "")}"
            val isHtml = extension == ".html"
            val hasExtension = normalized.substringAfterLast('/').contains('.')
            val bytes = if (isHtml || (!hasExtension && extension != ".html")) {
                // index.html itself, or the SPA fallback for an extension-less deep link.
                val html = body.readAllBytes().toString(Charsets.UTF_8)
                val script = if (isHtml) currentOidcScript() else null
                (if (script != null) html.replace("</head>", "$script</head>") else html)
                    .toByteArray(Charsets.UTF_8)
            } else {
                body.readAllBytes()
            }
            val contentType = contentTypes[extension]
                ?: if (!hasExtension) "text/html; charset=utf-8" else "application/octet-stream"
            ex.responseHeaders.set("Content-Type", contentType)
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
