package build.servera.app.pages.health

import androidx.compose.animation.animateContentSize
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.text.selection.SelectionContainer
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.rotate
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.stateDescription
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import build.servera.app.frame.WhileSeen
import build.servera.app.model.LocalHome
import build.servera.app.model.ProjectModel
import build.servera.core.Format
import build.servera.core.ServicePlace
import build.servera.core.Tone
import build.servera.core.health.Happening
import build.servera.design.ActionRow
import build.servera.design.Chevron
import build.servera.design.Icon
import build.servera.design.Icons
import build.servera.design.Inks
import build.servera.design.LocalWide
import build.servera.design.Medium
import build.servera.design.Motion
import build.servera.design.Pane
import build.servera.design.PaneRow
import build.servera.design.Scale
import build.servera.design.Size
import build.servera.design.SkeletonRows
import build.servera.design.Step
import build.servera.design.Text
import build.servera.design.WorkButton
import build.servera.design.pressRow
import kotlinx.coroutines.launch
import java.util.UUID

/** What changed in the environment and who changed it, newest first. */
@Composable
fun HealthActivityList(project: ProjectModel) {
    val activity = remember { HealthActivity(project.client, project.id, project.query) }
    val live = LocalHome.current.live
    val scope = rememberCoroutineScope()
    var shown by remember { mutableIntStateOf(5) }
    var open by remember { mutableStateOf(emptySet<UUID>()) }
    WhileSeen(activity) {
        while (true) {
            activity.load(project.services.orEmpty())
            live.wait(15, project.id)
        }
    }
    val all = activity.all
    val failure = activity.failure
    when {
        // Before anything has happened there is nothing to tell.
        all != null -> if (all.isNotEmpty() || activity.more) Pane("Activity") {
            for (h in all.take(shown)) key(h.id) { HappeningRow(h, h.id in open) { open = if (h.id in open) open - h.id else open + h.id } }
            if (all.size > shown || activity.more) ActionRow("Show More", Icons.ChevronDown, enabled = !activity.reading) {
                shown += 15
                if (shown > all.size) scope.launch { activity.older(project.services.orEmpty()) }
            }
        }
        failure != null -> Pane("Activity") { PaneRow("Activity", failure, Tone.Danger) { WorkButton("Try Again", scale = Scale.Small) { activity.load(project.services.orEmpty()) } } }
        else -> SkeletonRows(5)
    }
}

/** One thing that happened. A deployment leads to its page; changes deployed together open in their place. */
@Composable
private fun HappeningRow(h: Happening, open: Boolean, toggle: () -> Unit) {
    val route = LocalHome.current.route
    val go = { deployment: UUID, service: UUID -> route.go { it.leavingService().copy(service = service, servicePlace = ServicePlace.Deployments, deployment = deployment) } }
    val only = h.only
    Column(Modifier.fillMaxWidth().animateContentSize(Motion.panel())) {
        if (h.whole && only == null) Line(h, open, Modifier.semantics(mergeDescendants = true) { })
        else Line(h, open, Modifier.pressRow { if (only != null) go(only.deployment, only.service) else toggle() }.semantics(mergeDescendants = true) { if (only == null) stateDescription = if (open) "Expanded" else "Collapsed" })
        if (open && !h.whole) Column(Modifier.fillMaxWidth().padding(start = 20.dp, end = 20.dp, top = 4.dp, bottom = 20.dp), Arrangement.spacedBy(16.dp)) { for (change in h.changes) Changed(change, go) }
    }
}

@Composable
private fun Line(h: Happening, open: Boolean, modifier: Modifier) {
    val wide = LocalWide.current
    val problem = h.problem
    val dropped = h.dropped
    @Composable fun title(modifier: Modifier) = Row(modifier, Arrangement.spacedBy(8.dp)) {
        Text(h.title, Step.Body, Medium, Inks.Fg, Modifier.weight(1f, false), lines = if (wide) 1 else 2)
        if (dropped != null) Text(dropped, Step.Body, ink = Inks.FgMuted, lines = 1)
    }
    @Composable fun about(step: Step, modifier: Modifier) =
        Text(listOfNotNull(Happening.listed(h.services), h.who).filter { it.isNotEmpty() }.joinToString(" · "), step, ink = Inks.FgMuted, lines = 1, modifier = modifier)
    @Composable fun time(step: Step, modifier: Modifier) =
        Text(h.doing ?: Format.ago(h.at), step, ink = if (h.doing == null) Inks.FgMuted else Inks.Warning, tabular = true, lines = 1, align = TextAlign.End, modifier = modifier)

    Row(modifier.fillMaxWidth().heightIn(min = Size.Row).padding(horizontal = 20.dp, vertical = 10.dp), Arrangement.spacedBy(16.dp), Alignment.CenterVertically) {
        Column(Modifier.weight(1f), Arrangement.spacedBy(2.dp)) {
            if (wide) Row(horizontalArrangement = Arrangement.spacedBy(24.dp)) { title(Modifier.weight(1f)); about(Step.Body, Modifier.width(272.dp)) }
            else {
                title(Modifier)
                // Who and when share a line, and the time is the part that stays whole.
                Row { about(Step.Caption, Modifier.weight(1f, false)); Text(" · ", Step.Caption, ink = Inks.FgMuted); time(Step.Caption, Modifier) }
            }
            if (problem != null) Text(problem, Step.Caption, ink = if (h.held) Inks.Warning else Inks.Danger, lines = 2)
        }
        if (wide) time(Step.Body, Modifier.widthIn(min = 112.dp))
        if (h.only != null) Chevron() else if (h.whole) Spacer(Modifier.width(12.dp)) else {
            val turn by animateFloatAsState(if (open) 180f else 0f, Motion.panel(), label = "turn")
            Icon(Icons.ChevronDown, 16.dp, Inks.FgSubtle, Modifier.offset(x = 4.dp).rotate(turn))
        }
    }
}

/** What changed in one service, and the way to the deployment that brought it. */
@Composable
private fun Changed(c: Happening.Change, go: (UUID, UUID) -> Unit) = Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
    val deployment = c.deployment
    Row(if (deployment == null) Modifier else Modifier.clickable { go(deployment, c.id) }, Arrangement.spacedBy(2.dp), Alignment.CenterVertically) {
        Text(c.name, Step.Caption, Medium, Inks.Fg, lines = 1)
        if (deployment != null) Icon(Icons.ChevronRight, 14.dp, Inks.FgSubtle)
    }
    for (row in c.rows) Row(horizontalArrangement = Arrangement.spacedBy(16.dp)) {
        Text(row.name, Step.Caption, ink = Inks.FgMuted, lines = 1, overflow = TextOverflow.MiddleEllipsis, modifier = Modifier.width(if (LocalWide.current) 208.dp else 128.dp))
        Box(Modifier.weight(1f)) { SelectionContainer { Text(row.value, Step.Caption, ink = Inks.Fg) } }
    }
}
