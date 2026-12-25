package build.servera.app.pages.servicesettings

import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import build.servera.core.JSONValue
import build.servera.core.add.AddRequest
import build.servera.core.code.Syntax
import build.servera.core.project.ChangeWords
import build.servera.core.servicesettings.SettingCheck
import build.servera.design.Pane

/** A cron job that only sends an HTTP request (ADR 0118): which one, and how hard it tries. */
@Composable
fun RequestSource() {
    val settings = LocalSettings.current
    val request = settings["source.request"]
    Pane {
        TextSetting(
            "source.request.url", "\${{NAME}} is a variable of this service, here and in the headers and the body.", check = SettingCheck::requestURL, mono = true, long = true,
            example = "https://api.example.com/jobs",
        )
        SavedChoiceRow("source.request.method", request["method"].string.orEmpty().ifEmpty { "GET" }, AddRequest.methods.map { SettingChoice(it, it) })
        HeadersSetting(request)
        TextSetting(
            "source.request.body", "Sent as JSON when it is JSON.", "None", { SettingCheck.requestSize(request.with("body", JSONValue.text(it))) }, mono = true, lines = true, keys = Keys.Value,
        )
        NumberSetting("source.request.retries", SettingCheck.whole(0..10), "How often a request that failed is sent again: after 1 second, then 2, 4 and so on.", "0", steps = 0..10)
        NumberSetting("source.request.timeoutSeconds", SettingCheck.whole(1..3600), "How long each try may take.", "30", "s")
    }
}

@Composable
private fun HeadersSetting(request: JSONValue) {
    val settings = LocalSettings.current
    val path = "source.request.headers"
    fun list(text: String) = SettingCheck.lines(text).ifEmpty { null }?.let { JSONValue.Arr(it.map(JSONValue::Str)) } ?: JSONValue.Null
    SettingField(
        ChangeWords.label(path), request["headers"].array.orEmpty().mapNotNull { it.string }.joinToString("\n"), "One on each line. Keep a token in a variable.", settings.waiting(path), "None",
        { SettingCheck.headers(SettingCheck.lines(it)) ?: SettingCheck.requestSize(request.with("headers", list(it))) }, mono = true, lines = true, lang = Syntax.Lang.Headers, example = "Authorization: Bearer \${{TOKEN}}",
        modifier = Modifier.anchored(path),
    ) { settings.save(path, list(it)) }
}
