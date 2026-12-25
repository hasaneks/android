package build.servera.app.model

import androidx.compose.runtime.Stable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import build.servera.app.widget.StatusLook
import build.servera.core.APIClient
import build.servera.core.APIError
import build.servera.core.DeletedList
import build.servera.core.Installation
import build.servera.core.NeedsList
import build.servera.core.ProjectSummary
import build.servera.core.ServicePreview
import build.servera.core.Silence
import build.servera.core.Unanswered
import build.servera.core.Unread
import build.servera.core.VersionInfo
import build.servera.core.WayBack
import build.servera.core.Word
import build.servera.core.Words
import build.servera.core.attempt
import build.servera.core.isDemo
import build.servera.core.needsOf
import build.servera.core.words
import build.servera.design.Toasts
import build.servera.core.Tone
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.TimeoutCancellationException
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.delay
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.withTimeout
import kotlinx.serialization.Serializable
import java.io.IOException
import java.time.Instant
import java.util.UUID
import build.servera.core.glance.Seen
import java.time.Duration

/** A question that waited too long for its answer. */
class LateAnswer : IOException("Servera did not answer")

/**
 * What every page of an installation shares: its projects, what needs someone, and the release it runs. Kept
 * current while the app shows it.
 */
@Stable
class InstallationModel(val installation: Installation, val client: APIClient, private val scope: CoroutineScope) {
    /** Every project the person can see, in every workspace. */
    var projects by mutableStateOf<List<ProjectSummary>?>(null)
        private set
    /** Why the projects could not be read, while there are none to show. */
    var failure by mutableStateOf<String?>(null)
        private set
    var needs by mutableStateOf<NeedsList?>(null)
        private set
    /** Why the last question about what needs someone got no answer. */
    var needsFailure by mutableStateOf<Unanswered?>(null)
        private set
    val needsUnanswered: Boolean get() = needsFailure != null
    /** Nobody answers, neither this question nor another. */
    val away: Boolean get() = needsFailure?.silence == true
    /** When Servera last said something. */
    var answeredAt: Instant by mutableStateOf(Instant.now())
        private set
    /** What was deleted and can still be put back; null until it is known, or from before it was kept. */
    var deleted by mutableStateOf<DeletedList?>(null)
        private set
    var deletedFailure by mutableStateOf<String?>(null)
        private set
    /** What was deleted here, which has said so already. */
    val own = HashSet<UUID>()
    var version by mutableStateOf<VersionInfo?>(null)
        private set
    /** Whether it plans a folder that is sent to it; null until it has said so. */
    var plansFolders by mutableStateOf<Boolean?>(null)
        private set
    /** Whether it can move a project from Dokploy (the server's ADR 0121); null until it has said so. */
    var movesDokploy by mutableStateOf<Boolean?>(null)
        private set
    /** Called when the installation no longer knows this device. */
    var signedOut: () -> Unit = {}
    /** Told of what was deleted here: a service, a volume, an environment or a project. */
    var dropped: (UUID) -> Unit = {}
    /** Told of every fresh list of what needs someone. */
    var told: (NeedsList) -> Unit = {}
    /** The projects that were opened here: coming back to one shows it at once, as it was. */
    private val opened = HashMap<UUID, ProjectModel>()

    /** How everything is, as the bar says it. */
    val state: Word get() = if (needsUnanswered) Words.needs("unknown", 0, false) else needs?.word ?: Words.needs("unknown", 0, false)

    fun projects(workspace: UUID?): List<ProjectSummary>? = if (workspace == null) projects else projects?.filter { it.workspaceId == null || it.workspaceId == workspace }
    fun project(id: UUID?): ProjectSummary? = projects?.firstOrNull { it.id == id }
    /** A service as the list of projects knows it, before its project has answered. */
    fun preview(service: UUID?, project: UUID): ServicePreview? = service?.let { id -> project(project)?.preview?.firstOrNull { it.id == id } }
    fun open(id: UUID): ProjectModel = opened.getOrPut(id) { ProjectModel(installation, client, id, scope) }

    // Reading

    /** Reads again whenever something changes, for as long as the app shows the installation. */
    suspend fun run(live: LiveChanges) = coroutineScope {
        launch { again(live) { if (!away) coroutineScope { launch { load() }; launch { loadDeleted() } } } }
        launch { again(live) { loadNeeds() } }
        launch { listen() }
        launch { askFolders() }
        Unit
    }

    /** While nobody answers it is asked again and again, so that the page says so no longer than it is true. */
    private suspend fun again(live: LiveChanges, ask: suspend () -> Unit) {
        while (true) { ask(); if (away) delay(3000) else live.wait(15) }
    }

    /** Whatever a page asks and gets no answer to is asked about at once, not at the next look at the list. */
    private suspend fun listen() = Silence.times(installation.server).collect { time ->
        if (time > answeredAt && !away) {
            loadNeeds(patience = 5)
            while (away) { delay(3000); loadNeeds() }
        }
    }

    suspend fun load() {
        try {
            projects = client.get<List<ProjectSummary>>("/projects")
            failure = null
            answeredAt = Instant.now()
        } catch (e: CancellationException) { throw e
        } catch (e: Exception) {
            if (e is APIError && e.signedOut) signedOut() else if (projects == null) failure = Unread.why(e)
        }
    }

