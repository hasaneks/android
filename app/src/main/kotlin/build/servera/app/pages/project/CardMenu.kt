package build.servera.app.pages.project

import androidx.compose.runtime.Composable
import build.servera.app.model.InstallationHome
import build.servera.app.model.LocalHome
import build.servera.app.model.OwnerCheck
import build.servera.app.model.ProjectModel
import build.servera.app.model.ServiceQuestion
import build.servera.core.APIError
import build.servera.core.CanvasService
import build.servera.core.Deployment
import build.servera.core.ProjectPlace
import build.servera.core.map.ServiceDeed
import build.servera.core.map.going
import build.servera.design.Hairline
import build.servera.design.MenuItem
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.serialization.Serializable
import kotlin.time.TimeSource
import kotlin.time.Duration.Companion.seconds

/** What can be done with a service from here, by who asks. */
fun InstallationHome.deeds(project: ProjectModel, item: CanvasService): List<ServiceDeed> =
    ServiceDeed.of(item, admin = session.isWorkspaceAdmin, viewer = session.workspace?.role == "viewer", running = project.runs(item))

/** The actions of a service as the items of a menu, the one that ends it apart from the rest. */
@Composable
fun CardMenu(project: ProjectModel, item: CanvasService) {
    val home = LocalHome.current
    val deeds = home.deeds(project, item)
    for (deed in deeds) {
        val danger = deed == ServiceDeed.Delete
        if (danger && deeds.first() != deed) Hairline()
        MenuItem(deed.label(item), danger = danger) {
            home.scope.launch { try { home.perform(deed, project, item) } catch (e: CancellationException) { throw e } catch (e: Exception) { home.toasts.fail(e) } }
        }
    }
}

@Serializable private class Nothing

/** Does it, or asks first where it cannot be taken back at once. */
private suspend fun InstallationHome.perform(deed: ServiceDeed, project: ProjectModel, item: CanvasService) {
    val path = "/services/${item.id}"
    val name = item.service.name
    when (deed) {
        ServiceDeed.Cancel -> {
            val going = item.going ?: return
            if (!OwnerCheck.confirm("Stop the deployment of $name")) return
            client.post("/deployments/${going.id}/cancel")
        }
        ServiceDeed.Wake -> {
            client.post("$path/wake", project.query)
            if (!showsCard(project)) toasts.show("$name is waking up")
        }
        ServiceDeed.Run -> {
            client.post("$path/cron/run", project.query)
            // Its page says so itself: the run opens in the list as soon as it is recorded.
            if (route.place.service != item.id) toasts.show("A run of $name started")
            project.waitForRuns(true, item)
        }
        ServiceDeed.StopRun -> {
            try { client.post("$path/cron/stop", project.query) } catch (e: APIError) {
                if (e.status != 404 || e.said != null) throw e
                throw APIError(404, "This installation cannot stop a run yet. Update Servera first.")
            }
            project.waitForRuns(false, item)
        }
        ServiceDeed.Deploy -> {
            if (!OwnerCheck.confirm("Deploy $name")) return
            project.show(client.call<Deployment>("POST", "$path/deployments", project.query), item.id)
        }
        ServiceDeed.Redeploy, ServiceDeed.Start -> {
            val deployment = item.deployment ?: item.failed ?: return
            val start = deed == ServiceDeed.Start
            if (!OwnerCheck.confirm("${if (start) "Start" else "Redeploy"} $name")) return
            project.show(client.call<Deployment, Nothing>("POST", "/deployments/${deployment.id}/redeploy", Nothing()), item.id)
            if (!showsCard(project)) toasts.show("${if (start) "Starting" else "Redeploying"} $name")
        }
        ServiceDeed.Terminal -> { route.openTerminal(item.id); return }
        ServiceDeed.Stop -> { route.asking = ServiceQuestion(ServiceQuestion.Kind.Stop, project.id, item.id); return }
        ServiceDeed.Delete -> { route.asking = ServiceQuestion(ServiceQuestion.Kind.Delete, project.id, item.id); return }
    }
    project.loadServices()
}

/** A run is recorded a moment after it was asked for. Until then its button waits: it would offer the same again. */
private suspend fun ProjectModel.waitForRuns(going: Boolean, item: CanvasService) {
    asksForRuns()
    val asked = TimeSource.Monotonic.markNow()
    while (runs(item) != going && asked.elapsedNow() < 1.5.seconds) delay(100)
}

/** The map is in view, and a card tells itself what became of an action. */
private fun InstallationHome.showsCard(project: ProjectModel): Boolean =
    route.place.run { this.project == project.id && projectPlace == ProjectPlace.Services && near == null && page == null }
