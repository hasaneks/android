package build.servera.app.pages.service

import androidx.compose.animation.AnimatedVisibility
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.text.selection.SelectionContainer
import androidx.compose.foundation.verticalScroll
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.input.key.KeyEventType
import androidx.compose.ui.input.key.isCtrlPressed
import androidx.compose.ui.input.key.isMetaPressed
import androidx.compose.ui.input.key.key
import androidx.compose.ui.input.key.onPreviewKeyEvent
import androidx.compose.ui.input.key.type
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.onClick
import androidx.compose.ui.semantics.selected
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.LinkAnnotation
import androidx.compose.ui.text.SpanStyle
import androidx.compose.ui.text.TextLinkStyles
import androidx.compose.ui.text.buildAnnotatedString
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.style.TextDecoration
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.min
import build.servera.app.entrance.Field
import build.servera.app.model.LocalHome
import build.servera.app.model.ProjectModel
import build.servera.app.model.client
import build.servera.app.pages.code.FnDesk
import build.servera.core.Answer
import build.servera.core.CanvasService
import build.servera.core.Deployment
import build.servera.core.DeploymentStatus
import build.servera.core.Format
import build.servera.core.attempt
import build.servera.core.backups.at
import build.servera.core.code.CodePlace
import build.servera.core.code.CodePlaces
import build.servera.core.code.FnAnswer
import build.servera.core.code.FnPretty
import build.servera.core.code.Syntax
import build.servera.core.service.stopwatch
import build.servera.core.words
import build.servera.design.Button
import build.servera.design.Field
import build.servera.design.Icon
import build.servera.design.IconButton
import build.servera.design.Icons
import build.servera.design.Inks
import build.servera.design.Kind
import build.servera.design.LocalWide
import build.servera.design.Medium
import build.servera.design.MenuButton
import build.servera.design.MenuItem
import build.servera.design.PaneColumn
import build.servera.design.Scale
import build.servera.design.Semibold
import build.servera.design.Size
import build.servera.design.Step
import build.servera.design.Text
import build.servera.design.TextArea
import build.servera.design.WorkButton
import build.servera.design.asSentence
import build.servera.design.coloured
import build.servera.design.now
import build.servera.design.path
import java.time.Duration
import java.time.Instant
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch
import kotlinx.serialization.Serializable

private val METHODS = listOf("GET", "POST", "PUT", "PATCH", "DELETE")

/** A request that was sent, and what came back. */
private data class Sent(
    val at: Instant = Instant.now(),
    /** There were changes in the editor that are not deployed. */
    val edited: Boolean,
    /** Nothing of it was running, so the request starts it first. */
    val idle: Boolean,
    /** The log is read from here on: the last line that was there before. */
    val after: String? = null,
    /** Where the log ended is known; otherwise nothing can be told apart, and none is shown. */
    val logs: Boolean = false,
    val answeredAt: Instant? = null, val answer: FnAnswer? = null, val error: String? = null,
)

@Serializable private data class TestLine(val id: String, val level: String? = null, val message: String = "")
@Serializable private class TestPage(val entries: List<TestLine> = emptyList(), val newest: String? = null, val hasMore: Boolean? = null)

/**
 * Sends one request to the running function, without a domain, and shows what it answered and what it printed
 * for it (ADR 0067). It stands beside the code; where there is no room for both, it `covers` it. `onPlace`
 * leads to a line of the code.
 */
