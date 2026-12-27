package net.kigawa.recl.console

import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import com.varabyte.kobweb.compose.css.FontSize
import com.varabyte.kobweb.compose.css.FontWeight
import com.varabyte.kobweb.compose.foundation.layout.Arrangement
import com.varabyte.kobweb.compose.foundation.layout.Column
import com.varabyte.kobweb.compose.foundation.layout.Row
import com.varabyte.kobweb.compose.ui.Alignment
import com.varabyte.kobweb.compose.ui.Modifier
import com.varabyte.kobweb.compose.ui.modifiers.color
import com.varabyte.kobweb.compose.ui.modifiers.fillMaxHeight
import com.varabyte.kobweb.compose.ui.modifiers.attr
import com.varabyte.kobweb.compose.ui.modifiers.fillMaxSize
import com.varabyte.kobweb.compose.ui.modifiers.fillMaxWidth
import com.varabyte.kobweb.compose.ui.modifiers.fontSize
import com.varabyte.kobweb.compose.ui.modifiers.fontWeight
import com.varabyte.kobweb.compose.ui.modifiers.padding
import com.varabyte.kobweb.compose.ui.modifiers.width
import com.varabyte.kobweb.silk.components.forms.Button
import com.varabyte.kobweb.silk.components.text.SpanText
import kotlinx.browser.document
import kotlinx.browser.window
import kotlinx.coroutines.launch
import net.kigawa.recl.console.auth.AuthStore
import net.kigawa.recl.console.auth.CALLBACK_PATH
import net.kigawa.recl.console.auth.LoginPending
import net.kigawa.recl.console.auth.loadOidcConfig
import org.jetbrains.compose.web.attributes.href
import org.jetbrains.compose.web.css.Color
import org.jetbrains.compose.web.css.backgroundColor
import org.jetbrains.compose.web.css.color
import org.jetbrains.compose.web.css.fontSize
import org.jetbrains.compose.web.css.fontWeight
import org.jetbrains.compose.web.css.margin
import org.jetbrains.compose.web.css.marginBottom
import org.jetbrains.compose.web.css.padding
import org.jetbrains.compose.web.css.px
import org.jetbrains.compose.web.css.textDecorationLine
import org.jetbrains.compose.web.dom.A
import org.jetbrains.compose.web.dom.H1
import org.jetbrains.compose.web.dom.H2
import org.jetbrains.compose.web.dom.Text
import org.w3c.dom.HTMLElement

/** Sidebar navigation matching #40's information design; routes land on Unsupported panels until
 * the backing capabilities exist (see CapabilityGate). */
val navItems = listOf(
    "Overview" to "/console/",
    "Search" to "/console/search",
    "Contexts" to "/console/contexts",
    "Sources" to "/console/sources",
    "Relations" to "/console/relations",
    "Pinned" to "/console/pinned",
    "Operations" to "/console/operations",
)

/** Breakpoint below which the shell switches to the single-column mobile layout (recl #41). */
private const val NARROW_MAX_WIDTH = 640

/**
 * True when the viewport is narrow (phone). Evaluated at composition; console navigation does a
 * full page load, so a resize is picked up on the next navigation.
 */
@Composable
fun rememberNarrowViewport(): Boolean = remember { window.innerWidth <= NARROW_MAX_WIDTH }

@Composable
fun AppShell(currentPath: String, content: @Composable () -> Unit) {
    val narrow = rememberNarrowViewport()
    Column(Modifier.fillMaxSize()) {
        // Skip link: first tab stop, moves focus into the main landmark instead of tabbing
        // through the whole sidebar (recl #41 a11y).
        A(
            attrs = {
                href("#main-content")
                onClick { event ->
                    event.preventDefault()
                    (document.getElementById("main-content") as? HTMLElement)?.focus()
                }
                style {
                    textDecorationLine("none")
                    color(Color("#1a4bd0"))
                    fontSize(12.px)
                    padding(6.px, 8.px)
                }
            },
        ) { Text("Skip to main content") }
        if (narrow) {
            // Mobile: navigation stacks above the main content and takes the full width, so the
            // content never sits beside a fixed 220px sidebar (which made controls unreachable).
            Sidebar(currentPath, narrow = true)
            MainContent(narrow = true) { content() }
        } else {
            Row(Modifier.fillMaxSize()) {
                Sidebar(currentPath, narrow = false)
                MainContent(narrow = false) { content() }
            }
        }
    }
}

