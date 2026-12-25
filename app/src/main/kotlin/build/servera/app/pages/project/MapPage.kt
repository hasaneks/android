package build.servera.app.pages.project

import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.Stable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import build.servera.app.model.InstallationHome
import build.servera.app.model.LocalHome
import build.servera.app.model.ProjectModel
import build.servera.app.pages.home.DeletedNews
import build.servera.app.pages.add.MovingPanel
import build.servera.core.map.Room
import build.servera.design.Inks
import build.servera.design.LocalPageInsets
import build.servera.design.LocalWide
import build.servera.design.Mark
import build.servera.design.MarkMotion
import build.servera.design.MenuItem
import build.servera.design.Motion
import build.servera.design.PageError
import build.servera.design.Tinted
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.serialization.Serializable
import kotlin.math.round

@Serializable private data class Arranged(val before: Map<String, Point>) { @Serializable data class Point(val x: Double, val y: Double) }

/** What is asked of a project's map from its own menu and from Search. */
@Stable
class MapLook {
    /** Grows when everything is to be seen again. */
    var refit by mutableIntStateOf(0)
    var arranging by mutableStateOf(false)

    companion object { fun of(project: ProjectModel): MapLook = project.keep("map-look") { MapLook() } }
}

/**
 * Lays the map out again from its lines: apps above what they use, databases at the bottom. The cards glide to
 * their places, and Put Back takes them to where they were.
 */
suspend fun arrangeMap(home: InstallationHome, project: ProjectModel) {
    val look = MapLook.of(project)
    if (look.arranging) return
    look.arranging = true
    try {
        val answer: Arranged = project.client.act("POST", "/projects/${project.id}/arrange", project.query)
        project.loadServices()
        look.refit++
        home.toasts.show("Arranged", action = "Put Back") {
            home.saving.launch {
                try { for ((id, p) in answer.before) placeCard(project, id, p.x, p.y) } catch (e: CancellationException) { throw e } catch (e: Exception) { home.toasts.fail(e) }
                project.loadServices()
                look.refit++
            }
        }
    } catch (e: CancellationException) { throw e } catch (e: Exception) { home.toasts.fail(e) } finally { look.arranging = false }
}

/** The services of a project (docs/design.md, "The map"). */
@Composable
fun MapPage(project: ProjectModel) = key(project.environmentID) {
    val home = LocalHome.current
    val wide = LocalWide.current
    val insets = LocalPageInsets.current
    // How far from the foot the changes pill floats.
    val foot = if (wide) 24.dp else 12.dp
    val mayChange = home.session.reads(project)
    val look = remember(project) { MapLook.of(project) }
    // Only what is asked while the map is in view moves it.
    val before = remember { look.refit }

    BoxWithConstraints(Modifier.fillMaxSize().background(Inks.Bg.color)) {
        val services = project.services
        val failure = project.failure
        // What the bar and the pills cover, and a little air at the sides.
        val side = if (wide) round(maxWidth.value * 0.06f) else 16f
        val room = Room(side, insets.calculateTopPadding().value + 32, side, insets.calculateBottomPadding().value + foot.value + 56 + 24)
        if (services != null) {
            val count = services.size
            ServiceMap(project, services, room, mayChange, look.refit - before) {
                if (mayChange) {
                    MenuItem("Add…") { home.route.add() }
                    if (count > 1) MenuItem("Arrange", enabled = !look.arranging) { home.saving.launch { arrangeMap(home, project) } }
                }
                if (count > 0) MenuItem("Show Everything") { look.refit++ }
            }
            if (services.isEmpty()) EmptyProject(project)
        } else if (failure != null) Box(Modifier.align(Alignment.Center)) { PageError(failure) { project.load() } }
        else Waiting(Modifier.align(Alignment.Center))
        MovingPanel(project, Modifier.align(Alignment.TopStart).padding(start = if (wide) 16.dp else 12.dp, top = insets.calculateTopPadding()))
        ChangesPill(project, modifier = Modifier.align(Alignment.BottomCenter).padding(bottom = insets.calculateBottomPadding() + foot))
    }
    DeletedNews(project)
}

/** The mark, while something is read for longer than a blink. */
@Composable
fun Waiting(modifier: Modifier = Modifier) {
    var shown by remember { mutableStateOf(false) }
    LaunchedEffect(Unit) { delay(300); shown = true }
    val there by animateFloatAsState(if (shown) 1f else 0f, Motion.surface(), label = "waiting")
    Tinted(Inks.FgSubtle) { Mark(modifier.size(40.dp).graphicsLayer { alpha = there }.semantics { contentDescription = "Loading" }, MarkMotion.Loop) }
}
