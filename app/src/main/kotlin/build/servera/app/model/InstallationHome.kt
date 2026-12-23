package build.servera.app.model

import androidx.compose.runtime.staticCompositionLocalOf
import build.servera.core.Installation
import build.servera.design.RemoteMarks
import build.servera.design.Toasts
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel

/** One installation: what all its pages share. It outlasts the activity, so a turned screen or an unfolded phone loses nothing. */
class InstallationHome(val installation: Installation, app: AppModel) {
    /** What was begun here ends with it, not with the page it was begun on. */
    val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)
    val client = installation.client()
    val route = Route()
    val session = Session(installation, client)
    val model = InstallationModel(installation, client, scope).apply { signedOut = { app.forget(installation.id) } }
    val live = LiveChanges(client, scope)
    val marks = RemoteMarks(client, scope)
    val toasts = Toasts(scope)
    /** Things that belong to the installation while it shows (open terminals, …), closed with it. */
    val kept = HashMap<String, Any>()
    inline fun <reified T : Any> keep(name: String, make: () -> T): T = kept.getOrPut(name, make) as T

    fun close() {
        kept.values.filterIsInstance<AutoCloseable>().forEach { runCatching { it.close() } }
        kept.clear()
        scope.cancel()
    }
}

val LocalApp = staticCompositionLocalOf<AppModel> { error("no app") }
val LocalHome = staticCompositionLocalOf<InstallationHome> { error("no installation") }
