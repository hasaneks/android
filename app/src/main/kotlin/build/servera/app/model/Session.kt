package build.servera.app.model

import android.os.SystemClock
import androidx.compose.runtime.Stable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.core.content.edit
import build.servera.core.APIClient
import build.servera.core.Installation
import build.servera.core.Me
import build.servera.core.ProjectSummary
import build.servera.core.attempt
import build.servera.core.uuidOrNull
import build.servera.core.words
import kotlinx.coroutines.CancellationException
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.JsonElement
import java.util.UUID

/**
 * Who is signed in on an installation, and which workspace is in view: what every screen asks before it shows
 * what the person may see and do.
 */
@Stable
class Session(installation: Installation, val client: APIClient) {
    private val key = "workspace-${installation.id}"

    var user by mutableStateOf<Me.User?>(null)
        private set
    /** Why it is not known who is signed in, once that was asked. */
    var failure by mutableStateOf<String?>(null)
        private set
    var workspaces by mutableStateOf(emptyList<Me.Workspace>())
        private set
    var invitations by mutableStateOf(emptyList<Me.Invitation>())
        private set
    var baseDomain by mutableStateOf<String?>(null)
        private set
    /** The installation is new enough to show its administrators; null until an administrator's app has asked. */
    var knowsAdministrators by mutableStateOf<Boolean?>(null)
        private set
    /** The installation is new enough for extensions; null until an administrator's app has asked. */
    var knowsExtensions by mutableStateOf<Boolean?>(null)
        private set
    /** How the outside reaches it; "none" while it is private. */
    var door by mutableStateOf<String?>(null)
        private set
    /** Nobody else is in the workspace in view; null until it is known. */
    var alone by mutableStateOf<Boolean?>(null)
        private set

    private var chosen by mutableStateOf(uuidOrNull(Store.settings.getString(key, null)))
    var workspaceID: UUID?
        get() = chosen
        set(id) { chosen = id; Store.settings.edit { putString(key, id?.toString()) } }

    val isAdmin: Boolean get() = user?.admin == true
    val workspace: Me.Workspace? get() = workspaces.firstOrNull { it.id == workspaceID } ?: workspaces.firstOrNull()
    /** The person's role in the workspace in view: owner, admin, member or viewer. */
    val role: String get() = workspace?.role ?: "viewer"
    val isWorkspaceAdmin: Boolean get() = role == "owner" || role == "admin"

    /** The role in the workspace a project is of; null until its project has answered. */
    fun role(project: ProjectModel): String? = project.project?.let { p -> workspaces.firstOrNull { it.id == p.workspaceId }?.role }
    /** May see what its services hold. */
    fun reads(project: ProjectModel): Boolean = role(project) != "viewer"
    /** May change the project's settings. */
    fun administers(project: ProjectModel): Boolean = role(project).let { it == "owner" || it == "admin" }
    /** May delete it. */
    fun owns(project: ProjectModel): Boolean = role(project) == "owner"
    fun owns(project: ProjectSummary): Boolean = (if (project.workspaceId == null) role else workspaces.firstOrNull { it.id == project.workspaceId }?.role) == "owner"
    /** May change what runs in it. */
    fun deploys(project: ProjectModel): Boolean = role(project).let { it != null && it != "viewer" }

    /** When it was last asked for; null when that failed. */
    private var asked: Long? = null
    /** How often it was asked for, and which of those was answered last. */
    private var turns = 0
    private var answered = 0

    /**
     * What changes elsewhere: another administrator gives and takes that role, a browser adds and removes a passkey, an
     * update brings pages. So it is read again when the app comes back to the front, and when a connection comes back
     * after a minute. After a while away both happen at once, and one reading is enough.
     */
    suspend fun loadAgain(seconds: Int = 2) {
        val since = asked?.let { SystemClock.elapsedRealtime() - it }
        val lacks = user == null || isAdmin && (knowsAdministrators == false || knowsExtensions == false)
        if (since == null || since > (if (lacks) minOf(2, seconds) else seconds) * 1000L) load()
    }

    @Serializable private data class People(val members: List<JsonElement>? = null)

    /** Reads it now: something was just done that changes it, or the installation refused what it allowed. */
    suspend fun load() {
        asked = SystemClock.elapsedRealtime()
        val turn = ++turns
        val me: Me = try { client.get("/me") } catch (e: Exception) {
            if (turn == turns) asked = null
            if (e is CancellationException) throw e
            if (turn == turns) failure = e.words
            return
        }
        // One that was asked for later knows more.
        if (turn < answered) return
        answered = turn
        failure = null
        user = me.user
        workspaces = me.workspaces.orEmpty()
        invitations = me.invitations.orEmpty()
        baseDomain = me.baseDomain
        door = me.door
        if (isAdmin && knowsAdministrators != true) knowsAdministrators = client.knows("/settings/administrators") ?: knowsAdministrators
        if (isAdmin && knowsExtensions != true) knowsExtensions = client.knows("/extensions") ?: knowsExtensions
        if (workspace?.id != workspaceID) workspaceID = workspace?.id
        val id = workspace?.id ?: run { alone = true; return }
        alone = (attempt { client.get<People>("/workspaces/$id/members") }?.members?.size ?: 1) < 2
    }
}
