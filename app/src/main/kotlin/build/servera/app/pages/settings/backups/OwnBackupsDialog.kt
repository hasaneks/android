package build.servera.app.pages.settings.backups

import androidx.compose.foundation.layout.Box
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import build.servera.app.model.LocalHome
import build.servera.app.pages.backups.BackupLine
import build.servera.app.pages.project.settings.FreshRow
import build.servera.app.pages.project.settings.fresh
import build.servera.core.Format
import build.servera.core.Tone
import build.servera.core.settings.OwnBackup
import build.servera.design.ActionRow
import build.servera.design.DialogFrame
import build.servera.design.Icons
import build.servera.design.Kind
import build.servera.design.Pane
import build.servera.design.WorkButton
import build.servera.design.now
import java.time.Duration
import java.time.Instant
import java.util.UUID

/** The backups of Servera's own database, and one more now. */
@Composable
fun OwnBackupsDialog(model: InstallationBackups) {
    val toasts = LocalHome.current.toasts
    var all by remember { mutableStateOf(false) }
    val list = model.own.orEmpty()
    val shown = if (all) list.size else 5
    val now = now(Duration.ofMinutes(1))
    val lit = remember { FreshRow() }
    val made = model.made
    LaunchedEffect(made) { if (made != null) lit.mark(idOf(made)) }
    DialogFrame("Servera’s Own Backup", "Projects, settings and variables, daily. 14 are kept.", actions = listOf({
        WorkButton("Back Up Now", Kind.Primary, enabled = model.making == null) { model.backUp(toasts) }
    }), content = if (model.making == null && list.isEmpty()) null else { {
        Pane {
            model.making?.let { BackupLine(it, now, "Backing up…", tone = Tone.Warning) }
            for (b in list.take(shown)) Box(if (b.error.isNullOrEmpty()) Modifier.fresh(lit, idOf(b.location)) else Modifier) { Line(b, model.target != null, now) }
            if (list.size > shown) ActionRow("Show ${list.size - shown} More", Icons.ChevronDown) { all = true }
        }
    } })
}

private fun idOf(location: String): UUID = UUID.nameUUIDFromBytes(location.toByteArray())

@Composable
private fun Line(b: OwnBackup, elsewhere: Boolean, now: Instant) = BackupLine(
    b.createdAt, now, if (!b.good) "Failed" else if (b.offsite == "failed") "Not copied" else Format.bytes(b.sizeBytes),
    note = b.note(elsewhere), noteTone = if (b.error.isNullOrEmpty()) null else Tone.Danger, tone = if (!b.good || b.offsite == "failed") Tone.Danger else null,
)
