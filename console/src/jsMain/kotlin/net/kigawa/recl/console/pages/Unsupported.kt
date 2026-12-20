package net.kigawa.recl.console.pages

import androidx.compose.runtime.Composable
import com.varabyte.kobweb.compose.foundation.layout.Column
import com.varabyte.kobweb.compose.ui.Modifier
import com.varabyte.kobweb.compose.ui.modifiers.fontWeight
import com.varabyte.kobweb.compose.ui.modifiers.padding
import com.varabyte.kobweb.silk.components.text.SpanText
import com.varabyte.kobweb.core.Page
import net.kigawa.recl.console.AppShell
import net.kigawa.recl.console.UnsupportedPanel
import com.varabyte.kobweb.compose.css.FontWeight
import org.jetbrains.compose.web.css.fontWeight
import org.jetbrains.compose.web.css.px

/** Panels whose backing capability is not enabled yet. They render Unsupported, never data
 * fabricated from a non-authoritative store (#40 rule, #41 completion criteria). */

private fun reason(detail: String) =
    "Unsupported: $detail This panel stays empty rather than showing in-memory or cached results."

@Page(routeOverride = "/console/search")
@Composable
fun SearchPage() {
    AppShell(currentPath = "/search") {
        SpanText("Search", Modifier.fontWeight(FontWeight.Bold).padding(bottom = 4.px))
        UnsupportedPanel(
            "Search",
            reason(
                "Keyword and semantic search depend on the index capability (Qdrant projection " +
                    "plus Fortis re-verification). Scope filters are discovery aids, never grants.",
            ),
        )
    }
}

@Page(routeOverride = "/console/sources")
@Composable
fun SourcesPage() {
    AppShell(currentPath = "/sources") {
        SpanText("Sources / Provenance", Modifier.fontWeight(FontWeight.Bold).padding(bottom = 4.px))
        UnsupportedPanel(
            "Sources",
            reason(
                "Provenance display requires trusted server-side attestation of each SourceTrust " +
                    "state (UNVERIFIED/VERIFIED/STALE/INVALID/UNKNOWN) with verifiedAt, expiry and digest.",
            ),
        )
    }
}

@Page(routeOverride = "/console/relations")
@Composable
fun RelationsPage() {
    AppShell(currentPath = "/relations") {
        SpanText("Relations", Modifier.fontWeight(FontWeight.Bold).padding(bottom = 4.px))
        UnsupportedPanel(
            "Relations",
            reason(
                "depends_on / supersedes / conflicts_with and friends render once relation reads " +
                    "are exposed with the same server-side authorization as Direct Get.",
            ),
        )
    }
}

@Page(routeOverride = "/console/pinned")
@Composable
fun PinnedPage() {
    AppShell(currentPath = "/pinned") {
        SpanText("Pinned", Modifier.fontWeight(FontWeight.Bold).padding(bottom = 4.px))
        UnsupportedPanel(
            "Pinned preview",
            reason(
                "Pinned candidates, token budget and exclusion reasons need the revision-pinned " +
                    "enumeration capability; a preview is never marked complete without it.",
            ),
        )
    }
}

@Page(routeOverride = "/console/operations")
@Composable
fun OperationsPage() {
    AppShell(currentPath = "/operations") {
        SpanText("Operations", Modifier.fontWeight(FontWeight.Bold).padding(bottom = 4.px))
        UnsupportedPanel(
            "Operations",
            reason(
                "Authoritative-store health, index lag, UNKNOWN mutations and minimal audit readouts " +
                    "appear when the corresponding capability gates are enabled.",
            ),
        )
    }
}
