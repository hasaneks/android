package build.servera.app.pages.logs

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.selection.SelectionContainer
import androidx.compose.foundation.verticalScroll
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawWithContent
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.selected
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.SpanStyle
import androidx.compose.ui.text.buildAnnotatedString
import androidx.compose.ui.text.withStyle
import androidx.compose.ui.unit.dp
import build.servera.app.frame.KeepsSmall
import build.servera.app.frame.WhileSeen
import build.servera.app.model.LocalHome
import build.servera.app.model.ProjectModel
import build.servera.core.Deployment
import build.servera.core.ServicePlace
import build.servera.core.Unread
import build.servera.core.code.Syntax
import build.servera.core.logs.LogClock
import build.servera.core.logs.LogLine
import build.servera.core.logs.LogMessages
import build.servera.core.logs.LogQuery
import build.servera.core.logs.LogRecord
import build.servera.core.logs.LogSource
import build.servera.core.logs.LogText
import build.servera.design.Clipboard
import build.servera.design.CopyButton
import build.servera.design.Corner
import build.servera.design.Icon
import build.servera.design.IconButton
import build.servera.design.Icons
import build.servera.design.Inks
import build.servera.design.LocalPageInsets
import build.servera.design.LocalWide
import build.servera.design.Medium
import build.servera.design.MenuButton
import build.servera.design.MenuItem
import build.servera.design.PageError
import build.servera.design.Semibold
import build.servera.design.Size
import build.servera.design.Skeleton
import build.servera.design.Step
import build.servera.design.Text
import build.servera.design.coloured
import build.servera.design.largeType
import build.servera.design.layoutWider
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.delay

/**
 * All of one line, beside the list it stands in: a pane at a laptop's distance, the whole place where both have
 * no room, a sheet on a phone.
 */
@Composable
fun LogDetailFrame(title: String, /** It stands beside the list, not over it. */ beside: Boolean, close: () -> Unit, actions: @Composable () -> Unit = {}, content: @Composable () -> Unit) {
    val wide = LocalWide.current
    Column(Modifier.fillMaxWidth()) {
        KeepsSmall(1.15f) {
            Row(Modifier.fillMaxWidth().height(56.dp).padding(start = 20.dp, end = 10.dp), Arrangement.spacedBy(2.dp), Alignment.CenterVertically) {
                if (wide && !beside) Box(Modifier.offset(x = (-10).dp)) { IconButton(Icons.ChevronLeft, "Back", onClick = close) }
                Text(title, Step.Body, Semibold, Inks.Fg, Modifier.weight(1f), tabular = true, lines = 1, header = true)
                actions()
                if (beside || !wide) IconButton(Icons.X, "Close", onClick = close)
            }
        }
        val under = if (beside) 0.dp else LocalPageInsets.current.calculateBottomPadding()
        Column(
            Modifier.weight(1f).fillMaxWidth().verticalScroll(rememberScrollState()).padding(PaddingValues(start = 20.dp, end = 20.dp, bottom = 32.dp + under)),
            Arrangement.spacedBy(20.dp),
        ) { content() }
    }
}

/** What was written, in full. */
@Composable
fun LogMessage(text: String) = SelectionContainer { Text(coloured(text, Syntax.Lang.Output), Step.Caption, ink = Inks.Fg, mono = true, modifier = Modifier.fillMaxWidth()) }

/**
 * Something known about the line. Pressing it offers what can be done with it: copy it, or look for others that
 * have the same.
 */
@Composable
fun LogFact(
    name: String, value: String, mono: Boolean = false,
    /** The search that finds others like it; a - before it leaves them out. */
    filter: String? = null, narrow: ((String) -> Unit)? = null, more: Pair<String, () -> Unit>? = null,
) {
    val context = LocalContext.current
    // On a phone a stack or a query has the whole width, under its name.
    val tall = largeType || !LocalWide.current && ('\n' in value || value.length > 60)
    MenuButton("$name, $value", Modifier.fillMaxWidth().layoutWider(10.dp), menu = {
        if (more != null) MenuItem(more.first, onClick = more.second)
        if (filter != null && narrow != null) {
            MenuItem("Show Only These") { narrow(filter) }
            MenuItem("Leave These Out") { narrow("-$filter") }
        }
        MenuItem("Copy") { Clipboard.copy(context, value) }
    }) {
        @Composable fun words(first: Modifier, second: Modifier) {
            Text(name, Step.Caption, ink = Inks.FgMuted, mono = mono, modifier = first)
            Text(value, Step.Caption, ink = Inks.Fg, mono = mono, modifier = second)
        }
        val room = Modifier.fillMaxWidth().padding(horizontal = 10.dp, vertical = 7.dp)
        if (tall) Column(room, Arrangement.spacedBy(4.dp)) { words(Modifier, Modifier) }
        else Row(room, Arrangement.spacedBy(12.dp)) { words(Modifier.width(112.dp), Modifier.weight(1f)) }
    }
}

