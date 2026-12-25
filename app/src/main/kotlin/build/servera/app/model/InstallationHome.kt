package build.servera.app.model

import androidx.compose.runtime.staticCompositionLocalOf
import build.servera.app.push.PushNotices
import build.servera.core.APIError
import build.servera.core.Installation
import build.servera.core.KeptPlace
import build.servera.core.NeedsList
import build.servera.core.Place
import build.servera.core.approve.Approval
import build.servera.core.approve.ApprovalNotices
import build.servera.core.approve.approval
import build.servera.core.data.engineOf
import build.servera.core.isDemo
import build.servera.design.RemoteMarks
import build.servera.design.Toasts
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.launch

/** One installation: what all its pages share. It outlasts the activity, so a turned screen or an unfolded phone loses nothing. */
class InstallationHome(val installation: Installation, app: AppModel, back: Place? = null) {
    /** What was begun here ends with it, not with the page it was begun on. */
    val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)
    /** What changes something is begun here: it goes on when another installation shows, until this one is forgotten or paired again. */
    val saving = app.saving(installation.id)
    val client = installation.client()
    val route = Route(back ?: Place(), cameBack = back != null)
    val session = Session(installation, client)
    val model = InstallationModel(installation, client, scope).apply { signedOut = { app.forget(installation.id) } }
    val live = LiveChanges(client, scope)
    val marks = RemoteMarks(client, scope)
    val toasts = Toasts(scope) { app.fail(installation, it) }
    /** Things that belong to the installation while it shows (open terminals, …), closed with it. */
    val kept = HashMap<String, Any>()
    inline fun <reified T : Any> keep(name: String, make: () -> T): T = kept.getOrPut(name, make) as T

    init {
        model.told = { list -> if (list.state != "unknown") scope.launch { dropAnswered(list) } }
        // What was read of a database, and typed into it, goes with it: put back, it is read anew.
        model.dropped = { id -> kept.keys.removeAll { it.startsWith("data ") && id.toString() in it } }
    }

    /**
     * Takes away the notifications of questions that nobody waits for any more. The list may be from before a
     * question that was sent a moment ago, so each that is not on it is asked for by itself.
     */
    private suspend fun dropAnswered(list: NeedsList) {
        val waiting = ApprovalNotices.waiting(list)
        for (id in PushNotices.questions(installation.id)) {
            if (id in waiting) continue
            val over = try { client.approval(id).state != Approval.State.Waiting } catch (e: CancellationException) { throw e } catch (e: Exception) { (e as? APIError)?.status == 404 }
            if (over) PushNotices.clear(installation.id, id)
        }
    }

    /** Where it is, for the app to come back to. The demo is not there at the next start. */
    fun left(): KeptPlace? {
        if (installation.isDemo) return null
        val place = route.place
        val engine = place.project?.let(model::open)?.item(place.service)?.service?.template?.let(::engineOf)
        return KeptPlace.of(installation.id, place, names = engine != null && engine != "redis")
    }

    fun close() {
        kept.values.filterIsInstance<AutoCloseable>().forEach { runCatching { it.close() } }
        kept.clear()
        scope.cancel()
    }
}

val LocalApp = staticCompositionLocalOf<AppModel> { error("no app") }
val LocalHome = staticCompositionLocalOf<InstallationHome> { error("no installation") }
