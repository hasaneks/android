package build.servera.app.pages.add

import androidx.compose.runtime.Stable
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import build.servera.app.model.InstallationHome
import build.servera.app.model.ProjectModel
import build.servera.app.model.Route
import build.servera.core.APIError
import build.servera.core.FullPage
import build.servera.core.HomePlace
import build.servera.core.Id
import build.servera.core.Me
import build.servera.core.ProjectPlace
import build.servera.core.ServicePlace
import build.servera.core.SettingsPane
import build.servera.core.add.AddArrival
import build.servera.core.add.AddAt
import build.servera.core.add.AddChoice
import build.servera.core.add.AddComposeFile
import build.servera.core.add.AddComposePreview
import build.servera.core.add.AddFind
import build.servera.core.add.AddFound
import build.servera.core.add.AddGitServer
import build.servera.core.add.AddJob
import build.servera.core.add.AddMaker
import build.servera.core.add.AddMeaning
import build.servera.core.add.AddPrompt
import build.servera.core.add.AddReading
import build.servera.core.add.AddRepo
import build.servera.core.add.AddRepoRef
import build.servera.core.add.AddRun
import build.servera.core.add.AddRuntime
import build.servera.core.add.AddStep
import build.servera.core.add.AddUnderstand
import build.servera.core.add.AddUse
import build.servera.core.add.SavedTemplate
import build.servera.core.settings.gitHubInstall
import build.servera.core.words
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.runInterruptible
import kotlinx.serialization.Serializable
import java.util.UUID

/**
 * Add: one field that takes anything, and under it the few ways to start. Each choice asks one more question in
 * the same place, until there is enough to make the thing, deploy it and open it.
 */
