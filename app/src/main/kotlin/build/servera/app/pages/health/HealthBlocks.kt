package build.servera.app.pages.health

import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.tween
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.runtime.Composable
import androidx.compose.runtime.Stable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.draw.drawWithContent
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.layout.Layout
import androidx.compose.ui.layout.layout
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.isTraversalGroup
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.SpanStyle
import androidx.compose.ui.text.buildAnnotatedString
import androidx.compose.ui.text.rememberTextMeasurer
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.withStyle
import androidx.compose.ui.unit.Constraints
import androidx.compose.ui.unit.dp
import build.servera.app.model.LocalHome
import build.servera.app.pages.logs.look
import build.servera.app.pages.logs.openLogs
import build.servera.app.pages.logs.openLogsOf
import build.servera.core.CanvasService
import build.servera.core.Format
import build.servera.core.Look
import build.servera.core.charts.ChartSteps
import build.servera.core.health.HealthAnswer
import build.servera.core.health.HealthAsk
import build.servera.core.health.HealthBlock
import build.servera.core.health.HealthMetric
import build.servera.core.health.failing
import build.servera.core.logs.LogClock
import build.servera.core.logs.LogLine
import build.servera.core.logs.LogQuery
import build.servera.core.logs.LogSpan
import build.servera.design.Chevron
import build.servera.design.Inks
import build.servera.design.LocalWide
import build.servera.design.Medium
import build.servera.design.Scale
import build.servera.design.Semibold
import build.servera.design.Series
import build.servera.design.Skeleton
import build.servera.design.Step
import build.servera.design.Text
import build.servera.design.TimeChart
import build.servera.design.WorkButton
import build.servera.design.largeType
import build.servera.design.onPane
import build.servera.design.pressRow
import build.servera.design.type

/** What every block of the page shares: how far back it looks, and how it tells services apart. */
@Stable
class HealthView(
    all: List<CanvasService>, val hours: Int,
    /** The services whose lines are shown; none chosen is all of them. */
    val chosen: List<String>,
) {
    /** Their names, by id. */
    private val names = all.associate { "${it.id}" to it.service.name }
    /**
     * The services that have a colour: the first ones in the project's order. One of the others that is chosen
     * takes the place of the last that is not, whose lines are not drawn then.
     */
    private val slots: Map<String, Int> = names.keys.take(Series.colored).toMutableList().also { slots ->
        for (id in chosen) if (id !in slots && id in names) slots.indexOfLast { it !in chosen }.takeIf { it >= 0 }?.let { slots[it] = id }
    }.withIndex().associate { it.value to it.index }
    private val volumes = all.flatMap { item -> item.volumes.orEmpty().mapNotNull { v -> v.id?.let { "$it" to "${item.id}" } } }.toMap()

    val several get() = names.size > 1
    /** The service something is about: the service itself, or the one a volume belongs to. */
    private fun owner(id: String) = id.lowercase().let { volumes[it] ?: it }
    /** The colour of a service's lines, and of its volumes'; one alone needs no telling apart. */
    fun slot(id: String): Int? = if (several) slots[owner(id)] ?: Series.colored else null
    fun isColored(id: String) = owner(id) in slots

    /** An answer as its chart draws it, in the unit it is read in, without the lines that say nothing. */
    fun drawn(answer: HealthAnswer.Series, metric: HealthMetric): List<Series> = answer.series.orEmpty().mapNotNull { s ->
        val raw = s.values.orEmpty().map { it?.times(metric.scale) }
        val values = if (metric.isSummed) ChartSteps.finished(raw) else raw
        // Where requests are counted, a service nobody asked has a zero for every step.
        if (values.none { it != null && (!(metric.isSummed && metric.isHTTP) || it > 0) }) null else Series(s.id, s.name, slot(s.id), owner(s.id), values)
    }

    /** The same lines in Logs. A block for some services asks for them by name. */
    fun place(block: HealthBlock, line: Long? = null): Look {
        val of = block.services.mapNotNull { names[it] }
        // OR binds less than the rest, so each service brings the whole search with it.
        val q = if (of.isEmpty()) block.search else of.joinToString(" OR ") { name -> listOf(LogQuery.filter("service", name), block.search).filter { it.isNotEmpty() }.joinToString(" ") }
        return look(q, LogSpan("${hours}h"), line)
    }
}

