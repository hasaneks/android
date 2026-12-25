package build.servera.app.model

import androidx.compose.runtime.Stable
import androidx.compose.runtime.compositionLocalOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateMapOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import build.servera.core.FullPage
import build.servera.core.HomePlace
import build.servera.core.Look
import build.servera.core.Me
import build.servera.core.Place
import build.servera.core.ProjectPlace
import build.servera.core.ServicePlace
import build.servera.core.SettingsPane
import build.servera.core.extensions.InstalledExtension
import java.util.UUID

/** Something that is asked once more before it is done to a service. */
data class ServiceQuestion(val kind: Kind, val project: UUID, val service: UUID) { enum class Kind { Stop, Delete } }

/** A dialog that belongs to no page: a menu of the bar opens it, or Search. */
sealed interface FrameDialog {
    data object NewWorkspace : FrameDialog
    data class Invitation(val invitation: Me.Invitation) : FrameDialog
    data object Deleted : FrameDialog
    data object NewEnvironment : FrameDialog
    data object Sync : FrameDialog
    data object Review : FrameDialog
    data object AddServer : FrameDialog
    data object SignOut : FrameDialog
    data object Connect : FrameDialog
    data object Licences : FrameDialog
}

/** Where the app is, and the ways from there: every link, menu and row changes this and nothing else. */
@Stable
class Route(place: Place = Place(), cameBack: Boolean = false) {
    /** The app came back here by itself after Android had ended it, and nobody has gone anywhere since. */
    var cameBack by mutableStateOf(cameBack)
        private set
    var place by mutableStateOf(place)
        private set
    private val before = ArrayDeque<Place>()

    /** Where it was one step before: a page that closed goes back into that place's card. */
    val previous: Place? get() = before.lastOrNull()

    /** Search is open. */
    var searching by mutableStateOf(false)
    /** What Add opens with: its first page (""), or one thing at once. Null while it is closed. */
    var adding by mutableStateOf<String?>(null)
    /** A service is about to be stopped or deleted. */
    var asking by mutableStateOf<ServiceQuestion?>(null)
    /** The list of what needs someone is open. */
    var showingState by mutableStateOf(false)
    var dialog by mutableStateOf<FrameDialog?>(null)
    /** What an agent asks for. It stands over the page, which is still there with what was begun on it once the question is closed. */
    var question by mutableStateOf<UUID?>(null)
    /** What the things in view are called, for the bar: a page that reads one says its name here. */
    val names = mutableStateMapOf<UUID, String>()
    /** The extensions among them whose code Servera has not read: the bar marks their pages. One that is being removed says it itself. */
    val unreviewed = mutableStateMapOf<UUID, Unit>()
    fun names(ext: InstalledExtension) {
        names[ext.id] = ext.name
        if (ext.standing.reviewed || ext.isLeaving) unreviewed.remove(ext.id) else unreviewed[ext.id] = Unit
    }
    /** The place changes under the page in view, which is to stay as it is: a phone does not show how it came there. */
    var quietly = false
    /** What the system's way back does on the page in view, where it is not the way out: a step back in it. */
    var escape by mutableStateOf<(() -> Unit)?>(null)
    /** What pages have in hand that outlasts them, by their own name: a page is made anew when a phone unfolds. */
    val work = HashMap<String, Any>()
    inline fun <reified T : Any> work(name: String, make: () -> T): T = work.getOrPut(name, make) as T
    /** A Compose file that was handed over, for the import page to start with. */
    var compose by mutableStateOf<String?>(null)

    fun go(to: Place) {
        to.question?.let { question = it; return }
        if (to == place) return
        before.addLast(place)
        if (before.size > 60) before.removeFirst()
        arrive(to)
    }
    /** Goes to a place. Changing only what is in view there (a pane, an environment) is a step too. */
    inline fun go(change: (Place) -> Place) = go(change(place))
    /** Changes the place without a step to come back to: a pane chosen for the person, a section that has been shown. */
    fun settle(change: (Place) -> Place) { place = change(place) }

    private fun arrive(next: Place) {
        // What was begun in Add belongs to the page it was opened over.
        if (next.page != place.page) work.clear() else if (next.project != place.project || next.home != place.home) work.keys.removeAll { it.startsWith("add ") }
        escape = null
        cameBack = false
        place = next
    }

    /** Adds to the project in view; outside one, starts a project. */
    fun add(start: String = "") { if (place.project == null) show(FullPage.NewProject) else adding = start }

    fun home(to: HomePlace = HomePlace.Projects) = go { it.leavingProject().leavingExtension().copy(page = null, server = null, pane = null, home = to) }
    fun openProject(id: UUID, environment: UUID? = null, at: ProjectPlace = ProjectPlace.Services) =
        // Going back from a project leads to the projects, wherever it was opened from.
        go { it.leavingProject().copy(page = null, home = HomePlace.Projects, project = id, environment = environment, projectPlace = at) }
    /** `target`: the row of the pane that lights up. */
    fun openService(id: UUID, at: ServicePlace = ServicePlace.Overview, section: String? = null, target: String? = null) = go {
        val next = it.leavingService().copy(projectPlace = ProjectPlace.Services, service = id, servicePlace = at, section = section)
        if (target != null) next.asking(next.asked.copy(requests = target)) else next
    }
    fun openVolume(id: UUID, at: ServicePlace = ServicePlace.Overview) = go { it.leavingService().copy(projectPlace = ProjectPlace.Services, volume = id, servicePlace = at) }
    fun openTerminal(id: UUID) = go {
        (if (it.service != id) it.leavingService().copy(service = id, servicePlace = ServicePlace.Overview) else it).copy(projectPlace = ProjectPlace.Services, terminal = true)
    }
    /** The project's Logs, showing what `query` asks for. */
    fun openLogs(query: String?) = go { it.leavingService().copy(projectPlace = ProjectPlace.Logs).asking(Look(q = query.orEmpty())) }
    fun openDeployment(id: UUID) = go { it.copy(servicePlace = ServicePlace.Deployments, deployment = id) }
    fun openSettings(pane: SettingsPane?) = go { it.leavingProject().leavingExtension().copy(page = null, server = null, home = HomePlace.Settings, pane = pane) }
    fun openExtension(id: UUID) = go(Place.ofExtension(id))
    /** `asking`: whether Servera itself moves there. */
    fun openServer(id: UUID, asking: Boolean = false) {
        val section = if (asking) Place.MOVE_HOME else null
        // Its own page asks without a step to come back to.
        if (asking && place.project == null && place.page == null && place.home == HomePlace.Servers && place.server == id) settle { it.copy(section = section) }
        else go { it.leavingProject().copy(page = null, home = HomePlace.Servers, server = id, section = section) }
    }

    /** Goes where a link, a row or a notification leads. A question is asked over the place one is at, and answering it leads back there. */
    fun follow(next: Place) {
        searching = false; showingState = false; question = null
        // Also a link to where it is already was asked for.
        cameBack = false
        go(next)
    }
    fun show(page: FullPage) = go { it.copy(page = page) }

    /** One step back from what is in view, whatever way it was reached. */
    fun farther(phone: Boolean = false) { (if (phone) place.fartherOnPhone else place.farther)?.let(::go) }
}

/** The route of the page being drawn. A page on its way out keeps the place it was at: read [LocalPlace], not `route.place`. */
val LocalRoute = compositionLocalOf<Route> { error("no route") }
/** The place as the page being drawn has it. */
val LocalPlace = compositionLocalOf { Place() }