@Composable
internal fun CodeTest(
    project: ProjectModel, item: CanvasService, desk: FnDesk, flight: Deployment?, edited: Boolean, files: List<String>, covers: Boolean, onPlace: (CodePlace) -> Unit, modifier: Modifier = Modifier, close: () -> Unit,
) {
    val wide = LocalWide.current
    val home = LocalHome.current
    var sent by remember { mutableStateOf<Sent?>(null) }
    /** The answer before stays in its place until the next one is there. */
    var last by remember { mutableStateOf<Sent?>(null) }
    /** It was asked for while a deployment was on its way: the answer is to be the new code's. */
    var waits by remember { mutableStateOf(false) }
    var lines by remember { mutableStateOf(emptyList<TestLine>()) }
    var more by remember { mutableStateOf(false) }
    val running = item.deployment?.status == DeploymentStatus.Active
    val up = flight?.inProgress == true
    val pending = sent != null && sent?.answeredAt == null
    val busy = waits || pending
    val id = item.id.toString()
    val logs = "/projects/${project.id}/logs"

    fun send() {
        val request = desk.request
        var now = Sent(edited = edited, idle = item.condition.now == "idle")
        sent = now
        // The function runs to its end, also when nobody looks any more.
        home.saving.launch {
            attempt { project.client.get<TestPage>(logs, project.query + mapOf("from" to "15m", "services" to id, "limit" to "1")) }?.let { now = now.copy(after = it.newest, logs = true) }
            now = try { now.copy(answer = project.client.call("POST", "/services/$id/invoke", request.sent, project.query)) } catch (e: CancellationException) { throw e } catch (e: Exception) { now.copy(error = e.words) }
            now = now.copy(answeredAt = Instant.now())
            sent = now
            last = now
        }
    }
    fun go() { if (!busy) { if (up) waits = true else if (running) send() } }
    LaunchedEffect(flight?.status) { if (waits && !up) { waits = false; if (flight?.status == DeploymentStatus.Active) send() } }

    // The function's log since the request. A line reaches the store about half a second after it was printed, on
    // a busy server later.
    LaunchedEffect(sent?.at, sent?.answeredAt) {
        val now = sent ?: return@LaunchedEffect
        val answered = now.answeredAt ?: return@LaunchedEffect
        lines = emptyList()
        more = false
        if (!now.logs) return@LaunchedEffect
        val query = project.query + mapOf("from" to "15m", "services" to id, "limit" to "200") + (now.after?.let { mapOf("after" to it) } ?: emptyMap())
        while (true) {
            val past = Duration.between(answered, Instant.now()).toMillis()
            if (past > 20_000) break
            attempt { project.client.get<TestPage>(logs, query) }?.let { page -> if (page.entries != lines) { lines = page.entries; more = page.hasMore == true } }
            delay(if (past < 4000) 400 else 2000)
        }
    }

    val side = if (covers && wide) 32.dp else 20.dp
    val inside: @Composable ColumnScope.() -> Unit = {
        if (covers) Row(Modifier.fillMaxWidth().padding(start = if (wide) 14.dp else 20.dp, end = 12.dp, top = if (wide) 12.dp else 20.dp, bottom = 12.dp), Arrangement.spacedBy(6.dp), Alignment.CenterVertically) {
            if (wide) IconButton(Icons.ChevronLeft, "Back", onClick = close)
            Text("Test", if (wide) Step.Subtitle else Step.Title, Semibold, Inks.Fg, Modifier.weight(1f), header = true)
            if (!wide) IconButton(Icons.X, "Close", 20.dp, onClick = close)
        } else Row(Modifier.fillMaxWidth().height(56.dp).padding(start = 20.dp, end = 10.dp), verticalAlignment = Alignment.CenterVertically) {
            Text("Test", Step.Body, Semibold, Inks.Fg, Modifier.weight(1f), header = true)
            IconButton(Icons.X, "Close", onClick = close)
        }
        Ask(desk, busy, running || up, Modifier.padding(horizontal = side), ::go)
        Column(Modifier.weight(1f, fill = covers).fillMaxWidth().verticalScroll(rememberScrollState()).padding(horizontal = side).padding(bottom = if (covers) 32.dp else 20.dp)) {
            val now = sent
            if (waits || !(running || up) && now == null) Text(if (waits) "Waiting for the deployment" else "${item.service.name} is not running", Step.Body, ink = Inks.FgMuted, modifier = Modifier.padding(top = 20.dp))
            else if (now != null) {
                val gone = if (!pending) 0.0 else Duration.between(now.at, now(Duration.ofMillis(500), now.at)).toMillis() / 1000.0
                if (gone >= 1) Text("${if (now.idle) "Starting" else "Waiting"} ${stopwatch(gone)}", Step.Body, ink = Inks.FgMuted, tabular = true, modifier = Modifier.padding(top = 20.dp))
                else (if (pending) last else now)?.let { Answer(it, if (pending) emptyList() else lines, more, files, onPlace, Modifier.alpha(if (pending) 0.5f else 1f)) }
            }
        }    }
    if (covers) Column(modifier, content = inside) else PaneColumn(modifier, content = inside)

}

