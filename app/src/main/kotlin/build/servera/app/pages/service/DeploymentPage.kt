package build.servera.app.pages.service

import androidx.activity.compose.BackHandler
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.animation.core.LinearEasing
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.rememberInfiniteTransition
import androidx.compose.animation.core.tween
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.text.selection.SelectionContainer
import androidx.compose.foundation.verticalScroll
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.Stable
import androidx.compose.runtime.State
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.drawscope.rotate
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.input.key.KeyEventType
import androidx.compose.ui.input.key.isCtrlPressed
import androidx.compose.ui.input.key.isMetaPressed
import androidx.compose.ui.input.key.key
import androidx.compose.ui.input.key.onPreviewKeyEvent
import androidx.compose.ui.input.key.type
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.role
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.LinkAnnotation
import androidx.compose.ui.text.SpanStyle
import androidx.compose.ui.text.TextLinkStyles
import androidx.compose.ui.text.buildAnnotatedString
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.withLink
import androidx.compose.ui.text.withStyle
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.max
import androidx.compose.ui.unit.min
import build.servera.app.entrance.Field
import build.servera.app.frame.NotHere
import build.servera.app.frame.Sharing
import build.servera.app.frame.WhileSeen
import build.servera.app.frame.browse
import build.servera.app.model.InstallationHome
import build.servera.app.model.LocalHome
import build.servera.app.model.ProjectModel
import build.servera.app.model.client
import build.servera.core.CanvasService
import build.servera.core.Deployment
import build.servera.core.DeploymentStatus
import build.servera.core.Format
import build.servera.core.JSONValue
import build.servera.core.ServicePlace
import build.servera.core.Tone
import build.servera.core.attempt
import build.servera.core.backups.write
import build.servera.core.code.Syntax
import build.servera.core.primary
import build.servera.core.service.DeployProblem
import build.servera.core.service.DeploySetting
import build.servera.core.service.DeployStep
import build.servera.core.service.againLabel
import build.servera.core.service.aside
import build.servera.core.service.branch
import build.servera.core.service.byWhom
import build.servera.core.service.canGoAnyway
import build.servera.core.service.checksURL
import build.servera.core.service.commitURL
import build.servera.core.service.isPast
import build.servera.core.service.leakNames
import build.servera.core.service.meantPublic
import build.servera.core.service.problem
import build.servera.core.service.reach
import build.servera.core.service.runningSince
import build.servera.core.service.settings
import build.servera.core.service.shownSecrets
import build.servera.core.service.steps
import build.servera.core.service.stopwatch
import build.servera.core.service.title
import build.servera.core.service.waitsFor
import build.servera.core.service.word
import build.servera.core.word
import build.servera.design.Button
import build.servera.design.Clipboard
import build.servera.design.Dialog
import build.servera.design.DialogFrame
import build.servera.design.DrawnCheck
import build.servera.design.EmptyRow
import build.servera.design.EmptyState
import build.servera.design.Field
import build.servera.design.Icon
import build.servera.design.IconButton
import build.servera.design.Icons
import build.servera.design.Inks
import build.servera.design.LocalPageInsets
import build.servera.design.LocalTight
import build.servera.design.LocalWide
import build.servera.design.LogJump
import build.servera.design.LogView
import build.servera.design.Medium
import build.servera.design.MenuItem
import build.servera.design.MenuSection
import build.servera.design.Motion
import build.servera.design.PageError
import build.servera.design.Pane
import build.servera.design.PaneRow
import build.servera.design.Scale
import build.servera.design.Semibold
import build.servera.design.Size
import build.servera.design.Skeleton
import build.servera.design.Step
import build.servera.design.Text
import build.servera.design.WorkButton
import build.servera.design.dot
import build.servera.design.largeType
import build.servera.design.now
import build.servera.design.path
import build.servera.design.stillMotion
import java.io.Writer
import java.time.Duration
import java.util.UUID
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

