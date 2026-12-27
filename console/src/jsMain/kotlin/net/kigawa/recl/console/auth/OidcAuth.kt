package net.kigawa.recl.console.auth

import kotlinx.browser.localStorage
import kotlinx.browser.window
import kotlinx.coroutines.await
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json
import org.w3c.fetch.Headers
import org.w3c.fetch.RequestInit
import org.w3c.fetch.Response
import kotlin.js.Promise
import kotlin.random.Random

/**
 * OIDC Authorization Code + PKCE for the Memory Console (recl #41).
 *
 * Endpoints and client id come from `window.__RECL_OIDC__`, injected into index.html at serve
 * time by the app's ConsoleStatic handler from `RECL_OIDC_ISSUER` / `RECL_OIDC_CLIENT_ID`.
 * Nothing privileged is stored client-side: only the short-lived access token, used as the
 * Bearer credential for the same public REST API the MCP clients use.
 */
@Serializable
data class OidcConfig(
    val issuer: String,
    val clientId: String,
    val authorizationEndpoint: String,
    val tokenEndpoint: String,
    val endSessionEndpoint: String? = null,
)

@Serializable
private data class TokenResponse(
    val access_token: String,
    val expires_in: Long? = null,
    val refresh_token: String? = null,
    val id_token: String? = null,
)

object AuthStore {
    private const val KEY_TOKEN = "recl.console.accessToken"
    private const val KEY_EXPIRES = "recl.console.expiresAtEpochMillis"

    /** Valid access token, or null when signed out / expired (fail closed, no stale reuse). */
    fun accessToken(): String? {
        val expiresAt = localStorage.getItem(KEY_EXPIRES)?.toLongOrNull() ?: return null
        // Refresh margin: treat tokens expiring within 30s as already expired.
        if (expiresAt - 30_000L <= nowMillis()) {
            clear()
            return null
        }
        return localStorage.getItem(KEY_TOKEN)
    }

    fun save(accessToken: String, expiresAtEpochMillis: Long) {
        localStorage.setItem(KEY_TOKEN, accessToken)
        localStorage.setItem(KEY_EXPIRES, expiresAtEpochMillis.toString())
    }

    fun clear() {
        localStorage.removeItem(KEY_TOKEN)
        localStorage.removeItem(KEY_EXPIRES)
    }
}

internal fun nowMillis(): Long = (js("Date.now()") as Double).toLong()

/** Reads `window.__RECL_OIDC__` injected by ConsoleStatic; null when the server did not send it. */
fun loadOidcConfig(): OidcConfig? {
    return try {
        val raw = js("window.__RECL_OIDC__") ?: return null
        if (js("typeof raw") == "undefined") return null
        Json.decodeFromString<OidcConfig>(raw as String)
    } catch (_: Throwable) {
        null
    }
}

private fun generateRandom(length: Int): String {
    val chars = "ABCDEFGHIJKLMNOPQRSTUVWXYZabcdefghijklmnopqrstuvwxyz0123456789-._~"
    val array = js("new Uint8Array(length)")
    js("crypto.getRandomValues(array)")
    val sb = StringBuilder(length)
    repeat(length) { i ->
        sb.append(chars[(array[i] as Int) % chars.length])
    }
    return sb.toString()
}

internal suspend fun sha256Base64Url(input: String): String {
    val encoder: dynamic = js("new TextEncoder()")
    val data: dynamic = encoder.encode(input)
    @Suppress("UNCHECKED_CAST")
    val hashBuffer = (js("crypto.subtle.digest('SHA-256', data)") as Promise<dynamic>).await()
    val hashArray: dynamic = js("Array.from(new Uint8Array(hashBuffer))")
    val base64 = js("btoa(String.fromCharCode.apply(null, hashArray))") as String
    return base64
        .replace('+', '-')
        .replace('/', '_')
        .trimEnd('=')
}

private fun String.encodeUriComponent(): String = buildString {
    for (char in this@encodeUriComponent) {
        if (char.isLetterOrDigit() || char in "-_.~") {
            append(char)
        } else {
            for (byte in char.toString().encodeToByteArray()) {
                append('%')
                append((byte.toInt() and 0xFF).toString(16).uppercase().padStart(2, '0'))
            }
        }
    }
}

private fun String.decodeUriComponent(): String = buildString {
    val input = this@decodeUriComponent
    var index = 0
    while (index < input.length) {
        val char = input[index]
        if (char == '%' && index + 2 < input.length) {
            val hex = input.substring(index + 1, index + 3)
            val byte = hex.toIntOrNull(16)
            if (byte != null) {
                append(byte.toChar())
                index += 3
                continue
            }
        }
        append(char)
        index++
    }
}

