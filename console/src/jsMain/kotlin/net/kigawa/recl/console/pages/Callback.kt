package net.kigawa.recl.console.pages

import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import com.varabyte.kobweb.compose.css.FontWeight
import com.varabyte.kobweb.compose.foundation.layout.Column
import com.varabyte.kobweb.compose.ui.Modifier
import com.varabyte.kobweb.compose.ui.modifiers.padding
import com.varabyte.kobweb.silk.components.text.SpanText
import com.varabyte.kobweb.core.Page
import com.varabyte.kobweb.compose.ui.modifiers.fontWeight
import kotlinx.browser.window
import net.kigawa.recl.console.auth.CALLBACK_PATH
import net.kigawa.recl.console.auth.completeLogin
import net.kigawa.recl.console.auth.loadOidcConfig
import net.kigawa.recl.console.auth.LoginPending
import net.kigawa.recl.console.auth.queryParam
import org.jetbrains.compose.web.css.px

/** Landing point for the OIDC redirect: validates state, exchanges the code, then returns to
 * the Contexts explorer with a stored short-lived access token (recl #41). */
@Page(routeOverride = "/console/callback")
@Composable
fun CallbackPage() {
    var status by remember { mutableStateOf("Completing sign-in…") }

    LaunchedEffect(Unit) {
        val code = queryParam("code")
        val state = queryParam("state")
        val error = queryParam("error")
        val config = loadOidcConfig()
        when {
            config == null -> {
                status = "Sign-in is not configured on this deployment (missing OIDC settings)."
                return@LaunchedEffect
            }
            error != null -> {
                status = "Sign-in was refused by the identity provider: $error"
                return@LaunchedEffect
            }
            code == null || state == null -> {
                status = "The provider returned no code or state; start sign-in again."
                return@LaunchedEffect
            }
        }
        val verifier = LoginPending.takeVerifier(state)
        if (verifier == null) {
            status = "Sign-in state mismatch (possible replay); start sign-in again."
            return@LaunchedEffect
        }
        val redirectUri = window.location.origin + CALLBACK_PATH
        val result = completeLogin(config, code, verifier, redirectUri)
        status = result.fold(
            onSuccess = { "Signed in. Redirecting…" },
            onFailure = { "Token exchange failed: ${it.message ?: "unknown error"}" },
        )
        if (result.isSuccess) {
            window.location.assign("/console/contexts")
        }
    }

    Column(Modifier.padding(24.px)) {
        SpanText("Sign-in", Modifier.padding(bottom = 8.px).fontWeight(FontWeight.Bold))
        SpanText(status)
    }
}
