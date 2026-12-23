package build.servera.app.pages.backups

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.size
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.unit.dp
import build.servera.app.entrance.Field
import build.servera.app.model.OwnerCheck
import build.servera.core.Format
import build.servera.core.Tone
import build.servera.core.backups.BackupReason
import build.servera.core.backups.BackupSchedule
import build.servera.core.backups.BackupTime
import build.servera.core.backups.KeptBackup
import build.servera.core.backups.RestoreTest
import build.servera.core.backups.moment
import build.servera.core.service.Schedule
import build.servera.design.ActionRow
import build.servera.design.CancelButton
import build.servera.design.DialogFrame
import build.servera.design.Field
import build.servera.design.FormField
import build.servera.design.Icons
import build.servera.design.Inks
import build.servera.design.Kind
import build.servera.design.LocalDismiss
import build.servera.design.LocalWide
import build.servera.design.Pane
import build.servera.design.PickerButton
import build.servera.design.Step
import build.servera.design.Text
import build.servera.design.WorkButton
import build.servera.design.asSentence
import java.time.Instant

private val BackupSubject.things: String get() = if (engine == "mongo") "collections" else "tables"

/** What of a database is still there after a backup was put back over it. */
internal val BackupSubject.outlives: String get() = "${things.asSentence} made after that are kept. What it holds now is backed up first."

/** What putting a backup back does to what is there now. */
private val BackupSubject.consequence: String get() =
    if (isVolume) "Its files become what they were then, and ${service.name} stops meanwhile. What it holds now is backed up first." else "Its $things become what they were then. $outlives"

/** Its owner says once more that it is them before data is brought back. */
internal suspend fun confirmsRestore(name: String): Boolean = OwnerCheck.confirm("Restore $name", asked = true)

/** Restore, for what can only go back to a backup: which one, over what is there now. */
@Composable
fun RestoreFromList(subject: BackupSubject, all: List<KeptBackup>, first: KeptBackup, restore: (KeptBackup) -> Unit) {
    val dismiss = LocalDismiss.current
    val list = remember(all) { all.filter { it.own && it.good } }
    var chosen by remember { mutableStateOf(first.id) }
    /** Restore was pressed while nothing can be put back. */
    var refused by remember { mutableStateOf(false) }
    val can = subject.running || subject.isVolume
    DialogFrame("Restore ${subject.name}", actions = listOf({ CancelButton() }, {
        WorkButton("Restore", Kind.Danger) {
            if (!can) { refused = true; return@WorkButton }
            val backup = list.firstOrNull { it.id == chosen } ?: return@WorkButton
            if (!confirmsRestore(subject.name)) return@WorkButton
            dismiss()
            restore(backup)
        }
    })) {
        Column(verticalArrangement = Arrangement.spacedBy(16.dp)) {
            FormField("To the backup from") {
                PickerButton("To the backup from", chosen, list.map { it.id to "${BackupTime.moment(it.createdAt)} · ${Format.bytes(it.sizeBytes)}" }, asField = true) { chosen = it }
            }
            if (can) Text(subject.consequence, Step.Body, ink = Inks.FgMuted)
            else if (refused) Text("Start ${subject.name} first: a backup is put back into a database that runs.", Step.Caption, ink = Inks.Danger)
        }
    }
}