/** How high what a block shows is, at least. */
private val TALL = 212.dp

/** One block of Health: its name on a pane, and what it shows. While it is arranged it is held by its head. */
@Composable
fun HealthBlockView(block: HealthBlock, view: HealthView, model: HealthModel, editing: Boolean, modifier: Modifier = Modifier, actions: (@Composable () -> Unit)? = null) {
    val route = LocalHome.current.route
    val ask = remember(block) { HealthAsk.of(block) }
    val shown = model.shown[ask]
    Column(modifier.fillMaxWidth().onPane().semantics { isTraversalGroup = true; contentDescription = block.shownTitle }) {
        Column(Modifier.fillMaxWidth().padding(start = 20.dp, end = 20.dp, top = 16.dp, bottom = 12.dp), Arrangement.spacedBy(2.dp)) {
            Row(horizontalArrangement = Arrangement.spacedBy(12.dp), verticalAlignment = Alignment.CenterVertically) {
                Box(Modifier.weight(1f)) {
                    if (block.kind == HealthBlock.LINES && !editing) Row(Modifier.clickable { route.openLogs(view.place(block)) }, verticalAlignment = Alignment.CenterVertically) { Name(block, model, ask); Chevron() }
                    else Name(block, model, ask)
                }
                // It is easy to hit and takes no more room than the name.
                if (actions != null) Box(Modifier.layout { part, room -> part.measure(room).let { layout(it.width, 0) { it.place(0, -it.height / 2) } } }) { actions() }
            }
            if (block.description.isNotEmpty()) Text(block.description, Step.Caption, ink = Inks.FgMuted)
        }
        // Until a new range has come the picture of the old one stays.
        val current = shown == null || shown.hours == view.hours
        val strength by animateFloatAsState(if (current) 1f else 0.4f, tween(200, if (current) 0 else 200), label = "current")
        Box(Modifier.fillMaxWidth().heightIn(min = TALL).alpha(strength)) {
            val why = model.unread[ask]
            val metric = block.metric
            when {
                shown == null && why != null -> Column(Modifier.fillMaxWidth().heightIn(min = TALL).padding(start = 20.dp, end = 20.dp, bottom = 20.dp), Arrangement.spacedBy(12.dp, Alignment.CenterVertically), Alignment.CenterHorizontally) {
                    Text(why, Step.Caption, ink = Inks.FgMuted, align = TextAlign.Center)
                    WorkButton("Try Again", scale = Scale.Small) { model.read(ask, view.hours) }
                }
                metric != null -> Chart(block, metric, view, shown)
                block.kind == HealthBlock.USAGE -> Figures(shown?.answer as? HealthAnswer.Usage)
                block.kind == HealthBlock.LINES -> Lines(block, view, shown?.answer as? HealthAnswer.Lines)
                block.kind == HealthBlock.ASKED -> Requests(block, view, shown?.answer as? HealthAnswer.Requests)
                else -> Quiet("Update the app to see this")
            }
            // While it is arranged nothing in it is pressed.
            if (editing) Box(Modifier.matchParentSize().clickable(null, null) { })
        }
    }
}