/** The request, in one field, as an address is. */
@Composable
private fun Ask(desk: FnDesk, busy: Boolean, can: Boolean, modifier: Modifier, go: () -> Unit) = Column(
    modifier.onPreviewKeyEvent { press -> if (press.type == KeyEventType.KeyDown && press.key == Key.Enter && (press.isCtrlPressed || press.isMetaPressed)) { go(); true } else false }, Arrangement.spacedBy(8.dp),
) {
    val request = desk.request
    Field(
        "Path", request.path, { desk.request = desk.request.copy(path = it) }, "/", mono = true, keyboard = KeyboardType.Uri, action = ImeAction.Send, modifier = Modifier.testTag("test-path"), submit = go,
        lead = {
            MenuButton("Method: ${request.method}", menu = { for (method in METHODS) MenuItem(method, checked = method == request.method) { desk.request = desk.request.copy(method = method) } }) {
                Row(Modifier.heightIn(min = Size.Target), Arrangement.spacedBy(4.dp), Alignment.CenterVertically) {
                    Text(request.method, Step.Caption, Medium, Inks.Fg)
                    Icon(Icons.ChevronDown, 14.dp, Inks.FgMuted)
                }
            }
        },
        trail = { WorkButton("Send", Kind.Primary, Scale.Small, goesOn = busy, enabled = can, modifier = Modifier.testTag("test-send")) { go() } },
    )
    if (request.method != "GET") TextArea("Body", request.body, { desk.request = desk.request.copy(body = it) }, "{\"hello\": \"world\"}", mono = true, lang = Syntax.Lang.Value)
}

@Composable
private fun Answer(sent: Sent, lines: List<TestLine>, more: Boolean, files: List<String>, onPlace: (CodePlace) -> Unit, modifier: Modifier) = Column(modifier.fillMaxWidth()) {
    var headers by remember { mutableStateOf(false) }
    if (sent.error != null) SelectionContainer { Text(sent.error.asSentence, Step.Body, ink = Inks.Danger, modifier = Modifier.padding(top = 20.dp)) }
    val a = sent.answer
    if (a != null) {
        Row(Modifier.fillMaxWidth().padding(top = 12.dp).testTag("test-answer"), Arrangement.spacedBy(10.dp), Alignment.CenterVertically) {
            Text(a.status.toString(), Step.Body, Semibold, if (a.status >= 500) Inks.Danger else Inks.Fg, tabular = true)
            Text(Format.latency(a.durationMs.toDouble()), Step.Body, ink = Inks.FgMuted, tabular = true)
            Text(if (sent.edited) "before your changes" else "", Step.Body, ink = Inks.FgMuted, lines = 1, modifier = Modifier.weight(1f))
            Button("Headers", Kind.Ghost, Scale.Small, modifier = Modifier.offset(x = 12.dp).semantics { selected = headers }) { headers = !headers }
        }
        AnimatedVisibility(headers) {
            SelectionContainer {
                Column(Modifier.padding(top = 4.dp), Arrangement.spacedBy(4.dp)) {
                    // Under its name where the two do not fit side by side.
                    for ((name, value) in a.headers.toSortedMap()) FlowRow(horizontalArrangement = Arrangement.spacedBy(16.dp)) {
                        Text(name, Step.Caption, ink = Inks.FgMuted, mono = true)
                        Text(value, Step.Caption, ink = Inks.Fg, mono = true)
                    }
                }
            }
        }
        if (a.body.isNotEmpty()) {
            val body = remember(a.body) { FnPretty.body(a.body) }
            SelectionContainer { Text(coloured(body, Syntax.Lang.Output), Step.Caption, ink = Inks.Fg, mono = true, modifier = Modifier.fillMaxWidth().padding(top = 10.dp)) }
        }
        if (a.truncated == true) Text("Cut at 256 KB.", Step.Caption, ink = Inks.FgMuted, modifier = Modifier.padding(top = 8.dp))
    }
    if (lines.isNotEmpty()) {
        Text("Log", Step.Body, Semibold, Inks.Fg, Modifier.padding(top = 28.dp, bottom = 6.dp), header = true)
        SelectionContainer { Column(verticalArrangement = Arrangement.spacedBy(4.dp)) { for (line in lines) key(line.id) { PrintedRow(line, files, onPlace) } } }
        if (more) Text("The rest is in Logs.", Step.Caption, ink = Inks.FgMuted, modifier = Modifier.padding(top = 8.dp))
    }
}

/** A line of the log whose places in the code lead there. */
@Composable
private fun PrintedRow(line: TestLine, files: List<String>, onPlace: (CodePlace) -> Unit) {
    val lead by rememberUpdatedState(onPlace)
    val danger = Inks.Danger.color
    val text = remember(line, files) {
        val (shown, places) = CodePlaces.of(CodePlaces.plain(line.message), files)
        buildAnnotatedString {
            append(shown)
            for ((at, place) in places) addLink(LinkAnnotation.Clickable("code", TextLinkStyles(SpanStyle(textDecoration = TextDecoration.Underline))) { lead(place) }, at.first, at.last + 1)
        }
    }
    Text(text, Step.Caption, ink = Inks.Fg, mono = true, modifier = Modifier.fillMaxWidth().drawBehind { if (line.level == "error") drawRect(danger, Offset(-12.dp.toPx(), 0f), size.copy(3.dp.toPx(), size.height)) })
}
