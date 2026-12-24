package build.servera.app.pages.project

import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.key
import androidx.compose.ui.Modifier
import androidx.compose.ui.input.pointer.PointerEventPass
import androidx.compose.ui.input.pointer.pointerInput
import build.servera.app.model.LocalHome
import build.servera.app.model.LocalPlace
import build.servera.app.model.ProjectModel
import build.servera.app.pages.project.settings.EnvironmentsPane
import build.servera.app.pages.project.settings.ProjectGeneralPane
import build.servera.app.pages.project.settings.ProjectTokens
import build.servera.app.pages.project.settings.WebhooksPane
import build.servera.app.pages.variables.SharedVariablesPane
import build.servera.core.ProjectPane
import build.servera.design.EmptyState
import build.servera.design.LocalWide
import build.servera.design.Page
import build.servera.design.PageError
import build.servera.design.SettingsFrame
import build.servera.design.SkeletonRows
import kotlinx.coroutines.delay

/** A project's settings: the words of its panes, and the one in view. On a phone the words are a page, and each pane opens from it. */
@Composable
fun ProjectSettingsPage(project: ProjectModel, pane: ProjectPane?) {
    val home = LocalHome.current
    // Variables hold secrets: whoever only looks does not see them, and has no pane for them.
    val looks = home.session.role(project) == "viewer"
    LetsGo {
        SettingsFrame(ProjectPane.entries.filter { it != ProjectPane.Variables || !looks }.map { it to it.label }, pane.takeIf { LocalWide.current }, { chosen -> home.route.go { it.copy(projectPane = chosen) } }) {
            PaneContent(project, it)
        }
    }
}

/** A pane as a page of its own: a phone's. */
@Composable
fun ProjectPanePage(project: ProjectModel, pane: ProjectPane) = LetsGo { Page { PaneContent(project, pane) } }

/** What a link led to is held in view while the groups above it get their rows; a finger on the page ends that. */
@Composable
private fun LetsGo(content: @Composable () -> Unit) {
    val route = LocalHome.current.route
    val section = LocalPlace.current.section
    Box(Modifier.fillMaxSize().then(if (section == null) Modifier else Modifier.pointerInput(section) {
        awaitEachGesture {
            awaitFirstDown(requireUnconsumed = false, pass = PointerEventPass.Initial)
            route.settle { it.copy(section = null) }
        }
    })) { content() }
}

@Composable
private fun PaneContent(project: ProjectModel, pane: ProjectPane) {
    val session = LocalHome.current.session
    // What may be changed here depends on who is signed in: that is asked until it is known.
    LaunchedEffect(Unit) { while (session.user == null) { delay(3000); if (session.user == null) session.load() } }
    val failure = project.failure
    when {
        project.project == null && failure != null -> PageError(failure) { project.load() }
        project.project == null || session.user == null -> SkeletonRows(3)
        pane == ProjectPane.General -> ProjectGeneralPane(project) {
            EnvironmentsPane(project)
            ProjectTokens(project)
            WebhooksPane(project)
        }
        session.role(project) == "viewer" -> EmptyState("Viewers cannot open this")
        else -> key(project.environmentID) { SharedVariablesPane(project) }
    }
}
