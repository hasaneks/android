package build.servera.app.pages.logs

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import build.servera.app.frame.WhileSeen
import build.servera.app.model.LocalHome
import build.servera.app.model.ProjectModel
import build.servera.core.CanvasService
import build.servera.core.Look
import build.servera.core.logs.LogColumn
import build.servera.core.logs.LogMessages
import build.servera.core.logs.LogQuery
import build.servera.core.logs.LogSource
import build.servera.core.logs.LogSpan
import build.servera.core.logs.fieldNames
import build.servera.core.logs.valuesOf
import build.servera.design.Button
import build.servera.design.Dialog
import build.servera.design.EmptyState
import build.servera.design.LocalWide
import build.servera.design.LogView
import build.servera.design.MenuItem
import build.servera.design.MenuSection
import build.servera.design.PageError
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import java.time.Duration
import java.time.Instant

/**
 * The lines of a project's environment, or of one of its services: a search, how much was written when, and the
 * lines themselves, as wide as the window. A line opens beside them.
 */
@Composable
fun LogStream(
    project: ProjectModel, /** The one service it shows. */ item: CanvasService? = null,
    asked: Look, ask: (Look) -> Unit, /** A step of its own, so that Back undoes it. */ push: (Look) -> Unit,
    lead: (@Composable () -> Unit)? = null,
) {
    val route = LocalHome.current.route
    val wide = LocalWide.current
    val environment = project.environmentID
    val span = asked.span
    val source = remember(project, environment, item?.id) { LogSource(project.client, project.id, project.query, item?.id) }
    // An open line stays in sight: another search begins where it is.
    val feed = remember(source, asked.q, span) { if (environment == null) null else LogFeed(source, asked.q, span, asked.line) }
    /** The lines of the search before stay until the next ones are there. */
    var seen by remember(source) { mutableStateOf<LogFeed?>(null) }
    var bars by remember(source) { mutableStateOf<List<LogSource.Bar>?>(null) }
    var fields by remember(source) { mutableStateOf(emptyList<String>()) }
    var downloads by remember { mutableStateOf(false) }
    val loading = feed?.status == LogFeed.Status.Loading
    val view = if (loading) seen ?: feed else feed
    val any = view?.records?.isNotEmpty() == true

    val services = remember(project.services) { project.services.orEmpty().filter { it.service.kind != "bucket" } }
    val replicas = (item?.let(::listOf) ?: services).any { (it.replicas?.size ?: 0) > 1 }
    val showsReplica = replicas && (if (item == null) LogLook.replica else LogLook.ownReplica).on
    val columns = remember(services, item == null, LogLook.service.on, showsReplica) {
        listOfNotNull(
            if (item == null && LogLook.service.on) LogColumn("service", (services.maxOfOrNull { it.service.name.length } ?: 0).coerceIn(4, 20)) else null,
            if (showsReplica) LogColumn("replica", 3) else null,
        )
    }

    WhileSeen(feed) { feed?.run() }
    LaunchedEffect(feed, feed?.status) {
        when (feed?.status) {
            LogFeed.Status.Ready -> seen = feed
            is LogFeed.Status.Failed -> { seen = null; bars = null }
            else -> { }
        }
    }
    WhileSeen(view, view?.span, wide, any) {
        if (view == null || !any) return@WhileSeen
        while (true) {
            try { bars = view.source.bars(view.q, view.span, if (wide) 120 else 60) } catch (e: CancellationException) { throw e } catch (_: Exception) { }
            if (view.span.until != null) break
            delay(if (Duration.between(view.span.start(Instant.now()), Instant.now()).seconds <= 6 * 3600 + 60) 10_000 else 60_000)
        }
    }
    LaunchedEffect(source) { if (item == null && environment != null) fields = try { source.fields() } catch (e: CancellationException) { throw e } catch (_: Exception) { emptyList() } }

    LogPlaces(asked.line, { ask(asked.copy(line = null)) }, head = {
        LogToolbar(lead, search = { modifier, onWriting ->
            val vocabulary = remember(view, services, fields, item == null) {
                LogQuery.Vocabulary(
                    if (item == null) services.map { it.service.name } else emptyList(),
                    { (fields + view?.records?.takeLast(500).orEmpty().fieldNames).distinct().sorted() }, { view?.records?.valuesOf(it).orEmpty() },
                )
            }
            LogSearchField(asked.q, modifier, vocabulary, loading && seen != null, onWriting) { ask(asked.copy(q = it)) }
        }) {
            LogRangeButton(view?.span ?: LogSpan("1h"), span != null) { ask(look(asked.q, it)) }
            LogMenu {
                MenuItem("Download…", enabled = any) { downloads = true }
                if (item != null) MenuItem("Show All Services") { route.openLogs(asked) }
                MenuSection {
                    Toggled("Wrap Lines", LogLook.wraps)
                    if (item == null) Toggled("Service", LogLook.service)
                    if (replicas) Toggled("Replica", if (item == null) LogLook.replica else LogLook.ownReplica)
                    Toggled("Fields", LogLook.fields)
                }
            }
        }
        // Its room is kept, so that the lines do not move when it comes.
        val room = Modifier.padding(start = 20.dp, end = 20.dp, top = if (wide) 20.dp else 14.dp, bottom = if (wide) 16.dp else 4.dp)
        if (any) LogHistogram(bars, room) { push(look(asked.q, it)) } else Spacer(room.height(60.dp))
    }, list = { _, foot ->
        Lines(project, view, item != null || project.services != null, columns, asked, ask, foot)
    }) { id, beside ->
        val listed = remember(view, view?.records, id) {
            val at = view?.lines?.indexOfFirst { it.id == id } ?: -1
            if (view == null || at < 0 || view.lines.size != view.records.size) emptyList() else LogMessages(view.lines).message(at).map(view.records::get)
        }
        LineDetail(
            project, source, id, listed, replicas, beside,
            // One service without a search shows them right beside.
            around = item == null || asked.q.isNotEmpty() || !beside,
            open = { ask(asked.copy(line = it)) }, narrow = { ask(asked.copy(q = LogQuery.narrowed(asked.q, it))) },
            all = if (asked.q.isEmpty() && span == null) null else { { ask(look(line = asked.line)) } }, close = { ask(asked.copy(line = null)) },
        )
    }
    if (downloads && view != null) Dialog({ downloads = false }) {
        val name = item?.service?.name ?: listOfNotNull(project.project?.name?.lowercase()?.replace(" ", "-"), project.environment?.slug).joinToString("-")
        LogDownloadDialog(name, view, bars?.sumOf { it.total })
    }
}

