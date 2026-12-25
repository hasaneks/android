package build.servera.core.search

import build.servera.core.CanvasService
import build.servera.core.EnvironmentInfo
import build.servera.core.EnvironmentSummary
import build.servera.core.FullPage
import build.servera.core.HomePlace
import build.servera.core.Look
import build.servera.core.Place
import build.servera.core.ProjectGroup
import build.servera.core.ProjectPane
import build.servera.core.ProjectPlace
import build.servera.core.ProjectSummary
import build.servera.core.ServicePlace
import build.servera.core.ServicePreview
import build.servera.core.SettingsPane
import build.servera.core.primary
import build.servera.core.search.SearchDeed.Plain
import build.servera.core.search.SearchIcon.Sign
import build.servera.core.search.SearchLine.Lead
import build.servera.core.service.ServiceAction
import build.servera.core.uuidOrNull
import java.util.UUID

/**
 * What Search finds, the same as on the dashboard (web/src/features/search/find.ts). Nothing here draws or
 * reads, so all of it can be tried by itself.
 */
class SearchIndex(private val w: SearchWorld) {
    private val lines = mutableListOf<SearchLine>()
    private val services = mutableListOf<Host>()

    /** Something that has parts of its own. */
    private class Host(
        val id: UUID, val name: String, val words: String = "", val near: Double,
        val at: SearchService = SearchService(id, id), val kind: SearchSettings.Kind = SearchSettings.Kind(""),
        /** The name of the project it is in. */
        val project: String = "",
        /** It is in the open project, whose name need not be said. */
        val here: Boolean = false,
        /** A viewer of its project may only look. */
        val look: Boolean = false,
    ) {
        val place get() = if (here) name else "$name · $project"
        val of get() = if (project.isEmpty()) listOf(name) else listOf(name, project)
    }

    init { things() }

    // Things: what people gave a name

    /** What was opened last comes first; 0 for what never was. */
    private fun seen(kind: SearchVisit.Kind, id: String): Double = w.visits.indexOfFirst { it.kind == kind && it.id == id }.let { if (it < 0) 0.0 else 60.0 - it * 2 }

    private fun role(project: ProjectSummary) = w.workspaces.firstOrNull { it.id == project.workspaceId }?.role

    private fun words(s: ServicePreview): String {
        // https://github.com/acme/api.git is acme/api.
        val repo = s.repo?.replace(Regex("^https?://[^/]+/"), "")?.removeSuffix(".git")
        return listOf(s.template, templateWords[s.template].orEmpty(), if (s.kind == "database") "db" else "", repo.orEmpty()).filter { it.isNotEmpty() }.joinToString(" ")
    }

    private fun called(kind: SearchSettings.Kind): String? = if (kind.kind == "database" || kind.kind == "bucket") kind.kind else if (kind.source == "code") "function" else null

    /** Of a service in another project it is not known whether its function keeps running: most do not. */
    private fun kind(s: ServicePreview, live: CanvasService?, open: Boolean): SearchSettings.Kind {
        val deploy = live?.config?.deploy
        val code = s.sourceType == "code"
        val cron = if (live == null) s.state?.now == "scheduled" else !deploy?.cronSchedule.isNullOrEmpty()
        val worker = code && live?.config?.source?.mode == "worker"
        return SearchSettings.Kind(
            s.kind, s.template, s.sourceType, standby = live?.service?.standbyOf != null, cron = cron, worker = worker,
            serverless = code && !cron && !worker && (live == null || deploy?.scale != null),
            volume = live?.volumes?.isNotEmpty() ?: (s.volume == true || !s.volumes.isNullOrEmpty()),
            buildServer = w.buildServer || open && w.addsBuildServers || live?.config?.build?.buildServer == true,
        )
    }