/** One deployment, a step closer: how it is, how it got there, and its log. */
@Composable
fun DeploymentPage(project: ProjectModel, item: CanvasService, deployment: UUID) {
    val home = LocalHome.current
    val route = home.route
    val stream = remember(deployment) { DeploymentStream(project.client, deployment) }
    WhileSeen(stream, stream.tries) { if (!stream.ended) stream.open() }
    // Its stream ends with it; what happens to it after (replaced, stopped) shows in the service.
    LaunchedEffect(item.deployment?.id, item.deployment?.status) { if (stream.deployment != null) stream.refresh() }
    val d = stream.deployment
    if (d != null) return Read(project, item, stream, d)
    val insets = LocalPageInsets.current
    Column(Modifier.fillMaxSize().background(Inks.Bg.color).padding(top = insets.calculateTopPadding())) {
        if (LocalWide.current && !LocalTight.current) IconButton(Icons.ChevronLeft, "Back", modifier = Modifier.padding(start = 14.dp, top = 16.dp)) { route.farther() }
        val failure = stream.failure
        Box(Modifier.fillMaxSize(), Alignment.Center) {
            if (stream.missing) NotHere({ it.copy(deployment = null) }) { EmptyState("This deployment is not here", "It may have been deleted.") { Button("All Deployments") { route.settle { it.copy(deployment = null) } } } }
            else if (failure != null) PageError(failure, "This deployment could not be read") { stream.again() }
        }
    }
}

/** What the page's parts share. */
@Stable
private class Looking(val project: ProjectModel, val item: CanvasService, val stream: DeploymentStream, val d: Deployment, val home: InstallationHome, val ask: (Deployment) -> Unit) {
    val deploys = home.session.deploys(project)
    val problem = d.problem
    val word = d.word(item)
    /** It was held back and can still go live as it is. */
    val anyway = d.canGoAnyway(listOfNotNull(item.deployment, item.next))
    /** It is what the service has now: the one that serves, or the last there was. */
    val newest = item.deployment?.let { now -> if (now.runs) d.runs else now.id == d.id } ?: false
    private val Deployment.runs get() = status == DeploymentStatus.Active || status == DeploymentStatus.Crashed

    /** The one thing to do next, by how it is; everything else waits in the menu. */
    val next: DeployAct? = when {
        d.inProgress -> DeployAct.Cancel
        // What failed or was held back has its buttons beside the reason.
        d.status == DeploymentStatus.Active || problem != null -> null
        d.isPast(item) -> DeployAct.PutBack
        else -> DeployAct.Redeploy
    }
    val address: String? = if (d.status == DeploymentStatus.Active) item.domains.orEmpty().primary?.let { project.installation.url(it.shown) } else null
    /** What has a button of its own, beside the state or beside the reason. */
    val beside: DeployAct? = next ?: if (problem == null) null else if (!anyway) DeployAct.Redeploy else if (d.meantPublic.isEmpty()) DeployAct.Anyway else null

    /** The one a press here began takes its place. */
    fun began(started: Deployment) = home.route.go { it.copy(deployment = started.id) }

    suspend fun act(act: DeployAct) {
        if (act == DeployAct.PutBack && item.pending > 0) return ask(d)
        project.act(act, d, item)?.let(::began)
        stream.refresh()
    }
}

/** How wide its sentences run. */
private val MEASURE = 680.dp

