package build.servera.app.pages.database

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.text.selection.SelectionContainer
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.Stable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import build.servera.app.frame.WhileSeen
import build.servera.app.model.LocalHome
import build.servera.app.model.ProjectModel
import build.servera.app.model.ServiceQuestion
import build.servera.app.pages.project.settings.UnreadRow
import build.servera.app.pages.service.does
import build.servera.core.APIError
import build.servera.core.CanvasService
import build.servera.core.Tone
import build.servera.core.Unread
import build.servera.core.backups.BackupReason
import build.servera.core.backups.Clocks
import build.servera.core.database.BackPlan
import build.servera.core.database.DataLoss
import build.servera.core.database.LossWords
import build.servera.core.database.openIn
import build.servera.core.said
import build.servera.core.service.problem
import build.servera.core.words
import build.servera.design.Button
import build.servera.design.CancelButton
import build.servera.design.Dialog
import build.servera.design.DialogFrame
import build.servera.design.DialogSize
import build.servera.design.Dot
import build.servera.design.Inks
import build.servera.design.Kind
import build.servera.design.LocalDismiss
import build.servera.design.LocalWide
import build.servera.design.Medium
import build.servera.design.MenuItem
import build.servera.design.Pane
import build.servera.design.PaneRow
import build.servera.design.RowMenu
import build.servera.design.Scale
import build.servera.design.Size
import build.servera.design.Step
import build.servera.design.Text
import build.servera.design.Toasts
import build.servera.design.WorkButton
import build.servera.design.breaking
import build.servera.design.largeType
import build.servera.design.now
import java.time.Instant
import java.util.UUID
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch

/** What a project knows of lost tables, of the environment in view: a database and the copy of it show the same ones. */
@Stable
class Losses {
    var all by mutableStateOf(emptyList<DataLoss>())
        private set
    /** It was read: until then nobody can say that no table is missing, nor what a copy is for. */
    var known by mutableStateOf(false)
        private set
    /** Why it could not be. */
    var failure by mutableStateOf<String?>(null)
        private set
    /** When it was last read: "yesterday at 14:02" holds from then. */
    var now: Instant by mutableStateOf(Instant.now())
        private set
    private var environment: UUID? = null
    /** An installation from before it looked. */
    private var unknown = false

    /** Work goes on: look again soon. */
    val busy: Boolean get() = all.any { it.busy }

    /** The installation looks for them. */
    val looks: Boolean get() = known && !unknown

    /** Read along with an environment's services: a database's page has them above its address, and later than the page they would push it down. */
    fun begin(project: ProjectModel, scope: CoroutineScope) {
        if (project.environmentID != environment) scope.launch { load(project) }
    }

    /** `changed` hears what was known before and what is now. */
    suspend fun load(project: ProjectModel, changed: (List<DataLoss>, List<DataLoss>) -> Unit = { _, _ -> }) {
        val asked = project.environmentID
        if (asked != environment) { all = emptyList(); known = unknown; failure = null; environment = asked }
        if (unknown) return
        try {
            val fresh: List<DataLoss> = project.client.get("/projects/${project.id}/losses", project.query)
            if (asked != environment) return
            now = Instant.now()
            known = true
            failure = null
            val before = all
            all = fresh
            changed(before, fresh)
        } catch (e: CancellationException) { throw e
        } catch (e: Exception) {
            if (e is APIError && e.status == 404) { unknown = true; known = true; failure = null } else if (!known && asked == environment) failure = Unread.why(e)
        }
    }

    /** Shows what the server answered to a press, before the next reading. */
    fun put(loss: DataLoss) { all = all.map { if (it.id == loss.id) loss else it } }
}

val ProjectModel.losses: Losses get() = keep("losses") { Losses() }

/**
 * On a Postgres database whose tables disappeared: one line that says so, with the way back (ADR 0107). First they
 * are opened in a copy, then brought back from it.
 */
@Composable
fun LostTables(project: ProjectModel, item: CanvasService) {
    val losses = project.losses
    WatchLosses(project, item)
    val open = losses.all.openIn(item.id)
    val failure = losses.failure
    if (failure != null || open.isNotEmpty()) Pane {
        if (failure != null) UnreadRow("Whether tables are missing", failure) { losses.load(project) }
        for (loss in open) key(loss.id) { LossRow(project, loss) }
    }
}

/**
 * Follows what became of lost tables while the page of a database is in view, and says once how what was watched
 * ended: its row changes, or leaves without a word. The copy's own page shows it by itself.
 */
