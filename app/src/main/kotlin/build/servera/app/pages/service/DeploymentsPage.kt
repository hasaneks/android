package build.servera.app.pages.service

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.runtime.Composable
import androidx.compose.runtime.Stable
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.SpanStyle
import androidx.compose.ui.text.buildAnnotatedString
import androidx.compose.ui.text.withStyle
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.max
import androidx.compose.ui.unit.min
import build.servera.app.frame.WhileSeen
import build.servera.app.model.LocalHome
import build.servera.app.model.ProjectModel
import build.servera.app.model.client
import build.servera.core.CanvasService
import build.servera.core.Deployment
import build.servera.core.DeploymentChanges
import build.servera.core.DeploymentStatus
import build.servera.core.Format
import build.servera.core.ServicePlace
import build.servera.core.Tone
import build.servera.core.Word
import build.servera.core.Words
import build.servera.core.hasSource
import build.servera.core.held
import build.servera.core.service.brokenNow
import build.servera.core.service.canGoAnyway
import build.servera.core.service.problem
import build.servera.core.service.reason
import build.servera.core.service.runningSince
import build.servera.core.service.stopwatch
import build.servera.core.service.title
import build.servera.core.service.waitsFor
import build.servera.core.service.who
import build.servera.core.service.word
import build.servera.core.word
import build.servera.core.words
import build.servera.design.Button
import build.servera.design.Corner
import build.servera.design.Dot
import build.servera.design.EmptyRow
import build.servera.design.Ground
import build.servera.design.Hairline
import build.servera.design.Inks
import build.servera.design.Kind
import build.servera.design.Loaded
import build.servera.design.LocalGround
import build.servera.design.LocalWide
import build.servera.design.Medium
import build.servera.design.MenuPopup
import build.servera.design.On
import build.servera.design.Page
import build.servera.design.PageWidth
import build.servera.design.Pane
import build.servera.design.PaneRow
import build.servera.design.RowMenu
import build.servera.design.Refreshes
import build.servera.design.Scale
import build.servera.design.Size
import build.servera.design.SkeletonRows
import build.servera.design.Step
import build.servera.design.Text
import build.servera.design.WorkButton
import build.servera.design.ink
import build.servera.design.largeType
import build.servera.design.now
import build.servera.design.pagePadding
import build.servera.design.pressRow
import java.time.Duration
import java.time.Instant
import java.util.UUID
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch

/** How many are read at first and again every few seconds, and how many more come with each press. */
private const val FIRST = 30
private const val PAGE = 100

/** Every deployment of a service, newest first, as its page reads them. */
@Stable
private class DeploymentList(val project: ProjectModel, val service: UUID, val people: DeployPeople) {
    var list by mutableStateOf<List<Deployment>?>(null)
        private set
    /** The ones before the newest thirty, a page at a time, once someone asks for them. */
    private var older by mutableStateOf(emptyList<Deployment>())
    var hasOlder by mutableStateOf(true)
        private set
    var readsOlder by mutableStateOf(false)
        private set
    var olderFailure by mutableStateOf<String?>(null)
        private set
    var failure by mutableStateOf<String?>(null)
        private set
    val rows: List<Deployment>? by derivedStateOf { list?.let { list -> val known = list.map { it.id }.toSet(); list + older.filter { it.id !in known } } }
    val moves: Boolean get() = list.orEmpty().any { it.inProgress }

    private suspend fun read(vararg query: Pair<String, String>): List<Deployment> = project.client.get("/services/$service/deployments", project.query + query)

    private fun keep(more: List<Deployment>) { older = (older + more).distinctBy { it.id }.sortedByDescending { it.createdAt } }

    suspend fun load() {
        try {
            val answer = read("limit" to "$FIRST")
            // What the newest push out of their page still has its place while older ones stand under it.
            if (older.isNotEmpty()) list?.let { list -> keep(list.filter { d -> answer.none { it.id == d.id } }) }
            list = answer
            failure = null
            people.load(answer)
        } catch (e: CancellationException) { throw e } catch (e: Exception) { if (list == null) failure = e.words }
    }

    suspend fun loadOlder() {
        val last = rows?.lastOrNull() ?: return
        if (readsOlder) return
        readsOlder = true
        try {
            val more = read("limit" to "$PAGE", "before" to last.id.toString())
            olderFailure = null
            // An installation that knows no "before" gives the newest again.
            val known = rows.orEmpty().map { it.id }.toSet()
            hasOlder = more.size == PAGE && more.any { it.id !in known }
            keep(more)
            people.load(more)
        } catch (e: CancellationException) { throw e } catch (e: Exception) { olderFailure = e.words } finally { readsOlder = false }
    }

