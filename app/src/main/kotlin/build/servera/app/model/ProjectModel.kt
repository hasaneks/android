package build.servera.app.model

import androidx.compose.runtime.Stable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import build.servera.app.pages.database.losses
import build.servera.app.push.DeployFollower
import build.servera.core.APIClient
import build.servera.core.APIError
import build.servera.core.Canvas
import build.servera.core.CanvasService
import build.servera.core.Connection
import build.servera.core.Deployment
import build.servera.core.EnvironmentInfo
import build.servera.core.Installation
import build.servera.core.ProjectDetail
import build.servera.core.ProjectInfo
import build.servera.core.Unread
import build.servera.core.hasSource
import java.util.UUID
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.launch

/**
 * What every page of a project shares: its environments, and the services of the one in view with the lines
 * between them. Kept current while the app shows the project.
 */
@Stable
class ProjectModel(val installation: Installation, val client: APIClient, val id: UUID, private val scope: CoroutineScope) {
    /** The project and its environments, once read. */
    var project by mutableStateOf<ProjectInfo?>(null)
        private set
    var environments by mutableStateOf(emptyList<EnvironmentInfo>())
        private set
    /** Whether an extension adds build servers for it. */
    var addsBuildServers by mutableStateOf(false)
        private set
    private var asked by mutableStateOf<UUID?>(null)
    /** The environment asked for; without one, the one a project opens with. */
    var wanted: UUID?
        get() = asked
        set(value) { if (value != asked) { asked = value; switched() } }
    var services by mutableStateOf<List<CanvasService>?>(null)
        private set
    var connections by mutableStateOf(emptyList<Connection>())
        private set
    var failure by mutableStateOf<String?>(null)
        private set
    /** The project is not there any more, or not for this person. */
    var gone by mutableStateOf(false)
        private set
    /** The cron jobs that run at this moment, as far as a list of runs has seen. */
    var jobs by mutableStateOf(emptySet<UUID>())
        private set
    /** Counts the runs that were started or stopped here: a list of them looks again. */
    var runsAsked by mutableIntStateOf(0)
        private set
    /** What pages keep with the project for as long as it is open, by their own name (tables that disappeared, …). */
    val kept = HashMap<String, Any>()
    inline fun <reified T : Any> keep(name: String, make: () -> T): T = kept.getOrPut(name, make) as T
    /** The environment `services` belongs to. */
    private var read: UUID? = null
    /** Counts what was laid over the services: a reading from before that would take it back. */
    private var laid = 0

    val environment: EnvironmentInfo? get() = environments.firstOrNull { it.id == wanted } ?: opening
    /** The one it opens with. */
    val opening: EnvironmentInfo? get() = environments.firstOrNull { it.slug == "production" } ?: environments.firstOrNull()
    val environmentID: UUID? get() = environment?.id ?: wanted
    val query: Map<String, String> get() = environmentID?.let { mapOf("environment" to it.toString()) }.orEmpty()

    fun item(service: UUID?): CanvasService? = services?.firstOrNull { it.id == service }
    fun itemOfVolume(volume: UUID?): CanvasService? = volume?.let { id -> services?.firstOrNull { s -> s.volumes.orEmpty().any { it.id == id } } }

    /** Services with settings or variables that wait for a deploy. */
    val changed: List<CanvasService> get() = services.orEmpty().filter { it.pending > 0 && !it.condition.word.busy }
    /** Services that were changed from here: one that was never deployed has nothing to tell what is different. */
    var edited by mutableStateOf(emptySet<UUID>())
    /** Of those, the ones that wait for their first deploy. */
    val undeployed: List<CanvasService> get() = services.orEmpty().filter { it.id in edited && it.deployment == null && it.next == null && it.hasSource }

    /** Reads again whenever something in the project changes, for as long as the app shows it. */
    suspend fun run(live: LiveChanges) {
        while (true) {
            load()
            // Where nothing tells of changes, a quiet project is read every 9 seconds, and work that starts meanwhile is followed right away.
            for (i in 0 until if (!moving && !live.connected) 3 else 1) { live.wait(3, id, busy = moving); if (moving) break }
        }
    }

    /** Work is under way, or a certificate or DNS check that sends no change: look more often. */
    private val moving: Boolean get() = services.orEmpty().any { s -> s.condition.word.busy || s.domains.orEmpty().any { it.dns?.state in setOf("checking", "issuing", "pending") } }

    suspend fun load() {
        try {
            val detail: ProjectDetail = client.get("/projects/$id")
            project = detail.project
            environments = detail.environments
            addsBuildServers = detail.addsBuildServers
            loadServices()
        } catch (e: CancellationException) { throw e
        } catch (e: Exception) {
            if (e is APIError && (e.status == 404 || e.status == 403)) gone = true else if (services == null) failure = Unread.why(e)
        }
    }

    suspend fun loadServices() {
        val environment = environmentID ?: return
        val before = laid
        losses.begin(this, scope)
        try {
            val canvas: Canvas = client.get("/projects/$id/canvas", mapOf("environment" to environment.toString()))
            if (environment != environmentID || before != laid) return
            read = environment
            services = canvas.services
            connections = canvas.connections.orEmpty()
            failure = null
        } catch (e: CancellationException) { throw e } catch (e: Exception) { if (services == null) failure = Unread.why(e) }
    }

    private fun switched() {
        if (read == null || read == environmentID) return
        services = null
        connections = emptyList()
        jobs = emptySet()
        scope.launch { loadServices() }
    }

    /** Work that goes on when the page that began it is closed. */
    fun begin(work: suspend () -> Unit) { scope.launch { work() } }

    fun runs(item: CanvasService): Boolean = item.id in jobs
    fun saw(runs: Boolean, item: CanvasService) { jobs = if (runs) jobs + item.id else jobs - item.id }
    fun asksForRuns() { runsAsked++ }

    /** Shows a deployment the moment the server has answered with it, not after the next reading. */
    fun show(started: Deployment, service: UUID) {
        if (item(service) == null) return
        laid++
        services = services?.map { if (it.id == service) it.started(started) else it }
    }

    /** A deployment begun on this phone shows at once, and is followed in a notification (ADR 0077). */
    fun began(deployment: Deployment, item: CanvasService) {
        show(deployment, item.id)
        scope.launch { DeployFollower.start(deployment, item.service, this@ProjectModel) }
    }
}