    private fun things() {
        // Of several with one name, the one in the project that was worked on last comes first.
        for (p in byUse(w.projects)) {
            val open = p.id == w.at.project
            val first = opening(p)?.id
            val environment = if (open) w.at.environment else null
            // Grey says where something is, when that is not here.
            val place = if (open) null else p.name
            val within = if (open) p.name else ""
            val workspace = w.workspaces.firstOrNull { it.id == p.workspaceId }?.name
            val elsewhere = p.workspaceId != w.workspace
            lines += SearchLine(
                "project:${p.id}", p.name, "project", if (elsewhere) workspace else null, if (elsewhere) "" else workspace.orEmpty(),
                near = THING + if (open) 0.0 else seen(SearchVisit.Kind.project, p.id.toString()),
                icon = p.logo?.ifEmpty { null }?.let(SearchIcon::Logo) ?: Sign.Project, leads = Lead.To(Place(project = p.id)),
            )
            val environments = p.environments.orEmpty()
            // The only one, or the one in view, is no line.
            for (e in environments) {
                if (environments.size < 2 || open && e.id == (w.at.environment ?: first)) continue
                val known = if (open) w.environments.firstOrNull { it.id == e.id } else null
                val preview = known?.preview != null || e.preview == true
                // In the open project the place stays, as in its own menu of environments.
                val lead = (if (open) w.at.copy(page = null) else Place(project = p.id)).copy(environment = e.id.takeIf { it != first })
                lines += SearchLine(
                    "environment:${e.id}", known?.label ?: e.name, if (preview) "switch environment pull request pr preview" else "switch environment",
                    if (open) "Environments" else p.name, within, listOf(p.name), "environment", near = if (open) HERE else 0.0, icon = if (preview) Sign.Preview else Sign.Environment, leads = Lead.To(lead),
                )
            }
            for (s in p.preview.orEmpty()) {
                val live = if (open) w.services.firstOrNull { it.id == s.id } else null
                val kind = kind(s, live, open)
                val name = live?.service?.name ?: s.name
                val words = words(s)
                val last = seen(SearchVisit.Kind.service, s.id.toString())
                val itself = s.id == w.at.service
                val called = called(kind)
                services += Host(
                    s.id, name, words, if (itself) HERE else if (open) AROUND - 5 + last / 12 else last / 4, SearchService(p.id, s.id, environment), kind, p.name, open, look = role(p) == "viewer",
                )
                lines += SearchLine(
                    "service:${s.id}", name, "$words ${called.orEmpty()}", place, within, listOf(p.name), called,
                    near = THING + if (itself) 0.0 else if (open) 62 + last / 12 else last, icon = SearchIcon.Service(s), leads = Lead.To(Place(project = p.id, environment = environment, service = s.id)),
                )
                val volumes = live?.volumes?.mapNotNull { v -> v.id?.let { Triple(it, v.name ?: "volume", w.at.environment) } }
                    ?: if (live != null) emptyList() else s.volumes.orEmpty().map { Triple(it.id, it.name, it.environmentId.takeIf { e -> e != first }) }
                for ((id, volume, within) in volumes) {
                    if (open && within != w.at.environment) continue
                    lines += SearchLine(
                        "volume:$id", volume, "volume disk storage", if (open) name else "$name · ${p.name}", p.name, listOf(name, p.name), "volume",
                        near = PLACE + if (id == w.at.volume) 0.0 else if (open) 62.0 else seen(SearchVisit.Kind.volume, id.toString()), icon = Sign.Volume,
                        leads = Lead.To(Place(project = p.id, environment = within, volume = id)),
                    )
                }
            }
        }
        for (n in w.servers) lines += SearchLine(
            "server:${n.id}", n.name, "server node machine host", "Servers", kind = "server", near = PLACE + seen(SearchVisit.Kind.server, n.id.toString()), icon = Sign.Server,
            leads = Lead.To(Place(home = HomePlace.Servers, server = n.id)),
        )
    }

    // Parts: the places and settings of a thing

    /** The places of a thing, the first of which shows other things in a database, a bucket or a volume. */
    private fun places(kind: String, places: List<ServicePlace>, near: Double, line: (ServicePlace, String) -> SearchLine): List<SearchLine> = places.mapIndexed { i, p ->
        val words = SearchSettings.first[kind].takeIf { i == 0 } ?: SearchSettings.places[p].orEmpty()
        line(p, words).copy(kind = SearchSettings.called[p], part = true, near = near + PLACE - i / 10.0, icon = icon(p))
    }

