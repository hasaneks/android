package build.servera.app.pages.logs

import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.height
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.Stable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import build.servera.app.frame.WhileSeen
import build.servera.app.model.LocalHome
import build.servera.app.model.ProjectModel
import build.servera.core.APIClient
import build.servera.core.CanvasService
import build.servera.core.Format
import build.servera.core.Look
import build.servera.core.Unread
import build.servera.core.logs.LogColumn
import build.servera.core.logs.LogFormat
import build.servera.core.logs.LogLine
import build.servera.core.logs.LogMessages
import build.servera.core.logs.LogQuery
import build.servera.core.logs.LogSource
import build.servera.core.logs.LogSpan
import build.servera.core.logs.LogText
import build.servera.core.logs.RequestEntry
import build.servera.design.Button
import build.servera.design.CopyButton
import build.servera.design.EmptyState
import build.servera.design.LocalWide
import build.servera.design.LogView
import build.servera.design.MenuItem
import build.servera.design.MenuSection
import build.servera.design.PageError
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.util.UUID

/** What the edge remembers of a service's requests: the last few thousand, in memory. */
@Stable
class RequestFeed(private val client: APIClient, service: UUID, private val query: Map<String, String>) {
    /** `key` is short, and the same whenever it is read again: an address names it. */
    class Request(val key: String, val entry: RequestEntry, val line: LogLine)

    private val path = "/services/$service/http-logs"
    /** Oldest first. */
    var all by mutableStateOf<List<Request>?>(null)
        private set
    var more by mutableStateOf(false)
        private set
    var failure by mutableStateOf<String?>(null)
        private set
    var lost by mutableStateOf(false)
        private set
    /** Servers that did not answer. */
    var silent by mutableIntStateOf(0)
        private set
    private val known = HashSet<String>()
    private var count = 0L
    private var asking = false

    private companion object {
        /** The edge keeps this many, and nothing older. */
        const val KEPT = 5000
    }

    /** `far`: one of all that are kept is looked for. */
    suspend fun run(far: Boolean) {
        while (true) {
            load(if (all != null) null else if (far) KEPT else 1000)
            delay(3000)
        }
    }

    suspend fun retry() = load(1000)
    suspend fun older() { if (more) load(KEPT) }

    private suspend fun load(limit: Int?) {
        if (asking) return
        asking = true
        try {
            // Once the first are there only new ones are asked for, with a little of what is known: the
            // servers' clocks are not quite the same.
            val since = if (limit == null) all?.lastOrNull()?.let { mapOf("since" to LogSpan.text(it.entry.at.minusSeconds(5))) }.orEmpty() else emptyMap()
            val answer = client.raw(path, query + ("limit" to "${limit ?: KEPT}") + since)
            val page = withContext(Dispatchers.Default) { RequestEntry.read(answer.text, answer.status) }
            merge(page.entries)
            if (limit != null) more = page.entries.size >= limit && limit < KEPT
            silent = page.silent
            failure = null
            lost = false
        } catch (e: CancellationException) { throw e } catch (e: Exception) {
            if (all == null) failure = Unread.why(e) else lost = true
        } finally { asking = false }
    }

    private fun merge(entries: List<Pair<String, RequestEntry>>) {
        val added = entries.asReversed().filter { known.add(it.first) }.map { (key, entry) ->
            count++
            val cells = mapOf("method" to entry.method, "status" to "${entry.status}", "took" to Format.latency(entry.durationMs))
            Request(key, entry, LogLine(count, entry.at, entry.path, level = if (entry.status >= 500) "error" else null, cells = cells))
        }
        val before = all
        if (added.isEmpty() && before != null) return
        var list = before.orEmpty() + added
        if (before?.lastOrNull()?.let { added[0].entry.at < it.entry.at } == true) list = list.sortedBy { it.entry.at }
        all = list.takeLast(KEPT)
    }
}

private val columns = listOf(LogColumn("method", 7), LogColumn("status", 3), LogColumn("took", 6, end = true))

