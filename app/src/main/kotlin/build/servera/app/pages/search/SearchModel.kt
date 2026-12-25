package build.servera.app.pages.search

import androidx.compose.runtime.Stable
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.core.content.edit
import build.servera.app.frame.Links
import build.servera.app.model.AppModel
import build.servera.app.model.InstallationHome
import build.servera.app.model.Session
import build.servera.app.model.Store
import build.servera.core.Id
import build.servera.core.SettingsPane
import build.servera.core.attempt
import build.servera.core.isDemo
import build.servera.core.search.SearchDeed
import build.servera.core.search.SearchIcon
import build.servera.core.search.SearchIndex
import build.servera.core.search.SearchLine
import build.servera.core.search.SearchService
import build.servera.core.search.SearchVisit
import build.servera.core.search.SearchWorld
import build.servera.core.service.ServiceAction
import kotlinx.serialization.Serializable
import java.util.UUID

/** What was opened last on an installation, kept on this phone until the installation is forgotten. */
object Visits {
    fun key(installation: UUID) = "visits-$installation"
    fun read(installation: UUID): List<SearchVisit> = SearchVisit.read(Store.settings.getString(key(installation), null))
    fun note(visit: SearchVisit, installation: UUID) {
        val list = read(installation)
        if (list.firstOrNull() != visit) Store.settings.edit { putString(key(installation), SearchVisit.write(SearchVisit.with(visit, list))) }
    }
}

/** Every pane this person may open, the ones inside another included. */
private fun panes(session: Session): List<SettingsPane> {
    val member = session.workspace != null
    return SettingsPane.entries.filter { pane ->
        when (pane) {
            SettingsPane.Backups, SettingsPane.Domains, SettingsPane.Updates, SettingsPane.SignIn -> session.isAdmin
            SettingsPane.Administrators -> session.isAdmin && session.knowsAdministrators == true
            SettingsPane.Extensions -> session.isAdmin && session.knowsExtensions == true
            SettingsPane.Sources -> session.isAdmin || member && session.role != "viewer"
            SettingsPane.People -> member
            SettingsPane.Activity -> session.isWorkspaceAdmin
            SettingsPane.You, SettingsPane.Notifications, SettingsPane.Agents -> true
        }
    }
}

/** A server, as far as Search needs one. */
@Serializable data class SearchServer(val id: Id, val name: String, val buildServer: Boolean? = null)

/** The servers of the last time, so that the list does not move once they are read again. */
private class KnownServers { var list = emptyList<SearchServer>() }

/** What Search has open: what is typed, what that finds, and which row is chosen. */
@Stable
class SearchModel(private val home: InstallationHome, private val app: AppModel) {
    var text by mutableStateOf("")
        private set
    val typed: Boolean get() = text.isNotBlank()
    private val known = home.keep("search servers") { KnownServers() }
    private var servers by mutableStateOf(known.list)
    private val visits = Visits.read(home.installation.id)

    private val index by derivedStateOf { SearchIndex(world()) }
    val found: SearchIndex.Found by derivedStateOf {
        val model = home.model
        val again = if (model.projects == null && model.failure != null)
            listOf(SearchLine("again", "Projects could not be loaded", place = "Try Again", icon = SearchIcon.Sign.Redeploy, leads = SearchLine.Lead.Does(SearchDeed.Plain.Again))) else emptyList()
        if (typed) index.find(text).let { it.copy(lines = it.lines + again) }
        // Without the projects it would be a list that moves once they are there.
        else if (model.projects == null && again.isEmpty()) SearchIndex.Found()
        else index.beginning(ROWS - again.size).let { it.copy(lines = again + it.lines, ready = it.ready || again.isNotEmpty()) }
    }
    /** Something that may still bring lines is on its way. */
    val waiting: Boolean get() = home.model.projects == null && home.model.failure == null ||
        found.ask.any { asked -> home.model.open(asked.project).let { it.services == null && it.failure == null && !it.gone } }

    private var chosen by mutableStateOf<String?>(null)
    /** Set by the keys: the list then brings the row into view. */
    var stepped by mutableIntStateOf(0)
        private set
    val current: SearchLine? get() = found.lines.firstOrNull { it.id == chosen } ?: found.lines.firstOrNull().takeIf { found.ready }

    fun write(to: String) { text = to; chosen = null }
    fun point(line: String) { chosen = line }

    fun step(by: Int, round: Boolean = true) {
        val lines = found.lines.ifEmpty { return }
        // With none chosen the first step down is to the first one.
        val at = lines.indexOfFirst { it.id == current?.id }.let { if (it >= 0) it else if (by > 0) -1 else 0 }
        chosen = lines[if (round) (at + by).mod(lines.size) else (at + by).coerceIn(lines.indices)].id
        stepped++
    }

    private fun world(): SearchWorld {
        val (model, session) = home.model to home.session
        val place = home.route.place
        val project = place.project?.let(model::open)
        val opening = model.project(place.project)?.let(SearchIndex::opening)?.id
        return SearchWorld(
            home.installation, home.installation.isDemo, session.isAdmin, session.workspace?.role, session.user?.twoStep == true, model.projects.orEmpty(),
            if (session.isAdmin) servers.map { SearchWorld.Named(it.id, it.name) } else emptyList(), session.workspaces, session.workspace?.id,
            app.installations.filter { it.id != home.installation.id }.map { SearchWorld.Named(it.id, it.title) }, panes(session), app.appearance, visits,
            if (opening != null && place.environment == opening) place.copy(environment = null) else place, project?.environments.orEmpty(), project?.services.orEmpty(), Links.GUIDES, Links.SUPPORT, ::doings, buildServer = servers.any { it.buildServer == true }, addsBuildServers = project?.addsBuildServers == true,
        )
    }

    private fun doings(at: SearchService): List<SearchWorld.Doing>? {
        val project = home.model.open(at.project)
        val item = project.item(at.service) ?: return if (project.services == null && project.failure == null && !project.gone) null else emptyList()
        val role = home.model.project(at.project)?.let { p -> home.session.workspaces.firstOrNull { it.id == p.workspaceId }?.role }
        return ServiceAction.of(item, admin = role == "owner" || role == "admin", viewer = role == "viewer", running = project.runs(item)).map { SearchWorld.Doing(it, it.label(item)) }
    }

    /** Whether one builds for the others is for everybody, their names only for who runs the installation. */
    suspend fun readServers() {
        known.list = attempt { home.client.get<List<SearchServer>>("/nodes") } ?: return
        servers = known.list
    }

    /** The projects of the services that are asked about, to know what can be done to them. */
    suspend fun read(asked: List<SearchService>) {
        for (id in asked.map { it.project }.toSet()) if (id != home.route.place.project) home.model.open(id).let { it.wanted = null; it.load() }
    }

    companion object {
        /** As many rows as the list shows. */
        const val ROWS = 9
    }
}