    private fun parts(s: Host, guess: Boolean): List<SearchLine> {
        val far = guess && !s.here
        val within = "${s.project} ${s.words}"
        val id = "service:${s.id}"
        fun to(place: ServicePlace, section: String? = null, row: String? = null) =
            Lead.To(Place(project = s.at.project, environment = s.at.environment, service = s.id, servicePlace = place, section = section).let { if (row == null) it else it.asking(Look(requests = row)) })
        val places = ServicePlace.of(s.kind.kind, s.kind.source == "code", s.kind.standby).filter { !s.look || !it.holdsSecrets }
        return places(s.kind.kind, places, s.near) { p, words -> SearchLine("$id:${p.raw}", p.label, words, s.place, within, s.of, far = far, icon = Sign.Settings, leads = to(p)) } +
            SearchSettings.service.filter { it.fits(s.kind) }.map { e ->
                SearchLine(
                    "$id:${e.section}:${e.entry.name}", e.entry.name, e.entry.words, s.place, within, s.of, part = true, far = far, near = s.near, icon = Sign.Settings,
                    leads = if (e.section == "backups") to(ServicePlace.Backups) else to(ServicePlace.Settings, e.section, e.row),
                )
            }
    }

    /** What none of these has, in the nearest service that has it: "dockerfile" where nothing is built. */
    private fun otherParts(these: List<Host>): List<SearchLine> {
        // The Overview of a bucket is another one than that of an app: its words tell them apart.
        fun what(line: SearchLine) = "${line.id.split(":").drop(2).joinToString(":")} ${line.words}"
        val has = these.flatMap { parts(it, true).map(::what) }.toSet()
        return services.sortedByDescending { it.near }.distinctBy { it.kind to it.look }.flatMap { s -> parts(s, true).filter { what(it) !in has } }
    }

    private fun volumeParts(): List<SearchLine> {
        val project = w.at.project ?: return emptyList()
        val volume = w.at.volume ?: return emptyList()
        val node = w.services.firstOrNull { s -> s.volumes.orEmpty().any { it.id == volume } } ?: return emptyList()
        val name = node.volumes?.firstOrNull { it.id == volume }?.name ?: "volume"
        val ofDatabase = node.service.kind == "database"
        fun line(part: String, entry: SearchSettings.Entry, place: ServicePlace) = SearchLine(
            "volume:$volume:$part", entry.name, entry.words, name, of = listOf(name), part = true, near = HERE, icon = Sign.Settings,
            leads = Lead.To(Place(project = project, environment = w.at.environment, volume = volume, servicePlace = place)),
        )
        return places("volume", ServicePlace.ofVolume(ofDatabase), HERE) { p, words -> line(p.raw, SearchSettings.Entry(if (p == ServicePlace.Overview) "Usage" else p.label, words), p) } +
            // That of a database is moved and backed up as the database.
            if (ofDatabase) emptyList() else SearchSettings.volume.map { line(it.name, it, ServicePlace.Settings) } + SearchSettings.volumeBackups.map { line(it.name, it, ServicePlace.Backups) }
    }

    private fun projectParts(project: Host, far: Boolean): List<SearchLine> {
        val environment = if (project.id == w.at.project) w.at.environment else null
        fun line(entry: SearchSettings.Entry, icon: Sign, place: ProjectPlace, near: Double, pane: ProjectPane? = null, group: ProjectGroup? = null) = SearchLine(
            "project:${project.id}:${place.raw}:${pane?.raw.orEmpty()}:${entry.name}", entry.name, entry.words, project.name, of = listOf(project.name), kind = entry.kind, part = true, far = far, near = near, icon = icon,
            leads = Lead.To(Place(project = project.id, environment = environment, projectPlace = place, projectPane = pane, section = group?.raw)),
        )
        val role = w.projects.firstOrNull { it.id == project.id }?.let(::role)
        val signs = mapOf(ProjectPlace.Services to Sign.Map, ProjectPlace.Logs to Sign.Logs, ProjectPlace.Health to Sign.Health, ProjectPlace.Settings to Sign.Settings)
        return ProjectPlace.entries.map { line(SearchSettings.projectPlaces.getValue(it), signs.getValue(it), it, project.near + PLACE - if (it == ProjectPlace.Settings) 1 else 0) } +
            SearchSettings.project.filter { it.pane != ProjectPane.Variables || role != "viewer" }.flatMap { at ->
                // Its own name comes before that of a service nobody named.
                at.entries.filter { it.fits(role) }.map { line(it, Sign.Settings, ProjectPlace.Settings, project.near + if (at.pane == ProjectPane.General && at.group == null) PLACE - 1 else 0.0, at.pane, at.group) }
            }
    }

