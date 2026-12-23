package build.servera.app.pages.servicesettings

import androidx.compose.foundation.layout.Box
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import build.servera.app.frame.WhileSeen
import build.servera.app.pages.logs.span
import build.servera.app.pages.project.settings.UnreadRow
import build.servera.app.pages.service.does
import build.servera.core.DeploymentStatus
import build.servera.core.Format
import build.servera.core.JSONValue
import build.servera.core.ProjectGroup
import build.servera.core.ProjectPane
import build.servera.core.ProjectPlace
import build.servera.core.SettingsPane
import build.servera.core.Tone
import build.servera.core.servicesettings.Alert
import build.servera.core.servicesettings.AlertList
import build.servera.core.servicesettings.Metric
import build.servera.core.servicesettings.SettingCheck
import build.servera.core.words
import build.servera.design.ActionRow
import build.servera.design.Dialog
import build.servera.design.EmptyRow
import build.servera.design.FieldRow
import build.servera.design.FormField
import build.servera.design.Icons
import build.servera.design.LocalDismiss
import build.servera.design.LocalWide
import build.servera.design.MenuItem
import build.servera.design.MenuSection
import build.servera.design.Pane
import build.servera.design.PickerButton
import build.servera.design.RowMenu
import build.servera.design.SkeletonRows
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.delay

private class EditedAlert(val alert: Alert?)

/** What someone wants to be told about this service: a number, and when it is too much. */
@Composable
fun AlertSettings() {
    val settings = LocalSettings.current
    val home = settings.home
    val wide = LocalWide.current
    var list by remember { mutableStateOf<AlertList?>(null) }
    var failure by remember { mutableStateOf<String?>(null) }
    var edited by remember { mutableStateOf<EditedAlert?>(null) }
    suspend fun load() {
        try { list = settings.client.get("${settings.path}/monitors", settings.query); failure = null } catch (e: CancellationException) { throw e } catch (e: Exception) { if (list == null) failure = e.words }
    }
    fun put(change: (AlertList) -> AlertList) { list = list?.let(change) }
    suspend fun delete(alert: Alert) {
        settings.client.delete("/monitors/${alert.id}")
        put { it.without(alert) }
        home.toasts.show("Alert deleted", action = "Put Back") {
            home.does { val back: Alert = settings.client.call("POST", "${settings.path}/monitors", alert.again, settings.query); put { it.with(back) } }
        }
    }
    WhileSeen(settings) { while (true) { load(); delay(60_000) } }
    Box(Modifier.anchored("alerts")) {
        val now = list
        val unread = failure
        if (now != null) Pane {
            if (now.monitors.isNotEmpty() && now.heard == false) NobodyHears()
            for (alert in now.monitors) key(alert.id) {
                val span = if (alert.enabled) alert.span else "Paused"
                val note = alert.note()
                // On a phone the name needs the whole width.
                SettingRow(alert.title, note = if (wide) note else listOfNotNull(span, note).joinToString(" · "), tone = if (alert.isOn) Tone.Danger else null, value = if (wide) span else null, control = if (!settings.canEdit) null else { {
                    RowMenu("More for ${alert.title}") {
                        MenuItem("Edit…") { edited = EditedAlert(alert) }
                        MenuItem(if (alert.enabled) "Pause" else "Resume") {
                            home.does { val saved: Alert = settings.client.call("PATCH", "/monitors/${alert.id}", body = mapOf("enabled" to !alert.enabled)); put { it.with(saved) } }
                        }
                        MenuSection { MenuItem("Delete", danger = true) { home.does { delete(alert) } } }
                    }
                } })
            }
            if (settings.canEdit) ActionRow("Add Alert", Icons.Plus) { edited = EditedAlert(null) } else if (now.monitors.isEmpty()) EmptyRow("No alerts")
        } else if (unread != null) Pane { UnreadRow("Alerts", unread) { load() } }
        else SkeletonRows(1)
    }
    Dialog(edited, { edited = null }) { it -> list?.let { all -> AlertDialog(it.alert, all) { saved -> put { it.with(saved) } } } }
}