@Composable
private fun Name(block: HealthBlock, model: HealthModel, ask: HealthAsk) {
    val answer = model.shown[ask]?.answer
    // What its name leaves open, quieter beside it.
    val aside = when {
        block.kind == HealthBlock.USAGE && answer is HealthAnswer.Usage -> "${Format.count(answer.running)} of ${Format.count(answer.services)} online"
        // Over how long each value of a count is counted: a longer range has longer steps.
        block.metric?.isSummed == true && answer is HealthAnswer.Series -> ChartSteps.per(ChartSteps.seconds(answer.step ?: "1m"))
        else -> block.metric?.aside
    }
    @Composable fun words(modifier: Modifier) {
        Text(block.shownTitle, Step.Body, Medium, Inks.Fg, modifier, lines = if (largeType) 2 else 1, header = true)
        if (aside != null) Text(aside, Step.Body, ink = Inks.FgMuted, lines = 1)
    }
    // Very large letters have no room for both on one line.
    if (largeType) Column { words(Modifier) } else Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) { words(Modifier.weight(1f, false)) }
}

@Composable
private fun Quiet(text: String) = Box(Modifier.fillMaxWidth().heightIn(min = TALL).padding(bottom = 16.dp), Alignment.Center) { Text(text, Step.Caption, ink = Inks.FgSubtle) }

@Composable
private fun Chart(block: HealthBlock, metric: HealthMetric, view: HealthView, shown: HealthModel.Shown?) {
    val answer = shown?.answer as? HealthAnswer.Series
    val hours = shown?.hours ?: view.hours
    val series = remember(answer, view, metric) { answer?.let { view.drawn(it, metric) }.orEmpty().filter { view.chosen.isEmpty() || (it.of ?: it.id) in view.chosen } }
    val last = answer?.times?.lastOrNull()
    TimeChart(
        block.shownTitle, answer?.times.orEmpty(), series, metric.unit, Modifier.padding(start = 20.dp, end = 20.dp, bottom = 16.dp), step = ChartSteps.seconds(answer?.step ?: "1m"),
        span = last?.let { it.minusSeconds(hours * 3600L)..it }, height = TALL, legend = false, empty = if (answer == null) "" else metric.empty,
        note = if (metric.isHTTP && hours > 24) "Kept for 24 hours" else null,
    )
}

/** What the environment uses now, and moved in the range: figures in columns of one width, spread over the height there is. */
@Composable
private fun Figures(u: HealthAnswer.Usage?) {
    val figures = listOf(
        "CPU" to u?.let { Format.percent(it.cpu * 100) }, "Memory" to u?.let { Format.bytes(it.memoryBytes) }, "Volumes" to u?.let { Format.bytes(it.diskBytes) },
        "Requests" to u?.let { Format.short(it.requests) }, "Failed" to u?.let { if (it.requests > 0) Format.percent(it.errors) else "—" }, "Data sent" to u?.let { Format.bytes(it.egressBytes) },
    )
    Layout({
        for ((name, value) in figures) Column(Modifier.semantics(mergeDescendants = true) { }) {
            Text(name, Step.Caption, ink = Inks.FgMuted, lines = 1)
            if (value != null) Text(value, Step.Heading, Semibold, Inks.Fg, tabular = true, lines = 1) else Skeleton(64.dp, 14.dp, modifier = Modifier.padding(vertical = 11.dp))
        }
    }, Modifier.fillMaxWidth().padding(start = 20.dp, end = 20.dp, bottom = 16.dp).heightIn(min = TALL)) { parts, room ->
        val n = if (room.maxWidth >= 408.dp.roundToPx()) 3 else 2
        val space = 16.dp.roundToPx()
        val wide = (room.maxWidth - (n - 1) * space) / n
        val all = parts.map { it.measure(Constraints.fixedWidth(wide)) }
        val tall = all.maxOf { it.height }
        val rows = (all.size + n - 1) / n
        val height = maxOf(room.minHeight, rows * (tall + 12.dp.roundToPx()))
        val gap = (height - rows * tall) / (rows + 1)
        layout(room.maxWidth, height) { all.forEachIndexed { i, one -> one.placeRelative(i % n * (wide + space), gap + i / n * (tall + gap)) } }
    }
}

