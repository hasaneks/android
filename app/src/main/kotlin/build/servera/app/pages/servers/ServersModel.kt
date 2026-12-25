package build.servera.app.pages.servers

import androidx.compose.runtime.Stable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateMapOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.core.content.edit
import build.servera.app.model.InstallationHome
import build.servera.app.model.Store
import build.servera.core.APIError
import build.servera.core.NeedsList
import build.servera.core.Unread
import build.servera.core.attempt
import build.servera.core.servers.HomeCheck
import build.servera.core.servers.NodeNames
import build.servera.core.servers.ServerCalls
import build.servera.core.servers.ServerContents
import build.servera.core.servers.ServerJoin
import build.servera.core.servers.ServerMoved
import build.servera.core.servers.ServerNode
import build.servera.core.servers.ServersTold
import build.servera.core.servers.ServersUpgrade
import build.servera.core.servers.SystemHome
import build.servera.core.settings.Identity
import java.io.IOException
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.TimeoutCancellationException
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import java.util.UUID
import kotlinx.coroutines.withTimeout

/**
 * The servers of an installation, and what is done with them. One for all its pages, so that a page opened
 * again shows at once what it knew.
 */
@Stable
class ServersModel private constructor(home: InstallationHome) {
    companion object { fun of(home: InstallationHome): ServersModel = home.keep("servers") { ServersModel(home) } }

    val calls = ServerCalls(home.client)
    var list by mutableStateOf<List<ServerNode>?>(null)
        private set
    var failure by mutableStateOf<String?>(null)
        private set
    var upgrade by mutableStateOf<ServersUpgrade?>(null)
        private set
    val contents = mutableStateMapOf<UUID, ServerContents>()
    /** Why what runs on a server could not be read, while there is nothing to show. */
    val contentsFailure = mutableStateMapOf<UUID, String>()
    /** Where Servera itself runs; what it said last stands while it does not answer. */
    var home by mutableStateOf<SystemHome?>(null)
        private set
    /** False for an installation from before it could move, null until it has said so. */
    var movesHome by mutableStateOf<Boolean?>(null)
        private set
    /** Servera moves and does not answer now, as while it changes over. */
    var homeAway by mutableStateOf(false)
        private set
    /** The names that lead to a server, once they were asked for: none where that could not be said. */
    val names = mutableStateMapOf<UUID, NodeNames>()
    /** Those whose names were asked for, whatever came of it. */
    val namesAsked = mutableStateMapOf<UUID, Unit>()
    /** Counts the questions where Servera runs: only the last one's answer is of now. */
    private var homeAsks = 0
    /** Counts what was changed here: an answer that was asked for before it is an old one. */
    private var changes = 0

    val lead: ServerNode? get() = list?.firstOrNull { it.leads }

    /** How many there were tells what to show while they are read the next time. */
    private val countKey = "servers-${home.installation.id}"
    val lastCount: Int get() = maxOf(1, Store.settings.getInt(countKey, 0))

    // Reading

    /** Reads again while a page shows them: closely while something is on its way. */
    suspend fun run() = coroutineScope { launch { runHome() }; runList() }

    private suspend fun runList() {
        while (true) {
            coroutineScope { launch { load() }; launch { attempt { calls.upgrade() }?.let { upgrade = it } } }
            val moving = upgrade?.nodesRunning == true || list.orEmpty().any { it.joining || !it.online }
            delay(if (moving) 4000 else 10_000)
        }
    }

    private suspend fun runHome() {
        while (true) {
            loadHome()
            // A move that begins meanwhile is not waited for.
            var waited = 0
            while (waited < (home?.pause ?: if (movesHome == false) 60 else 10)) { delay(1000); waited++ }
        }
    }

    suspend fun loadHome() {
        val asked = ++homeAsks
        val moving = home?.moving == true
        // Followed through its own move: whatever stands in its place answers now, or nobody, and it is on its way.
        fun silent() { if (asked == homeAsks && moving) homeAway = true }
        try {
            val fresh = withTimeout(if (moving) 5000 else 15_000) { calls.home() }
            if (asked != homeAsks) return
            home = fresh
            homeAway = false
            movesHome = true
            if (moving && !fresh.moving) load()
        } catch (_: TimeoutCancellationException) { silent() } catch (e: CancellationException) { throw e } catch (e: Exception) {
            if (e !is APIError && Unread.isOffline()) return
            if (moving) silent() else if (asked == homeAsks && (e as? APIError)?.status == 404) { home = null; movesHome = false }
        }
    }

