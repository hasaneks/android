package build.servera.app.pages.servicesettings

import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Path
import build.servera.app.pages.service.publicVariables
import build.servera.core.JSONValue
import build.servera.core.service.ONLY_BY_HAND
import build.servera.core.servicesettings.said
import build.servera.core.service.Schedule
import build.servera.core.servicesettings.SettingCheck
import build.servera.core.servicesettings.nextRuns
import build.servera.core.servicesettings.preset
import build.servera.design.Dialog
import build.servera.design.FormField
import build.servera.design.Inks
import build.servera.design.LocalDismiss
import build.servera.design.LocalWide
import build.servera.design.Pane
import build.servera.design.PickerButton
import build.servera.design.Segmented
import build.servera.design.Step
import build.servera.design.Text
import build.servera.design.now
import java.time.Instant
import kotlinx.coroutines.CancellationException

/** `works`: it does something for this kind of service. `also`: what is set with it, in the same dialog. */
private class Entry(val id: String, val works: Boolean = true, val also: String? = null)

/** How a deployment starts, takes over from the one before it, and what happens when it stops. */
@Composable
fun DeploySettings() {
    val settings = LocalSettings.current
    val cron = settings.isSet("deploy.cronSchedule")
    // A schedule comes first, for it changes what the service is; decided when the pane opens, so that nothing moves.
    val first = remember { cron }
    // An installation from before ADR 0105 opens no pages.
    var opensPages by remember { mutableStateOf(true) }
    LaunchedEffect(settings) { try { opensPages = settings.project.publicVariables(settings.service) != null } catch (e: CancellationException) { throw e } catch (_: Exception) {} }
    val function = settings["source.type"].string == "code"
    val request = settings["source.type"].string == "http"
    // A function has a launcher of its own, which runs its code as its own user, and a request has nothing to start.
    val own = !function && !request
    val serverless = function && !settings["deploy.scale"].isNull && !cron
    // One that does nothing for this kind of service is only there to be taken away.
    fun shown(entries: List<Entry>) = entries.mapNotNull { entry ->
        val set = settings.isSet(entry.id) || entry.also?.let(settings::isSet) == true
        if (entry.works || set) AdvancedRow(entry.id, set) else null
    }
    Pane {
        if (first) ScheduleSetting()
        for (row in shown(listOf(
            Entry("deploy.startCommand", own),
            Entry("deploy.preDeployCommand", own),
            Entry("deploy.healthcheckPath", !cron, "deploy.healthcheckCommand"),
        ))) key(row.id) { DeployRow(row.id) }
        Advanced(shown((if (first) emptyList() else listOf(Entry("deploy.cronSchedule"))) + listOf(
            // Two versions never share a volume, so there is nothing to compare with.
            Entry("deploy.pageCheck", opensPages && !cron && !function && settings.item.volumes.isNullOrEmpty()),
            Entry("deploy.restartPolicy", !cron && !serverless, "deploy.maxRestarts"),
            Entry("deploy.user", own),
            Entry("deploy.workingDir", own),
            Entry("deploy.shmSizeMB", !request),
            Entry("deploy.overlapSeconds", !cron),
            Entry("deploy.drainSeconds", !cron),
        ))) { DeployRow(it) }
    }
}

@Composable
private fun DeployRow(id: String) {
    val settings = LocalSettings.current
    when (id) {
        "deploy.startCommand" -> TextSetting(id, prompt = "Automatic", mono = true, long = true)
        "deploy.preDeployCommand" -> TextSetting(id, "Runs once in the new version before it starts, for migrations.", "None", mono = true, long = true)
        "deploy.healthcheckPath" -> HealthCheckSetting()
        "deploy.cronSchedule" -> ScheduleSetting()
        "deploy.pageCheck" -> SwitchSetting(id, "A new version whose pages break, or show a secret, is held back.")
        "deploy.restartPolicy" -> RestartSetting()
        "deploy.user" -> TextSetting(id, "Whom the process runs as, in place of the image’s own user.", "Automatic", SettingCheck::user, mono = true)
        "deploy.workingDir" -> TextSetting(id, "Where the command starts, in place of the image’s own directory.", "Automatic", SettingCheck::absolute, mono = true)
        "deploy.shmSizeMB" -> NumberSetting(id, SettingCheck.whole(1..16384), "The size of /dev/shm. A browser like Chromium needs more than others.", "64", "MB")
        "deploy.overlapSeconds" -> NumberSetting(
            id, SettingCheck.whole(0..3600), "How long the previous deployment keeps running once the new one has the traffic.",
            SettingCheck.plain(settings["deploy.drainSeconds"].double?.takeIf { it > 0 } ?: 10.0), "s",
        )
        "deploy.drainSeconds" -> NumberSetting(id, SettingCheck.whole(10..3600), "How long a replica that is stopped has to finish its work, from SIGTERM to SIGKILL.", "10", "s")
    }
}

