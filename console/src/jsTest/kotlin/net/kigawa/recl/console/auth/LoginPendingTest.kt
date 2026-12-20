package net.kigawa.recl.console.auth

import kotlinx.browser.localStorage
import kotlin.test.AfterTest
import kotlin.test.BeforeTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull

/** PKCE round-trip state: a mismatched state (replay / interleaved flow) must be rejected and
 * the pending verifier must be consumed exactly once (recl #41). */
class LoginPendingTest {
    private val verifierKey = "recl.console.pkce.verifier"
    private val stateKey = "recl.console.pkce.state"

    @BeforeTest
    fun setUp() {
        localStorage.removeItem(verifierKey)
        localStorage.removeItem(stateKey)
    }

    @AfterTest
    fun tearDown() {
        localStorage.removeItem(verifierKey)
        localStorage.removeItem(stateKey)
    }

    private fun plantPending(verifier: String, state: String) {
        localStorage.setItem(verifierKey, verifier)
        localStorage.setItem(stateKey, state)
    }

    @Test
    fun `matching state returns the verifier exactly once`() {
        plantPending("verifier-123", "state-abc")
        assertEquals("verifier-123", LoginPending.takeVerifier("state-abc"))
        assertNull(LoginPending.takeVerifier("state-abc"), "verifier must be single-use")
    }

    @Test
    fun `mismatched state is rejected and clears the pending pair`() {
        plantPending("verifier-123", "state-abc")
        assertNull(LoginPending.takeVerifier("state-XYZ"))
        assertNull(localStorage.getItem(verifierKey), "pending verifier must be cleared on mismatch")
        assertNull(localStorage.getItem(stateKey))
    }

    @Test
    fun `missing pending pair rejects any state`() {
        assertNull(LoginPending.takeVerifier("anything"))
    }
}