    /**
     * The things whose parts are worth looking through: the open one, and those that a second word names
     * ("postgres password"). When there is neither, the three that are nearest, as a guess.
     */
    private fun meant(typed: List<String>, all: List<Host>, open: UUID?): Pair<List<Host>, Boolean> {
        fun inFull(name: String) = if (name.isNotEmpty() && SearchRank.typed(name).all { it in typed }) 1 else 0
        fun named(h: Host): Int {
            val name = SearchRank.fold(h.name)
            val words = SearchRank.fold(h.words)
            val own = name.split(" ")
            return inFull(h.name) + inFull(h.project) + typed.sumOf { t -> if (t.length < 2) 0 else if (t in own) 3 else if (SearchRank.hasWord(name, t)) 2 else if (SearchRank.hasWord(words, t)) 1 else 0 }
        }
        val best = (if (typed.size < 2) emptyList() else all).map { it to named(it) }.filter { (h, n) -> n > 0 && h.id != open }
            .sortedWith(compareByDescending<Pair<Host, Int>> { it.second }.thenByDescending { it.first.near }).take(8).map { it.first }
        val of = all.filter { it.id == open } + best
        return if (of.isEmpty()) all.sortedByDescending { it.near }.take(3) to true else of to false
    }

    // What is always there

    private fun does(id: String, name: String, words: String, icon: SearchIcon, deed: SearchDeed, place: String? = null, near: Double = 2.0) = SearchLine(id, name, words, place, near = near, icon = icon, leads = Lead.Does(deed))
    private fun page(id: String, name: String, words: String, icon: Sign, at: Place, place: String? = null, kind: String? = null) =
        SearchLine(id, name, words, place, kind = kind, near = EVERYWHERE + PLACE, icon = icon, leads = Lead.To(at))

    /** A page that takes the window for a while leaves the place under it as it was. */
    private fun full(page: FullPage) = w.at.copy(page = page)

    private val pages get() = listOfNotNull(
        page("page:projects", "Projects", "home dashboard all", Sign.Project, Place()),
        if (w.admin) page("page:servers", "Servers", "nodes machines cluster capacity", Sign.Server, Place(home = HomePlace.Servers)) else null,
        page("page:settings", "Settings", "preferences options configuration", Sign.Settings, Place(home = HomePlace.Settings)),
    )

    // Without a project to add it to, a new service begins one.
    private val newProject get() = page("page:new", "New Project", "$KINDS add deploy start", Sign.Add, full(FullPage.NewProject), kind = if (w.at.project == null) "new service" else null)

    /** The ways to begin that have a page of their own. */
    private val beginnings get() = listOf(
        newProject,
        page("page:compose", "Compose File", "docker import yaml yml stack", Sign.Add, full(FullPage.ImportCompose(w.at.project)), w.projects.firstOrNull { it.id == w.at.project }?.name ?: "New Project"),
        page("page:railway", "Move from Railway", "import migrate migration", Sign.Add, full(FullPage.ImportRailway), "New Project"),
    )