/** The newest lines of the environment's services, or of some of them. */
@Composable
private fun Lines(block: HealthBlock, view: HealthView, answer: HealthAnswer.Lines?) {
    val route = LocalHome.current.route
    val records = answer?.records ?: return
    if (records.isEmpty()) return Quiet(if (block.errorsOnly && block.query.isEmpty()) "No errors" else "Nothing written")
    val several = if (block.services.isEmpty()) view.several else block.services.size > 1
    LogTail(remember(records, several) { records.map { TailRow(it.line, if (several) listOf(it.serviceName) else emptyList()) } }, marks = !block.errorsOnly) { route.openLogs(view.place(block, records[it].id)) }
}

/** The newest requests through the services' domains. */
@Composable
private fun Requests(block: HealthBlock, view: HealthView, answer: HealthAnswer.Requests?) {
    val route = LocalHome.current.route
    val wide = LocalWide.current
    val entries = answer?.entries ?: return
    if (entries.isEmpty()) return Quiet("No requests")
    val several = if (block.services.isEmpty()) view.several else block.services.size > 1
    val rows = remember(entries, several, wide) {
        entries.mapIndexed { i, r ->
            val words = listOfNotNull(if (several) r.service else null, r.method, "${r.status}", if (wide) Format.latency(r.durationMs) else null)
            TailRow(LogLine(i.toLong(), r.ts, r.path, level = if (r.status >= 500) "error" else null), words)
        }
    }
    LogTail(rows, marks = block.status != "5xx", ends = wide) { route.openLogsOf(entries[it].serviceId, Look(requests = if (block.status == "5xx") "5xx" else "http")) }
}

/** `words`: what stands between a line's time and its text. */
class TailRow(val line: LogLine, val words: List<String>)

/** The end of a log, one row a line: each leads to its place there. */
@Composable
fun LogTail(
    rows: List<TailRow>,
    /** Off where every line is an error, and the name says so. */
    marks: Boolean = true,
    /** Its last word ends where the others do, as numbers do. */
    ends: Boolean = false,
    open: (Int) -> Unit,
) {
    val fails = remember(rows) { failing(rows.map { it.line }) }
    // As wide as the longest of them, which is what a column is.
    val letters = remember(rows) { (0 until (rows.maxOfOrNull { it.words.size } ?: 0)).map { i -> minOf(12, rows.maxOf { it.words.getOrNull(i)?.length ?: 0 }) } }
    val measurer = rememberTextMeasurer()
    val density = LocalDensity.current
    val letter = remember(density) { with(density) { (measurer.measure("0".repeat(20), type(Step.Caption, mono = true)).size.width / 20f).toDp() } }
    val red = Inks.Danger.color
    val subtle = Inks.FgSubtle.color
    Column(Modifier.padding(bottom = 12.dp)) {
        rows.forEachIndexed { i, row ->
            Row(
                Modifier.fillMaxWidth().pressRow { open(i) }.semantics(mergeDescendants = true) { }
                    .drawWithContent { drawContent(); if (marks && fails[i]) drawRect(red, Offset(8.dp.toPx(), 1.dp.toPx()), Size(3.dp.toPx(), size.height - 2.dp.toPx())) }
                    .heightIn(min = 30.dp).padding(horizontal = 20.dp),
                Arrangement.spacedBy(12.dp), Alignment.CenterVertically,
            ) {
                Text(LogClock.text(row.line.at), Step.Caption, ink = Inks.FgSubtle, mono = true, lines = 1)
                row.words.forEachIndexed { n, word ->
                    Text(word, Step.Caption, ink = Inks.FgMuted, mono = true, lines = 1, align = if (ends && n == letters.size - 1) TextAlign.End else TextAlign.Start, modifier = Modifier.width(letter * letters[n] + 1.dp))
                }
                Text(buildAnnotatedString {
                    append(row.line.text.lineSequence().firstOrNull { it.isNotEmpty() }.orEmpty())
                    withStyle(SpanStyle(subtle)) { for (field in row.line.fields) append("  ${field.name}=${field.value}") }
                }, Step.Caption, ink = Inks.Fg, mono = true, lines = 1, modifier = Modifier.weight(1f))
            }
        }
    }
}
