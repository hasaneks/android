package build.servera.app.pages.settings.backups

import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import build.servera.app.frame.WhileSeen
import build.servera.app.model.LocalHome
import build.servera.app.pages.settings.ReadsAgain
import build.servera.core.Format
import build.servera.core.Tone
import build.servera.core.backups.BackupTime
import build.servera.core.settings.BackupsOverview
import build.servera.core.settings.CoverageSummary
import build.servera.core.settings.OwnBackup
import build.servera.design.Button
import build.servera.design.Dialog
import build.servera.design.DialogSize
import build.servera.design.Kind
import build.servera.design.LocalWide
import build.servera.design.PageError
import build.servera.design.Pane
import build.servera.design.PaneRow
import build.servera.design.Scale
import build.servera.design.SkeletonRows
import build.servera.design.WorkButton
import kotlinx.coroutines.delay

private enum class Ask { Storage, Remove, Kit, Coverage, Own }
private class Line(val bad: Boolean, val row: @Composable () -> Unit)

/**
 * Settings → Backups, for the installation's administrators: where copies go, the key that opens them, what is
 * backed up of everything there is, and Servera's own backup. What is wrong comes first; every row opens what
 * there is to say or do about it.
 */
@Composable
fun InstallationBackupsPane() {
    val client = LocalHome.current.client
    val wide = LocalWide.current
    val model = remember(client) { InstallationBackups(client) }
    var open by remember { mutableStateOf<Ask?>(null) }
    // The storage has just taken a test file.
    var saves by remember { mutableIntStateOf(0) }
    var connected by remember { mutableStateOf(false) }
    LaunchedEffect(saves) { if (saves > 0) { connected = true; delay(2400); connected = false } }

    WhileSeen(model.pace) { while (true) { model.load(); delay(model.pace) } }
    ReadsAgain { model.load() }

    fun unread(title: String, failure: String) = Line(true) {
        PaneRow(title, failure, Tone.Danger) { WorkButton("Try Again", scale = Scale.Small) { model.load() } }
    }

    fun copies(o: BackupsOverview): Line {
        val target = model.target ?: return Line(false) {
            PaneRow("Copies elsewhere", "Losing a server would lose its backups too", Tone.Warning) { Button("Set Up…", Kind.Primary, Scale.Small) { open = Ask.Storage } }
        }
        val note = o.note
        val last = o.lastOffsite?.takeIf { wide }?.let { ", ${Format.ago(it)}" }.orEmpty()
        return Line(note.bad) {
            PaneRow("Copies elsewhere", note.text, if (note.bad) Tone.Danger else null, if (connected) "Connected" else if (wide) target.name + last else target.short, onClick = { open = Ask.Storage })
        }
    }

    fun kit(o: BackupsOverview) = Line(false) {
        if (model.target != null && o.kitSavedAt == null) PaneRow("Recovery kit", "Not saved yet", Tone.Warning) { Button("Save…", Kind.Primary, Scale.Small) { open = Ask.Kit } }
        else PaneRow("Recovery kit", value = o.kitSavedAt?.let { "Saved ${Format.date(it)}" } ?: "Not saved", onClick = { open = Ask.Kit })
    }

    fun coverage(): Line? {
        model.coverageFailure?.let { return unread("Databases and volumes", it) }
        if (model.coverage == null) return null
        val rows = model.covered
        val all = CoverageSummary.of(rows)
        return Line(all.tone == Tone.Danger) {
            PaneRow(all.title, all.note, all.tone, all.value + if (all.counts && wide) " backed up" else "", onClick = if (rows.isEmpty()) null else { { open = Ask.Coverage } })
        }
    }

    fun own(): Line {
        val title = "Servera’s own backup"
        model.ownFailure?.let { return unread(title, it) }
        val list = model.own.orEmpty()
        val note = OwnBackup.note(list)
        val making = model.making != null
        return Line(note != null) {
            PaneRow(
                title, note, Tone.Danger, if (making) "Backing up…" else list.firstOrNull { it.good }?.let { BackupTime.moment(it.createdAt) } ?: "None yet",
                valueTone = if (making) Tone.Warning else null, onClick = { open = Ask.Own },
            )
        }
    }

    val o = model.overview
    val failure = model.failure
    if (failure != null && o == null) PageError(failure, "Backups could not be read") { model.load() }
    else if (o != null && model.read) {
        val lines = listOfNotNull(copies(o), kit(o), coverage(), own())
        Pane { for (line in lines.sortedByDescending { it.bad }) line.row() }
    } else SkeletonRows(4)

    Dialog(open, { open = null }, when (open) { Ask.Coverage -> DialogSize.Large; Ask.Remove -> DialogSize.Small; else -> DialogSize.Medium }) { ask ->
        when (ask) {
            Ask.Storage -> StorageDialog(model.target, model.overview?.takeIf { it.note.bad }?.failedReason, saved = { model.load(); saves++ }) { open = Ask.Remove }
            Ask.Remove -> model.target?.let { RemoveStorageQuestion(it) { model.load() } }
            Ask.Kit -> RecoveryKitDialog(model.overview?.kitSavedAt, model.target, model::kitSaved)
            Ask.Coverage -> CoverageDialog(CoverageSummary.of(model.covered).title, model.covered)
            Ask.Own -> OwnBackupsDialog(model)
        }
    }
}
