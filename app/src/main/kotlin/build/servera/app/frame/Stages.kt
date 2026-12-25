package build.servera.app.frame

import androidx.compose.animation.Crossfade
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.key
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.lifecycle.repeatOnLifecycle
import build.servera.app.model.LocalHome
import build.servera.app.model.LocalPlace
import build.servera.app.model.ProjectModel
import build.servera.app.pages.health.ProjectHealthPage
import build.servera.app.pages.home.ProjectsPage
import build.servera.app.pages.logs.ProjectLogsPage
import build.servera.app.pages.project.MapPage
import build.servera.app.pages.project.ProjectPanePage
import build.servera.app.pages.project.ProjectSettingsPage
import build.servera.app.pages.servers.ServerPage
import build.servera.app.pages.servers.ServersPage
import build.servera.app.pages.service.DeploymentPage
import build.servera.app.pages.service.ServiceStage
import build.servera.app.pages.service.VolumeStage
import build.servera.app.pages.settings.PulledPage
import build.servera.app.pages.settings.SettingsPage
import build.servera.app.pages.settings.SettingsPanePage
import build.servera.app.pages.settings.extensions.ExtensionPage
import build.servera.app.pages.terminal.TerminalPage
import build.servera.core.CanvasService
import build.servera.core.HomePlace
import build.servera.core.Near
import build.servera.core.Place
import build.servera.core.ProjectPlace
import build.servera.core.Step
import build.servera.core.extensions.ExtUI
import build.servera.design.Button
import build.servera.design.EmptyState
import build.servera.design.LocalWide
import build.servera.design.Motion
import build.servera.design.Page
import build.servera.design.PageError
import build.servera.design.SkeletonRows

/** Runs only while the app is looked at: a connection held open in the background is power spent on nothing. */
@Composable
fun WhileSeen(vararg keys: Any?, work: suspend () -> Unit) {
    val owner = LocalLifecycleOwner.current
    LaunchedEffect(owner, *keys) { owner.repeatOnLifecycle(Lifecycle.State.STARTED) { work() } }
}

/** Everything there is: the projects, the servers, Settings. */
@Composable
fun HomeStage() {
    val place = LocalPlace.current
    val wide = LocalWide.current
    Crossfade(place.home, animationSpec = Motion.surface(), label = "home") { home ->
        when (home) {
            HomePlace.Projects -> ProjectsPage()
            // On a phone a server is a page above the list, which the way back uncovers.
            HomePlace.Servers -> { val server = place.server; if (wide && server != null) key(server) { ServerPage(server) } else ServersPage() }
            HomePlace.Settings -> SettingsPage()
        }
    }
}

/** Keeps a project current while its page shows, in the environment the window is in. */
@Composable
fun ProjectLoads(project: ProjectModel, place: Place) {
    val live = LocalHome.current.live
    LaunchedEffect(project, place.environment) { project.wanted = place.environment }
    WhileSeen(project) { project.run(live) }
}

/** What a project's words lead to. */
@Composable
fun ProjectPlaces(project: ProjectModel, place: Place) {
    if (project.gone) return NotHere(Place::leavingProject) {
        val route = LocalHome.current.route
        Middle { EmptyState("This project is gone", "It was deleted, or it is not shared with you any more.") { Button("All Projects") { route.home() } } }
    }
    Crossfade(place.projectPlace, animationSpec = Motion.surface(), label = "project") {
        when (it) {
            ProjectPlace.Services -> MapPage(project)
            ProjectPlace.Logs -> ProjectLogsPage(project)
            ProjectPlace.Health -> ProjectHealthPage(project)
            ProjectPlace.Settings -> ProjectSettingsPage(project, place.projectPane)
        }
    }
}

@Composable
private fun Middle(content: @Composable () -> Unit) = Box(Modifier.fillMaxSize(), Alignment.Center) { content() }

/** A service or a volume: the pages its words lead to. */
@Composable
fun NearStage(project: ProjectModel, near: Near) {
    val item = if (near.isVolume) project.itemOfVolume(near.id) else project.item(near.id)
    if (item == null) Missing(project, if (near.isVolume) "volume" else "service")
    else if (near.isVolume) VolumeStage(project, item, near.id) else ServiceStage(project, item)
}

@Composable
private fun Missing(project: ProjectModel, what: String) {
    val route = LocalHome.current.route
    val failure = project.failure
    if (project.services != null || project.gone) NotHere(Place::leavingService) { Middle { EmptyState("This $what is not here", "It was deleted, or it runs in another environment.") { Button("Back to the Project") { route.go { it.leavingService() } } } } }
    else if (failure != null) Middle { PageError(failure) { project.load() } }
    else Page { SkeletonRows(3) }
}

/** One page of a phone's stack above the first. What it shows is in the route: going from one service to the next changes the page in place. `at`: which of an extension's pages it is. */
@Composable
fun StepPage(step: Step, at: Int) {
    val home = LocalHome.current
    val place = LocalPlace.current
    val project = place.project?.let(home.model::open)
    // The page in front keeps its project current: the ones under it are not running.
    if (project != null) ProjectLoads(project, place)

    /** A page inside a service, once the service is known. */
    @Composable
    fun inside(page: @Composable (ProjectModel, CanvasService) -> Unit) {
        val near = place.near
        if (project == null || near == null) return
        val item = project.item(place.service)
        // Why it is not here, or its shape until it is.
        if (item != null) page(project, item) else NearStage(project, near)
    }
    when (step) {
        Step.Server -> place.server?.let { key(it) { ServerPage(it) } }
        Step.Pane -> place.pane?.let { key(it) { SettingsPanePage(it) } }
        Step.ParentPane -> (place.pane?.parent ?: place.pane)?.let { key(it) { SettingsPanePage(it) } }
        Step.ExtensionHome -> place.extension?.let { key(it) { PulledPage { ExtensionPage(it, ExtUI.FIRST) } } }
        Step.ExtensionPage -> place.extension?.let { id -> place.extensionPages.getOrNull(at)?.let { key(id, it) { PulledPage { ExtensionPage(id, it) } } } }
        Step.Project -> project?.let { key(it.id) { ProjectPlaces(it, place) } }
        Step.ProjectPane -> place.projectPane?.let { pane -> project?.let { key(it.id, pane) { ProjectPanePage(it, pane) } } }
        Step.Near -> place.near?.let { near -> project?.let { key(near) { NearStage(it, near) } } }
        Step.Open -> inside { p, item -> ServiceStage(p, item, pushed = true) }
        Step.Deployment -> inside { p, item -> place.deployment?.let { key(it) { DeploymentPage(p, item, it) } } }
        Step.Terminal -> inside { p, item -> TerminalPage(p, item) }
    }
}

/** Draws a page at the place it stands for, for as long as it is there: on its way out it keeps what it showed. */
@Composable
fun At(place: Place, content: @Composable () -> Unit) = CompositionLocalProvider(LocalPlace provides place, content = content)
