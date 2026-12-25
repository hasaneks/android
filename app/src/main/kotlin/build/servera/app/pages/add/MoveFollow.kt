package build.servera.app.pages.add

import androidx.compose.runtime.Stable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.core.content.edit
import build.servera.app.model.LiveChanges
import build.servera.app.model.ProjectModel
import build.servera.app.model.Session
import build.servera.app.model.Store
import build.servera.core.add.Migration
import build.servera.core.add.MoveCalls
import build.servera.core.add.MoveCommand
import build.servera.core.add.SwitchPlan
import build.servera.core.attempt
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.delay
import java.util.UUID

/** The move of one project, read again while its map is in view. */
@Stable
class MoveFollow private constructor(val project: ProjectModel) {
    /** `Missing` and `All`: what a command for Dokploy's server is to send. */
    enum class Question { Switch, Copy, Missing, All, Back, Finish }

    var migration by mutableStateOf<Migration?>(null)
        private set
    /** What the installation can do with a move from Dokploy; one from before leaves the data, or the domains, to the person. */
    var dokploy by mutableStateOf(MoveCalls.Dokploy())
        private set
    /** A reading that began before a change was made says how things were. */
    private var turn = 0
    private val key = "move-open-${project.id}"
    private var shown by mutableStateOf(Store.settings.getBoolean(key, false))
    /** Whether the steps are open, on a wide window; kept for the next time. */
    var open: Boolean
        get() = shown
        set(value) { shown = value; Store.settings.edit { putBoolean(key, value) } }
    var asking by mutableStateOf<Question?>(null)

    private val calls get() = MoveCalls(project.client, project.id, project.query)

    suspend fun run(live: LiveChanges) {
        while (true) {
            try { read() } catch (e: CancellationException) { throw e } catch (_: Exception) { /* What is known stays. */ }
            if (migration?.environments?.any { it.isBusy } == true) delay(2000) else live.wait(15, project.id)
        }
    }

    private suspend fun read() {
        val began = turn
        val read = calls.read()
        if (read != null) dokploy = calls.dokploy(read, dokploy)
        if (began == turn) migration = read
    }

    /** Each change answers with the whole move. */
    private suspend fun change(work: suspend MoveCalls.() -> Migration) {
        val answer = calls.work()
        turn++
        migration = answer
    }

    /** All databases, or only some. */
    suspend fun copy(only: List<UUID> = emptyList(), token: String? = null) {
        if (only.isEmpty()) change { copy(null, token) }
        for (id in only) change { copy(id, token) }
    }
    /** One for Dokploy's server. The steps wait for it from then on. */
    suspend fun command(services: List<UUID>): MoveCommand {
        val made = calls.command(services)
        turn++
        project.begin { attempt { read() } }
        return made
    }
    suspend fun moveBack(token: String?) = change { moveBack(token) }
    suspend fun finish() = change { finish() }
    suspend fun plan(): SwitchPlan = calls.plan()
    suspend fun begin(plan: SwitchPlan, pause: Boolean, token: String?) = change { begin(plan, pause, token) }

    companion object { fun of(project: ProjectModel): MoveFollow = project.keep("move") { MoveFollow(project) } }
}

/** Who may do what: a switch also changes DNS through the installation's Cloudflare account. */
class MoveRights(session: Session) {
    val switches = session.isAdmin
    val manages = session.isAdmin || session.isWorkspaceAdmin
}

/** Null when there is nothing in it. */
internal val String.said: String? get() = trim().ifEmpty { null }