    /** When the widget was last sent to look. */
    private var widgetTold = Instant.EPOCH

    /** A single lost answer is not worth a word: before it says that nobody answers, it asks once more. */
    suspend fun loadNeeds(patience: Long = 10, doubt: Boolean = true) {
        val asked = Instant.now()
        try {
            // A question that waits this long has no answer; the system itself waits a minute.
            val before = needs?.let { it.state to it.rows.map { row -> row.id } }
            val list = try { withTimeout(patience * 1000) { client.get<NeedsList>("/needs") } } catch (e: TimeoutCancellationException) { currentCoroutineContext().ensureActive(); throw LateAnswer() }
            needs = list
            needsFailure = null
            answeredAt = Instant.now()
            told(list)
            // On opening the app, when something changed, and now and then while it stays open.
            if (before != list.state to list.rows.map { it.id } || Duration.between(widgetTold, answeredAt) >= Seen.WAKES) { widgetTold = answeredAt; StatusLook.now(Store.context) }
        } catch (e: CancellationException) { throw e
        } catch (e: Exception) {
            if (e is APIError && e.status == 404) {
                // An installation from before it kept the list: what its projects say of themselves.
                answeredAt = Instant.now()
                if (projects == null) load()
                needs = projects?.let(::needsOf)
                needsFailure = if (projects == null) Unanswered.of(APIError(500, failure)) else null
                return
            }
            // Slow with this one, but it answers others.
            if (e is LateAnswer && answeredAt > asked) return
            val failure = Unanswered.of(e)
            if (failure.silence && doubt && e !is LateAnswer && !away) { delay(700); return loadNeeds(patience, doubt = false) }
            if (!failure.silence) answeredAt = Instant.now()
            needsFailure = failure
        }
    }

    suspend fun loadDeleted() {
        try { deleted = client.get<DeletedList>("/deleted"); deletedFailure = null
        } catch (e: CancellationException) { throw e } catch (e: Exception) { deletedFailure = e.words }
    }

    /** One from before that may have been updated since. */
    suspend fun askFolders() {
        if (plansFolders == true) return
        plansFolders = client.knows("/plans") ?: plansFolders
    }

    suspend fun askDokploy() {
        if (movesDokploy != true && !installation.isDemo) movesDokploy = client.knows("/import/dokploy") ?: movesDokploy
    }

    suspend fun loadVersion() { version = attempt { client.get<VersionInfo>("/system/version") } ?: version }

    // Changing

    private fun change(id: UUID, how: (ProjectSummary) -> ProjectSummary) { projects = projects?.map { if (it.id == id) how(it) else it } }

    /** Puts a project among the favorites, or takes it out; at once, and back again if the server refuses. */
    suspend fun star(id: UUID) {
        val on = (project(id) ?: return).favorite != true
        change(id) { it.copy(favorite = on) }
        try { client.send(if (on) "PUT" else "DELETE", "/projects/$id/favorite") } catch (e: Exception) { change(id) { it.copy(favorite = !on) }; throw e }
    }

    @Serializable private data class Snoozed(val id: String)
    /** Hides something from the list for a month. */
    suspend fun snooze(need: NeedsList.Need) { needs = client.call<NeedsList, Snoozed>("POST", "/needs/snooze", Snoozed(need.id)) }

    // The way back

    suspend fun wayBack(): WayBack = try {
        val list: DeletedList = client.get("/deleted")
        if (list.keepHours == 0) WayBack.None else WayBack.Kept(list.keepHours)
    } catch (e: CancellationException) { throw e
        // An installation from before it kept what was deleted.
    } catch (e: Exception) { if (e is APIError && e.status == 404) WayBack.None else WayBack.Unknown }

    /** Deletes something here. The news of it may be there before the answer, or say that a token did it. */
    suspend fun deleting(id: UUID, work: suspend () -> Unit) {
        own += id
        try { work() } catch (e: Exception) { own -= id; throw e }
    }

    /** Says that something is gone, with the way back beside it. */
    fun sayDeleted(id: UUID, name: String, keeps: Boolean = true, toasts: Toasts) {
        dropped(id)
        if (!keeps) { toasts.show("$name deleted", Tone.Neutral); return }
        toasts.show("$name deleted", Tone.Neutral, lasts = 20_000, action = "Put Back") { scope.launch { putBack(id, name, toasts) } }
    }

    @Serializable private data class Restored(val notes: List<String>? = null, val starting: Int? = null)
    suspend fun putBack(id: UUID, name: String, toasts: Toasts) {
        try {
            val answer: Restored = client.act("POST", "/deleted/$id/restore")
            // Deleted once more, by someone else, it is news.
            own -= id
            // What ran starts again, and that takes a while: its page and its card say when it is online.
            val back = "$name is ${if ((answer.starting ?: 0) > 0) "coming back" else "back"}"
            toasts.show(if (answer.notes.isNullOrEmpty()) back else (listOf("$back.") + answer.notes).joinToString(" "))
            load(); loadDeleted()
        } catch (e: CancellationException) { throw e } catch (e: Exception) { toasts.fail(e) }
    }
}
