package build.servera.app.pages.data

import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.LinearEasing
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.dp
import build.servera.app.model.LocalHome
import build.servera.app.model.LocalPlace
import build.servera.app.model.ProjectModel
import build.servera.app.model.Route
import build.servera.app.pages.service.OwnFoot
import build.servera.app.pages.service.actions
import build.servera.app.pages.service.perform
import build.servera.core.CanvasService
import build.servera.core.DeploymentStatus
import build.servera.core.data.DataPlace
import build.servera.core.data.engineOf
import build.servera.core.service.ServiceAction
import build.servera.design.DrawnCheck
import build.servera.design.EmptyState
import build.servera.design.Icon
import build.servera.design.Icons
import build.servera.design.Inks
import build.servera.design.Kind
import build.servera.design.LocalPageInsets
import build.servera.design.LocalWide
import build.servera.design.Motion
import build.servera.design.PageError
import build.servera.design.Round
import build.servera.design.Scale
import build.servera.design.Segmented
import build.servera.design.Size
import build.servera.design.Step
import build.servera.design.Text
import build.servera.design.WorkButton
import kotlinx.coroutines.delay

/**
 * A database's data (docs/design.md, "Data"): Browse to read and change it, Query to ask, Health for what the
 * numbers mean. One line of controls, and under it all of the window. On a phone the list is a page, and what
 * is open in it the next: `pushed` is that one, without what leads to it.
 */
@Composable
fun DataPage(project: ProjectModel, item: CanvasService, pushed: Boolean) {
    val home = LocalHome.current
    val session = home.session
    val desk = DataDesk.of(home, project, item)
    val runs = item.deployment?.status == DeploymentStatus.Active
    val reads = session.reads(project)
    LaunchedEffect(desk, runs, reads) {
        if (!runs || !reads) return@LaunchedEffect
        if (desk.engine == null) desk.engine = engineOf(item.service.template)
        desk.start()
    }
    Box(Modifier.fillMaxSize().background(Inks.Bg.color)) {
        val engine = desk.engine
        val failure = desk.failure
        if (!runs) NotRunning(project, item)
        else if (engine != null) Views(desk, engine, project, item, pushed)
        else if (desk.asked) EmptyState("This database cannot be browsed", "servera connect opens it in its own client.")
        else if (failure != null) PageError(failure) { desk.start() }
    }
}

/** What the page of something open in a database's Data is called. */
fun dataTitle(open: String, section: String?, template: String?): String = DataPlace.title(open, section, template)

/** What every part of the Data place is told. */
class DataScene(
    val desk: DataDesk, val item: CanvasService, val project: ProjectModel, val open: String?, val pushed: Boolean,
    /** Only a project's admins read and change data (ADR 0026). */
    val admin: Boolean,
) {
    /** Goes to Query with this in the editor. */
    fun ask(text: String, route: Route, run: Boolean = false) {
        desk.view = DataPlace.Query
        route.settle { it.copy(section = DataPlace.Query.raw, open = null) }
        desk.query.take(text, run)
    }
}

@Composable
private fun Views(desk: DataDesk, engine: String, project: ProjectModel, item: CanvasService, pushed: Boolean) {
    val home = LocalHome.current
    val place = LocalPlace.current
    val wide = LocalWide.current
    val insets = LocalPageInsets.current
    val now = DataPlace.of(place.section) ?: desk.view
    val scene = DataScene(desk, item, project, place.open, pushed, home.session.administers(project))
    LaunchedEffect(now) { desk.view = now }
    // The rows held here come first: the service's own changes wait until these are applied or dropped.
    OwnFoot(desk.changes > 0)
    Box(Modifier.fillMaxSize()) {
        // The controls have taken the room under the bar.
        CompositionLocalProvider(LocalPageInsets provides PaddingValues(bottom = insets.calculateBottomPadding())) {
            Column(Modifier.fillMaxSize().padding(top = insets.calculateTopPadding()).imePadding()) {
                // A phone's page of one key has its controls beside what the key is.
                if (!pushed || wide || engine != "redis" || now != DataPlace.Browse) Controls(scene, engine, now) { next ->
                    desk.view = next
                    home.route.settle { it.copy(section = next.raw, open = if (wide && next == DataPlace.Browse) desk.last else null) }
                }
                Box(Modifier.weight(1f).fillMaxWidth()) {
                    when (now) {
                        DataPlace.Browse -> when (engine) { "mongo" -> DocumentBrowse(scene); "redis" -> KeyBrowse(scene); else -> TableBrowse(scene) }
                        DataPlace.Query -> QueryPage(scene)
                        DataPlace.Health -> HealthPage(scene)
                    }
                }
            }
        }
        // What came closer out of the page covers it on a wide window. On a phone each of them is a sheet or a page of its own.
        if (wide) when (now) {
            DataPlace.Browse -> when (engine) { "mongo" -> DocumentOver(scene); "redis" -> KeyOver(scene); else -> RowOver(scene) }
            DataPlace.Query -> ResultOver(scene)
            DataPlace.Health -> if (scene.open != null) Covers({ home.route.settle { it.copy(open = null) } }) {
                CompositionLocalProvider(LocalPageInsets provides PaddingValues(bottom = insets.calculateBottomPadding())) { HealthList(scene) }
            }
        }
        HeldPill(desk, Modifier.align(Alignment.BottomCenter).imePadding().padding(bottom = insets.calculateBottomPadding() + if (wide) 24.dp else 12.dp))
    }
}

