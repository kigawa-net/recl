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
import com.varabyte.kobweb.compose.foundation.layout.Row
import com.varabyte.kobweb.compose.ui.Alignment
import com.varabyte.kobweb.compose.ui.Modifier
import com.varabyte.kobweb.compose.ui.modifiers.fontWeight
import com.varabyte.kobweb.compose.ui.modifiers.color
import com.varabyte.kobweb.compose.ui.modifiers.fillMaxWidth
import com.varabyte.kobweb.compose.ui.modifiers.padding
import com.varabyte.kobweb.silk.components.forms.Button
import com.varabyte.kobweb.silk.components.forms.TextInput
import com.varabyte.kobweb.silk.components.text.SpanText
import com.varabyte.kobweb.compose.ui.modifiers.color
import com.varabyte.kobweb.core.Page
import net.kigawa.recl.console.AppShell
import net.kigawa.recl.console.PageHeading
import net.kigawa.recl.console.rememberNarrowViewport
import net.kigawa.recl.console.auth.AuthStore
import net.kigawa.recl.console.auth.queryParam
import kotlinx.browser.window
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonPrimitive
import org.jetbrains.compose.web.css.Color
import org.w3c.fetch.Headers
import org.jetbrains.compose.web.css.fontWeight
import org.jetbrains.compose.web.css.px
import org.jetbrains.compose.web.dom.Text

/** Read-only Direct Get explorer (#41): authoritative reads only, no mutations, no fake data.
 * Every non-200 outcome is an explicit screen; the server maps Forbidden to 404 by design. */
private sealed interface ExplorerState {
    data object Idle : ExplorerState
    data object Loading : ExplorerState
    data class Found(val context: ContextView) : ExplorerState
    data class Failed(val kind: FailureKind, val detail: String) : ExplorerState
}

private enum class FailureKind { UNAUTHENTICATED, NOT_FOUND, UNAVAILABLE, INVALID }

private data class ContextView(
    val id: String,
    val kind: String,
    val status: String,
    val title: String,
    val summary: String,
    val content: String,
    val scopes: List<String>,
    val contentRevision: Long,
    val sensitivity: String,
    val validFromEpochMillis: Long?,
    val validUntilEpochMillis: Long?,
)

@Page(routeOverride = "/console/contexts")
@Composable
fun ContextsPage() {
    AppShell(currentPath = "/console/contexts") {
        ContextsContent()
    }
}

@Composable
private fun ContextsContent() {
    // Context-ID-only deep link: /console/contexts?contextId=<uuid7>. Tokens and other
    // parameters are never placed in the URL.
    val initialContextId = remember { queryParam("contextId")?.trim().orEmpty() }
    var id by remember { mutableStateOf(initialContextId) }
    var state by remember { mutableStateOf<ExplorerState>(ExplorerState.Idle) }

    fun submit() {
        val trimmed = id.trim()
        if (trimmed.isNotEmpty()) {
            window.history.replaceState(null, "", "/console/contexts?contextId=${encodeQueryValue(trimmed)}")
        }
        state = ExplorerState.Loading
        fetchContext(trimmed, AuthStore.accessToken() ?: "") { state = it }
    }

    LaunchedEffect(Unit) {
        if (initialContextId.isNotEmpty()) {
            state = ExplorerState.Loading
            fetchContext(initialContextId, AuthStore.accessToken() ?: "") { state = it }
        }
    }

    Column(verticalArrangement = Arrangement.spacedBy(12.px)) {
        PageHeading("Contexts")
        SpanText(
            "Direct Get reads the authoritative store through the public REST API. " +
                "Enumeration stays Unsupported until the revision-pinned scan capability is enabled.",
            Modifier.padding(bottom = 8.px),
        )

        val signedIn = AuthStore.accessToken() != null
        if (!signedIn) {
            SpanText(
                "Not signed in — use Sign in in the sidebar (OIDC Code + PKCE). Direct Get needs a " +
                    "short-lived access token; this console never asks you to paste credentials.",
                Modifier.padding(bottom = 8.px).color(Color("#a15c00")),
            )
        }

        val narrow = rememberNarrowViewport()
        if (narrow) {
            // On a phone the input and button stack so both stay tappable.
            Column(
                Modifier.fillMaxWidth().padding(bottom = 8.px),
                verticalArrangement = Arrangement.spacedBy(8.px),
                horizontalAlignment = Alignment.Start,
            ) {
                TextInput(
                    text = id,
                    onTextChange = { id = it },
                    placeholder = "contextId (UUIDv7)",
                )
                Button(onClick = { submit() }) { Text("Get") }
            }
        } else {
            Row(
                Modifier.fillMaxWidth().padding(bottom = 8.px),
                horizontalArrangement = Arrangement.spacedBy(8.px),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                TextInput(
                    text = id,
                    onTextChange = { id = it },
                    placeholder = "contextId (UUIDv7)",
                )
                Button(onClick = { submit() }) { Text("Get") }
            }
        }

        when (val current = state) {
            ExplorerState.Idle -> SpanText("Enter a contextId to read a context.")
            ExplorerState.Loading -> SpanText("Reading…")
            is ExplorerState.Found -> ContextCard(current.context)
            is ExplorerState.Failed -> FailureCard(current)
        }

        Column(verticalArrangement = Arrangement.spacedBy(4.px)) {
            SpanText("Search / Relations / Pinned preview", Modifier.fontWeight(FontWeight.Bold))
            SpanText(
                "Unsupported until the revision-pinned enumeration and pinned-preview capabilities are " +
                    "enabled; this console never fabricates list results from an in-memory store.",
            )
        }
    }
}

