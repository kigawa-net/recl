package net.kigawa.recl.console.auth

import kotlinx.coroutines.test.runTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull
import kotlin.test.assertTrue

/** PKCE and URL-parsing behavior backing the console's OIDC flow (recl #41). */
class PkceTest {
    @Test
    fun `sha256Base64Url matches the RFC 7636 appendix B vector`() = runTest {
        // RFC 7636 Appendix B: known verifier -> S256 challenge.
        val verifier = "dBjftJeZ4CVP-mB92K27uhbUJU1p1r_wW1gFWFOEjXk"
        val expected = "E9Melhoa2OwvFrEMTJguCHaoeK1t8URWbuGJSstw-cM"
        val actual = sha256Base64Url(verifier)
        assertEquals(expected, actual)
    }

    @Test
    fun `sha256Base64Url is unpadded url-safe base64`() = runTest {
        val challenge = sha256Base64Url("any-verifier-value")
        assertTrue(challenge.none { it == '+' || it == '/' || it == '=' }, "got: $challenge")
    }

    @Test
    fun `queryParam decodes encoded values and ignores unrelated pairs`() {
        val search = "?client_id=recl-console&redirect_uri=https%3A%2F%2Fexample.com%2Fconsole%2Fcallback&state=a%2Bb"
        assertEquals("recl-console", queryParamFrom(search, "client_id"))
        assertEquals("https://example.com/console/callback", queryParamFrom(search, "redirect_uri"))
        assertEquals("a+b", queryParamFrom(search, "state"))
        assertNull(queryParamFrom(search, "missing"))
    }

    @Test
    fun `queryParam handles empty and bare parameters`() {
        assertNull(queryParamFrom("", "code"))
        assertNull(queryParamFrom("?", "code"))
        assertEquals("", queryParamFrom("?code=", "code"))
        assertEquals("value", queryParamFrom("?flag&code=value", "code"))
    }
}
