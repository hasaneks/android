package build.servera.core

import build.servera.core.extensions.ExtUI
import java.util.UUID

// The places of Servera, the same in the dashboard and the apps (docs/design.md, "Three distances"): every
// project, one project, one service. A value names one of them, so a phone, a link and a notification all
// say where they are the same way.

private fun capital(s: String) = s.replaceFirstChar { it.uppercase() }

/** The words in the bar while no project is open. */
enum class HomePlace(val raw: String) {
    Projects("projects"), Servers("servers"), Settings("settings");
    val label get() = capital(raw)
}

/** The words in the bar inside a project. */
enum class ProjectPlace(val raw: String) {
    Services("services"), Logs("logs"), Health("health"), Settings("settings");
    val label get() = capital(raw)
}

/** The words in the bar inside a service or a volume, by what it is. */
enum class ServicePlace(val raw: String) {
    Overview("overview"), Code("code"), Data("data"), Deployments("deployments"), Backups("backups"), Logs("logs"),
    Variables("variables"), Settings("settings");

    val label get() = capital(raw)
    /** Whoever may only look has none of these (ADR 0042). */
    val holdsSecrets get() = this == Data || this == Variables

    companion object {
        /** The first one always answers "is it all right?". */
        fun of(item: CanvasService, reads: Boolean = true) =
            of(item.service.kind, item.config?.source?.type == "code", item.service.standbyOf != null).filter { reads || !it.holdsSecrets }

        /** The same, from the little the list of projects says, while the project itself is on its way. */
        fun of(preview: ServicePreview, reads: Boolean = true) =
            of(preview.kind, preview.sourceType == "code", false).filter { reads || !it.holdsSecrets }

        fun of(kind: String, code: Boolean, standby: Boolean): List<ServicePlace> = when (kind) {
            "bucket" -> listOf(Overview, Settings)
            // A standby's backups are its database's (ADR 0032).
            "database" -> listOfNotNull(Overview, Data, Backups.takeIf { !standby }, Logs, Settings)
            else -> listOfNotNull(Overview, Code.takeIf { code }, Deployments, Logs, Variables, Settings)
        }

        /** A volume's. A database's is backed up, moved and deleted as the database, in its own places. */
        fun ofVolume(database: Boolean) = if (database) listOf(Overview) else listOf(Overview, Backups, Settings)

        private val old = mapOf("bucket" to Overview, "files" to Overview, "database" to Data, "metrics" to Overview, "terminal" to Overview)
        /** By the name an address has for it, today's or an earlier version's. */
        fun of(name: String): ServicePlace? = entries.firstOrNull { it.raw == name } ?: old[name]
    }
}

/**
 * The panes of Settings. Agents and Tokens belong to You, Sign-In and the Activity Log to People: they open
 * from there, one step further in.
 */
enum class SettingsPane(val raw: String) {
    You("you"), Notifications("notifications"), Backups("backups"), Domains("domains"), Sources("sources"), Extensions("extensions"), People("people"),
    Updates("updates"), Agents("agents"), Administrators("administrators"), SignIn("sign-in"), Activity("activity");

    val label get() = when (this) {
        SignIn -> "Sign-In"
        Activity -> "Activity Log"
        Agents -> "Agents and Tokens"
        else -> capital(raw)
    }

    /** The pane it opens from, when it has no word of its own in the list. */
    val parent: SettingsPane? get() = when (this) {
        Agents -> You
        Administrators, SignIn, Activity -> People
        else -> null
    }

    companion object {
        private val old = mapOf(
            "account" to You, "audit" to Activity, "cloudflare" to Domains, "github" to Sources, "members" to People, "registries" to Sources,
            "signin" to SignIn, "workspace" to People, "phone" to Notifications, "cli" to Agents, "tokens" to Agents,
        )
        fun of(name: String): SettingsPane? = entries.firstOrNull { it.raw == name } ?: old[name]
    }
}