@Composable
private fun Read(project: ProjectModel, item: CanvasService, stream: DeploymentStream, d: Deployment) {
    val home = LocalHome.current
    val wide = LocalWide.current
    val context = LocalContext.current
    val people = rememberPeople(project)
    var searching by remember(d.id) { mutableStateOf(false) }
    var query by remember(d.id) { mutableStateOf("") }
    /** The step whose first line was asked for. */
    var jump by remember(d.id) { mutableStateOf<LogJump?>(null) }
    var asking by remember { mutableStateOf<Deployment?>(null) }
    var settings by remember { mutableStateOf(false) }
    var today by remember { mutableStateOf<JSONValue?>(null) }
    /** The list it is in, once read: the one it puts back is told by its title. */
    var known by remember(d.id) { mutableStateOf(emptyList<Deployment>()) }
    val look = remember(project, item, stream, d) { Looking(project, item, stream, d, home) { asking = it } }
    val steps = remember(d, stream.lines) { d.steps(stream.lines) }
    val title = remember(d, known, people.name(d)) { d.title(people.name(d), known) }
    val file = "${item.service.slug ?: item.service.name}-${d.shortSHA ?: d.id.toString().take(8)}.txt"
    val write = { out: Writer -> stream.lines.forEach { out.write("${it.ts} ${it.line}\n") } }
    val save = rememberLauncherForActivityResult(ActivityResultContracts.CreateDocument("text/plain")) { uri ->
        if (uri != null) home.does { withContext(Dispatchers.IO) { context.contentResolver.openOutputStream(uri, "wt")!!.bufferedWriter().use(write) } }
    }
    LaunchedEffect(d.triggeredBy) { people.load(listOf(d)) }
    LaunchedEffect(item.pending) { today = attempt { project.client.get<JSONValue>("/services/${item.id}/config", project.query) } }
    LaunchedEffect(d.source?.putBack) {
        if (d.source?.putBack != null && known.isEmpty()) known = attempt { project.client.get<List<Deployment>>("/services/${item.id}/deployments", project.query + ("limit" to "100")) }.orEmpty()
    }
    PutBackQuestion(project, item, asking, { asking = null }, look::began)
    if (settings) Dialog({ settings = false }) { SettingsUsed(remember(d, today) { d.settings(today) }, d.config ?: JSONValue.Null) }

    val menu: @Composable ColumnScope.() -> Unit = {
        DeploymentItems(project, item, d, look.newest, look.anyway, look.beside, { asking = it }, look::began)
        MenuSection {
            MenuItem("Search Log", enabled = stream.lines.isNotEmpty()) { searching = true }
            MenuItem("Download Log", enabled = stream.lines.isNotEmpty()) { save.launch(file) }
            MenuItem("Share Log", enabled = stream.lines.isNotEmpty()) { home.does { Sharing.text(context, file, write) } }
            MenuItem("Settings Used…") { settings = true }
        }
    }
    val inset = if (wide) 60.dp else 20.dp
    val insets = LocalPageInsets.current
    BoxWithConstraints(Modifier.fillMaxSize().background(Inks.Bg.color).padding(top = insets.calculateTopPadding()).imePadding().onPreviewKeyEvent { press ->
        // Ctrl or ⌘ with F, on a keyboard of its own.
        val finds = press.key == Key.F && (press.isCtrlPressed || press.isMetaPressed) && stream.lines.isNotEmpty()
        if (finds && press.type == KeyEventType.KeyDown) searching = true
        finds
    }) {
        val height = maxHeight
        val page = rememberScrollState()
        val scope = rememberCoroutineScope()
        val shows = { if (page.maxValue > 0) scope.launch { page.animateScrollTo(page.maxValue) } }
        @Composable fun tools() = Row(Modifier.fillMaxWidth().padding(start = inset, end = if (wide) 24.dp else 20.dp, bottom = 8.dp), Arrangement.spacedBy(16.dp)) {
            if (!searching || wide) DeploymentSteps(steps, Modifier.weight(1f)) { query = ""; jump = LogJump(it.toLong()); shows() }
            if (searching) {
                BackHandler { searching = false; query = "" }
                Row(if (wide) Modifier.width(340.dp) else Modifier.fillMaxWidth(), Arrangement.spacedBy(4.dp), Alignment.CenterVertically) {
                    Field("Search log", query, { query = it }, "Search log", focusesFirst = true, modifier = Modifier.weight(1f))
                    IconButton(Icons.X, "Close Search") { searching = false; query = "" }
                }
            }
        }
        if (largeType) {
            // Words this large leave no room for a part that scrolls: the page scrolls as a whole, down to its log.
            LaunchedEffect(searching) { if (searching) page.animateScrollTo(page.maxValue) }
            Column(Modifier.fillMaxSize().verticalScroll(page)) {
                Bar(look, title, people.name(d), menu)
                Head(look, steps, people.name(d))
                tools()
                Log(stream, d, query, inset, jump, if (stream.lines.isEmpty()) Modifier else Modifier.height(height * 0.75f))
            }
        } else Column(Modifier.fillMaxSize()) {
            Bar(look, title, people.name(d), menu)
            // The words of a failure can be many; the log keeps its half of the page.
            Box(Modifier.heightIn(max = maxOf(120.dp, height * 0.5f)).verticalScroll(rememberScrollState())) { Head(look, steps, people.name(d)) }
            tools()
            Log(stream, d, query, inset, jump, Modifier.weight(1f))
        }
    }
}