    /** On the screen at once, before the list is read again. */
    fun begin(started: Deployment) {
        val list = list ?: return
        if (list.any { it.id == started.id }) return
        // The same code again: its title does not turn from a commit into "Redeploy" a moment later.
        this.list = listOf(if (started.changes == null && started.trigger in setOf("redeploy", "rollback")) started.copy(changes = DeploymentChanges()) else started) + list
    }
}

/** Every deployment of the service, newest first: what was deployed, and when. */
@Composable
fun DeploymentsPage(project: ProjectModel, item: CanvasService) {
    val home = LocalHome.current
    val people = rememberPeople(project)
    val model = remember(item.id, project.environmentID) { DeploymentList(project, item.id, people) }
    var asking by remember { mutableStateOf<Deployment?>(null) }
    val scroll = rememberLazyListState()
    val scope = rememberCoroutineScope()
    // What begins to move is looked at soon, not once the wait of a quiet list is over.
    WhileSeen(model, model.moves) { while (true) { model.load(); home.live.wait(if (model.moves) 2 else 10, project.id, busy = model.moves) } }
    PutBackQuestion(project, item, asking, { asking = null }, model::begin)

    val rows = model.rows
    if (rows == null) return Refreshes(model::load) { Page { Loaded(rows, model.failure, model::load, { SkeletonRows(5) }) {} } }
    if (rows.isEmpty()) return Refreshes(model::load) { Page { Pane { NoDeployments(project, item, model::begin) } } }

    val lead = rows.firstOrNull { it.status == DeploymentStatus.Active || it.status == DeploymentStatus.Crashed } ?: rows.first()
    // The same image or commit again, by another person or in another way: that tells the rows apart.
    // By who it was, not by their name, which may still be on its way.
    val several = remember(rows) {
        rows.groupBy { it.title(it.triggeredBy?.toString(), rows) }.values.filter { same -> same.map { it.who(it.triggeredBy?.toString()) }.distinct().size > 1 }.flatten().map { it.id }.toSet()
    }
    val last = remember(rows) { rows.brokenNow }
    // Once its change was put back, a failure is past without another deployment.
    val broken = last?.id?.takeIf { last.status == DeploymentStatus.Skipped || item.condition.now == "down" || item.condition.lastFailed == true }
    val now = now(Duration.ofSeconds(if (model.moves) 1 else 30), rows.firstOrNull { it.inProgress }?.runningSince)
    val began: (Deployment) -> Unit = { model.begin(it); scope.launch { scroll.animateScrollToItem(0) } }
    val ground = LocalGround.current.withPane
    val foot = model.olderFailure != null || model.hasOlder && rows.size >= FIRST
    Refreshes({ model.load() }) {
        LazyColumn(Modifier.fillMaxSize(), scroll, pagePadding(), horizontalAlignment = Alignment.CenterHorizontally) {
            itemsIndexed(rows, key = { _, it -> it.id }) { i, d ->
                Piece(i == 0, i == rows.lastIndex && !foot, ground, Modifier.animateItem()) {
                    val person = people.name(d)
                    DeploymentRow(project, item, d, d.title(person, rows), if (d.id in several) d.who(person) else null, d.id == broken, now, d.id == lead.id, d.canGoAnyway(rows), { asking = it }, began)
                }
            }
            if (foot) item(key = "older") {
                Piece(false, true, ground) {
                    val failure = model.olderFailure
                    if (failure != null) PaneRow("Older deployments", note = failure, tone = Tone.Danger) { WorkButton("Try Again", scale = Scale.Small) { model.loadOlder() } }
                    else OlderRow("Show Older", !model.readsOlder) { scope.launch { model.loadOlder() } }
                }
            }
        }
    }
}

/** One row of a pane that is too long to be drawn at once: the first and the last have its corners, and a hairline parts it from the one before. */
@Composable
private fun Piece(first: Boolean, last: Boolean, ground: Ground, modifier: Modifier = Modifier, content: @Composable () -> Unit) {
    val top = if (first) Corner.Card.dp else 0.dp
    val end = if (last) Corner.Card.dp else 0.dp
    Column(modifier.widthIn(max = PageWidth.Column.width!!).fillMaxWidth().clip(RoundedCornerShape(top, top, end, end)).background(Inks.Pane.color)) {
        On(ground) { if (!first) Hairline(); content() }
    }
}