/** The panes of a project's Settings. */
enum class ProjectPane(val raw: String) {
    General("general"), Variables("variables");
    val label get() = capital(raw)

    companion object {
        fun of(name: String): ProjectPane? = entries.firstOrNull { it.raw == name } ?: General.takeIf { name == "danger" || ProjectGroup.of(name) != null }
    }
}

/** The groups of General that something leads to; each was a pane of its own once. */
enum class ProjectGroup(val raw: String) {
    Environments("environments"), Tokens("tokens"), Webhooks("webhooks");

    companion object {
        fun of(name: String): ProjectGroup? = entries.firstOrNull { it.raw == name } ?: mapOf("previews" to Environments, "access" to Tokens)[name]
    }
}

/** A page that takes the whole window for a while: making a project, bringing one in, or what an agent asks. */
sealed interface FullPage : java.io.Serializable {
    data object NewProject : FullPage
    data class ImportCompose(val project: UUID?) : FullPage
    data object ImportRailway : FullPage
    data class Question(val id: UUID) : FullPage
}

/** What a page of lines or charts was asked to show; it is that page's alone. */
data class Look(
    /** A search, the span it covers, and the line that is open. */
    val q: String = "",
    val from: String? = null,
    val until: String? = null,
    val line: Long? = null,
    /** A service's requests instead of its output: all of them ("http") or some ("5xx"). */
    val requests: String? = null,
    /** The request that is open, by its key. */
    val request: String? = null,
) : java.io.Serializable

