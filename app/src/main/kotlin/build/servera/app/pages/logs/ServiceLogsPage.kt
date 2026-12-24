package build.servera.app.pages.logs

import androidx.compose.runtime.Composable
import androidx.compose.runtime.key
import build.servera.app.model.LocalPlace
import build.servera.app.model.LocalHome
import build.servera.app.model.ProjectModel
import build.servera.core.CanvasService
import build.servera.core.Look
import build.servera.core.ServicePlace
import build.servera.design.Segmented

/** What the service writes, and what it is asked. */
@Composable
fun ServiceLogsPage(project: ProjectModel, item: CanvasService) = key(item.id) {
    val route = LocalHome.current.route
    val asked = LocalPlace.current.asked
    val ask = { look: Look -> if (route.place.service == item.id && route.place.servicePlace == ServicePlace.Logs) route.settle { it.asking(look) } }
    // Requests come through a domain; a database has none.
    val isAsked = item.service.kind != "database" && !item.domains.isNullOrEmpty()
    val views: @Composable () -> Unit = {
        Segmented("Show", asked.requests != null, listOf(false to "Output", true to "Requests")) { ask(Look(requests = if (it) "http" else null)) }
    }
    if (asked.requests != null && isAsked) LogRequests(project, item, asked, ask, views)
    else LogStream(project, item, asked, ask, { look -> route.go { it.asking(look) } }, if (isAsked) views else null)
}
