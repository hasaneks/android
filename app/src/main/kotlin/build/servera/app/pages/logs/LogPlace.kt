package build.servera.app.pages.logs

import build.servera.app.model.Route
import build.servera.core.Look
import build.servera.core.ProjectPlace
import build.servera.core.ServicePlace
import build.servera.core.logs.LogSpan
import java.util.UUID

// Where someone is in the lines is kept with where the window is: a link leads there, and Back undoes a span
// that was picked.

/** The span that was chosen. */
val Look.span: LogSpan? get() = from?.let { LogSpan(it, until) }
fun Look.spanning(span: LogSpan?): Look = copy(from = span?.from, until = span?.until)
fun look(q: String = "", span: LogSpan? = null, line: Long? = null): Look = Look(q = q, line = line).spanning(span)

/** The project's Logs as they are shown elsewhere: the same search, span and line. */
fun Route.openLogs(asked: Look) = go { it.leavingService().copy(projectPlace = ProjectPlace.Logs).asking(asked) }

/** A service's Logs: its output, or what it was asked. Going back leads to the page that asked. */
fun Route.openLogsOf(service: UUID, look: Look) = go {
    (if (it.service != service) it.leavingService().copy(service = service) else it).copy(servicePlace = ServicePlace.Logs).asking(look)
}