/** Where the app is. */
data class Place(
    val home: HomePlace = HomePlace.Projects,
    /** A server's page, inside Servers. */
    val server: UUID? = null,
    /** The pane of Settings: without one, its first, or on a phone the list of them. */
    val pane: SettingsPane? = null,
    /** The extension that is open in its pane, and the pages of it on the way from its first one: the last is in view, and with none the first is. */
    val extension: UUID? = null,
    val extensionPages: List<String> = emptyList(),
    /** The page was opened by its address, so nothing is before it yet. */
    val extensionByAddress: Boolean = false,
    /** The pages gone back from since then: two that lie under each other would lead back for ever. */
    val extensionLeft: List<String> = emptyList(),
    val page: FullPage? = null,
    val project: UUID? = null,
    /** The environment in view; without one, the one a project opens with. */
    val environment: UUID? = null,
    val projectPlace: ProjectPlace = ProjectPlace.Services,
    val projectPane: ProjectPane? = null,
    val service: UUID? = null,
    /** A volume's page, instead of a service's. */
    val volume: UUID? = null,
    val servicePlace: ServicePlace = ServicePlace.Overview,
    /** A pane of the service's Settings, or a group on another of its pages or of the project's Settings, that was asked for. */
    val section: String? = null,
    /** What is open in a database's Data: a table, a key, a collection, a list of its Health. */
    val open: String? = null,
    val deployment: UUID? = null,
    /** A shell in the service, over its page. */
    val terminal: Boolean = false,
    private val look: Pair<String, Look>? = null,
) : java.io.Serializable {
    /** The question of an agent that lies over it. */
    val question: UUID? get() = (page as? FullPage.Question)?.id

    /** How close it is: 0 everything, 1 a project, 2 one of its services or volumes. */
    val distance: Int get() = if (project == null) 0 else if (service == null && volume == null) 1 else 2

    /** The service or volume it is at. */
    val near: Near? get() = service?.let { Near(it, false) } ?: volume?.let { Near(it, true) }

    private val here: String get() = "${service ?: project ?: ""}/${if (service == null) projectPlace.raw else servicePlace.raw}"

    /** What the page in view was asked to show. */
    val asked: Look get() = look?.takeIf { it.first == here }?.second ?: Look()
    fun asking(look: Look): Place = copy(look = if (look == Look()) null else here to look)

    /** The service's place stays as it was, so that a page on its way out does not change under the eye. */
    fun leavingService() = copy(service = null, volume = null, deployment = null, section = null, open = null, terminal = false)
    fun leavingExtension() = copy(extension = null, extensionPages = emptyList(), extensionByAddress = false, extensionLeft = emptyList())
    /** One page of an extension less, or without another one the extension. */
    fun closingExtension(): Place {
        if (extensionPages.isEmpty()) return leavingExtension()
        val further = extensionByAddress && extensionPages.size > 1
        return copy(extensionPages = extensionPages.dropLast(1), extensionByAddress = further, extensionLeft = if (further) extensionLeft + extensionPages.last() else emptyList())
    }
    /** Another page of the extension. One that is already on the way is gone back to. */
    fun turning(to: String): Place {
        val at = extensionPages.indexOf(to)
        val pages = if (to == ExtUI.FIRST) emptyList() else if (at < 0) extensionPages + to else extensionPages.take(at + 1)
        val further = extensionByAddress && pages.isNotEmpty()
        return copy(extensionPages = pages, extensionByAddress = further, extensionLeft = if (further) extensionLeft else emptyList())
    }
    /** The page in view says which one it lies under. Opened by its address it has nothing before it yet, so the way back would miss that one. */
    fun lying(page: String, under: String?): Place = when {
        !extensionByAddress || extensionPages != listOf(page) -> this
        under == null || under == ExtUI.FIRST || under == page || under in extensionLeft -> copy(extensionByAddress = false, extensionLeft = emptyList())
        else -> copy(extensionPages = listOf(under, page))
    }

    fun leavingProject() = leavingService().copy(project = null, environment = null, projectPane = null)

    /**
     * One step back: from a page inside a service to the service, from there to its project, from there to
     * every project. Null when there is nowhere further back.
     */
    val farther: Place? get() = when {
        page != null -> copy(page = null)
        distance == 2 -> if (terminal) copy(terminal = false) else if (deployment != null) copy(deployment = null) else leavingService()
        project != null -> leavingProject()
        server != null -> copy(server = null, section = null)
        home == HomePlace.Settings && extension != null -> closingExtension()
        pane?.parent != null -> copy(pane = pane.parent)
        else -> null
    }

    /** The same on a phone, where a pane of any Settings is a page of its own. */
    val fartherOnPhone: Place? get() {
        if (page != null) return farther
        return (Step.to(this).lastOrNull() ?: return farther).leave(this)
    }

    companion object {
        /** The section of a server's page that asks whether Servera itself moves there. */
        const val MOVE_HOME = "move-servera"

        /**
         * The place an address of the dashboard names (web/src/app/router.tsx), today's or an earlier
         * version's: from a pasted link, a row of what needs someone, a message.
         */
        fun of(text: String): Place? {
            val url = address(text) ?: return null
            val parts = url.path.orEmpty().split("/").filter { it.isNotEmpty() }
            val items = url.items()
            fun value(name: String) = items.firstOrNull { it.first == name }?.second?.takeIf { it.isNotEmpty() }
            fun id(name: String) = uuidOrNull(value(name))
            return when (parts.firstOrNull()) {
                null -> Place()
                "projects" -> {
                    if (parts.size < 2) return Place()
                    val at = Place(project = uuidOrNull(parts[1]) ?: return null, environment = id("env"))
                    val place = when (parts.getOrNull(2)) {
                        "logs" -> at.copy(projectPlace = ProjectPlace.Logs)
                        "health", "observability" -> at.copy(projectPlace = ProjectPlace.Health)
                        "settings" -> {
                            val asked = parts.getOrNull(3) ?: value("section")
                            at.copy(projectPlace = ProjectPlace.Settings, projectPane = asked?.let(ProjectPane::of), section = (url.fragment ?: asked)?.let(ProjectGroup::of)?.raw)
                        }
                        else -> {
                            val service = id("service")
                            val deployment = id("deployment")
                            val section = value("section")
                            at.copy(
                                service = service, volume = id("volume"), deployment = deployment, section = section, open = value("open"),
                                terminal = service != null && (value("terminal") == "true" || value("tab") == "terminal"),
                                servicePlace = value("tab")?.let(ServicePlace::of)
                                    ?: if (deployment != null) ServicePlace.Deployments else if (section != null) ServicePlace.Settings else ServicePlace.Overview,
                            )
                        }
                    }
                    place.asking(Look(value("q").orEmpty(), value("from"), value("until"), value("log")?.toLongOrNull(), value("target"), value("request")))
                }
                "servers", "nodes" -> uuidOrNull(parts.getOrNull(1)).let { Place(home = HomePlace.Servers, server = it, section = if (it != null && url.fragment == MOVE_HOME) MOVE_HOME else null) }
                "agents" -> Place(home = HomePlace.Settings, pane = SettingsPane.Agents)
                "settings" if parts.getOrNull(1) == SettingsPane.Extensions.raw && uuidOrNull(parts.getOrNull(2)) != null -> ofExtension(uuidOrNull(parts[2])!!, parts.getOrNull(3).takeIf { parts.size == 4 })
                "settings" -> Place(home = HomePlace.Settings, pane = (parts.getOrNull(1) ?: url.fragment)?.let(SettingsPane::of))
                "new", "welcome" -> Place(page = FullPage.NewProject)
                "import" -> Place(page = if (parts.getOrNull(1) == "railway") FullPage.ImportRailway else FullPage.ImportCompose(id("project")))
                "approve" -> Place(page = FullPage.Question(uuidOrNull(parts.getOrNull(1)) ?: return null))
                else -> null
            }
        }

        /** An extension's page, by its address. */
        fun ofExtension(id: UUID, page: String? = null): Place = Place(home = HomePlace.Settings, pane = SettingsPane.Extensions, extension = id).let {
            if (page == null || !ExtUI.isPage(page) || page == ExtUI.FIRST) it else it.copy(extensionPages = listOf(page), extensionByAddress = true)
        }

        fun of(d: Destination): Place = d.address?.let { of(it) } ?: Place(
            project = d.projectID, environment = d.environmentID, service = d.serviceID, deployment = d.deploymentID,
            servicePlace = d.tab ?: if (d.deploymentID != null) ServicePlace.Deployments else ServicePlace.Overview,
        )
    }
}

