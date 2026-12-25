package build.servera.app.pages.servicesettings

import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import build.servera.design.Pane

/** A cron job that only sends an HTTP request (ADR 0118): which one. It is changed in the dashboard. */
@Composable
fun RequestSource() {
    val settings = LocalSettings.current
    val request = settings["source.request"]
    Pane {
        ShownSetting("URL", request["url"].string.orEmpty(), null, settings.waiting("source.request.url"), "None", null, true, Modifier.anchored("source.request.url"), null)
        SettingRow("Method", waiting = settings.waiting("source.request.method"), value = request["method"].string.orEmpty().ifEmpty { "GET" }, modifier = Modifier.anchored("source.request.method"))
    }
}
