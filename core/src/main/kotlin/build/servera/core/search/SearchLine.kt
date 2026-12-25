package build.servera.core.search

import build.servera.core.CanvasService
import build.servera.core.EnvironmentInfo
import build.servera.core.Installation
import build.servera.core.Me
import build.servera.core.Place
import build.servera.core.ProjectPlace
import build.servera.core.ProjectSummary
import build.servera.core.ServicePreview
import build.servera.core.SettingsPane
import build.servera.core.service.ServiceAction
import java.util.UUID

/** A line of Search: a thing, a place, a setting or something to do, all of one kind so that one list holds them. */
data class SearchLine(
    val id: String,
    override val name: String,
    override val words: String = "",
    override val place: String? = null,
    override val within: String = "",
    override val of: List<String> = emptyList(),
    override val kind: String? = null,
    override val part: Boolean = false,
    override val far: Boolean = false,
    override val near: Double = 0.0,
    val icon: SearchIcon,
    /** Where it leads, or what it does. */
    val leads: Lead,
    val danger: Boolean = false,
    /** It is what is chosen now. */
    val on: Boolean = false,
) : Findable {
    sealed interface Lead {
        data class To(val place: Place) : Lead
        /** Out of the app. */
        data class Out(val url: String) : Lead
        data class Does(val deed: SearchDeed) : Lead
    }

    /** The place it leads to. */
    val target: Place? get() = (leads as? Lead.To)?.place
}

/** What a line shows before its name; the app has the pictures. */
sealed interface SearchIcon {
    enum class Sign : SearchIcon {
        Project, Environment, Preview, Volume, Server, Overview, Code, Data, Deployments, Backups, Logs, Variables, Settings, Map, Health, Add, Light, Dark, Automatic,
        Workspace, Installation, Guides, Support, Deleted, SignOut, Cancel, Play, Deploy, Redeploy, Terminal, Stop, Delete, Out, Everything, Changes, Arrange, Sync,
    }
    /** A project's or a workspace's own picture. */
    data class Logo(val address: String) : SearchIcon
    data class Service(val service: ServicePreview) : SearchIcon
}

sealed interface SearchDeed {
    data class Service(val at: SearchService, val action: ServiceAction) : SearchDeed
    /** Deploys what waits in these services. */
    data class Deploy(val services: List<UUID>) : SearchDeed
    data class Appearance(val id: String) : SearchDeed
    data class Workspace(val id: UUID) : SearchDeed
    data class Installation(val id: UUID) : SearchDeed
    enum class Plain : SearchDeed { Review, Add, Arrange, Everything, NewEnvironment, Sync, NewWorkspace, AddServer, Deleted, Connect, SignOut, Again }
}

/** A service somewhere in the installation. `environment`: null for the one the project opens on. */
data class SearchService(val project: UUID, val service: UUID, val environment: UUID? = null)

/** What Search knows when it makes its lines. */
data class SearchWorld(
    val installation: Installation,
    val demo: Boolean = false,
    val admin: Boolean = false,
    /** In the workspace in view. */
    val role: String? = null,
    /** The person signs in with a second step. */
    val twoStep: Boolean = false,
    val projects: List<ProjectSummary> = emptyList(),
    val servers: List<Named> = emptyList(),
    val workspaces: List<Me.Workspace> = emptyList(),
    val workspace: UUID? = null,
    /** The other installations this phone knows. */
    val installations: List<Named> = emptyList(),
    /** The panes of Settings this person may open. */
    val panes: List<SettingsPane> = emptyList(),
    val appearance: String = "automatic",
    val visits: List<SearchVisit> = emptyList(),
    /** Where the app is; its environment is named only when it is not the one the project opens on. */
    val at: Place = Place(),
    /** The open project, as its map has it. */
    val environments: List<EnvironmentInfo> = emptyList(),
    val services: List<CanvasService> = emptyList(),
    /** Where the guides and the way to ask for help are. */
    val guides: String = "",
    val support: String = "",
    /** What can be done now to a service; null while its project was not read. */
    val doings: (SearchService) -> List<Doing>? = { null },
    /** One of the servers builds for the others. */
    val buildServer: Boolean = false,
    /** An extension adds some for the open project. */
    val addsBuildServers: Boolean = false,
) {
    data class Named(val id: UUID, val name: String)
    data class Doing(val action: ServiceAction, val label: String)

    /** The map is in view, with its cards to arrange. */
    val map: Boolean get() = at.distance == 1 && at.projectPlace == ProjectPlace.Services && at.page == null
}
