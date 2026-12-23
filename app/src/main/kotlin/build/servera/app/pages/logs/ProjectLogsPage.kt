package build.servera.app.pages.logs

import androidx.compose.runtime.Composable
import build.servera.app.model.LocalPlace
import build.servera.app.model.LocalHome
import build.servera.app.model.ProjectModel
import build.servera.core.ProjectPlace

/** What every service of the project writes, in one stream. */
@Composable
fun ProjectLogsPage(project: ProjectModel) {
    val route = LocalHome.current.route
    fun here() = route.place.let { it.project == project.id && it.near == null && it.projectPlace == ProjectPlace.Logs }
    LogStream(project, asked = LocalPlace.current.asked, ask = { look -> if (here()) route.settle { it.asking(look) } }, push = { look -> route.go { it.asking(look) } })
}