    private val always: List<SearchLine> get() {
        fun look(id: String, name: String, icon: Sign) = does("look:$id", name, "theme appearance mode color look", icon, SearchDeed.Appearance(id), "Appearance").copy(on = w.appearance == id)
        fun link(id: String, name: String, words: String, icon: Sign, url: String) = SearchLine(id, name, words, near = 2.0, icon = icon, leads = Lead.Out(url))
        return buildList {
            addAll(pages)
            w.panes.forEach { addAll(paneLines(it)) }
            if (w.role != "viewer") addAll(beginnings)
            if (w.admin) add(does("add-server", "Add Server…", "new server join node machine", Sign.Add, Plain.AddServer, near = EVERYWHERE + PLACE))
            add(look("light", "Light", Sign.Light)); add(look("dark", "Dark", Sign.Dark)); add(look("automatic", "Automatic", Sign.Automatic))
            for (ws in w.workspaces) if (ws.id != w.workspace)
                add(does("workspace:${ws.id}", ws.name, "workspace switch team", ws.logo?.ifEmpty { null }?.let(SearchIcon::Logo) ?: Sign.Workspace, SearchDeed.Workspace(ws.id), "Workspaces"))
            if (w.admin) add(does("new-workspace", "New Workspace…", "create team", Sign.Add, Plain.NewWorkspace))
            for (i in w.installations) add(does("installation:${i.id}", i.name, "installation switch server", Sign.Installation, SearchDeed.Installation(i.id), "Installations"))
            add(does("connect", "Connect Another…", "servera installation add pair link", Sign.Add, Plain.Connect))
            add(link("guides", "Guides", "documentation docs help manual", Sign.Guides, w.guides))
            add(link("support", "Help and Support", "contact feedback problem", Sign.Support, w.support))
            add(does("deleted", "Recently Deleted", "trash bin put back restore undelete", Sign.Deleted, Plain.Deleted))
            add(does("sign-out", if (w.demo) "Leave Demo…" else "Sign Out…", "log out logout", Sign.SignOut, Plain.SignOut))
        }
    }

    private fun paneLines(pane: SettingsPane): List<SearchLine> {
        val entries = SearchSettings.installation[pane] ?: return emptyList()
        val itself = entries.first()
        val place = Place(home = HomePlace.Settings, pane = pane)
        val near = EVERYWHERE + if (w.at == place) 0.0 else seen(SearchVisit.Kind.pane, pane.raw) / 10
        // What an administrator sets in a pane that everyone has is not there for the rest.
        val inside = if (pane == SettingsPane.Notifications && !w.admin) emptyList() else entries.drop(1).filter { it.fits(w.role, w.twoStep) }
        return listOf(SearchLine("pane:${pane.raw}", itself.name, itself.words, "Settings", near = near + PLACE - 1, icon = Sign.Settings, leads = Lead.To(place))) +
            inside.map { SearchLine("pane:${pane.raw}:${it.name}", it.name, it.words, itself.name, "Settings", part = true, near = near, icon = Sign.Settings, leads = Lead.To(place)) }
    }

    // What can be done

    private fun doings(s: Host, guess: Boolean): List<SearchLine> = w.doings(s.at).orEmpty().map { doing ->
        SearchLine(
            "doing:${s.id}:${doing.action}", doing.label, words(doing.action), s.place, "${s.project} ${s.words}", s.of, meaning(doing.action), part = true, far = guess && !s.here, near = s.near + PLACE + 5, icon = icon(doing.action),
            leads = if (doing.action == ServiceAction.Terminal) Lead.To(Place(project = s.at.project, environment = s.at.environment, service = s.id, terminal = true)) else Lead.Does(SearchDeed.Service(s.at, doing.action)),
            danger = doing.action.danger,
        )
    }

    /** The addresses of the open project's services: they open the app itself. */
    private val websites: List<SearchLine> get() = w.services.flatMap { item ->
        val domains = item.domains.orEmpty()
        val first = domains.primary?.hostname
        domains.filter { it.openable }.map { d ->
            SearchLine(
                "web:${item.id}:${d.hostname}", "Open ${d.shown}", "visit website url address link ${d.shown} ${d.hostname}", item.service.name, of = listOf(item.service.name), part = true,
                near = (if (item.id == w.at.service) HERE + PLACE else AROUND) + if (d.hostname == first) 5 else 0, icon = Sign.Out, leads = Lead.Out(w.installation.url(d.shown)),
            )
        }
    }

    /** "Deploy 3 Changes", when so many wait in these services. */
    private fun deployChanges(services: List<CanvasService>, place: String): List<SearchLine> {
        val waiting = services.filter { it.pending > 0 && !it.condition.word.busy }
        val n = waiting.sumOf { it.pending }
        if (n == 0) return emptyList()
        return listOf(does("deploy:$place", "Deploy $n ${if (n == 1) "Change" else "Changes"}", "release ship apply pending waiting", Sign.Deploy, SearchDeed.Deploy(waiting.map { it.id }), place, 90.0).copy(part = true))
    }