/** What the last test restores found, and one more now. `possible`: there is a backup to test. */
@Composable
fun RestoreTestsDialog(keeper: BackupKeeper, engine: String?, member: Boolean, possible: Boolean) {
    var shown by remember { mutableIntStateOf(5) }
    val wide = LocalWide.current
    val list = keeper.tests.orEmpty()
    fun found(t: RestoreTest) = (t.counted(engine) ?: "Passed") + if (wide) t.durationMs?.let { ", ${Format.duration(it / 1000)}" }.orEmpty() else ""
    DialogFrame("Test Restores", "Restores the newest backup into a separate database, counts what is in it and throws it away.", actions = listOfNotNull(
        { CancelButton("Close") },
        if (!member) null else { { WorkButton(if (keeper.testing) "Testing…" else "Test Now", Kind.Primary, enabled = possible && !keeper.testing) { keeper.test() } } },
    ), content = if (list.isEmpty()) null else { {
        Pane {
            for (t in list.take(shown)) key(t.id) {
                BackupLine(
                    t.startedAt, keeper.now, if (t.running) "Testing…" else if (t.failed) "Failed" else found(t), note = if (t.failed) BackupReason.of(t.detail) else null, noteTone = Tone.Danger,
                    tone = if (t.running) Tone.Warning else if (t.failed) Tone.Danger else null,
                )
            }
            if (list.size > shown) ActionRow("Show ${minOf(list.size - shown, 20)} More", Icons.ChevronDown) { shown += 20 }
        }
    } })
}

/** Brings the data of a database that runs elsewhere into this one, in place of what it holds. */
@Composable
fun ImportDataDialog(subject: BackupSubject, load: (String) -> Unit) {
    val dismiss = LocalDismiss.current
    var address by remember { mutableStateOf("") }
    var wrong by remember { mutableStateOf<String?>(null) }
    // Where each engine's data comes from most often, as its address is written.
    val (example, railway) = when (subject.engine) {
        "mysql" -> "mysql://root:password@host:3306" to "MYSQL_PUBLIC_URL"
        "mongo" -> "mongodb://user:password@host:27017" to "MONGO_PUBLIC_URL"
        "redis" -> "redis://default:password@host:6379" to "REDIS_PUBLIC_URL"
        else -> "postgresql://user:password@host:5432/railway" to "DATABASE_PUBLIC_URL"
    }
    val maria = subject.service.template == "mariadb"
    DialogFrame("Import Data", "Copies a database that runs elsewhere into ${subject.name}, in place of what it holds now. That is backed up first.", actions = listOf({ CancelButton() }, {
        WorkButton("Import", Kind.Danger) {
            val written = address.trim()
            wrong = if (written.isEmpty()) "Paste the address" else BackupReason.address(written, subject.engine ?: "postgres", if (maria) null else railway)
            if (wrong != null || !confirmsRestore(subject.name)) return@WorkButton
            dismiss()
            load(written)
        }
    })) {
        FormField("Its address", if (maria) "It is used once and not kept." else "On Railway it is the variable $railway. It is used once and not kept.", wrong) {
            Field("Its address", address, { address = it; wrong = null }, example, mono = true, secure = true, wrong = wrong != null, focusesFirst = true)
        }
    }
}

/** Any schedule, as cron writes it, with the next times it means. */
@Composable
fun ScheduleDialog(current: String, save: (String) -> Unit) {
    val dismiss = LocalDismiss.current
    var cron by remember { mutableStateOf(current) }
    /** It was saved as it cannot be read. */
    var wrong by remember { mutableStateOf(false) }
    val hint = remember(cron) {
        val first = BackupSchedule.next(cron, Instant.now())
        val second = first?.let { BackupSchedule.next(cron, it) }
        if (first == null) "Minute, hour, day, month and weekday, in UTC." else "In UTC. Next ${BackupTime.ahead(first)}${second?.let { ", then ${BackupTime.ahead(it)}" }.orEmpty()}, in your time."
    }
    DialogFrame("Custom Schedule", actions = listOf({ CancelButton() }, {
        WorkButton("Save", Kind.Primary) {
            val written = cron.trim()
            if (Schedule.isValid(written)) { dismiss(); save(written) } else wrong = true
        }
    })) {
        FormField("Cron expression", hint, if (wrong) "Use five fields for minute, hour, day, month and weekday, like 30 6 * * 1-5." else null) {
            Field("Cron expression", cron, { cron = it; wrong = false }, "30 6 * * 1-5", mono = true, wrong = wrong, focusesFirst = true)
        }
    }
}