@Composable
private fun NoDeployments(project: ProjectModel, item: CanvasService, began: (Deployment) -> Unit) {
    val home = LocalHome.current
    val deploys = home.session.deploys(project)
    if (item.hasSource) EmptyRow("Not deployed yet") { if (deploys) WorkButton("Deploy", Kind.Primary, Scale.Small) { project.act(DeployAct.Latest, null, item)?.let(began) } }
    else EmptyRow("Nothing to deploy yet") { if (deploys) Button("Choose Source", Kind.Primary, Scale.Small) { home.route.openService(item.id, ServicePlace.Settings, "source") } }
}

/**
 * One deployment in one line: a dot where it is not simply past, what was deployed, and when. A second line
 * says why it failed, or who, where another row reads the same. `broken`: it failed or was held back, and
 * nothing has mended that yet.
 */
@Composable
private fun DeploymentRow(
    project: ProjectModel, item: CanvasService, d: Deployment, title: String, who: String?, broken: Boolean, now: Instant, newest: Boolean, anyway: Boolean,
    ask: (Deployment) -> Unit, began: (Deployment) -> Unit,
) {
    val route = LocalHome.current.route
    val wide = LocalWide.current
    val problem = remember(d) { d.problem }
    val word = d.word(item)
    var menu by remember { mutableStateOf(false) }
    val items: @Composable ColumnScope.() -> Unit = { DeploymentItems(project, item, d, newest, anyway, ask = ask, began = began) }
    Row(Modifier.testTag("deployment"), verticalAlignment = Alignment.CenterVertically) {
        Row(
            Modifier.weight(1f).pressRow(onLong = { menu = true }) { route.openDeployment(d.id) }.semantics(mergeDescendants = true) {}
                .heightIn(min = Size.Row).padding(start = 20.dp, end = 12.dp, top = 10.dp, bottom = 10.dp),
            Arrangement.spacedBy(16.dp), Alignment.CenterVertically,
        ) {
            // The place of the dot stays where there is none, so that the titles stand in one line.
            when {
                d.status == DeploymentStatus.Active -> Dot(Tone.Success)
                d.inProgress -> Dot(Tone.Warning, busy = true)
                broken && problem != null -> Dot(problem.tone, label = if (problem.held) problem.title else "Failed")
                else -> NoDot()
            }
            Column(Modifier.weight(1f), Arrangement.spacedBy(2.dp)) {
                Text(title, Step.Body, Medium, Inks.Fg, lines = if (largeType) 5 else if (wide) 1 else 2)
                if (!wide) When(d, word, problem != null, now, Step.Caption)
                // Why it failed, what it waits for, or else who made it.
                val reason = d.reason
                val waits = d.waitsFor
                when {
                    reason != null -> Text(reason, Step.Caption, ink = if (broken) (problem?.tone ?: Tone.Danger).ink else Inks.FgMuted)
                    waits != null -> Text(waits, Step.Caption, ink = Inks.FgMuted, tabular = true)
                    who != null && (wide || who != "Deployed") -> Text(who, Step.Caption, ink = Inks.FgMuted)
                }
            }
            if (wide) When(d, word, problem != null, now, Step.Body)
        }
        Box(Modifier.padding(end = 10.dp)) {
            RowMenu("More for $title", menu = items)
            MenuPopup(menu, { menu = false }, items)
        }
    }
}

/** "Live · 48 min ago", "Building · 0:42": when, after its word where the word says something. */
@Composable
private fun When(d: Deployment, word: Word, failed: Boolean, now: Instant, step: Step) {
    if (word.busy) return Text("${word.label} · ${stopwatch(d.runningSince, now)}", step, ink = Inks.Warning, tabular = true, lines = 1)
    val ago = Format.ago(d.createdAt, now)
    val fg = Inks.Fg.color
    val says = when {
        d.status == DeploymentStatus.Active -> buildAnnotatedString { withStyle(SpanStyle(fg)) { append(word.label) }; append(" · $ago") }
        !failed && (d.status == DeploymentStatus.Cancelled || d.status == DeploymentStatus.Skipped) || word == Words.service("stopped") -> AnnotatedString("${word.label} · $ago")
        else -> AnnotatedString(ago)
    }
    Text(says, step, ink = Inks.FgMuted, tabular = true, lines = 1)
}
