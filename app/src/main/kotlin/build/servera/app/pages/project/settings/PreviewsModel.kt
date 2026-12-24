package build.servera.app.pages.project.settings

import androidx.compose.runtime.Stable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import build.servera.app.model.ProjectModel
import build.servera.core.Unread
import build.servera.core.attempt
import build.servera.core.project.GitHubReach
import build.servera.core.project.Previews
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.async
import kotlinx.coroutines.coroutineScope

/** The previews of a project as its settings show them. */
@Stable
class PreviewsModel(private val project: ProjectModel) {
    var previews by mutableStateOf<Previews?>(null)
        private set
    var reach by mutableStateOf<GitHubReach?>(null)
        private set
    /** Both were asked for: until then nothing is said to be missing. */
    var known by mutableStateOf(false)
        private set
    var failure by mutableStateOf<String?>(null)
        private set
    /** What was just chosen, while the installation is making it so. */
    var turning by mutableStateOf<Boolean?>(null)
        private set
    private val path = "/projects/${project.id}/previews"

    suspend fun load() {
        try {
            coroutineScope {
                // Kept out of view when it cannot be read: the token of the previews' own answer says enough.
                val github = async { attempt { project.client.get<GitHubReach>("/github") } }
                val read: Previews = project.client.get(path)
                val now = github.await()
                if (turning != null) return@coroutineScope
                if (now != null) reach = now
                previews = read
                known = true
                failure = null
            }
        } catch (e: CancellationException) { throw e } catch (e: Exception) { if (previews == null) failure = Unread.why(e) }
    }

    suspend fun turn(on: Boolean) {
        val settings = previews?.settings ?: return
        turning = on
        try { set(settings.copy(enabled = on)) } finally { turning = null }
    }

    suspend fun set(settings: Previews.Settings) {
        previews = project.client.call("PUT", path, settings)
        project.load()
    }

    /** Lets a fork's pull request run at the commit that was shown, never "whatever is newest" (ADR 0059). */
    suspend fun approve(request: Previews.Request) {
        previews = project.client.call("POST", "$path/${request.id}/approve", body = mapOf("sha" to request.headSha))
        project.load()
    }
}
