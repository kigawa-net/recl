package net.kigawa.recl.console.pages

import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import com.varabyte.kobweb.compose.css.FontWeight
import com.varabyte.kobweb.compose.foundation.layout.Arrangement
import com.varabyte.kobweb.compose.foundation.layout.Column
import com.varabyte.kobweb.compose.ui.Modifier
import com.varabyte.kobweb.compose.ui.modifiers.color
import com.varabyte.kobweb.compose.ui.modifiers.fontWeight
import com.varabyte.kobweb.compose.ui.modifiers.padding
import com.varabyte.kobweb.silk.components.text.SpanText
import com.varabyte.kobweb.core.Page
import kotlinx.browser.window
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonPrimitive
import net.kigawa.recl.console.AppShell
import net.kigawa.recl.console.PageHeading
import net.kigawa.recl.console.UnsupportedPanel
import net.kigawa.recl.console.auth.AuthStore
import org.jetbrains.compose.web.css.Color
import org.jetbrains.compose.web.css.px
import org.w3c.fetch.Headers

/** Operations (recl #46): only the server-enforced capability status is readable today. Every
 * provider-health/index/audit section stays Unsupported; no numbers are fabricated. */
private data class CapabilityView(
    val name: String,
    val status: String,
    val owner: String,
    val provider: String,
    val dependencyIssues: List<String>,
)

private sealed interface CapabilitiesState {
    data object Loading : CapabilitiesState
    data class Loaded(val capabilities: List<CapabilityView>) : CapabilitiesState
    data class Failed(val detail: String) : CapabilitiesState
}

@Page(routeOverride = "/console/operations")
@Composable
fun OperationsPage() {
    AppShell(currentPath = "/console/operations") {
        OperationsContent()
    }
}

@Composable
private fun OperationsContent() {
    val token = AuthStore.accessToken()
    Column(verticalArrangement = Arrangement.spacedBy(12.px)) {
        PageHeading("Operations")
        if (token == null) {
            UnsupportedPanel(
                "Operations",
                "Authoritative-store health, index lag, UNKNOWN mutations and minimal audit readouts " +
                    "appear when the corresponding capability gates are enabled. Sign in to read the " +
                    "server-enforced capability status.",
            )
        } else {
            CapabilityStatus(token)
            UnsupportedPanel(
                "Authoritative-store health",
                "Provider health, index lag, UNKNOWN mutations and minimal audit readouts appear when " +
                    "the corresponding capability gates are enabled; this panel never fabricates a " +
                    "healthy status.",
            )
        }
    }
}

@Composable
private fun CapabilityStatus(token: String) {
    var state by remember { mutableStateOf<CapabilitiesState>(CapabilitiesState.Loading) }
    LaunchedEffect(token) {
        fetchCapabilities(token) { state = it }
    }
    Column(verticalArrangement = Arrangement.spacedBy(8.px)) {
        SpanText("Capability status", Modifier.fontWeight(FontWeight.Bold))
        SpanText(
            "Fail-closed status from the server capability gate. A capability is enabled only " +
                "when production E2E evidence is registered.",
        )
        when (val current = state) {
            CapabilitiesState.Loading -> SpanText("Reading capability status…")
            is CapabilitiesState.Failed -> SpanText(current.detail, Modifier.color(Color("#a15c00")))
            is CapabilitiesState.Loaded -> current.capabilities.forEach { capability ->
                CapabilityRow(capability)
            }
        }
    }
}

@Composable
private fun CapabilityRow(capability: CapabilityView) {
    Column(
        Modifier.padding(bottom = 4.px),
        verticalArrangement = Arrangement.spacedBy(2.px),
    ) {
        SpanText("${capability.name}: ${capability.status}", Modifier.fontWeight(FontWeight.Bold))
        SpanText(
            "owner ${capability.owner} · provider ${capability.provider} · " +
                capability.dependencyIssues.joinToString(", "),
            Modifier.color(Color("#595959")),
        )
    }
}

private fun fetchCapabilities(token: String, onResult: (CapabilitiesState) -> Unit) {
    val headers = Headers()
    headers.append("Authorization", "Bearer $token")
    window.fetch(
        "/api/v1/capabilities",
        org.w3c.fetch.RequestInit(method = "GET", headers = headers),
    ).then { response ->
        val status = response.status.toInt()
        when (status) {
            200 -> response.text().then { body ->
                onResult(parseCapabilities(body))
                Unit
            }
            401 -> onResult(CapabilitiesState.Failed("Sign in required: the session is missing or expired."))
            else -> response.text().then { body ->
                onResult(CapabilitiesState.Failed("Unavailable ($status): ${body.take(200)}"))
                Unit
            }
        }
        Unit
    }.catch { failure ->
        onResult(CapabilitiesState.Failed("Unavailable: $failure"))
        Unit
    }
}

private fun parseCapabilities(body: String): CapabilitiesState = try {
    val json = Json.parseToJsonElement(body) as JsonObject
    val capabilities = json["capabilities"]?.jsonArray?.map { element ->
        val entry = element as JsonObject
        fun str(key: String) = entry[key]?.jsonPrimitive?.content ?: ""
        CapabilityView(
            name = str("name"),
            status = str("status"),
            owner = str("owner"),
            provider = str("provider"),
            dependencyIssues = entry["dependencyIssues"]?.jsonArray?.map { it.jsonPrimitive.content } ?: emptyList(),
        )
    } ?: emptyList()
    CapabilitiesState.Loaded(capabilities)
} catch (failure: Throwable) {
    CapabilitiesState.Failed("Invalid capability response: ${failure.message}")
}