// What was deployed

@Composable
private fun Bar(look: Looking, title: String, person: String?, menu: @Composable ColumnScope.() -> Unit) {
    val wide = LocalWide.current
    val tight = LocalTight.current
    Row(
        Modifier.fillMaxWidth().padding(start = if (tight) 60.dp else if (wide) 14.dp else 20.dp, end = if (wide) 24.dp else 20.dp, top = if (wide) 20.dp else 12.dp, bottom = if (wide) 8.dp else 12.dp),
        Arrangement.spacedBy(6.dp), if (wide) Alignment.CenterVertically else Alignment.Top,
    ) {
        // In a small window the bar has the way back, and the title stands over what is under it.
        if (wide && !tight) IconButton(Icons.ChevronLeft, "Back") { look.home.route.farther() }
        Column(Modifier.weight(1f).padding(end = 12.dp), Arrangement.spacedBy(2.dp)) {
            Text(title, Step.Subtitle, Semibold, Inks.Fg, lines = if (wide) 1 else 2, header = true)
            if (wide && !look.d.inProgress) Facts(look.d, person)
        }
        if (wide) Main(look)
        MoreButton("deployment-menu", menu)
    }
}

/** Who deployed it, from where, and when: once it is over. While it runs its clock says when, and its title what. */
@Composable
private fun Facts(d: Deployment, person: String?, modifier: Modifier = Modifier) {
    val wide = LocalWide.current
    val context = LocalContext.current
    val now = now(Duration.ofSeconds(30))
    val sha = d.shortSHA?.ifEmpty { null }
    val url = d.commitURL
    val parts = listOfNotNull(d.byWhom(person), d.branch.takeIf { wide })
    val text = buildAnnotatedString {
        append(parts.joinToString(" · "))
        if (sha != null) {
            if (parts.isNotEmpty()) append(" · ")
            val mono = SpanStyle(fontFamily = FontFamily.Monospace)
            if (url != null) withLink(LinkAnnotation.Clickable("commit", TextLinkStyles(mono)) { context.browse(url) }) { append(sha) } else withStyle(mono) { append(sha) }
        }
        append((if (parts.isEmpty() && sha == null) "" else " · ") + Format.ago(d.createdAt, now))
    }
    Text(text, if (wide) Step.Caption else Step.Body, ink = Inks.FgMuted, lines = if (largeType) Int.MAX_VALUE else if (wide) 1 else 2, modifier = modifier)
}

@Composable
private fun Main(look: Looking) {
    val context = LocalContext.current
    val address = look.address
    val next = look.next
    if (address != null) return Button("Open", icon = Icons.ArrowUpRight) { context.browse(address) }
    if (next == null || !look.deploys) return
    // A press can put the opposite in its own place, Cancel where Redeploy was: the second half of a double click is not meant for that one.
    key(next) {
        val ready = rememberReady()
        WorkButton(when (next) { DeployAct.Cancel -> "Cancel"; DeployAct.PutBack -> "Put This One Back"; else -> look.d.againLabel(look.item) }) { if (ready.value) look.act(next) }
    }
}

