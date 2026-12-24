package build.servera.app.pages.settings.backups

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import build.servera.app.model.LocalHome
import build.servera.core.HomePlace
import build.servera.core.ProjectPlace
import build.servera.core.ServicePlace
import build.servera.core.settings.BackedUp
import build.servera.core.settings.Covered
import build.servera.core.uuidOrNull
import build.servera.design.ActionRow
import build.servera.design.Chevron
import build.servera.design.DialogFrame
import build.servera.design.Icons
import build.servera.design.Inks
import build.servera.design.LocalDismiss
import build.servera.design.LocalWide
import build.servera.design.Medium
import build.servera.design.Pane
import build.servera.design.Size
import build.servera.design.Step
import build.servera.design.Text
import build.servera.design.ink
import build.servera.design.pressRow

/** Everything that holds data and what is kept of it, what needs a look first. Each leads to its backups. */
@Composable
fun CoverageDialog(title: String, rows: List<Covered>) {
    val route = LocalHome.current.route
    val dismiss = LocalDismiss.current
    var shown by remember { mutableIntStateOf(10) }

    // Its project; and the environment where the project has things in several of them.
    fun place(b: BackedUp) = if (rows.any { it.item.projectId == b.projectId && it.item.environmentId != b.environmentId }) "${b.project}, ${b.environment}" else b.project
    fun open(b: BackedUp) {
        val project = uuidOrNull(b.projectId) ?: return
        val volume = b.volumeId?.let(::uuidOrNull)
        dismiss()
        route.go {
            it.leavingProject().copy(
                page = null, home = HomePlace.Projects, project = project, environment = uuidOrNull(b.environmentId), projectPlace = ProjectPlace.Services,
                volume = volume, service = if (volume == null) uuidOrNull(b.serviceId) else null, servicePlace = if (b.kind == "bucket") ServicePlace.Overview else ServicePlace.Backups,
            )
        }
    }

    DialogFrame(title.replace("volumes", "Volumes").replace("buckets", "Buckets")) {
        Pane {
            for (row in rows.take(shown)) CoveredRow(row, place(row.item)) { open(row.item) }
            val rest = rows.size - shown
            if (rest > 0) ActionRow("Show ${minOf(rest, 30)} More", Icons.ChevronDown) { shown += 30 }
        }
    }
}

/** One of them: its name, whose it is, and its newest backup. */
@Composable
private fun CoveredRow(row: Covered, place: String, open: () -> Unit) = Row(
    Modifier.fillMaxWidth().pressRow(onClick = open).heightIn(min = Size.Row).padding(horizontal = 20.dp, vertical = 10.dp), Arrangement.spacedBy(16.dp), Alignment.CenterVertically,
) {
    @Composable fun name() = Text(row.item.name, Step.Body, Medium, Inks.Fg, lines = 1)
    Column(Modifier.weight(1f), Arrangement.spacedBy(2.dp)) {
        if (LocalWide.current) Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) { name(); Text(place, Step.Body, ink = Inks.FgMuted, lines = 1, modifier = Modifier.weight(1f)) }
        else { name(); Text(place, Step.Caption, ink = Inks.FgMuted, lines = 1) }
        row.note?.let { Text(it, Step.Caption, ink = row.tone?.ink ?: Inks.FgMuted, lines = 2) }
    }
    Text(row.value, Step.Body, ink = Inks.FgMuted, tabular = true, lines = 1)
    Chevron()
}