/** The lines of the same time, short: each leads to its own detail. */
@Composable
fun LogAround(title: String, lines: List<LogLine>, current: Long? = null, open: (Long) -> Unit, action: (@Composable () -> Unit)? = null) {
    Column(Modifier.padding(top = 8.dp), Arrangement.spacedBy(4.dp)) {
        Row(Modifier.fillMaxWidth().heightIn(min = 32.dp), verticalAlignment = Alignment.CenterVertically) {
            Text(title, Step.Body, Semibold, Inks.Fg, Modifier.weight(1f), header = true)
            action?.invoke()
        }
        val subtle = Inks.FgSubtle.color
        val red = Inks.Danger.color
        for (line in lines) {
            val here = line.id == current
            Row(
                Modifier.layoutWider(10.dp).fillMaxWidth().clip(RoundedCornerShape(Corner.Xs.dp)).then(if (here) Modifier.background(Inks.Surface2.color) else Modifier)
                    .drawWithContent { drawContent(); if (line.fails) drawRect(red, Offset(0f, 2.dp.toPx()), androidx.compose.ui.geometry.Size(3.dp.toPx(), size.height - 4.dp.toPx())) }
                    .clickable { open(line.id) }.semantics { selected = here }.heightIn(min = 34.dp).padding(horizontal = 10.dp),
                Arrangement.spacedBy(12.dp), Alignment.CenterVertically,
            ) {
                Text(LogClock.text(line.at), Step.Caption, ink = Inks.FgSubtle, mono = true, lines = 1)
                Text(buildAnnotatedString {
                    append(line.text)
                    withStyle(SpanStyle(subtle)) { for (field in line.fields) append("  ${field.name}=${field.value}") }
                }, Step.Caption, ink = if (here) Inks.Fg else Inks.FgMuted, mono = true, lines = 1, modifier = Modifier.weight(1f))
            }
        }
    }
}

/** How many of its service's messages are shown before and after it, and the lines read to find them. */
private const val EACH = 5
private const val READS = 50

private val levels = mapOf("error" to "Error", "warn" to "Warning", "info" to "Info", "debug" to "Debug")