@Composable
private fun WatchLosses(project: ProjectModel, item: CanvasService) {
    val home = LocalHome.current
    val losses = project.losses
    // What was so before the page came into view is no news.
    var watched by remember(item.id, project.environmentID) { mutableStateOf(false) }
    // The note that offers to delete the copy, for as long as this page is there to ask.
    var offered by remember { mutableStateOf<Toasts.Note?>(null) }
    fun tell(before: List<DataLoss>, now: List<DataLoss>) {
        for (l in now) {
            if (l.serviceId != item.id) continue
            val was = before.firstOrNull { it.id == l.id } ?: continue
            val copy = l.copy?.serviceId
            if (was.copy?.state == "preparing" && l.copy?.state == "ready" && copy != null) {
                home.scope.launch { project.loadServices() }
                home.toasts.show(if (l.one) "It is open again in a copy" else "The tables are open again in a copy", news = true, action = "Open the Copy") { home.route.openService(copy) }
            }
            if (was.bringBack?.state == "running" && l.bringBack?.state == "done") {
                val detail = l.bringBack?.detail.orEmpty()
                val done = if (home.session.isWorkspaceAdmin) copy else null
                offered = home.toasts.show(
                    l.backIn + if (detail.isEmpty()) "" else ". $detail", lasts = 20_000, news = true, action = if (done == null) null else "Delete the Copy…",
                    perform = done?.let { { home.route.asking = ServiceQuestion(ServiceQuestion.Kind.Delete, project.id, it) } },
                )
            }
        }
    }
    WhileSeen(item.id, project.environmentID, losses.busy) {
        while (true) {
            losses.load(project) { before, now -> if (watched) tell(before, now); watched = true }
            if (losses.busy) delay(2000) else home.live.wait(15, project.id)
        }
    }
    DisposableEffect(Unit) { onDispose { offered?.let(home.toasts::remove) } }
}

/** One loss, on the database's page and, without its dot, on the copy's. */
@Composable
fun LossRow(project: ProjectModel, loss: DataLoss, onCopy: Boolean = false) {
    val home = LocalHome.current
    val large = largeType
    var asking by remember { mutableStateOf(false) }
    val words = remember(loss, project.losses.now, onCopy) { LossWords.of(loss, project.losses.now, onCopy) }
    suspend fun act(what: String) {
        try {
            // The copy's name says its time as this row does. An installation that names it itself ignores it.
            val body = if (what == "reopen") mapOf("name" to Clocks.restoredName(loss.service, loss.happenedAt)) else emptyMap()
            project.losses.put(project.client.call("POST", "/losses/${loss.id}/$what", body = body))
            home.scope.launch { home.model.loadNeeds() }
        } catch (e: CancellationException) { throw e
        } catch (e: Exception) {
            // What the row says may be from before.
            home.scope.launch { project.losses.load(project) }
            throw e
        }
    }
    val next: (@Composable () -> Unit)? = if (words.step == null || !home.session.isWorkspaceAdmin) null else { {
        val back = words.step == LossWords.Step.Back
        val title = if (back) "Bring ${loss.them} Back…" else "Open ${loss.them} Again"
        if (back && !words.busy) Button(title, scale = Scale.Small) { asking = true } else WorkButton(title, scale = Scale.Small, goesOn = words.busy) { act("reopen") }
    } }
    val more: (@Composable () -> Unit)? = if (onCopy || words.busy || !home.session.deploys(project)) null else { { LossMenu(loss, ::act) } }
    val dot: (@Composable () -> Unit)? = if (onCopy) null else { { Dot(if (words.busy) Tone.Warning else Tone.Danger) } }
    // Too much to say beside a button on a phone: it goes under the words, in line with them. Very large type has no room for the menu either.
    val under = if (next != null) !LocalWide.current || large else more != null && large
    Column(Modifier.fillMaxWidth().heightIn(min = Size.Row).padding(horizontal = 20.dp, vertical = 10.dp), Arrangement.spacedBy(8.dp, Alignment.CenterVertically)) {
        Row(Modifier.fillMaxWidth(), Arrangement.spacedBy(16.dp), Alignment.CenterVertically) {
            dot?.invoke()
            SelectionContainer(Modifier.weight(1f)) {
                Column(Modifier.semantics(mergeDescendants = true) {}, Arrangement.spacedBy(2.dp)) {
                    Text(words.title.breaking, Step.Body, Medium, Inks.Fg, Modifier.semantics { contentDescription = words.title })
                    // On the copy, what is so is plain.
                    if (!onCopy || words.busy || words.failed) {
                        if (words.note.isNotEmpty()) Text(words.note, Step.Caption, ink = if (words.failed) Inks.Danger else Inks.FgMuted)
                        words.problem?.let { Text(it, Step.Caption, ink = Inks.Warning) }
                    }
                }
            }
            if (!under) { next?.invoke(); more?.invoke() }
        }
        if (under) Row(Modifier.fillMaxWidth().padding(start = if (onCopy) 0.dp else 24.dp), verticalAlignment = Alignment.CenterVertically) {
            next?.invoke()
            Spacer(Modifier.weight(1f))
            more?.invoke()
        }
    }
    if (asking) Dialog({ asking = false }, DialogSize.Small) { BringBackDialog(project, loss) { act("bring-back") } }
}