/** What happens when it stops by itself, and how often. A database starts again whenever it stops, unless it was told otherwise. */
@Composable
fun RestartSetting() {
    val settings = LocalSettings.current
    val policy = settings["deploy.restartPolicy"].string.orEmpty().ifEmpty { if (settings.isDatabase) "always" else "on-failure" }
    SavedChoiceRow("deploy.restartPolicy", policy, listOf(
        SettingChoice("on-failure", "On failure", "Starts again when it exits with an error."),
        SettingChoice("always", "Always", "Starts again whenever it stops."),
        SettingChoice("never", "Never", "Stays stopped."),
    ), "Restart policy")
    if (policy == "on-failure") NumberSetting("deploy.maxRestarts", SettingCheck.whole(1..1000), "After so many it stays stopped.", "10")
}

// Health check

/** How a deployment shows that it is ready for the traffic, and that it still answers (ADR 0052). */
@Composable
private fun HealthCheckSetting() {
    val settings = LocalSettings.current
    var open by remember { mutableStateOf(false) }
    val check = listOf(settings["deploy.healthcheckCommand"].string, settings["deploy.healthcheckPath"].string).firstOrNull { !it.isNullOrEmpty() }
    val time = settings["deploy.healthcheckTimeout"].double?.takeIf { it > 0 }?.let { " · ${SettingCheck.plain(it)} s" }.orEmpty()
    SettingRow(
        "Health check", waiting = settings.waiting("deploy.healthcheckPath", "deploy.healthcheckCommand", "deploy.healthcheckTimeout", "deploy.liveness"),
        value = (check ?: "Automatic") + time, mono = check != null, modifier = Modifier.anchored("deploy.healthcheckPath"), onClick = if (settings.canEdit || check != null) { { open = true } } else null,
    )
    if (open) Dialog({ open = false }) { HealthCheckDialog(settings["deploy"]) }
}

private enum class CheckKind { Automatic, Path, Command }

@Composable
private fun HealthCheckDialog(deploy: JSONValue) {
    val settings = LocalSettings.current
    val dismiss = LocalDismiss.current
    var path by remember { mutableStateOf(deploy["healthcheckPath"].string.orEmpty().ifEmpty { "/health" }) }
    var command by remember { mutableStateOf(deploy["healthcheckCommand"].string.orEmpty()) }
    var timeout by remember { mutableStateOf(deploy["healthcheckTimeout"].double?.takeIf { it > 0 }?.let(SettingCheck::plain).orEmpty()) }
    var liveness by remember { mutableStateOf(deploy["liveness"].bool == true) }
    var kind by remember { mutableStateOf(if (command.isNotEmpty()) CheckKind.Command else if (!deploy["healthcheckPath"].string.isNullOrEmpty()) CheckKind.Path else CheckKind.Automatic) }
    val restarts = deploy["restartPolicy"].string != "never"
    SettingForm("Health Check", "A new deployment gets the traffic once it passes.", save = {
        val at = JSONValue.text(if (kind == CheckKind.Path) path.trim() else "")
        val runs = JSONValue.text(if (kind == CheckKind.Command) command.trim().replace(Regex("""\s*\n\s*"""), " ") else "")
        val wait = JSONValue.number(timeout.trim().toDoubleOrNull())
        val keeps = if (kind != CheckKind.Automatic && liveness) JSONValue.Bool(true) else JSONValue.Null
        settings.save { it.with("deploy.healthcheckPath", at).with("deploy.healthcheckCommand", runs).with("deploy.healthcheckTimeout", wait).with("deploy.liveness", keeps) }
        dismiss()
    }) {
        if (settings.canEdit) Segmented("Kind of check", kind, listOf(CheckKind.Automatic to "Automatic", CheckKind.Path to "HTTP Path", CheckKind.Command to "Command")) { kind = it }
        when (kind) {
            CheckKind.Automatic -> Text("It passes when its port accepts connections. A service without a domain passes once it has run for 5 seconds.", Step.Body, ink = Inks.FgMuted)
            CheckKind.Path -> FormInput(
                "Path", path, { path = it }, "/health", mono = true, hint = "It passes when it answers with a 2xx or a redirect within 5 seconds.",
                focusesFirst = true, check = SettingCheck::httpPath, wants = "Enter a path, like /health", patient = true,
            )
            CheckKind.Command -> FormInput(
                "Command", command, { command = it }, "curl -fsS localhost:3000/health", mono = true, long = true,
                hint = "Runs in the container. It passes when it exits with 0 within 10 seconds.", focusesFirst = true, wants = "Enter a command",
            )
        }
        FormInput("Give up after", timeout, { timeout = it }, "300", "s", keys = Keys.Number, check = SettingCheck.whole(1..3600))
        if (kind != CheckKind.Automatic) FormSwitch(
            "Keep checking", liveness,
            if (restarts) "Every 20 seconds. A replica that fails 3 times in a row is restarted." else "Every 20 seconds. A replica that fails 3 times in a row is marked unresponsive, and an alert goes out.",
        ) { liveness = it }
    }
}