@Stable
class AddModel(
    /** The project it adds to; none at home, where each choice starts a project. */
    val project: ProjectModel?,
    val home: InstallationHome,
) {
    /**
     * A step, what was typed in it, and the row it was left by. `file`: a Compose file that was pasted or
     * chosen, which a field of one line cannot hold. Steps on the same question are told apart by `id`.
     */
    data class Frame(val step: AddStep, val text: String = "", val file: String? = null, val left: String? = null, val id: Int)

    data class Failed(val id: String, val text: String)
    enum class Move { Up, Down, First, Last, PageUp, PageDown }

    val shelf = AddShelf.of(home)
    private val session = home.session
    private val scope = home.scope
    /** What it stands in closes, once something was made. */
    var done: () -> Unit = {}
    var browse: (String) -> Unit = {}
    var copy: (String) -> Unit = {}

    private var frames = 0
    private fun frame(step: AddStep) = Frame(step, id = frames++)
    var trail by mutableStateOf(listOf(frame(AddStep.Start)))
        private set
    /** The last step came from further in. */
    var backwards by mutableStateOf<Boolean?>(null)
        private set
    var picked by mutableStateOf<String?>(null)
        private set
    var busy by mutableStateOf<String?>(null)
        private set
    var failed by mutableStateOf<Failed?>(null)
        private set
    /** How the URL in the field is called. */
    var method by mutableStateOf("GET")
    var copied by mutableStateOf(false)
        private set
    /** The first moments, when what is typed waits for the repositories instead of changing under the finger. */
    var patient by mutableStateOf(true)
        private set
    var compose by mutableStateOf<Pair<AddComposeFile, AddReading<AddComposePreview>>?>(null)
        private set
    /** The phone's own chooser is asked for one of these. */
    enum class Choosing { ComposeFile, Folder, Archive }
    var choosing by mutableStateOf<Choosing?>(null)
    /** An empty project is asked for its name. Who closes the question while the project is made goes on, and is only told. */
    var naming: Boolean
        get() = asksName
        set(on) { if (asksName && !on) turn(); asksName = on }
    private var asksName by mutableStateOf(false)
    /** The saved template whose missing values are asked for. Closing the question while it is made is going on, as with a name. */
    var asking: SavedTemplate?
        get() = asked
        set(on) { if (asked != null && on == null) turn(); asked = on }
    private var asked by mutableStateOf<SavedTemplate?>(null)
    /** The saved template that would be deleted. */
    var deleting by mutableStateOf<SavedTemplate?>(null)
    /** Counts the times the field should take the keyboard, and the times the list should show the row in view. */
    var focuses by mutableIntStateOf(0)
    var follows by mutableIntStateOf(0)
        private set

    /** Changes with every step and letter: what was asked before has nothing to say any more. */
    private var moment = 0
    /** Go was pressed before the answer came. */
    private var early = false
    /** Someone is away on GitHub. */
    private var away = false
    private var composing: Job? = null
    private var kept: Pair<String, List<AddFound>>? = null

    // What it knows

    val atHome: Boolean get() = project == null
    val admin: Boolean get() = session.isAdmin
    val workspace: Me.Workspace? get() {
        if (project == null) return session.workspace
        val id = home.model.project(project.id)?.workspaceId
        return session.workspaces.firstOrNull { it.id == id } ?: session.workspace
    }
    val frame: Frame get() = trail.last()
    val said: String get() = frame.file ?: frame.text
    val repos: AddReading<List<AddRepo>> get() = shelf.repos(workspace?.id)
    /** Everything that can be named has answered, or said why not. What the workspace saved comes first in the list, so whose it is has to be known. */
    val ready: Boolean get() = !(workspace == null && session.user == null && patient) && shelf.ready(workspace?.id)
    val problem: String? get() = shelf.problem(workspace?.id)
    /** Whether the person may delete what the workspace saved. */
    val keepsTemplates: Boolean get() = workspace?.role.let { it == "owner" || it == "admin" }
    val isFirst: Boolean get() = trail.size == 1
    /** Nothing is in the field. */
    val isEmpty: Boolean get() = frame.text.isEmpty() && frame.file == null
    val view: AddView by derivedStateOf { shown() }

    /** What a text may mean, worked out once for each text and each thing read. */
    fun find(text: String): List<AddFound> {
        val key = "${shelf.revision} ${workspace?.id} $text"
        kept?.let { if (it.first == key) return it.second }
        return AddFind.find(text, shelf.catalogue(workspace?.id), atHome).also { kept = key to it }
    }

    /** Reads what there is to add, and gives up waiting for the repositories before anything is offered. */
    suspend fun run() = coroutineScope {
        launch { readAll() }
        launch { shelf.readRepos(workspace?.id) }
        if (admin) launch { shelf.readGitHub() }
        launch { delay(2500); patient = false }
        Unit
    }

    suspend fun readAll() = coroutineScope {
        launch { shelf.readAll() }
        launch { shelf.readSaved(workspace?.id) }
        Unit
    }

    // Steps

    /** Opens on one of the choices, as if it had been chosen. */
    fun begin(choice: String) {
        val step = when (AddChoice.entries.firstOrNull { it.raw == choice }) {
            AddChoice.Git -> AddStep.Git(AddUse.App)
            AddChoice.Database -> AddStep.Database
            AddChoice.Template -> AddStep.Template
            AddChoice.Image -> AddStep.Image
            AddChoice.Function -> AddStep.Language(schedule = false)
            AddChoice.Cron -> AddStep.Cron
            AddChoice.Compose -> AddStep.Compose
            AddChoice.Prompt -> AddStep.Prompt
            else -> return
        }
        trail += frame(step)
    }

    private fun turn() {
        moment++
        early = false
        failed = null
        busy = null
        follows++
    }

    /** Takes note of where one is, and tells later whether one is still there. */
    private fun still(): () -> Boolean { val then = moment; return { moment == then } }

    fun go(step: AddStep) {
        val left = current(view)?.id
        turn()
        backwards = false
        picked = null
        trail = trail.dropLast(1) + frame.copy(left = left) + frame(step)
        // A repository made a moment ago is in the list without a button to read it again.
        if (step.isGit) scope.launch { shelf.readRepos(workspace?.id) }
        // The keyboard comes only when the field is touched, or where writing is all there is to do.
        if (step.isWritten) focuses++
    }

    /** One step back, then what was typed; false when there is nothing left to go back from. */
    fun back(): Boolean {
        if (trail.size > 1) {
            turn()
            backwards = true
            trail = trail.dropLast(1)
            picked = frame.left
        } else if (!isEmpty) {
            turn()
            picked = null
            trail = listOf(frame(AddStep.Start))
        } else return false
        return true
    }

    /** Goes back to the repositories, once an account was connected. */
    private fun settle() {
        turn()
        backwards = true
        picked = null
        val git = trail.indexOfFirst { it.step is AddStep.Git }
        trail = if (git >= 0) trail.take(git) + frame(trail[git].step) else listOf(frame(AddStep.Start), frame(AddStep.Git(AddUse.App)))
    }

    fun write(text: String, file: String? = null) {
        if (text == frame.text && file == frame.file) return
        turn()
        picked = null
        trail = trail.dropLast(1) + frame.copy(text = text, file = file)
        readCompose()
    }

    /** Several lines: a Compose file is kept as it is, of anything else a command or all of it becomes one line. */
    fun paste(text: String, before: String = "", after: String = "") {
        val meant = AddUnderstand.read(text).firstOrNull()
        if (meant is AddMeaning.Compose && meant.image == null && meant.content != null) return write("", file = text)
        write(before + (AddRun.line(text) ?: text.lines().map { it.trim() }.filter { it.isNotEmpty() }.joinToString(" ")) + after)
    }

    // The row in view

    /** The row Go chooses: the one pointed at, or the first. */
    fun current(view: AddView): AddItem? = view.items.firstOrNull { it.id == picked } ?: view.items.firstOrNull()

    fun point(id: String) { picked = id }

    fun move(move: Move) {
        val items = view.items
        if (items.isEmpty()) return
        val at = items.indexOfFirst { it.id == picked }.coerceAtLeast(0)
        picked = items[when (move) {
            Move.Down -> (at + 1) % items.size
            Move.Up -> (at - 1 + items.size) % items.size
            Move.First -> 0
            Move.Last -> items.size - 1
            Move.PageDown -> minOf(items.size - 1, at + 9)
            Move.PageUp -> maxOf(0, at - 9)
        }].id
        follows++
    }

    /** Go: the row in view, or the first one once it is there. */
    fun enter() {
        if (busy != null) return
        val view = view
        val item = current(view)
        if (item != null) choose(item) else early = view.waiting
    }

    /** The answer came after Go was pressed. */
    fun answerEarly() {
        if (!early) return
        val item = view.items.firstOrNull() ?: return
        early = false
        choose(item)
    }

    fun choose(item: AddItem) {
        if (busy != null) return
        failed = null
        picked = item.id
        when (val act = item.act) {
            is AddItem.Act.Now -> act.act()
            is AddItem.Act.Open -> browse(act.address)
            is AddItem.Act.Work -> {
                busy = item.id
                val here = still()
                scope.launch {
                    try { act.work() } catch (e: CancellationException) { throw e } catch (e: Exception) { if (here()) failed = Failed(item.id, e.words) }
                    if (here()) busy = null
                }
            }
        }
    }

    // What rows do

    /** What is done with a repository once it is known which app of it is meant. */
    suspend fun begin(code: AddRepoRef, use: AddUse) = when (use) {
        AddUse.App -> make { repo(code) }
        AddUse.Cron -> go(AddStep.When(AddJob.Repo(code)))
        is AddUse.Function -> make { function(use.runtime, code) }
    }

    /** Finds out whether a repository can be read and what is in it, and goes on from there. */
    suspend fun pick(ref: AddRepoRef, known: AddRepo?, use: AddUse) {
        // Which folder was meant is said by an address that names one.
        if (ref.rootDir != null) return begin(ref, use)
        val here = still()
        val tree = try { shelf.tree(ref, known, workspace?.id).await() } catch (e: APIError) {
            if (e.status != 404) throw e
            if (here()) go(AddStep.Unread(ref, use))
            return
        }
        if (!here()) return
        if (use is AddUse.Function) {
            val folders = tree.folders.orEmpty().filter { it.path.isEmpty() || has(use.runtime, it.extensions.orEmpty()) }.map { it.path }
            return if (folders.size > 1) go(AddStep.Folder(ref, folders, use.runtime)) else begin(ref, use)
        }
        val apps = tree.apps.orEmpty()
        if (apps.size > 1) go(AddStep.Apps(ref, apps, use)) else begin(ref.copy(rootDir = apps.firstOrNull()?.ifEmpty { null }), use)
    }

    fun peek(ref: AddRepoRef, known: AddRepo?) { if (ref.rootDir == null) shelf.tree(ref, known, workspace?.id) }

    /** Where the files of a function in each language end. */
    private fun has(runtime: AddRuntime, extensions: List<String>) = extensions.any { it in endings[runtime.key].orEmpty() }

    fun copyPrompt(wish: String) {
        copy(AddPrompt.text(wish, home.installation.dashboardURL.trimEnd('/'), project?.project?.name))
        copied = true
        scope.launch { delay(4000); copied = false }
    }

    fun leave(pane: SettingsPane) { done(); home.route.openSettings(pane) }
    fun railway() { done(); home.route.show(FullPage.ImportRailway) }

    // GitHub and the other servers

    /** Where GitHub is asked for its repositories: in the browser. */
    suspend fun installGitHub() {
        val link = home.client.gitHubInstall(workspace?.id, "new")
        away = true
        browse(link)
    }

    /** GitHub makes the app from a form only a browser can send: the dashboard has it. */
    fun connectGitHub() {
        away = true
        browse(home.installation.dashboardURL.trimEnd('/') + "/settings/sources")
    }

    /** Back in the app: what was connected in the meantime is in the list. */
    suspend fun returned() {
        if (!frame.step.isGit && !away) return
        val before = repos.data?.size ?: 0
        coroutineScope {
            if (admin) launch { shelf.readGitHub() }
            launch { readRepos() }
        }
        if (away && (repos.data?.size ?: 0) > before) {
            away = false
            if (frame.step == AddStep.Connect) settle()
        }
    }

    @Serializable private data class Connecting(val kind: String, val baseUrl: String, val token: String, val workspaces: List<Id>)

    suspend fun connect(kind: AddGitServer, address: String, token: String) {
        home.client.send("POST", "/git/connections", Connecting(if (kind == AddGitServer.Gitlab) "gitlab" else "gitea", address, token, listOfNotNull(workspace?.id)))
        readRepos()
        settle()
    }

    suspend fun readRepos() = shelf.readRepos(workspace?.id, fresh = true)

    // Compose

    /** The Compose file that was typed, pasted or chosen, as the server reads it. */
    fun readCompose(again: Boolean = false) {
        if (frame.step !in composed) return
        val meant = AddUnderstand.read(said).firstOrNull() as? AddMeaning.Compose ?: return
        val file = AddComposeFile(meant.content, meant.url, project?.id)
        if (!again && compose?.first == file) return
        composing?.cancel()
        compose = file to AddReading()
        composing = scope.launch {
            // An address and a command are typed letter by letter.
            if (meant.url != null || meant.image != null) delay(250)
            val reading: AddReading<AddComposePreview> = try { AddReading(home.client.call<AddComposePreview, AddComposeFile>("POST", "/compose/preview", file)) }
                catch (e: CancellationException) { throw e } catch (e: Exception) { AddReading.failed(e) }
            if (compose?.first == file) compose = file to reading
        }
    }

    suspend fun importCompose(file: AddComposeFile) {
        if (compose?.first != file || compose?.second?.data == null) readCompose(again = compose?.second?.error != null)
        composing?.join()
        val read = compose?.second
        val preview = read?.data ?: throw APIError(0, read?.error)
        if (preview.plan.needsALook) return openCompose(preview.content)
        val app = preview.plan.services.firstOrNull { it.managed != true && it.database == null } ?: preview.plan.services.firstOrNull()
        make { compose(app?.name ?: "compose", preview.content) }
    }

    /** The Compose file on a page of its own, where every setting can be changed first. */
    fun openCompose(content: String? = null) {
        done()
        home.route.compose = content
        home.route.show(FullPage.ImportCompose(project?.id))
    }

    /** A Compose file that was chosen: null for one that could not be read, or is too large. */
    fun chose(file: String?) { if (file == null) home.toasts.fail(UNREADABLE) else write("", file) }

    /** Reads a chosen file. One that lies in a cloud is fetched only then, so who went on meanwhile, or chose another, does not get it. */
    fun chose(read: () -> String?) {
        val here = still()
        fetching?.cancel()
        fetching = scope.launch { val file = runInterruptible(Dispatchers.IO) { read() }; if (here()) chose(file) }
    }
    private var fetching: Job? = null

    // Making

    /** Makes it, then opens it. Someone who went on to something else meanwhile is only told. */
    suspend fun make(name: String = "It", work: suspend AddMaker.() -> AddArrival) {
        val here = still()
        val at = project?.let { AddAt(it.id, it.environmentID ?: throw APIError(0, null)) }
        val maker = AddMaker(home.client, at, workspace?.id, { project?.let { if (it.services == null) it.loadServices(); it.services }.orEmpty() }, home.toasts::fail)
        val made = try { maker.work() } catch (e: CancellationException) { throw e } catch (e: Exception) {
            if (here()) throw e
            return home.toasts.fail("$name could not be created: ${e.words}")
        }
        val (route, model) = home.route to home.model
        // The map has the new service before it is shown, so its page opens at once.
        val opened = model.open(made.project)
        coroutineScope { launch { model.load() }; launch { opened.load() } }
        val environment = if (project == null) null else route.place.environment
        val go = { route.arrive(made.project, environment, made.service, made.filled.place, made.filled.deployment) }
        if (here()) { asking = null; naming = false; done(); go() }
        else home.toasts.show("${made.service?.let { opened.item(it)?.service?.name } ?: model.project(made.project)?.name ?: "It"} was created", action = "Open", perform = go)
    }

    companion object {
        const val UNREADABLE = "The file could not be read, or is larger than 256 KiB"
        private val composed = setOf(AddStep.Start, AddStep.Image, AddStep.Compose)
        private val endings = mapOf(
            "bun" to setOf("ts", "js", "tsx"), "node" to setOf("ts", "js"), "deno" to setOf("ts", "js", "tsx"), "python" to setOf("py"), "go" to setOf("go"), "php" to setOf("php"),
        )
    }
}

/** Goes to what was just made: the service, or the project's map. */
fun Route.arrive(project: UUID, environment: UUID?, service: UUID?, at: ServicePlace = ServicePlace.Overview, deployment: UUID? = null) = go {
    it.leavingProject().copy(
        page = null, home = HomePlace.Projects, project = project, environment = environment, projectPlace = ProjectPlace.Services, service = service, servicePlace = at, deployment = deployment,
    )
}