    /** What can be done in the open project, whatever is open in it. */
    private val projectDoings: List<SearchLine> get() {
        val project = w.projects.firstOrNull { it.id == w.at.project } ?: return emptyList()
        val role = role(project)
        val cards = w.map && w.services.size > 1
        fun line(id: String, name: String, words: String, icon: Sign, deed: Plain, kind: String? = null) = does(id, name, words, icon, deed, project.name, AROUND).copy(part = true, kind = kind)
        val fit = if (cards) listOf(line("fit", "Show Everything", "zoom fit center map", Sign.Everything, Plain.Everything)) else emptyList()
        if (role == "viewer") return fit
        return buildList {
            addAll(deployChanges(w.services, project.name))
            if (isNotEmpty()) add(line("review", "Review Changes…", "diff pending compare discard", Sign.Changes, Plain.Review))
            add(line("add", "Add…", "new $KINDS image repository volume cron", Sign.Add, Plain.Add, "new service"))
            if (cards) add(line("arrange", "Arrange", "tidy layout order cards map", Sign.Arrange, Plain.Arrange))
            addAll(fit)
            if (role != "member") add(line("new-environment", "New Environment…", "create add staging branch copy", Sign.Add, Plain.NewEnvironment))
            val environment = environment
            if (w.environments.size > 1 && environment != null)
                add(line("sync", "Sync ${if (environment.preview != null) "This Environment" else environment.name} From…", "copy settings variables environment", Sign.Sync, Plain.Sync))
        }
    }

    /** The environment in view. */
    private val environment: EnvironmentInfo? get() = w.environments.firstOrNull { it.id == w.at.environment } ?: w.environments.firstOrNull { it.slug == "production" } ?: w.environments.firstOrNull()

    // The list

    data class Found(
        val lines: List<SearchLine> = emptyList(),
        /** The first of what can be done here, after what was opened last. */
        val doings: String? = null,
        /** Enter may take the first one. */
        val ready: Boolean = true,
        /** The services whose doings it asks about. */
        val ask: List<SearchService> = emptyList(),
    )

    /** Nothing typed: what was opened last, then what can be done where one is. As many lines as the list shows. */
    fun beginning(rows: Int): Found {
        val service = services.firstOrNull { it.id == w.at.service }
        val doings = here(service).take(rows - 3)
        val by = (lines + w.panes.mapNotNull { paneLines(it).firstOrNull() }).associateBy { it.id }
        val recent = mutableListOf<SearchLine>()
        fun add(found: SearchLine?, visit: SearchVisit? = null) {
            var line = found ?: return
            if (recent.size >= rows - doings.size) return
            // The same thing in another environment is another line, which says where it is.
            val other = visit?.let(::environmentOf)
            val place = line.target
            if (other != null && place != null) {
                val (e, opens) = other
                line = SearchLine("${line.id}@${e.id}", line.name, place = listOfNotNull(line.place, e.name).joinToString(" · "), icon = line.icon, leads = Lead.To(place.copy(environment = e.id.takeIf { !opens })))
            } else if (isOpen(line)) return
            if (recent.none { it.id == line.id }) recent += line
        }
        for (visit in w.visits) add(by["${visit.kind.name}:${visit.id}"], visit)
        // Little was opened yet: then what is here, and the projects that were worked on last.
        if (w.at.volume == null) for (s in w.projects.firstOrNull { it.id == w.at.project }?.preview.orEmpty()) add(by["service:${s.id}"])
        for (p in byUse(w.projects)) add(by["project:${p.id}"])
        // What can be done here is done to what is open; only another environment is not that. The one just
        // left is there already, as what was opened last.
        val led = recent.mapNotNull { it.target }.toSet()
        val here = doings.filter { it.target == null || it.target !in led }.map { if (it.kind == "environment") it else it.copy(place = null) }
        // Nothing was typed and nothing opened before: then nothing is done either.
        val ready = recent.isNotEmpty() || here.firstOrNull()?.target != null
        return Found(recent + here, if (recent.isEmpty()) null else here.firstOrNull()?.id, ready, listOfNotNull(service?.takeIf { !it.look }?.at))
    }