@Composable
private fun LossMenu(loss: DataLoss, act: suspend (String) -> Unit) {
    val home = LocalHome.current
    var dismissing by remember { mutableStateOf(false) }
    fun dismiss() {
        if (dismissing) return
        dismissing = true
        home.does {
            try {
                act("dismiss")
                val undo = home.session.isWorkspaceAdmin && loss.copy == null
                home.toasts.show(
                    "Not a loss. ${loss.title}", Tone.Neutral, action = if (undo) "Open ${loss.them} Again" else null,
                    perform = if (undo) ({ home.does { act("reopen") } }) else null,
                )
            } finally { dismissing = false }
        }
    }
    RowMenu("More for ${loss.title}") {
        val copy = loss.copy?.takeIf { it.state == "ready" }?.serviceId
        if (copy != null) MenuItem("Open the Copy") { home.route.openService(copy) }
        MenuItem("Not a Loss", enabled = !dismissing) { dismiss() }
    }
}

private const val MOST = 5

/** What bringing them back would do, read from both databases, before it is done. */
@Composable
private fun BringBackDialog(project: ProjectModel, loss: DataLoss, bring: suspend () -> Unit) {
    var plan by remember { mutableStateOf<BackPlan?>(null) }
    var failure by remember { mutableStateOf<String?>(null) }
    val dismiss = LocalDismiss.current
    suspend fun look() {
        try {
            plan = project.client.get("/losses/${loss.id}/bring-back")
            failure = null
        } catch (e: CancellationException) { throw e
        } catch (e: Exception) { plan = null; failure = (e as? APIError)?.said?.let { BackupReason.sentence(it) } ?: e.words }
    }
    LaunchedEffect(Unit) { look() }
    val now = plan
    val action = "Bring ${loss.them} Back"
    val left = now?.tables.orEmpty().filter { it.action == "skip" }
    DialogFrame(
        if (loss.one) "Bring It Back into ${loss.service}?" else "Bring the Tables Back into ${loss.service}?", failure ?: now?.words(loss.service) ?: "Looking at both databases…",
        actions = listOf({ CancelButton() }, {
            if (failure != null || now?.problem != null) WorkButton("Look Again", Kind.Primary) { look() }
            else WorkButton(action, Kind.Primary, goesOn = now == null) {
                owner(if (loss.one) "Bring it back into ${loss.service}" else "Bring the tables back into ${loss.service}")
                bring()
                dismiss()
            }
        }),
        content = if (now == null || left.isEmpty()) null else { {
            Pane {
                for (table in left.take(MOST)) LeftAlone(now.name(table), table.why)
                if (left.size > MOST) PaneRow("${left.size - MOST} more", value = "Left alone")
            }
        } },
    )
}

/** A table that stays as it is. Its name is read to its end: another one may begin the same way. */
@Composable
private fun LeftAlone(name: String, why: String?) {
    val under = !LocalWide.current || largeType
    val value: @Composable () -> Unit = { Text("Left alone", Step.Body, ink = Inks.FgMuted) }
    Row(Modifier.fillMaxWidth().heightIn(min = Size.Row).padding(horizontal = 20.dp, vertical = 10.dp).semantics(mergeDescendants = true) {}, Arrangement.spacedBy(16.dp), Alignment.CenterVertically) {
        Column(Modifier.weight(1f), Arrangement.spacedBy(2.dp)) {
            Text(name.breaking, Step.Body, Medium, Inks.Fg, Modifier.semantics { contentDescription = name })
            if (under) value()
            if (why != null) Text(why, Step.Caption, ink = Inks.FgMuted)
        }
        if (!under) value()
    }
}
