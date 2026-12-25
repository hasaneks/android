package build.servera.app.pages.backups

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Row
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import build.servera.app.model.LocalHome
import build.servera.app.model.ProjectModel
import build.servera.app.model.client
import build.servera.core.Format
import build.servera.core.ServiceConfig
import build.servera.core.SettingsPane
import build.servera.core.Tone
import build.servera.core.attempt
import build.servera.core.backups.BackupSchedule
import build.servera.core.backups.BackupTarget
import build.servera.core.backups.RecoveryState
import build.servera.core.backups.scheduled
import build.servera.core.service.reach
import build.servera.core.service.schedule
import build.servera.core.words
import build.servera.design.DrawnCheck
import build.servera.design.Inks
import build.servera.design.LocalWide
import build.servera.design.Pane
import build.servera.design.PaneRow
import build.servera.design.PickerButton
import build.servera.design.Scale
import build.servera.design.WorkButton
import build.servera.design.largeType
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch
import kotlinx.serialization.Serializable

/** How it is backed up: each of it one line, saved as it changes. */
@Composable
fun BackupKeeping(subject: BackupSubject, saving: BackupSaving, keeper: BackupKeeper, member: Boolean, ask: (BackupAsk) -> Unit) {
    val home = LocalHome.current
    val wide = LocalWide.current
    val rules = saving.rules(subject)
    fun save(field: BackupSaving.Field, change: (ServiceConfig.Backup) -> ServiceConfig.Backup) { home.saving.launch { saving.save(field, subject, change) } }
    Pane {
        val preset = BackupSchedule.of(rules.schedule)
        val schedules = buildList {
            for (s in listOf(BackupSchedule.Daily, BackupSchedule.SixHours, BackupSchedule.Hourly)) add(s.name to BackupSchedule.words(s.cron))
            if (preset == null) add("custom" to BackupSchedule.words(rules.schedule))
            add("write" to "Custom…")
            add(BackupSchedule.Off.name to "Never")
        }
        BackupSetting("Back up", preset?.name ?: "custom", schedules, saving.saved == BackupSaving.Field.Schedule, !member) { id ->
            if (id == "write") ask(BackupAsk.Schedule) else BackupSchedule.entries.find { it.name == id }?.let { next -> save(BackupSaving.Field.Schedule) { it.copy(schedule = next.cron) } }
        }
        val days = rules.retentionDays ?: 14
        BackupSetting("Keep for", days, daysOf(listOf(3, 7, 14, 30, 90), days), saving.saved == BackupSaving.Field.Keep, !member) { n -> save(BackupSaving.Field.Keep) { it.copy(retentionDays = n) } }
        if (subject.isVolume) {
            val name = subject.service.name
            BackupSetting("While copying", rules.pause == true, listOf(false to if (wide) "$name keeps running" else "Keep running", true to if (wide) "Pause $name" else "Pause"), saving.saved == BackupSaving.Field.Pause, !member) { pause ->
                save(BackupSaving.Field.Pause) { it.copy(pause = pause) }
            }
        }
        if (subject.goesToMoments) PointInTime(subject, rules, saving, keeper, member) { ask(BackupAsk.RecoveryOff) }
        // Only what is backed up by itself is tested by itself.
        if (!subject.isVolume && rules.scheduled) {
            val every = rules.drillIntervalDays?.takeIf { it != 0 } ?: 7
            val tests = daysOf(listOf(1, 7, 30), every).map { (n, label) -> n to if (n == 1) "Every day" else "Every $label" } + (-1 to "Never")
            BackupSetting("Test a restore", maxOf(every, -1), tests, saving.saved == BackupSaving.Field.Test, !member) { n -> save(BackupSaving.Field.Test) { it.copy(drillIntervalDays = n) } }
        }
        CopiesElsewhere(subject.project, keeper.recovery)
    }
}

/** The choices of a setting in days, with the one it has though it is none of them. */
private fun daysOf(choices: List<Int>, current: Int): List<Pair<Int, String>> = (choices + current).filter { it > 0 }.distinct().sorted().map { it to Format.plural(it, "day") }

