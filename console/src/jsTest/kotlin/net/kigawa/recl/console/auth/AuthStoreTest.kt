package net.kigawa.recl.console.auth

import kotlinx.browser.localStorage
import kotlin.test.AfterTest
import kotlin.test.BeforeTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull

/** Short-lived token store semantics: fail closed on expiry, never reuse a stale credential. */
class AuthStoreTest {
    @BeforeTest
    fun setUp() {
        AuthStore.clear()
    }

    @AfterTest
    fun tearDown() {
        AuthStore.clear()
    }

    @Test
    fun `save then read returns the token while it is valid`() {
        AuthStore.save("access-token", nowMillis() + 60_000L)
        assertEquals("access-token", AuthStore.accessToken())
    }

    @Test
    fun `expired token is dropped and never reused`() {
        AuthStore.save("expired-token", nowMillis() - 1_000L)
        assertNull(AuthStore.accessToken())
        assertNull(localStorage.getItem("recl.console.accessToken"), "stale token must be cleared")
    }

    @Test
    fun `token inside the 30s refresh margin is treated as expired`() {
        AuthStore.save("nearly-expired", nowMillis() + 10_000L)
        assertNull(AuthStore.accessToken())
    }

    @Test
    fun `clear removes both token and expiry`() {
        AuthStore.save("token", nowMillis() + 60_000L)
        AuthStore.clear()
        assertNull(AuthStore.accessToken())
        assertNull(localStorage.getItem("recl.console.accessToken"))
        assertNull(localStorage.getItem("recl.console.expiresAtEpochMillis"))
    }

    @Test
    fun `missing store reads as signed out`() {
        assertNull(AuthStore.accessToken())
    }
}
