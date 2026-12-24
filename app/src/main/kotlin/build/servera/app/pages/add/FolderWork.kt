package build.servera.app.pages.add

import android.content.Context
import android.net.Uri
import androidx.compose.runtime.Composable
import androidx.compose.runtime.Stable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import build.servera.app.model.InstallationHome
import build.servera.app.model.LocalHome
import build.servera.core.APIError
import build.servera.core.Format
import build.servera.core.ServicePlace
import build.servera.core.folder.FolderAnswers
import build.servera.core.folder.FolderPlace
import build.servera.core.folder.FolderProblem
import build.servera.core.folder.PackedFolder
import build.servera.core.folder.PlannedFolder
import build.servera.core.folder.apply
import build.servera.core.folder.folderSays
import build.servera.core.folder.plan
import build.servera.design.Dialog
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.runInterruptible
import kotlinx.coroutines.withContext
import java.io.File

/**
 * A folder on its way online (docs/guides/drop-a-folder.md in the main repository): read, packed, planned by
 * the server, deployed. An installation has one, whatever page it was chosen on.
 */
@Stable
class FolderWork private constructor(private val home: InstallationHome) : AutoCloseable {
    sealed interface Stage {
        /** `done` is how far it is, from 0 to 1. */
        data class Working(val says: String, val done: Double) : Stage
        class Planned(val planned: PlannedFolder, val packed: PackedFolder) : Stage
        /** With a packed folder it can be sent again; without, another folder is what helps. */
        class Failed(val problem: String, val packed: PackedFolder?) : Stage
    }

    var stage by mutableStateOf<Stage>(Stage.Working("Reading it", 0.0))
        private set
    var name by mutableStateOf("")
        private set
    var place = FolderPlace()
        private set
    /** Its dialog is open. */
    var shows by mutableStateOf(false)
        private set

    /** Counts the folders: what still arrives of an earlier one has nothing to say. */
    private var turn = 0
    private var task: Job? = null
    /** The packed folder in hand, and whether a deployment still needs it. */
    private var held: PackedFolder? = null
    private var deploying: PackedFolder? = null

    // Reading

    fun open(context: Context, uri: Uri, tree: Boolean, place: FolderPlace) {
        this.place = place
        name = ""
        begin("Reading it")
        shows = true
        val now = turn
        val room = File(context.cacheDir, "folders")
        task = home.scope.launch {
            try {
                val packed = withContext(Dispatchers.IO) {
                    val node = context.folderNode(uri, tree)
                    val ending = if (tree) null else PackedFolder.ending(node.name)
                    val page = !tree && PackedFolder.isPage(node.name)
                    val called = if (ending != null) node.name.dropLast(ending.length) else if (page) "website" else node.name
                    withContext(Dispatchers.Main) { if (now == turn) name = called }
                    if (!tree && ending == null && !page) throw FolderProblem("${node.name} alone does not run. Choose the folder it belongs to, or a .zip of that.")
                    val job = coroutineContext
                    val going = { job.ensureActive() }
                    // Reading another app's files waits without asking: it is woken when nobody waits any more.
                    runInterruptible { if (ending != null) PackedFolder.archive(node, room, going) else PackedFolder.pack(listOf(node), called, room, going = going) { home.scope.launch { tell(it, now) } } }
                }
                if (now != turn) return@launch packed.close()
                held = packed
                send(packed, now)
            } catch (e: CancellationException) { throw e } catch (e: Exception) { fail(e, null, now) }
        }
    }

    private fun begin(says: String, done: Double = 0.0) {
        task?.cancel()
        turn++
        stage = Stage.Working(says, done)
    }

    private fun tell(step: PackedFolder.Step, then: Int) = when (step) {
        is PackedFolder.Step.Read -> say("Reading ${Format.plural(step.files, "file")}", 0.05, then)
        is PackedFolder.Step.Pack -> say("Packing ${Format.bytes(step.total)}", 0.05 + 0.3 * step.done / maxOf(1, step.total), then)
    }

    /** It only ever goes on: what is told late is not said. */
    private fun say(says: String, done: Double, then: Int) {
        val before = stage as? Stage.Working ?: return
        if (then == turn && done >= before.done) stage = Stage.Working(says, done)
    }

    private fun fail(error: Exception, packed: PackedFolder?, then: Int) {
        if (then != turn) return
        if (packed == null) drop()
        stage = Stage.Failed(folderSays(error), packed)
    }

    /** The packed folder goes as soon as nothing needs it. */
    private fun drop() {
        held?.let { if (it !== deploying) it.close() }
        held = null
    }

    // Planning

    private suspend fun send(packed: PackedFolder, then: Int) {
        val size = Format.bytes(packed.bytes)
        say("Sending $size", 0.35, then)
        try {
            val planned = home.client.plan(packed, place) { sent -> home.scope.launch { say(if (sent < 1) "Sending $size" else "Working out how it runs", 0.35 + sent * 0.6, then) } }
            if (then == turn) stage = Stage.Planned(planned, packed)
        } catch (e: CancellationException) { throw e } catch (e: Exception) { fail(e, packed.takeIf { (e as? APIError)?.status != 422 }, then) }
    }

    /** Sends the folder again that did not arrive. */
    fun again() {
        val packed = (stage as? Stage.Failed)?.packed ?: return
        begin("Sending ${Format.bytes(packed.bytes)}", 0.35)
        val now = turn
        task = home.scope.launch { send(packed, now) }
    }

    // Deploying

    /**
     * Makes it, deploys it and opens it; it fails with what the server says when nothing was made. Who went on
     * to something else meanwhile is told, and stays there.
     */
    suspend fun deploy(answers: FolderAnswers) {
        val (planned, packed) = (stage as? Stage.Planned ?: return).let { it.planned to it.packed }
        val (now, to, called) = Triple(turn, place, name)
        val route = home.route
        val there = route.place
        val waits = { shows && turn == now && route.place == there }
        deploying = packed
        val made = try { home.client.apply(planned, packed, answers, to) } catch (e: CancellationException) { throw e } catch (e: Exception) {
            if (waits()) throw FolderProblem(folderSays(e))
            home.toasts.fail("$called was not deployed: ${folderSays(e)}")
            return
        } finally {
            deploying = null
            if (held !== packed) packed.close()
        }
        // The map has the new services before it is shown, so a page of one opens at once.
        val project = home.model.open(made.project.id)
        if (project.environmentID != made.environment.id) project.wanted = made.environment.id
        coroutineScope { launch { home.model.load() }; launch { project.load() } }
        val app = made.services.filter { it.kind != "database" }.singleOrNull()?.id
        val environment = made.environment.id.takeIf { it != project.opening?.id }
        val go = { route.arrive(made.project.id, environment, app, if (app == null) ServicePlace.Overview else ServicePlace.Deployments, app?.let { made.deployments.firstOrNull { d -> d.serviceId == it }?.id }) }
        if (waits()) { close(); go() }
        else home.toasts.show("${if (to.project == null) made.project.name else called} ${if (made.updated) "is deploying" else "created"}", action = "Open", perform = go)
    }

    /** Its dialog is out of sight: nothing goes on, and nothing of the folder stays on the phone. */
    override fun close() {
        shows = false
        begin("Reading it")
        drop()
    }

    companion object { fun of(home: InstallationHome): FolderWork = home.keep("folder") { FolderWork(home) } }
}

/** The dialog of a folder that was chosen: it stands over whatever page is in view. */
@Composable
fun FolderHost() {
    val work = LocalHome.current.let(FolderWork::of)
    if (work.shows) Dialog(work::close) { FolderDialog(work) }
}