/** Whether a button has been there long enough for a press to be meant for it. */
@Composable
private fun rememberReady(): State<Boolean> = produceState(false) { delay(600); value = true }

// How it is

/** Its ring and its word, or what went wrong with it. */
@Composable
private fun Head(look: Looking, steps: List<DeployStep>, person: String?) {
    val d = look.d
    val problem = look.problem
    val wide = LocalWide.current
    Row(Modifier.fillMaxWidth().padding(start = if (wide) 20.dp else 16.dp, end = if (wide) 24.dp else 20.dp, top = if (wide) 12.dp else 4.dp, bottom = 14.dp), Arrangement.spacedBy(12.dp)) {
        Box(Modifier.height(36.dp), Alignment.Center) { StateRing(problem?.tone ?: look.word.tone, look.word.busy, d.reach(steps)) }
        Column(Modifier.widthIn(max = 880.dp).weight(1f)) {
            Box(Modifier.heightIn(min = 36.dp), Alignment.CenterStart) {
                if (wide || problem != null) FirstFit(Modifier, { StateWords(look, true) }, { StateWords(look, false) })
                // On a phone what else its word leaves open goes under it, and the button under both as a last way.
                else FirstFit(Modifier.fillMaxWidth(), {
                    Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) { StateWords(look, true); Spacer(Modifier.weight(1f).widthIn(min = 12.dp)); Main(look) }
                }, {
                    Row(Modifier.fillMaxWidth()) { StateWords(look, false); Spacer(Modifier.weight(1f).widthIn(min = 12.dp)); Main(look) }
                }, { Column(Modifier.fillMaxWidth(), Arrangement.spacedBy(12.dp)) { StateWords(look, false); Main(look) } })
            }
            d.waitsFor?.let { Text(it, Step.Lead, ink = Inks.FgMuted, tabular = true, modifier = Modifier.padding(top = 4.dp)) }
            if (problem != null) {
                val served = look.anyway && look.item.deployment?.status == DeploymentStatus.Active
                SelectionContainer {
                    Column {
                        problem.detail?.let { Text(it + if (served) " Visitors still have the version before." else "", Step.Lead, ink = Inks.Fg, modifier = Modifier.widthIn(max = MEASURE).padding(top = 4.dp)) }
                        problem.line?.let { Text(it, Step.Caption, mono = true, ink = Inks.Fg, modifier = Modifier.padding(top = 8.dp)) }
                    }
                }
                Mend(look, problem)
            }
            Exposed(look)
            if (!wide && !d.inProgress) Facts(d, person, Modifier.padding(top = 8.dp))
        }
    }
}

@Composable
private fun StateWords(look: Looking, beside: Boolean) {
    val busy = look.word.busy
    val now = now(Duration.ofSeconds(if (busy) 1 else 30), look.d.runningSince)
    val aside = if (busy) stopwatch(look.d.runningSince, now) else look.d.aside.takeIf { look.problem == null || look.d.status == DeploymentStatus.Crashed }
    val modifier = Modifier.semantics(mergeDescendants = true) {}.testTag("deployment-state")
    @Composable fun title() = Text(look.problem?.title ?: look.word.label, Step.Heading, Semibold, Inks.Fg)
    @Composable fun rest() { if (aside != null) Text(aside, Step.Lead, ink = Inks.FgMuted, tabular = true, lines = if (busy) 1 else 2) }
    if (beside) Row(modifier, Arrangement.spacedBy(12.dp), Alignment.CenterVertically) { title(); rest() } else Column(modifier, Arrangement.spacedBy(2.dp)) { title(); rest() }
}

