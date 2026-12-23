package build.servera.app.pages.servers

import androidx.compose.runtime.Stable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateMapOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.core.content.edit
import build.servera.app.model.InstallationHome
import build.servera.app.model.Store
import build.servera.core.NeedsList
import build.servera.core.Unread
import build.servera.core.attempt
import build.servera.core.servers.ServerCalls
import build.servera.core.servers.ServerContents
import build.servera.core.servers.ServerJoin
import build.servera.core.servers.ServerMoved
import build.servera.core.servers.ServerNode
import build.servera.core.servers.ServersTold
import build.servera.core.servers.ServersUpgrade
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import java.util.UUID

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
    /** Counts what was changed here: an answer that was asked for before it is an old one. */
    private var changes = 0

    val lead: ServerNode? get() = list?.firstOrNull { it.leads }

    /** How many there were tells what to show while they are read the next time. */
    private val countKey = "servers-${home.installation.id}"
    val lastCount: Int get() = maxOf(1, Store.settings.getInt(countKey, 0))

    // Reading

    /** Reads again while a page shows them: closely while something is on its way. */
    suspend fun run() {
        while (true) {
            coroutineScope { launch { load() }; launch { attempt { calls.upgrade() }?.let { upgrade = it } } }
            val moving = upgrade?.nodesRunning == true || list.orEmpty().any { it.joining || !it.online }
            delay(if (moving) 4000 else 10_000)
        }
    }

    suspend fun load() {
        try {
            // Whoever does not administer the installation learns only the names, which are not these.
            val asked = changes
            val fresh = calls.list()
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

    suspend fun moveAway(node: ServerNode): ServerMoved = calls.moveAway(node.id).also { load(); loadContents(node.id) }

    suspend fun add(name: String, behindRouter: Boolean): ServerJoin = calls.add(name, behindRouter).also { load() }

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
    }

    suspend fun freeSpace(node: ServerNode): Double = calls.freeSpace(node.name).also { load(); loadContents(node.id) }
}