@Composable
internal fun Toggled(title: String, kept: LogLook.Kept) = Toggled(title, kept.on) { kept.on = !kept.on }

/** Something said in the middle of where the lines would be. */
@Composable
internal fun InPlaceOfLines(content: @Composable () -> Unit) = Box(Modifier.fillMaxSize(), Alignment.Center) { content() }

@Composable
private fun Lines(project: ProjectModel, view: LogFeed?, known: Boolean, columns: List<LogColumn>, asked: Look, ask: (Look) -> Unit, foot: Dp?) {
    val scope = rememberCoroutineScope()
    val failure = project.failure
    val status = view?.status
    when {
        failure != null && project.services == null -> InPlaceOfLines { PageError(failure) { project.load() } }
        view == null || !known || status == LogFeed.Status.Loading -> LogShapes(columns.isNotEmpty())
        status is LogFeed.Status.Failed -> InPlaceOfLines {
            if (status.unreadable) EmptyState("This search cannot be read", status.message) { Button("Clear Search") { ask(asked.copy(q = "")) } }
            else PageError(status.message) { view.retry() }
        }
        view.records.isEmpty() -> InPlaceOfLines {
            EmptyState(if (view.q.isNotEmpty()) "Nothing matches" else if (asked.from == null) "Nothing written yet" else "Nothing was written then", action = when {
                view.q.isNotEmpty() -> { { Button("Clear Search") { ask(asked.copy(q = "")) } } }
                asked.from != null -> { { Button("Show the Newest") { ask(asked.spanning(null)) } } }
                else -> null
            })
        }
        else -> key(view) {
            LogView(
                view.lines, Modifier.fillMaxSize(), grows = true, columns = columns, wraps = LogLook.wraps.on, brief = true, showsFields = LogLook.fields.on, words = view.words,
                start = view.start, selected = asked.line, onSelect = { ask(asked.copy(line = it)) },
                onOlder = if (view.hasOlder) { { scope.launch { view.older() } } } else null, onNewer = if (view.hasNewer) { { scope.launch { view.newer() } } } else null,
                onNewest = { scope.launch { view.newest() } }, onReading = view::reading, note = if (view.lost) "Reconnecting" else null, foot = foot,
            )
        }
    }
}