/** The way to what mends it, then another try. A key that may be public has one button; the rest is in the menu. */
@Composable
private fun Mend(look: Looking, problem: DeployProblem) = FlowRow(Modifier.padding(top = 10.dp), Arrangement.spacedBy(8.dp)) {
    val d = look.d
    val ready = rememberReady()
    problem.fix?.let { FixButton(it, look.item, look.project, d.checksURL, look::began) }
    // What a running one printed is in the service's log, not in its deployment's.
    if (d.status == DeploymentStatus.Crashed) Button("View Logs") { look.home.route.openService(look.item.id, ServicePlace.Logs) }
    if (look.deploys) when {
        !look.anyway -> WorkButton(if (d.status == DeploymentStatus.Skipped) "Deploy Anyway" else "Redeploy") { if (ready.value) look.act(DeployAct.Redeploy) }
        d.meantPublic.isEmpty() -> WorkButton("Deploy Anyway") { if (ready.value) look.act(DeployAct.Anyway) }
        else -> Publish(look, d.meantPublic, d)
    }
}

@Composable
private fun Publish(look: Looking, names: List<String>, held: Deployment?) =
    WorkButton("${if (names.size > 1) "They’re" else "It’s"} Meant to Be Public") { look.project.publish(names, look.item, held, look.home)?.let(look::began) }

/** What everybody can read of the version that serves. */
@Composable
private fun Exposed(look: Looking) {
    val d = look.d
    if (d.shownSecrets(emptyList()).isEmpty()) return
    /** The variables that are meant to be public, once read: until then nothing is said of a secret. */
    var meant by remember(d.id) { mutableStateOf<List<String>?>(null) }
    /** They could not be read, as by a viewer: then the server's own sentence says what everybody can read. */
    var unread by remember(d.id) { mutableStateOf(false) }
    LaunchedEffect(d.id, look.project.namesAsked.intValue) {
        try { meant = look.project.publicVariables(look.item.id).orEmpty() } catch (e: CancellationException) { throw e } catch (_: Exception) { unread = true }
    }
    @Composable fun said(text: String) = SelectionContainer { Text(text, Step.Lead, ink = Inks.Warning, modifier = Modifier.widthIn(max = MEASURE).padding(top = 4.dp)) }
    val names = meant
    if (names != null) {
        val leaks = d.shownSecrets(names)
        for (leak in leaks) said(if (leak.name == ".git") "The source code can be read in /.git." else "${leak.name} can be read in ${leak.path}.")
        val all = leakNames(leaks)
        if (look.deploys && all.size in 1..2 && ".git" !in all) Box(Modifier.padding(top = 10.dp)) { Publish(look, all, null) }
    } else if (unread) look.item.attention.orEmpty().firstOrNull { it.kind == "secret" && it.target.equals(d.id.toString(), ignoreCase = true) }?.detail?.let { said(it) }
}

/**
 * How a deployment is, in one sign: the amber light that goes around its card on the map goes around here;
 * live closes the ring in green and draws the check; a failure stops where it was and turns red, and what was
 * held back stops there in amber. `reach`: how far around it is; null while there is no end in sight.
 */
@Composable
private fun StateRing(tone: Tone, busy: Boolean, reach: Double?) {
    // The check draws itself for whoever saw it happen, not each time an old deployment is opened.
    val seen = remember { busy }
    val still = stillMotion
    val light = busy && reach == null
    val turn = if (light && !still) rememberInfiniteTransition(label = "ring").animateFloat(0f, 360f, infiniteRepeatable(tween(1800, easing = LinearEasing)), "turn") else null
    val end by animateFloatAsState((reach ?: 0.0).toFloat(), Motion.travel(), label = "reach")
    val border = Inks.Border.color
    val amber = Inks.Warning.color
    val ink = tone.dot.color
    Box(Modifier.size(28.dp).clearAndSetSemantics {}, Alignment.Center) {
        Canvas(Modifier.size(26.dp)) {
            val line = Stroke(2.dp.toPx(), cap = StrokeCap.Round)
            drawCircle(border, style = line)
            if (turn != null) rotate(turn.value) {
                drawCircle(Brush.sweepGradient(0f to amber.copy(alpha = 0f), 0.3f to amber, 0.45f to amber.copy(alpha = 0f), 1f to amber.copy(alpha = 0f)), style = line)
            } else if (light) drawArc(amber, -90f, 108f, false, style = line)
            if (end > 0) drawArc(ink, -90f, 360 * end, false, style = line)
        }
        if (tone == Tone.Success) { if (seen) DrawnCheck(16.dp, Inks.Success) else Icon(Icons.Check, 15.dp, Inks.Success) }
    }
}