private fun randomState(): String = base64UrlOfRandom()

private fun base64UrlOfRandom(): String {
    val bytes = js("crypto.getRandomValues(new Uint8Array(16))")
    val array: dynamic = js("Array.from(bytes)")
    val base64 = js("btoa(String.fromCharCode.apply(null, array))") as String
    return base64.replace('+', '-').replace('/', '_').trimEnd('=')
}

/** Redirects the browser to the authorization endpoint; the code comes back to [CALLBACK_PATH]. */
fun beginLogin(config: OidcConfig, state: String, codeChallenge: String, redirectUri: String) {
    val url = buildString {
        append(config.authorizationEndpoint)
        append("?client_id=").append(config.clientId.encodeUriComponent())
        append("&redirect_uri=").append(redirectUri.encodeUriComponent())
        append("&response_type=code")
        append("&scope=openid")
        append("&state=").append(state.encodeUriComponent())
        append("&code_challenge=").append(codeChallenge.encodeUriComponent())
        append("&code_challenge_method=S256")
    }
    window.location.assign(url)
}

/** Exchanges the authorization code for tokens and stores the short-lived access token. */
suspend fun completeLogin(config: OidcConfig, code: String, codeVerifier: String, redirectUri: String): Result<String> {
    return try {
        val body = buildString {
            append("grant_type=authorization_code")
            append("&code=").append(code.encodeUriComponent())
            append("&redirect_uri=").append(redirectUri.encodeUriComponent())
            append("&client_id=").append(config.clientId.encodeUriComponent())
            append("&code_verifier=").append(codeVerifier.encodeUriComponent())
        }
        val response: Response = window.fetch(
            config.tokenEndpoint,
            RequestInit(
                method = "POST",
                headers = Headers().apply { append("Content-Type", "application/x-www-form-urlencoded") },
                body = body,
            ),
        ).await()
        if (response.status.toInt() !in 200..299) {
            return Result.failure(IllegalStateException("token endpoint returned ${response.status}"))
        }
        val tokens = Json.decodeFromString<TokenResponse>(response.text().await())
        val expiresAt = nowMillis() + (tokens.expires_in ?: 300L) * 1000L
        AuthStore.save(tokens.access_token, expiresAt)
        Result.success(tokens.access_token)
    } catch (failure: Throwable) {
        Result.failure(failure)
    }
}

/** Drops the local session; RP-initiated logout only when the IdP exposes an end-session endpoint. */
fun logout(config: OidcConfig?) {
    AuthStore.clear()
    val endSession = config?.endSessionEndpoint ?: return
    val redirect = window.location.origin + "/console/"
    window.location.assign(
        "$endSession?post_logout_redirect_uri=${redirect.encodeUriComponent()}&client_id=${config.clientId.encodeUriComponent()}",
    )
}

/** Stores the PKCE pair and state for the duration of the redirect round-trip. */
object LoginPending {
    private const val KEY_VERIFIER = "recl.console.pkce.verifier"
    private const val KEY_STATE = "recl.console.pkce.state"

    suspend fun begin(config: OidcConfig, redirectUri: String) {
        val verifier = generateRandom(128)
        val challenge = sha256Base64Url(verifier)
        val state = randomState()
        localStorage.setItem(KEY_VERIFIER, verifier)
        localStorage.setItem(KEY_STATE, state)
        beginLogin(config, state, challenge, redirectUri)
    }

    /** Returns the stored verifier when state matches; clears the pending pair either way. */
    fun takeVerifier(expectedState: String): String? {
        val state = localStorage.getItem(KEY_STATE)
        val verifier = localStorage.getItem(KEY_VERIFIER)
        localStorage.removeItem(KEY_STATE)
        localStorage.removeItem(KEY_VERIFIER)
        return if (state != null && state == expectedState) verifier else null
    }
}

const val CALLBACK_PATH = "/console/callback"

/** Reads a query parameter from the current location without the DOM URLSearchParams binding. */
fun queryParam(name: String): String? = queryParamFrom(window.location.search, name)

/** Parses [search] (with or without a leading '?') for [name]; null when absent. */
internal fun queryParamFrom(search: String, name: String): String? {
    val query = search.removePrefix("?")
    if (query.isEmpty()) return null
    for (pair in query.split("&")) {
        val separator = pair.indexOf('=')
        if (separator > 0 && pair.substring(0, separator) == name) {
            return pair.substring(separator + 1).decodeUriComponent()
        }
    }
    return null
}