@Composable
private fun Controls(scene: DataScene, engine: String, now: DataPlace, choose: (DataPlace) -> Unit) {
    // One line, whatever the size of the text: larger, it would not fit a phone.
    val density = LocalDensity.current
    CompositionLocalProvider(LocalDensity provides Density(density.density, minOf(density.fontScale, 1.3f))) {
        Row(Modifier.fillMaxWidth().height(60.dp).padding(horizontal = 20.dp), Arrangement.spacedBy(if (LocalWide.current) 16.dp else 8.dp), Alignment.CenterVertically) {
            if (!scene.pushed) Segmented("View", now, DataPlace.entries.map { it to it.label }, onSelect = choose)
            Row(Modifier.weight(1f), Arrangement.spacedBy(4.dp, Alignment.End), Alignment.CenterVertically) {
                when (now) {
                    DataPlace.Browse -> when (engine) { "mongo" -> DocumentControls(scene); "redis" -> KeyControls(scene); else -> TableControls(scene) }
                    DataPlace.Query -> Spacer(Modifier)
                    DataPlace.Health -> HealthControls(scene)
                }
            }
        }
    }
}

/** What a database that is off is, and the one thing that brings it back. */
@Composable
private fun NotRunning(project: ProjectModel, item: CanvasService) {
    val home = LocalHome.current
    val start = home.actions(project, item).firstOrNull { it == ServiceAction.Wake || it == ServiceAction.Deploy || it == ServiceAction.Start || it == ServiceAction.Redeploy }
    EmptyState("${item.service.name} is ${item.condition.word.label.lowercase()}") {
        if (start != null) WorkButton(start.label(item), Kind.Primary, Scale.Tall) { project.perform(start, item, home.route, home.toasts) }
    }
}

/** "Saved", said for a moment beside what was pressed. `count` goes up by one each time there is something to say. */
@Composable
fun Answered(text: String, count: Int) {
    var shown by remember { mutableStateOf(false) }
    val haptics = LocalHapticFeedback.current
    LaunchedEffect(count) {
        if (count == 0) return@LaunchedEffect
        haptics.performHapticFeedback(HapticFeedbackType.Confirm)
        shown = true
        delay(1600)
        shown = false
    }
    AnimatedVisibility(shown, enter = fadeIn(Motion.surface()), exit = fadeOut(Motion.leave())) {
        Row(Modifier.semantics(mergeDescendants = true) { }.padding(end = 4.dp), Arrangement.spacedBy(6.dp), Alignment.CenterVertically) {
            DrawnCheck(14.dp, Inks.Success)
            Text(text, Step.Caption, ink = Inks.FgMuted, lines = 1)
        }
    }
}

/** Reads it all again. The arrow turns while it does, and always to the end of a turn. */
@Composable
fun ReloadButton(busy: Boolean, reload: () -> Unit) {
    val turn = remember { Animatable(0f) }
    val goes by rememberUpdatedState(busy)
    var turning by remember { mutableStateOf(false) }
    if (busy) turning = true
    if (turning) LaunchedEffect(Unit) {
        do { turn.snapTo(0f); turn.animateTo(360f, tween(700, easing = LinearEasing)) } while (goes)
        turning = false
    }
    Round("Reload", modifier = Modifier.size(Size.Target), onClick = reload) { Icon(Icons.RotateCw, 16.dp, Inks.FgMuted, Modifier.graphicsLayer { rotationZ = turn.value }) }
}