/** What a service was asked through its domains: the same lines as its output, the newest at the end. */
@Composable
fun LogRequests(project: ProjectModel, item: CanvasService, asked: Look, ask: (Look) -> Unit, lead: @Composable () -> Unit) {
    val feed = remember(item.id, project.environmentID) { RequestFeed(project.client, item.id, project.query) }
    val wide = LocalWide.current
    val scope = rememberCoroutineScope()
    val file = rememberHandedFile()
    val toasts = LocalHome.current.toasts
    // Before anyone wrote a search, the class of answers an address asked for.
    val q = asked.q.ifEmpty { asked.requests?.takeIf { it != "http" }.orEmpty() }
    fun search(q: String) = ask(Look(q = q, requests = "http", request = asked.request))
    fun close() = ask(asked.copy(request = null))
    val all = feed.all
    val shown = remember(all, q) { val fits = RequestEntry.matcher(q); all.orEmpty().filter { fits(it.entry) } }
    // One that is no longer kept has no number of its own.
    val open = if (all == null || asked.request == null) null else remember(all, asked.request) { all.lastOrNull { it.key == asked.request }?.line?.id ?: -1 }
    WhileSeen(feed) { feed.run(asked.request != null) }

    LogPlaces(open, ::close, head = {
        LogToolbar(lead, search = { modifier, onWriting -> LogSearchField(q, modifier, onWriting = onWriting, search = ::search) }) {
            LogMenu {
                MenuItem("Download", enabled = shown.isNotEmpty()) {
                    scope.launch {
                        try {
                            val text = withContext(Dispatchers.Default) { shown.joinToString("\n") { it.entry.json.json } }
                            file.give(text, LogFormat.file("${item.service.name}-requests", "jsonl"))
                        } catch (e: CancellationException) { throw e } catch (e: Exception) { toasts.fail(e) }
                    }
                }
                MenuSection { Toggled("Wrap Lines", LogLook.wraps) }
            }
        }
        Spacer(Modifier.height(if (wide) 12.dp else 8.dp))
    }, list = { _, foot ->
        val failure = feed.failure
        when {
            all == null -> if (failure != null) InPlaceOfLines { PageError(failure) { feed.retry() } } else LogShapes(true)
            shown.isEmpty() && !feed.more -> InPlaceOfLines {
                EmptyState(if (q.isEmpty()) "No requests yet" else "Nothing matches", action = if (q.isEmpty()) null else { { Button("Clear Search") { search("") } } })
            }
            else -> {
                val lines = remember(shown) { shown.map { it.line } }
                LogView(
                    lines, Modifier.fillMaxSize(), grows = true, columns = columns, wraps = LogLook.wraps.on, brief = true, words = remember(q) { RequestEntry.words(q) },
                    selected = open, onSelect = { id -> ask(asked.copy(request = all.lastOrNull { it.line.id == id }?.key)) },
                    onOlder = if (feed.more) { { scope.launch { feed.older() } } } else null,
                    note = if (feed.lost) "Reconnecting" else if (feed.silent > 0) "${Format.plural(feed.silent, "server")} did not answer" else null, foot = foot,
                )
            }
        }
    }) { id, beside ->
        val request = remember(all, id) { all?.lastOrNull { it.line.id == id } }
        if (request == null) LogDetailFrame("Request", beside, ::close) { EmptyState("This request is no longer kept") }
        else key(id) { RequestDetail(project, item, request.entry, beside, { search(LogQuery.narrowed(q, it)) }, { ask(Look(line = it)) }, ::close) }
    }
}

/** One request: what was asked, how it went, and what the service wrote meanwhile. */
@Composable
private fun RequestDetail(project: ProjectModel, item: CanvasService, entry: RequestEntry, beside: Boolean, narrow: (String) -> Unit, line: (Long) -> Unit, close: () -> Unit) {
    var output by remember { mutableStateOf(emptyList<LogLine>()) }
    LaunchedEffect(Unit) {
        // It is logged when it is answered, so what the service wrote about it came before.
        val span = LogSpan(entry.at.minusMillis((entry.durationMs + 1000).toLong()), entry.at.plusSeconds(1))
        try {
            val lines = LogSource(project.client, project.id, project.query, item.id).page("", span, limit = 50).lines.map { it.line }
            val messages = LogMessages(lines)
            output = lines.filterIndexed { i, _ -> messages.begins(i) }.takeLast(12)
        } catch (e: CancellationException) { throw e } catch (_: Exception) { }
    }
    LogDetailFrame(LogText.exact(entry.at), beside, close, actions = { CopyButton("${entry.method} https://${entry.host}${entry.path}") }) {
        LogMessage("${entry.method} ${entry.path}")
        Column { for (fact in entry.facts) LogFact(fact.name, fact.value, filter = fact.like, narrow = narrow) }
        if (output.isNotEmpty()) LogAround("Output", output, open = line)
    }
}