    suspend fun loadNames(id: UUID) {
        try { names[id] = calls.names(id) } catch (e: CancellationException) { throw e } catch (e: Exception) {
            // One of before does not look, and there is nothing to say about it.
            if ((e as? APIError)?.status == 404) names[id] = NodeNames()
        }
        namesAsked[id] = Unit
    }

    suspend fun load() {
        try {
            // Whoever does not administer the installation learns only the names, which are not these.
            val asked = changes
            val fresh = calls.list()
            if (asked != changes) return
            // For whom a server builds is said only of a build server: it is read again before its page shows it.
            for (node in fresh) if (node.builds && node.id in contents && list?.any { it.id == node.id && !it.builds } == true) loadContents(node.id)
            if (asked != changes) return
            list = fresh
            failure = null
            if (Store.settings.getInt(countKey, 0) != fresh.size) Store.settings.edit { putInt(countKey, fresh.size) }
        } catch (e: CancellationException) { throw e } catch (e: Exception) { if (list == null) failure = Unread.why(e) }
    }

    suspend fun loadContents(id: UUID) {
        try {
            contents[id] = calls.contents(id)
            contentsFailure -= id
        } catch (e: CancellationException) { throw e } catch (e: Exception) { if (id !in contents) contentsFailure[id] = Unread.why(e) }
    }

    /** There is a newer Servera for it, or the one that leads has one already. */
    fun behind(node: ServerNode): Boolean {
        val upgrade = upgrade
        return upgrade != null && !node.joining && (upgrade.available == true || lead?.let { it.version != node.version } == true)
    }

    fun told(needs: NeedsList?) = ServersTold(needs?.rows.orEmpty(), upgrade?.takeIf { it.nodesRunning == true }?.nodesCurrent)

    // Changing

    suspend fun take(node: ServerNode, new: Boolean) { calls.take(node.id, new); load() }

    /** Makes it a build server, or an ordinary one again. */
    suspend fun build(node: ServerNode, on: Boolean) { calls.build(node.id, on); load() }

    suspend fun moveAway(node: ServerNode): ServerMoved = calls.moveAway(node.id).also { load(); loadContents(node.id) }

    /**
     * Moves everything on a server to another one, its data with it. False where the installation is of before that:
     * there only what keeps no data moves (`moveAway`).
     */
    suspend fun empty(node: ServerNode, to: ServerNode): Boolean {
        try { calls.empty(node.id, to.id) } catch (e: APIError) {
            if (e.status != 404 || movesHome == true) throw e
            movesHome = false
            return false
        }
        load()
        loadContents(node.id)
        return true
    }

    suspend fun stopEmptying(node: ServerNode) { try { calls.stopEmptying(node.id) } finally { loadContents(node.id) } }

    suspend fun checkHome(node: ServerNode): HomeCheck = calls.checkHome(node.id)

    suspend fun moveHome(node: ServerNode, identity: Identity) {
        // Only the answer may be lost: then the next look tells.
        val started = try { calls.moveHome(node.id, identity) } catch (e: APIError) { throw e } catch (e: IOException) {
            loadHome()
            if (home?.move?.let { it.runs && it.toId == node.id } == true) return
            throw e
        }
        // It is under way, whatever becomes of the next look: from here on it is followed closely.
        home = (home ?: SystemHome(started.fromId, started.fromName)).copy(move = started)
        loadHome()
    }

    suspend fun cancelHomeMove() { try { calls.cancelHomeMove() } finally { loadHome() } }

    suspend fun deleteHomeCopy(node: ServerNode) { calls.deleteHomeCopy(node.id); loadHome() }

    suspend fun pointNames(node: ServerNode) { names[node.id] = calls.pointNames(node.id) }

    suspend fun add(name: String, behindRouter: Boolean = false, address: String? = null): ServerJoin = calls.add(name, behindRouter, address).also { load() }

    suspend fun newCommand(node: ServerNode): ServerJoin {
        val join = calls.newCommand(node.id)
        // It has lost its connection, whatever was read before: the command waits for it to come back.
        changes++
        list = list?.map { if (it.id == node.id) it.copy(online = false) else it }
        return join
    }

    /** `leave` goes away from its page before its row leaves the list. */
    suspend fun remove(node: ServerNode, leave: () -> Unit) {
        calls.remove(node.id)
        leave()
        changes++
        list = list?.filter { it.id != node.id }
        contents -= node.id
        names -= node.id
        namesAsked -= node.id
    }

    suspend fun freeSpace(node: ServerNode): Double = calls.freeSpace(node.name).also { load(); loadContents(node.id) }
}
