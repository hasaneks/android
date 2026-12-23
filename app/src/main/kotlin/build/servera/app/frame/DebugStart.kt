package build.servera.app.frame

import android.appwidget.AppWidgetManager
import android.content.ComponentName
import android.content.Intent
import android.util.Base64
import build.servera.app.model.AppModel
import build.servera.app.model.FrameDialog
import build.servera.app.model.InstallationHome
import build.servera.app.model.InstallationModel
import build.servera.app.model.ServiceQuestion
import build.servera.app.model.Store
import build.servera.app.model.Vault
import build.servera.app.push.DeployFollower
import build.servera.app.push.PushNotices
import build.servera.app.push.PushRegistry
import build.servera.app.widget.StatusWidgetReceiver
import build.servera.core.Place
import build.servera.core.isDemo
import build.servera.core.push.PushBox
import build.servera.core.uuidOrNull
import kotlinx.coroutines.delay

/**
 * Extras of a development build's intent, for pictures and checks without a hand on it:
 *
 * - `--ez demo true` opens the demo.
 * - `--es at "/projects/shop?service=api&tab=logs"` opens a place, by its address in the dashboard; a project or
 *   a service may be named instead of numbered.
 * - `--es show search|add|state|stop|delete|deleted|new-workspace|sign-out|connect|review` opens one of them over it.
 * - `--es show widget` asks the home screen to take the status widget, and `--es show notices` shows one
 *   notification of each kind, sealed and opened as an installation's is, and a deploy's in each phase.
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
                "widget" -> AppWidgetManager.getInstance(Store.context).requestPinAppWidget(ComponentName(Store.context, StatusWidgetReceiver::class.java), null, null)
                "notices" -> if (PushNotices.ask()) { trial(home); DeployFollower.demo() }
                "sync" -> route.dialog = FrameDialog.Sync
                "new-environment" -> route.dialog = FrameDialog.NewEnvironment
            }
            at = null; show = null
            asked.receive()
        }
    }

    private fun trial(home: InstallationHome) {
        val id = home.installation.id
        val key = PushRegistry.key(id) ?: PushBox.makeKey().also { Vault.save("push-key-$id", it) }
        listOf(
            Triple("deployment.crashed", "Crashed · api" to "api (storefront/production) crashed: out of memory", "critical"),
            Triple("deployment.succeeded", "Deployed · web" to "web (storefront/production) deployed", "info"),
        ).forEach { (type, words, severity) ->
            val plain = """{"v":1,"type":"$type","severity":"$severity","title":"${words.first}","body":"${words.second}","installation":"$id"}"""
            PushNotices.arrived(mapOf("i" to "$id", "e" to Base64.encodeToString(PushBox.seal(plain.toByteArray(), PushBox.publicKey(key)), Base64.NO_WRAP)))
        }
        PushNotices.arrived(mapOf("i" to "$id", "e" to "AAAA"))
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
