package net.kigawa.recl.console.pages

import androidx.compose.runtime.Composable
import com.varabyte.kobweb.core.Page
import com.varabyte.kobweb.silk.components.text.SpanText
import com.varabyte.kobweb.compose.ui.Modifier
import com.varabyte.kobweb.compose.ui.modifiers.fontWeight
import com.varabyte.kobweb.compose.ui.modifiers.fontSize
import net.kigawa.recl.console.AppShell
import net.kigawa.recl.console.PageHeading
import net.kigawa.recl.console.UnsupportedPanel
import com.varabyte.kobweb.compose.css.FontWeight
import org.jetbrains.compose.web.css.fontWeight
import org.jetbrains.compose.web.css.px

@Page(routeOverride = "/console/index")
@Composable
fun IndexPage() {
    AppShell(currentPath = "/console/") {
        PageHeading("Overview")
        UnsupportedPanel(
            "Overview",
            "Context counts, verification backlog, pinned count, index lag, UNKNOWN mutations and " +
                "provider health arrive when the corresponding capabilities are enabled. This panel " +
                "never renders placeholder numbers: without an enabled capability it stays Unsupported.",
        )
    }
}