/** An alert that reaches no one looks like one that has nothing to say. Who can change that does it from here. */
@Composable
private fun NobodyHears() {
    val settings = LocalSettings.current
    val route = settings.home.route
    val admin = settings.home.session.isAdmin
    SettingRow("These reach no one yet", value = if (admin) "Add Channel" else if (settings.isAdmin) "Add Webhook" else null, onClick = when {
        admin -> { { route.openSettings(SettingsPane.Notifications) } }
        settings.isAdmin -> { { route.go { it.leavingService().copy(projectPlace = ProjectPlace.Settings, projectPane = ProjectPane.General, section = ProjectGroup.Webhooks.raw) } } }
        else -> null
    })
}

@Composable
private fun AlertDialog(alert: Alert?, list: AlertList, saved: (Alert) -> Unit) {
    val settings = LocalSettings.current
    val dismiss = LocalDismiss.current
    val first = remember { Metric.all.firstOrNull { list.has(it.key) } ?: Metric.all[0] }
    var metric by remember { mutableStateOf(alert?.metric ?: first.key) }
    var comparison by remember { mutableStateOf(alert?.comparison ?: first.usualComparison) }
    var threshold by remember { mutableStateOf(alert?.let { SettingCheck.plain(it.threshold) } ?: first.usual) }
    var minutes by remember { mutableStateOf((alert?.durationMinutes ?: 5).toString()) }
    val known = Metric.of(metric)
    // A database answers no HTTP requests to count.
    val offered = Metric.all.filter { it.key == alert?.metric || list.has(it.key) && !(settings.isDatabase && it.key.startsWith("http_")) }.map { it.key to it.label }
        .let { all -> if (all.any { it.first == metric }) all else listOf(metric to metric) + all }
    // What it is now, to choose a number by.
    val now = if (settings.item.deployment?.status != DeploymentStatus.Active) null else when (metric) {
        "cpu_percent" -> settings.item.cpuPercent?.let(Format::percent)
        "memory_mb" -> settings.item.memoryMB?.let(Format::megabytes)
        else -> list.monitors.firstOrNull { it.metric == metric && it.enabled }?.lastValue?.let { Metric.words(metric, it) }
    }
    SettingForm(if (alert == null) "Add Alert" else "Edit Alert", submit = if (alert == null) "Add" else "Save", save = {
        val body = JSONValue.obj(
            "metric" to JSONValue.Str(metric), "comparison" to JSONValue.Str(comparison), "threshold" to JSONValue.number(threshold.trim().toDoubleOrNull()),
            "durationMinutes" to JSONValue.Num(minutes.trim().toDoubleOrNull() ?: 5.0),
        )
        saved(if (alert != null) settings.client.call("PATCH", "/monitors/${alert.id}", body) else settings.client.call("POST", "${settings.path}/monitors", body, settings.query))
        dismiss()
    }) {
        FormField("Watch", known?.hint) {
            PickerButton("Watch", metric, offered, asField = true) { next ->
                metric = next
                // Another number has another scale.
                threshold = Metric.of(next)?.usual.orEmpty()
                comparison = Metric.of(next)?.usualComparison ?: "above"
            }
        }
        FormField("Is") { PickerButton("Is", comparison, listOf("above" to "Above", "below" to "Below"), asField = true) { comparison = it } }
        FieldRow(fields = arrayOf(
            { FormInput("Threshold", threshold, { t -> threshold = t }, unit = known?.unit, hint = now?.let { n -> "Now $n" }, keys = Keys.Number, check = SettingCheck.amount(known?.most), wants = "Enter a number", modifier = it) },
            { FormInput(if (Metric.isWindowed(metric)) "Within" else "For", minutes, { m -> minutes = m }, "5", "min", keys = Keys.Number, check = SettingCheck.whole(1..1440), modifier = it) },
        ))
    }
}