@Composable
private fun MainContent(narrow: Boolean, content: @Composable () -> Unit) {
    // Main landmark with an explicit id/tabindex so the skip link can move focus here.
    Column(
        Modifier
            .fillMaxSize()
            .padding(if (narrow) 16.px else 24.px)
            .attr("id", "main-content")
            .attr("role", "main")
            .attr("tabindex", "-1"),
        verticalArrangement = Arrangement.spacedBy(12.px),
    ) {
        content()
    }
}

@Composable
private fun Sidebar(currentPath: String, narrow: Boolean) {
    Column(
        if (narrow) Modifier.fillMaxWidth().padding(12.px)
        else Modifier.fillMaxHeight().width(220.px).padding(16.px),
        verticalArrangement = Arrangement.spacedBy(4.px),
        horizontalAlignment = Alignment.Start,
    ) {
        SpanText(
            "recl Memory Console",
            Modifier.padding(bottom = if (narrow) 4.px else 12.px)
                .fontSize(FontSize.Medium)
                .fontWeight(FontWeight.Bold),
        )
        NavLinks(currentPath, narrow)
        AuthControls(narrow)
    }
}

@Composable
private fun NavLinks(currentPath: String, narrow: Boolean) {
    Column(
        Modifier
            .fillMaxWidth()
            .attr("role", "navigation")
            .attr("aria-label", "Console panels"),
        verticalArrangement = Arrangement.spacedBy(4.px),
        horizontalAlignment = Alignment.Start,
    ) {
        if (narrow) {
            // Compact two-column list keeps the mobile header short.
            Row(
                Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(16.px),
            ) {
                navItems.chunked(4).forEach { group ->
                    Column(verticalArrangement = Arrangement.spacedBy(2.px)) {
                        group.forEach { (label, path) -> NavLink(label, path, currentPath) }
                    }
                }
            }
        } else {
            navItems.forEach { (label, path) -> NavLink(label, path, currentPath) }
        }
    }
}

@Composable
private fun NavLink(label: String, path: String, currentPath: String) {
    val active = path == currentPath
    A(
        attrs = {
            href(path)
            if (active) attr("aria-current", "page")
            onClick { event ->
                event.preventDefault()
                window.location.assign(path)
            }
            style {
                textDecorationLine("none")
                if (active) {
                    fontWeight("600")
                    backgroundColor(Color("#e8eefc"))
                }
                color(if (active) Color("#1a4bd0") else Color("#333333"))
                padding(6.px, 8.px)
                marginBottom(2.px)
            }
        },
    ) { Text(label) }
}

/** Page-level heading (h1): exactly one per page, above any panel headings (h2). */
@Composable
fun PageHeading(text: String) {
    H1(
        attrs = {
            style {
                fontSize(22.px)
                fontWeight("bold")
                margin(0.px)
            }
        },
    ) { Text(text) }
}

/** Sign-in / sign-out controls (recl #41): the console holds only a short-lived access token. */
@Composable
private fun AuthControls(narrow: Boolean) {
    val config = remember { loadOidcConfig() }
    val scope = rememberCoroutineScope()
    var signedIn by remember { mutableStateOf(AuthStore.accessToken() != null) }

    Column(
        Modifier.padding(top = if (narrow) 8.px else 16.px),
        verticalArrangement = Arrangement.spacedBy(6.px),
        horizontalAlignment = Alignment.Start,
    ) {
        if (signedIn) {
            SpanText("Signed in", Modifier.fontSize(FontSize.Small).color(Color("#2c7a2c")))
            Button(onClick = {
                AuthStore.clear()
                signedIn = false
                window.location.assign("/console/")
            }) { Text("Sign out") }
        } else if (config != null) {
            SpanText("Not signed in", Modifier.fontSize(FontSize.Small).color(Color("#595959")))
            Button(onClick = {
                scope.launch {
                    LoginPending.begin(config, window.location.origin + CALLBACK_PATH)
                }
            }) { Text("Sign in") }
        } else {
            SpanText(
                "Sign-in unavailable",
                Modifier.fontSize(FontSize.Small).color(Color("#a15c00")),
            )
        }
    }
}

/** Panel shown while a backing capability is not implemented or not enabled; never fakes data. */
@Composable
fun UnsupportedPanel(name: String, reason: String) {
    Column(verticalArrangement = Arrangement.spacedBy(8.px)) {
        H2(
            attrs = {
                style {
                    fontSize(18.px)
                    fontWeight("bold")
                    margin(0.px)
                }
            },
        ) { Text(name) }
        SpanText("Unsupported", Modifier.color(Color("#a15c00")).fontWeight(FontWeight.Bold))
        SpanText(reason, Modifier.color(Color("#555555")))
    }
}