/** One setting on one line: its name, and what it is set to. It is saved when it changes, and says so. `locked`: not theirs to change; what it is set to is said all the same. */
@Composable
fun <T> BackupSetting(title: String, value: T, options: List<Pair<T, String>>, saved: Boolean, locked: Boolean, note: String? = null, tone: Tone? = null, change: (T) -> Unit) {
    if (locked) return PaneRow(title, note = note, tone = tone, value = options.firstOrNull { it.first == value }?.second)
    // Beside its title, or under it where text is so large that only one of them fits.
    PaneRow(title, note = note, tone = tone, stacks = largeType) {
        Row(horizontalArrangement = Arrangement.spacedBy(12.dp), verticalAlignment = Alignment.CenterVertically) {
            if (saved) DrawnCheck(14.dp, Inks.Success, Modifier.semantics { contentDescription = "Saved" })
            PickerButton(title, value, options) { if (it != value) change(it) }
        }
    }
}

@Serializable private class DatabaseAction(val action: String)
@Serializable private class ActionAnswer(val message: String? = null)

/** How far back any second can be chosen. On or off waits for a deploy of Postgres; how far does not. */
@Composable
private fun PointInTime(subject: BackupSubject, rules: ServiceConfig.Backup, saving: BackupSaving, keeper: BackupKeeper, member: Boolean, off: () -> Unit) {
    val home = LocalHome.current
    val wide = LocalWide.current
    val title = "Point-in-time recovery"
    val recovery = keeper.recovery
    val error = keeper.recoveryFailure
    val tone = if (error == null) Tone.Change else Tone.Danger
    if (subject.engine == "mysql") {
        // The binary log is always on in MySQL, and comes with a deploy in MariaDB. Its reach is what is kept.
        val on = recovery?.pitr == true
        val staged = !on && "--log-bin" in subject.item.config?.deploy?.startCommand.orEmpty()
        val offers = error == null && recovery != null && !on && !staged && subject.service.template == "mariadb" && member
        PaneRow(
            title, note = error ?: if (staged) "Turns on with the next deploy" else null, tone = tone,
            value = if (error != null || recovery == null || offers) null else if (on || staged) (if (wide) "As far as backups are kept" else "On") else "Off",
            trail = if (!offers) null else { {
                WorkButton("Turn On", scale = Scale.Small) {
                    val project = subject.project
                    val answer: ActionAnswer = project.client.call("POST", "/services/${subject.item.id}/database/actions", DatabaseAction("enable-binlog"), project.query)
                    answer.message?.ifEmpty { null }?.let { home.toasts.show(it) }
                    project.loadServices()
                    keeper.load()
                }
            } },
        )
    } else if (recovery?.pitrSetting == true && !recovery.pitr) {
        // A start command of one's own is left as it is, and so is one from before Servera kept the log.
        PaneRow(title, note = "It does not archive its log. A new PostgreSQL does: import this data there.", value = "Not available")
    } else {
        val on = rules.pitr != false
        val reach = rules.pitrDays?.takeIf { it > 0 } ?: 7
        val waits = recovery?.archiving?.let { it != on } ?: false
        val reaches = daysOf(listOf(1, 3, 7, 14, 30), reach).map { (n, label) -> n to if (!wide) label else if (n == 1) "The last day" else "The last $label" }
        BackupSetting(title, if (on) reach else 0, reaches + (0 to "Off"), saving.saved == BackupSaving.Field.Pitr, !member, error ?: if (waits) "Turns ${if (on) "on" else "off"} with the next deploy" else null, tone) { days ->
            if (days == 0) off() else home.saving.launch {
                saving.save(BackupSaving.Field.Pitr, subject) { it.copy(pitr = null, pitrDays = if (days == 7) null else days) }
                keeper.load()
            }
        }
    }
}

/** Where a copy of every backup goes: one place for the whole installation, set by its admins. */
@Composable
private fun CopiesElsewhere(project: ProjectModel, recovery: RecoveryState?) {
    val home = LocalHome.current
    if (!home.session.isAdmin) return PaneRow("Copies elsewhere", value = if (recovery == null) "" else if (recovery.offsite) "Every backup, encrypted" else "None")
    var found by remember { mutableStateOf<BackupTarget.Answer?>(null) }
    var failed by remember { mutableStateOf(false) }
    LaunchedEffect(Unit) { found = attempt { project.client.get<BackupTarget.Answer>("/settings/backup-target") }; failed = found == null }
    val target = found?.target
    PaneRow("Copies elsewhere", value = when {
        recovery?.offsite == false -> "None"
        failed -> "Cannot be read"
        found == null -> ""
        target == null -> "None"
        LocalWide.current -> "${target.name}, encrypted"
        else -> target.short
    }, onClick = { home.route.openSettings(SettingsPane.Backups) })
}
