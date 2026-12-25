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
import build.servera.core.add.MoveEnvironment
import build.servera.core.add.SwitchCommands
import build.servera.core.add.SwitchPlan
import build.servera.core.attempt
import build.servera.core.words
import java.time.Instant
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.delay
import java.util.UUID

/** The move of one project, read again while its map is in view. */
@Stable
class MoveFollow private constructor(val project: ProjectModel) {
    /** `Missing` and `All`: what a command for Dokploy's server is to send. `Command`: the one a switch waits for. */
    enum class Question { Switch, Command, Copy, Missing, All, Back, Finish }

    var migration by mutableStateOf<Migration?>(null)
        private set
    /** What the installation can do with a move from Dokploy; one from before leaves the data, or the domains, to the person. */
    var dokploy by mutableStateOf(MoveCalls.Dokploy())
        private set
    /** A reading that began before a change was made says how things were. */
    private var turn = 0
    var commands by mutableStateOf(SwitchCommands())
        private set
    /** When the switch began that was cancelled here: it notices a moment later. */
    var cancelled by mutableStateOf<Instant?>(null)
        private set
    private val key = "move-open-${project.id}"
    private var shown by mutableStateOf(Store.settings.getBoolean(key, false))
    /** Whether the steps are open, on a wide window; kept for the next time. */
    var open: Boolean
        get() = shown
        set(value) { shown = value; Store.settings.edit { putBoolean(key, value) } }
    private var asked by mutableStateOf<Pair<Question, UUID?>?>(null)
    /** Of one environment: when another comes into view, or that one is deleted, what was asked is no question any more. */
    var asking: Question?
        get() = asked?.takeIf { it.second == project.environmentID }?.first
        set(value) { asked = value?.let { it to project.environmentID } }

    private val calls get() = MoveCalls(project.client, project.id, project.query)
    private fun calls(environment: UUID) = MoveCalls(project.client, project.id, mapOf("environment" to "$environment"))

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
        if (began == turn) take(read)
    }

    /** Each change answers with the whole move. */
    private suspend fun change(calls: MoveCalls = this.calls, work: suspend MoveCalls.() -> Migration) {
        val answer = calls.work()
        turn++
        take(answer)
    }

    private fun take(new: Migration?) {
        migration = new
        commands = commands.after(new)
    }

    /** All databases, or only some. */
    suspend fun copy(only: List<UUID> = emptyList(), token: String? = null) {
        if (only.isEmpty()) change { copy(null, token) }
        for (id in only) change { copy(id, token) }
    }
    /** One for Dokploy's server. The steps wait for it from then on. */
    suspend fun command(services: List<UUID>): MoveCommand = command(calls, services)
    private suspend fun command(calls: MoveCalls, services: List<UUID>?): MoveCommand {
        val made = calls.command(services)
        turn++
        project.begin { attempt { read() } }
        return made
    }
    /** The one that was made here, or another where there is none to show. It goes on when the dialog is closed: else it would be made and never seen. */
    fun showSwitchCommand(env: MoveEnvironment) { if (commands.wants(env)) project.begin { makeSwitchCommand(env) } }
    suspend fun makeSwitchCommand(env: MoveEnvironment) {
        // Another environment may be in view by the time it is made.
        val id = env.environmentId
        commands = commands.asked(env)
        try { commands = commands.made(id, command(calls(id), null))
        } catch (e: CancellationException) { throw e } catch (e: Exception) { commands = commands.failed(id, e.words) }
    }
    /** Ends a switch from Dokploy that waits or copies; it then puts back what it did. */
    suspend fun cancelSwitch(env: MoveEnvironment) {
        // Another environment may be in view by the time it is read.
        val id = env.environmentId
        val began = env.cutover?.startedAt
        // One that has finished meanwhile would be moved back by the same request, and that is asked first.
        read()
        val now = migration?.environments?.firstOrNull { it.environmentId == id }?.cutover
        if (now?.state != "running" || now.startedAt != began) return
        change(calls(id)) { moveBack(null) }
        cancelled = began
    }
    suspend fun moveBack(token: String?) = change { moveBack(token) }
    suspend fun finish() = change { finish() }
    suspend fun plan(): SwitchPlan = calls.plan()
    suspend fun begin(plan: SwitchPlan, pause: Boolean, token: String?, copy: Boolean) {
        project.environmentID?.let { commands = commands.without(it) }
        change { begin(plan, pause, token, copy) }
    }

    companion object { fun of(project: ProjectModel): MoveFollow = project.keep("move") { MoveFollow(project) } }
}

/** Who may do what: a switch also changes DNS through the installation's Cloudflare account. */
class MoveRights(session: Session) {
    val switches = session.isAdmin
    val manages = session.isAdmin || session.isWorkspaceAdmin
}

/** Null when there is nothing in it. */
internal val String.said: String? get() = trim().ifEmpty { null }
