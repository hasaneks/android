package build.servera.app.frame

import android.content.Intent
import build.servera.app.model.AppModel
import build.servera.app.model.FrameDialog
import build.servera.app.model.InstallationHome
import build.servera.app.model.InstallationModel
import build.servera.app.model.ServiceQuestion
import build.servera.core.Place
import build.servera.core.isDemo
import build.servera.core.uuidOrNull
import kotlinx.coroutines.delay

/**
 * Extras of a development build's intent, for pictures and checks without a hand on it:
 *
 * - `--ez demo true` opens the demo.
 * - `--es at "/projects/shop?service=api&tab=logs"` opens a place, by its address in the dashboard; a project or
 *   a service may be named instead of numbered.
 * - `--es show search|add|state|stop|delete|deleted|new-workspace|sign-out|connect|review` opens one of them over it.
 * - `--es look light|dark|automatic` sets the appearance.
 */
object DebugStart {
    private var at: String? = null
    private var show: String? = null

    fun read(intent: Intent, app: AppModel) {
        intent.getStringExtra("look")?.let(app::look)
        at = intent.getStringExtra("at")
        show = intent.getStringExtra("show")
        if (intent.getBooleanExtra("demo", false)) app.startDemo()
        val home = app.current?.let(app::home) ?: return
        if (at != null || show != null) again?.invoke(home)
    }

    private var again: ((InstallationHome) -> Unit)? = null

    suspend fun follow(home: InstallationHome, app: AppModel) {
        val asked = kotlinx.coroutines.channels.Channel<Unit>(kotlinx.coroutines.channels.Channel.CONFLATED)
        again = { asked.trySend(Unit) }
        while (true) {
            val route = home.route
            at?.let { named(it, home.model) }?.let { route.showingState = false; route.searching = false; route.adding = null; route.dialog = null; route.go(it); delay(300) }
            val service = route.place.service
            val project = route.place.project
            when (show) {
                "search" -> route.searching = true
                "add" -> route.add()
                "state" -> route.showingState = true
                "stop", "delete" -> if (project != null && service != null) route.asking = ServiceQuestion(if (show == "stop") ServiceQuestion.Kind.Stop else ServiceQuestion.Kind.Delete, project, service)
                "deleted" -> route.dialog = FrameDialog.Deleted
                "new-workspace" -> route.dialog = FrameDialog.NewWorkspace
                "sign-out" -> route.dialog = FrameDialog.SignOut
                "connect" -> route.dialog = FrameDialog.Connect
                "review" -> route.dialog = FrameDialog.Review
                "sync" -> route.dialog = FrameDialog.Sync
                "new-environment" -> route.dialog = FrameDialog.NewEnvironment
            }
            at = null; show = null
            asked.receive()
        }
    }

    private suspend fun named(text: String, model: InstallationModel): Place? {
        val name = Regex("^/projects/([^/?]+)").find(text)?.groupValues?.get(1) ?: return Place.of(text)
        val id = uuidOrNull(name) ?: run { if (model.projects == null) model.load(); model.projects?.firstOrNull { it.name.equals(name, true) }?.id } ?: return null
        var address = text.replaceFirst(name, id.toString())
        val service = Regex("[?&]service=([^&]+)").find(address)?.groupValues?.get(1)
        if (service != null && uuidOrNull(service) == null) {
            val project = model.open(id)
            if (project.services == null) project.load()
            address = address.replaceFirst("service=$service", "service=${project.services?.firstOrNull { it.service.name == service }?.id}")
        }
        return Place.of(address)
    }
}