/** The steps and how long each took. A press brings the step's first line to the top. */
@Composable
private fun DeploymentSteps(steps: List<DeployStep>, modifier: Modifier, show: (Int) -> Unit) {
    // The times come all at once when it is over: one after the other they would push the steps to come aside.
    val over = steps.none { it.state == DeployStep.State.Now || it.state == DeployStep.State.Later }
    FlowRow(modifier.offset(x = (-10).dp).semantics { contentDescription = "Steps" }) {
        for (step in steps) Row(
            Modifier.clickable(null, null, step.seq != null, role = Role.Button) { step.seq?.let(show) }.heightIn(min = Size.Target).padding(horizontal = 10.dp),
            Arrangement.spacedBy(6.dp), Alignment.CenterVertically,
        ) {
            Text(step.label, Step.Body, Medium, when (step.state) {
                DeployStep.State.Done -> Inks.Fg
                DeployStep.State.Now, DeployStep.State.Held -> Inks.Warning
                DeployStep.State.Later -> Inks.FgSubtle
                DeployStep.State.Failed -> Inks.Danger
                DeployStep.State.Stopped -> Inks.FgMuted
            })
            val took = step.took
            if (over && took != null && took >= 0.1) Text(Format.duration(took), Step.Body, ink = Inks.FgMuted, tabular = true)
        }
    }
}

// Its log

@Composable
private fun Log(stream: DeploymentStream, d: Deployment, query: String, inset: Dp, jump: LogJump?, modifier: Modifier) {
    val needle = query.trim()
    val lines = remember(stream.shown, needle) { if (needle.isEmpty()) stream.shown else stream.shown.filter { it.text.contains(needle, ignoreCase = true) } }
    when {
        lines.isNotEmpty() -> LogView(lines, modifier.fillMaxWidth(), grows = true, words = if (needle.isEmpty()) emptyList() else listOf(needle), inset = inset, dated = false, jump = jump)
        stream.lines.isNotEmpty() -> Text("No lines match “$needle”.", Step.Body, ink = Inks.FgMuted, modifier = Modifier.padding(start = inset, top = 12.dp))
        stream.failure != null -> Row(Modifier.padding(start = inset), Arrangement.spacedBy(12.dp), Alignment.CenterVertically) {
            Text("The log could not be read", Step.Body, ink = Inks.FgMuted)
            Button("Try Again", scale = Scale.Small) { stream.again() }
        }
        !stream.ended && d.buildStartedAt != null -> Column(Modifier.padding(start = inset, top = 12.dp).clearAndSetSemantics { contentDescription = "Loading" }, Arrangement.spacedBy(11.dp)) {
            for (width in listOf(256, 320, 208, 300, 288)) Skeleton(width.dp, 9.dp)
        }
    }
}

/** The settings a deployment ran with, and what each is now where that differs: what putting it back would change. */
@Composable
private fun SettingsUsed(rows: List<DeploySetting>, config: JSONValue) {
    val context = LocalContext.current
    DialogFrame("Settings Used", actions = listOf({ WorkButton("Copy as JSON", done = "Copied") { Clipboard.copy(context, config.prettyPrinted) } })) {
        Pane {
            if (rows.isEmpty()) EmptyRow("Everything is automatic")
            for (row in rows) PaneRow(row.name, note = row.now?.let { "Now $it" }, value = row.value, lang = row.lang.takeIf { it != Syntax.Lang.Text })
        }
    }
}
