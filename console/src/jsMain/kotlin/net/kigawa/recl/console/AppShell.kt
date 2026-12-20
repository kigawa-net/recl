package net.kigawa.recl.console

import androidx.compose.runtime.Composable
import com.varabyte.kobweb.compose.css.FontSize
import com.varabyte.kobweb.compose.css.FontWeight
import com.varabyte.kobweb.compose.foundation.layout.Arrangement
import com.varabyte.kobweb.compose.foundation.layout.Column
import com.varabyte.kobweb.compose.foundation.layout.Row
import com.varabyte.kobweb.compose.ui.Alignment
import com.varabyte.kobweb.compose.ui.Modifier
import com.varabyte.kobweb.compose.ui.modifiers.fontWeight
import com.varabyte.kobweb.compose.ui.modifiers.color
import com.varabyte.kobweb.compose.ui.modifiers.fillMaxHeight
import com.varabyte.kobweb.compose.ui.modifiers.fillMaxSize
import com.varabyte.kobweb.compose.ui.modifiers.fontSize
import com.varabyte.kobweb.compose.ui.modifiers.padding
import com.varabyte.kobweb.compose.ui.modifiers.width
import com.varabyte.kobweb.silk.components.text.SpanText
import org.jetbrains.compose.web.css.Color
import org.jetbrains.compose.web.css.backgroundColor
import org.jetbrains.compose.web.css.color
import org.jetbrains.compose.web.css.fontWeight
import org.jetbrains.compose.web.css.marginBottom
import org.jetbrains.compose.web.css.padding
import org.jetbrains.compose.web.css.px
import org.jetbrains.compose.web.css.textDecorationLine
import org.jetbrains.compose.web.attributes.href
import org.jetbrains.compose.web.dom.A
import org.jetbrains.compose.web.dom.Text

/** Sidebar navigation matching #40's information design; routes land on Unsupported panels until
 * the backing capabilities exist (see CapabilityGate). */
val navItems = listOf(
    "Overview" to "/",
    "Search" to "/search",
    "Contexts" to "/contexts",
    "Sources" to "/sources",
    "Relations" to "/relations",
    "Pinned" to "/pinned",
    "Operations" to "/operations",
)

@Composable
fun AppShell(currentPath: String, content: @Composable () -> Unit) {
    Row(Modifier.fillMaxSize()) {
        Sidebar(currentPath)
        Column(
            Modifier.fillMaxSize().padding(24.px),
            verticalArrangement = Arrangement.spacedBy(12.px),
        ) {
            content()
        }
    }
}

@Composable
private fun Sidebar(currentPath: String) {
    Column(
        Modifier.fillMaxHeight().width(220.px).padding(16.px),
        verticalArrangement = Arrangement.spacedBy(4.px),
        horizontalAlignment = Alignment.Start,
    ) {
        SpanText(
            "recl Memory Console",
            Modifier.padding(bottom = 12.px).fontSize(FontSize.Medium).fontWeight(FontWeight.Bold),
        )
        navItems.forEach { (label, path) ->
            val active = path == currentPath
            A(
                attrs = {
                    href(path)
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
    }
}

/** Panel shown while a backing capability is not implemented or not enabled; never fakes data. */
@Composable
fun UnsupportedPanel(name: String, reason: String) {
    Column(verticalArrangement = Arrangement.spacedBy(8.px)) {
        SpanText(name, Modifier.fontSize(FontSize.Large).fontWeight(FontWeight.Bold))
        SpanText("Unsupported", Modifier.color(Color("#a15c00")).fontWeight(FontWeight.Bold))
        SpanText(reason, Modifier.color(Color("#555555")))
    }
}