/** One message: what it says, its fields, where it was written, and what came around it. */
@Composable
fun LineDetail(
    project: ProjectModel, source: LogSource, id: Long,
    /** The message this line is part of, as far as the list has it. */
    listed: List<LogRecord>,
    /** Something here runs more than once. */
    replicas: Boolean, beside: Boolean,
    /** Shows the lines around it: the list beside does not. */
    around: Boolean,
    open: (Long) -> Unit, narrow: (String) -> Unit,
    /** Shows every line of that time in the list. */
    all: (() -> Unit)?, close: () -> Unit,
) {
    var near by remember(source) { mutableStateOf(emptyList<LogRecord>()) }
    var gone by remember(id) { mutableStateOf(false) }
    var failure by remember(id) { mutableStateOf<String?>(null) }
    var turn by remember { mutableIntStateOf(0) }
    var deployments by remember(source) { mutableStateOf(emptyList<Deployment>()) }
    val context = LocalContext.current
    val route = LocalHome.current.route
    val read = remember(near) { LogMessages(near.map { it.line }) }
    val message = remember(near, listed, id) {
        // Among all the lines of its service it is whole; the list may show only those that were searched for.
        val alone = near.indexOfFirst { it.id == id }.takeIf { it >= 0 }?.let { read.message(it).map(near::get) }.orEmpty()
        val found = if (alone.size > listed.size) alone else listed
        if (source.service != null && found.firstOrNull()?.service != source.service) emptyList() else found
    }
    val line = message.firstOrNull()
    val text = remember(message) { message.joinToString("\n") { LogText.plain(it.message) }.trimEnd() }

    val needs = around || listed.isEmpty()
    WhileSeen(source, id, turn, needs) {
        if (!needs) { near = emptyList(); return@WhileSeen }
        while (true) {
            try {
                val lines = source.around(id, READS)
                gone = lines == null && listed.isEmpty()
                near = lines.orEmpty()
                failure = null
                val at = lines?.indexOfFirst { it.id == id } ?: -1
                if (lines == null || at < 0 || lines.size - at > EACH) break
            } catch (e: CancellationException) { throw e } catch (e: Exception) {
                if (near.isEmpty()) failure = Unread.why(e)
                break
            }
            // Of the newest line more is still to come.
            delay(4000)
        }
    }
    LaunchedEffect(line?.service, line?.deployment) {
        val service = line?.service ?: return@LaunchedEffect
        if (line.deployment.isEmpty() || deployments.any { it.id.toString().equals(line.deployment, true) }) return@LaunchedEffect
        deployments = try { project.client.get("/services/$service/deployments", project.query) } catch (e: CancellationException) { throw e } catch (_: Exception) { emptyList() }
    }

    // Each line begins at its top; what is known of its neighbours and deployment stays.
    key(id) {
        LogDetailFrame(line?.let { LogText.exact(it.at) } ?: if (gone) "No longer kept" else "", beside, close, actions = {
            if (line != null) {
                CopyButton(text)
                MenuButton("More", menu = {
                    MenuItem("Copy Link") { Clipboard.copy(context, link(project, source, id)) }
                    MenuItem("Copy as JSON") { Clipboard.copy(context, line.json(text, project.id, project.environmentID).printed()) }
                }) { Box(Modifier.size(Size.Target), Alignment.Center) { Icon(Icons.Ellipsis, ink = Inks.FgMuted) } }
            }
        }) {
            val said = failure
            if (line != null) {
                if (message.size > 1 || line.line.text.isNotEmpty()) LogMessage(if (text.startsWith(" ") && !text.startsWith("  ")) text.drop(1) else text)
                val facts = remember(line) { line.facts }
                if (facts.isNotEmpty()) Column { for (fact in facts) LogFact(fact.name, fact.value, true, if (fact.asked) LogQuery.filter(fact.name, fact.value) else null, narrow) }
                Column {
                    if (source.service == null) LogFact("Service", line.serviceName, filter = LogQuery.filter("service", line.serviceName), narrow = narrow)
                    LogFact("Level", levels[line.level] ?: line.level, filter = "@level:${line.level}", narrow = narrow)
                    if (line.deployment.isNotEmpty()) {
                        // The deployment that wrote it, by what it brought.
                        val found = deployments.firstOrNull { it.id.toString().equals(line.deployment, true) }
                        val service = line.service
                        LogFact("Deployment", found?.title ?: line.deployment.take(8), filter = "@deployment:${line.deployment}", narrow = narrow, more = if (found == null || service == null) null else "Open Deployment" to {
                            close()
                            route.go { (if (it.service != service) it.leavingService().copy(service = service) else it).copy(servicePlace = ServicePlace.Deployments, deployment = found.id) }
                        })
                    }
                    if (replicas && line.replica.isNotEmpty()) LogFact("Replica", LogRecord.replicaName(line.replica), filter = LogQuery.filter("replica", line.replica), narrow = narrow)
                    if (line.stream != "stdout") LogFact("Stream", line.stream, filter = "@stream:${line.stream}", narrow = narrow)
                }
                if (around) {
                    val (firsts, here) = remember(near, id) {
                        val firsts = near.indices.filter(read::begins)
                        // The line it is reached by may be any of the message's.
                        val at = near.indexOfFirst { it.id == id }
                        firsts to firsts.indexOfLast { it <= at }
                    }
                    if (firsts.size > 1 && here >= 0) LogAround(
                        "Before and After", firsts.subList(maxOf(0, here - EACH), minOf(firsts.size, here + EACH + 1)).map { near[it].line }, near[firsts[here]].id, open,
                        all?.let { { Box(Modifier.clickable(onClick = it).heightIn(min = 32.dp), Alignment.Center) { Text("Show All", Step.Caption, Medium, Inks.FgMuted) } } },
                    )
                }
            } else if (said != null && !gone) PageError(said) { turn++ }
            else if (!gone) Column(Modifier.clearAndSetSemantics { contentDescription = "Loading" }, Arrangement.spacedBy(12.dp)) {
                Skeleton()
                Skeleton(220.dp)
                Skeleton(160.dp, modifier = Modifier.padding(top = 12.dp))
                Skeleton(120.dp)
            }
        }
    }
}

/** The line's address in the dashboard, which this app follows as well. */
private fun link(project: ProjectModel, source: LogSource, line: Long): String {
    val items = listOfNotNull(project.environmentID?.let { "env=$it" }, source.service?.let { "service=$it&tab=logs" }, "log=$line")
    return "${project.installation.dashboardURL.trimEnd('/')}/projects/${project.id}${if (source.service == null) "/logs" else ""}?${items.joinToString("&")}"
}