    private fun here(service: Host?): List<SearchLine> {
        if (service != null) {
            val node = w.services.firstOrNull { it.id == service.id }
            val web = node?.domains?.primary?.hostname
            return (if (node == null || service.look) emptyList() else deployChanges(listOf(node), service.name)) +
                websites.filter { it.id == "web:${service.id}:${web.orEmpty()}" } + doings(service, false).filter { !it.danger }
        }
        if (w.at.volume != null) return emptyList()
        if (w.at.project == null) {
            // An installation that has nothing yet begins with what there is to begin with.
            if (w.at != Place() || w.role == "viewer") return emptyList()
            return if (w.projects.isEmpty()) listOf(newProject) + pages.drop(1) else listOf(newProject)
        }
        val ids = w.environments.map { "environment:${it.id}" }.toSet()
        return projectDoings.filter { it.id != "new-environment" && it.id != "sync" } + lines.filter { it.id in ids }.take(3)
    }

    /** The environment something was opened in, when that is not the one it would open in now, and whether its project opens on it. */
    private fun environmentOf(visit: SearchVisit): Pair<EnvironmentSummary, Boolean>? {
        val id = visit.project ?: uuidOrNull(visit.id)
        val p = w.projects.firstOrNull { it.id == id } ?: return null
        val first = opening(p)
        val now = w.at.environment.takeIf { p.id == w.at.project } ?: first?.id
        val was = p.environments?.firstOrNull { it.id == (visit.environment ?: first?.id) } ?: return null
        return if (was.id == now) null else was to (was.id == first?.id)
    }

    /** It is what is open, or the project that is in: a step back leads there anyway. */
    private fun isOpen(line: SearchLine): Boolean = line.target == w.at ||
        line.id in listOfNotNull(w.at.project?.let { "project:$it" }, w.at.service?.let { "service:$it" }, w.at.volume?.let { "volume:$it" })

    /** What fits what is typed, best first. */
    fun find(query: String): Found {
        val typed = SearchRank.typed(query)
        if (typed.isEmpty()) return Found(ready = false)
        val found = look(query, typed)
        val said = typed.filter { it !in aside }
        found.lines.firstOrNull()?.let { if (SearchRank.fit(query, it, near = false) >= SearchRank.CALLED) return found }
        if (said.isEmpty() || said.size == typed.size) return found
        return look(said.joinToString(" "), said).takeIf { it.lines.isNotEmpty() } ?: found
    }

    private fun look(query: String, typed: List<String>): Found {
        val (inServices, guess) = meant(typed, services, w.at.service)
        val (inProjects, guessed) = meant(typed, w.projects.map { Host(it.id, it.name, near = if (it.id == w.at.project) AROUND else seen(SearchVisit.Kind.project, it.id.toString()) / 4) }, w.at.project)
        val asks = typed.any { it.length > 1 && SearchRank.hasWord(allAsks, it) }
        val asked = (if (asks) inServices.take(3) else inServices.filter { it.id == w.at.service }).filter { !it.look }
        val all = buildList {
            addAll(lines)
            inServices.forEach { addAll(parts(it, guess)) }
            addAll(otherParts(inServices))
            addAll(volumeParts())
            inProjects.forEach { addAll(projectParts(it, guessed)) }
            asked.forEach { addAll(doings(it, guess)) }
            addAll(websites); addAll(projectDoings); addAll(always)
        }
        val found = SearchRank.rank(query, all)
        return Found(found, ready = clear(query, found.firstOrNull(), if (guess) services else inServices), ask = asked.map { it.at })
    }

    /** "restart", and nothing says which: what is done at once is only ready when no other service fits as well. */
    private fun clear(query: String, first: SearchLine?, hosts: List<Host>): Boolean {
        val deed = (first?.leads as? Lead.Does)?.deed as? SearchDeed.Service ?: return true
        if (first.name.endsWith("…") || deed.at.service == w.at.service) return true
        val of = hosts.firstOrNull { it.id == deed.at.service } ?: return true
        fun fits(s: Host) = SearchRank.fit(query, first.copy(place = s.place, within = "${s.project} ${s.words}", of = s.of), near = false)
        val best = fits(of)
        // One that was not asked or has not answered yet may have it too.
        return hosts.none { s -> s.id != of.id && (s.here || !of.here) && !s.look && w.doings(s.at)?.any { it.action == deed.action } != false && fits(s) == best }
    }