@Composable
private fun ContextCard(c: ContextView) {
    Column(verticalArrangement = Arrangement.spacedBy(4.px)) {
        Field("id", c.id)
        Field("kind", c.kind)
        Field("status", c.status)
        Field("title", c.title)
        Field("summary", c.summary)
        Field("sensitivity", c.sensitivity)
        Field("contentRevision", c.contentRevision.toString())
        Field("scopes", c.scopes.joinToString(", "))
        Field(
            "validity",
            listOfNotNull(
                c.validFromEpochMillis?.let { "from $it" },
                c.validUntilEpochMillis?.let { "until $it" },
            ).joinToString(" / ").ifBlank { "unbounded" },
        )
        Field("content", c.content)
    }
}

@Composable
private fun Field(label: String, value: String) {
    Row(
        Modifier.fillMaxWidth(),
        horizontalArrangement = Arrangement.spacedBy(8.px),
    ) {
        SpanText("$label:", Modifier.fontWeight(FontWeight.Bold))
        SpanText(value.ifBlank { "—" })
    }
}

@Composable
private fun FailureCard(failure: ExplorerState.Failed) {
    val (title, hint) = when (failure.kind) {
        FailureKind.UNAUTHENTICATED -> "Sign in required" to
            "No valid bearer credential. The session will move to OIDC login in a later slice."
        FailureKind.NOT_FOUND -> "Not found" to
            "No context with this id is visible to you (the API maps forbidden reads to 404 by design)."
        FailureKind.UNAVAILABLE -> "Unavailable" to
            "The authoritative store is unavailable. Nothing is shown rather than a stale copy."
        FailureKind.INVALID -> "Invalid request" to failure.detail
    }
    Column(verticalArrangement = Arrangement.spacedBy(4.px)) {
        SpanText(title, Modifier.fontWeight(FontWeight.Bold).color(Color("#a15c00")))
        SpanText(hint)
        if (failure.kind == FailureKind.INVALID) SpanText(failure.detail)
    }
}

private fun fetchContext(id: String, token: String, onResult: (ExplorerState) -> Unit) {
    if (id.isEmpty()) {
        onResult(ExplorerState.Failed(FailureKind.INVALID, "contextId is required"))
        return
    }
    val headers = Headers()
    if (token.isNotEmpty()) headers.append("Authorization", "Bearer $token")
    window.fetch(
        "/api/v1/contexts/$id",
        org.w3c.fetch.RequestInit(
            method = "GET",
            headers = headers,
        ),
    ).then { response ->
        val status = response.status.toInt()
        when (status) {
            200 -> response.text().then { body -> onResult(parseContext(body)); Unit }
            401 -> onResult(ExplorerState.Failed(FailureKind.UNAUTHENTICATED, ""))
            404 -> onResult(ExplorerState.Failed(FailureKind.NOT_FOUND, ""))
            503 -> onResult(ExplorerState.Failed(FailureKind.UNAVAILABLE, ""))
            else -> response.text().then { body ->
                onResult(ExplorerState.Failed(FailureKind.INVALID, "$status: ${body.take(200)}"))
                Unit
            }
        }
        Unit
    }.catch { failure ->
        onResult(ExplorerState.Failed(FailureKind.UNAVAILABLE, failure.toString()))
        Unit
    }
}

private fun parseContext(body: String): ExplorerState = try {
    val json = Json.parseToJsonElement(body) as JsonObject
    fun str(key: String) = json[key]?.jsonPrimitive?.content ?: ""
    fun long(key: String) = json[key]?.jsonPrimitive?.content?.toLongOrNull()
    ExplorerState.Found(
        ContextView(
            id = str("id"),
            kind = str("kind"),
            status = str("status"),
            title = str("title"),
            summary = str("summary"),
            content = str("content"),
            scopes = json["scopes"]?.jsonArray?.map { it.jsonPrimitive.content } ?: emptyList(),
            contentRevision = long("contentRevision") ?: 0,
            sensitivity = str("sensitivity"),
            validFromEpochMillis = long("validFromEpochMillis"),
            validUntilEpochMillis = long("validUntilEpochMillis"),
        )
    )
} catch (failure: Throwable) {
    ExplorerState.Failed(FailureKind.INVALID, "malformed response: ${failure.message}")
}

private fun encodeQueryValue(value: String): String = js("encodeURIComponent(value)")