/** A service or a volume of the project in view. */
data class Near(val id: UUID, val isVolume: Boolean)

/** One page of a phone's stack above the first. */
enum class Step {
    Server, ParentPane, Pane, ExtensionHome, ExtensionPage, Project, ProjectPane, Near, Open, Deployment, Terminal;

    fun leave(place: Place): Place = when (this) {
        Server -> place.copy(server = null, section = null)
        Pane -> place.copy(pane = place.pane?.parent)
        ParentPane -> place.copy(pane = null)
        ExtensionHome, ExtensionPage -> place.closingExtension()
        Project -> place.leavingProject()
        ProjectPane -> place.copy(projectPane = null, section = null)
        Near -> place.leavingService()
        Open -> place.copy(open = null)
        Deployment -> place.copy(deployment = null)
        Terminal -> place.copy(terminal = false)
    }

    companion object {
        fun to(place: Place): List<Step> = buildList {
            if (place.project != null) {
                add(Project)
                if (place.projectPlace == ProjectPlace.Settings && place.projectPane != null) add(ProjectPane)
                if (place.near != null) {
                    add(Near)
                    if (place.servicePlace == ServicePlace.Data && place.open != null) add(Open)
                    if (place.deployment != null) add(Deployment)
                    if (place.terminal) add(Terminal)
                }
            } else if (place.home == HomePlace.Servers && place.server != null) {
                add(Server)
            } else if (place.home == HomePlace.Settings && place.pane != null) {
                if (place.pane.parent != null) add(ParentPane)
                add(Pane)
                if (place.pane == SettingsPane.Extensions && place.extension != null) { add(ExtensionHome); place.extensionPages.forEach { _ -> add(ExtensionPage) } }
            }
        }
    }
}