    companion object {
        /** How near a line is when two fit what is typed just as well: what is open, what is around it, then the whole installation. */
        private const val HERE = 70.0
        private const val AROUND = 55.0
        private const val EVERYWHERE = 10.0
        /** And between lines that are just as near: a thing before a place in it, a place before a setting. */
        private const val THING = 25.0
        private const val PLACE = 10.0
        private const val KINDS = "service create database bucket function template postgres redis mysql mongodb"

        /** Said to Search as one would say it to somebody: "logs of the api", "change password". */
        private val aside = "open go to show see view find get me the my a an in of for on at from with change edit set configure manage how do i where is".split(" ").toSet()

        private val templateWords = mapOf(
            "postgres" to "postgresql pg psql sql", "mysql" to "sql", "mariadb" to "mysql sql", "redis" to "valkey cache queue", "valkey" to "redis cache queue", "mongo" to "mongodb documents",
            "bucket" to "s3 object storage files",
        )

        /** Favorites first, then what was worked on last. */
        private fun byUse(projects: List<ProjectSummary>) =
            projects.map { it to it.lastActivity }.sortedWith(compareByDescending<Pair<ProjectSummary, java.time.Instant>> { it.first.favorite == true }.thenByDescending { it.second }).map { it.first }

        /** The environment a project of the list opens on. */
        fun opening(project: ProjectSummary): EnvironmentSummary? = project.environments?.firstOrNull { SearchRank.fold(it.name) == "production" } ?: project.environments?.firstOrNull()

        private fun words(action: ServiceAction) = when (action) {
            ServiceAction.Cancel -> "stop abort build"
            ServiceAction.Deploy -> "release ship build"
            ServiceAction.Redeploy -> "deploy restart again rebuild"
            ServiceAction.Run -> "cron job trigger execute"
            ServiceAction.StopRun -> "cron job abort end"
            ServiceAction.Wake -> "start sleeping"
            ServiceAction.Start -> "deploy resume turn on again"
            ServiceAction.Terminal -> "shell ssh console bash exec command line"
            ServiceAction.Stop -> "pause shut down turn off"
            ServiceAction.Delete -> "remove destroy"
        }

        /** What people mean by it, when its name says it in another way or in more words. */
        private fun meaning(action: ServiceAction) = when (action) {
            ServiceAction.Redeploy -> "restart"
            ServiceAction.Run -> "run"
            ServiceAction.StopRun -> "stop"
            ServiceAction.Wake -> "start"
            ServiceAction.Delete -> "delete"
            else -> null
        }

        /** One of these typed asks what can be done to the services it could mean. */
        private val allAsks = "deploy redeploy start run now wake up terminal stop cancel delete " + ServiceAction.entries.joinToString(" ", transform = ::words)

        private fun icon(action: ServiceAction) = when (action) {
            ServiceAction.Cancel -> Sign.Cancel
            ServiceAction.Wake, ServiceAction.Run, ServiceAction.Start -> Sign.Play
            ServiceAction.Deploy -> Sign.Deploy
            ServiceAction.Redeploy -> Sign.Redeploy
            ServiceAction.Terminal -> Sign.Terminal
            ServiceAction.Stop, ServiceAction.StopRun -> Sign.Stop
            ServiceAction.Delete -> Sign.Delete
        }

        private fun icon(place: ServicePlace) = when (place) {
            ServicePlace.Overview -> Sign.Overview
            ServicePlace.Code -> Sign.Code
            ServicePlace.Data -> Sign.Data
            ServicePlace.Deployments -> Sign.Deployments
            ServicePlace.Backups -> Sign.Backups
            ServicePlace.Logs -> Sign.Logs
            ServicePlace.Variables -> Sign.Variables
            ServicePlace.Settings -> Sign.Settings
        }
    }
}