// Schedule

/** A service that starts, works and exits at its times instead of staying up (ADR 0055). */
@Composable
private fun ScheduleSetting() {
    val settings = LocalSettings.current
    var open by remember { mutableStateOf(false) }
    val schedule = settings["deploy.cronSchedule"].string.orEmpty().trim()
    val said = Schedule.said(schedule)
    val byHand = settings.onlyByHand
    val both = said != null && Schedule.preset(schedule) == null
    // A phone has no room for the words beside the name: they stand under it, and the shorter of the two at the end.
    val under = both && !LocalWide.current && !byHand
    SettingRow(
        "Cron schedule", waiting = settings.waiting("deploy.cronSchedule"), note = if (byHand) ONLY_BY_HAND else if (under) said else if (both) schedule else null, monoNote = !byHand && !under,
        value = if (schedule.isEmpty()) "None" else if (under) schedule else said ?: schedule, mono = under || schedule.isNotEmpty() && said == null, modifier = Modifier.anchored("deploy.cronSchedule"),
        onClick = if (settings.canEdit) { { open = true } } else null,
    )
    if (open) Dialog({ open = false }) { CronDialog(schedule) }
}

@Composable
private fun CronDialog(stored: String) {
    val settings = LocalSettings.current
    val dismiss = LocalDismiss.current
    val opened = remember { Instant.now() }
    var schedule by remember { mutableStateOf(stored.ifEmpty { Schedule.presets[2].second }) }
    var custom by remember { mutableStateOf(stored.isNotEmpty() && Schedule.preset(stored) == null) }
    val text = schedule.trim()
    val byHand = settings.onlyByHand
    val next = remember(text, byHand) { if (byHand) "$ONLY_BY_HAND." else Schedule.nextRuns(text, opened) }
    val form = "Use five fields for minute, hour, day, month and weekday, like 30 6 * * 1-5."
    suspend fun save(schedule: String) { settings.save("deploy.cronSchedule", JSONValue.text(schedule)); dismiss() }
    SettingForm(
        "Cron Schedule", "It starts at these times and exits when its work is done, instead of staying up.",
        // A request without a schedule would never be sent.
        removal = if (stored.isEmpty() || settings["source.type"].string == "http") null else Removal("Remove Schedule") { save("") }, save = { save(text) },
    ) {
        FormField("Runs", if (custom) null else if (byHand) ONLY_BY_HAND else next) {
            PickerButton("Runs", if (custom) "" else text, Schedule.presets.map { it.second to (Schedule.preset(it.second) ?: it.first) } + ("" to "Custom"), asField = true) {
                custom = it.isEmpty()
                if (it.isNotEmpty()) schedule = it
            }
        }
        if (custom) FormInput(
            "Cron expression", schedule, { schedule = it }, "30 6 * * 1-5", mono = true, hint = next?.let { "In UTC. $it" } ?: "Minute, hour, day, month and weekday, in UTC.", focusesFirst = true,
            check = { if (Schedule.isValid(it)) null else form }, wants = form, patient = true,
        )
    }
}
