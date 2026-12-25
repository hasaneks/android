package build.servera.app.pages.service

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.input.key.key
import androidx.compose.ui.text.SpanStyle
import androidx.compose.ui.text.buildAnnotatedString
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.text.withStyle
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.min
import build.servera.app.frame.WhileSeen
import build.servera.app.model.LocalHome
import build.servera.app.model.ProjectModel
import build.servera.app.model.client
import build.servera.app.pages.code.FnDesk
import build.servera.core.CanvasService
import build.servera.core.Format
import build.servera.core.ServicePlace
import build.servera.core.Tone
import build.servera.core.attempt
import build.servera.core.code.CodePlaces
import build.servera.core.code.FnActivity
import build.servera.core.code.FnInvocation
import build.servera.core.code.Syntax
import build.servera.core.serverless
import build.servera.core.service.CronRun
import build.servera.core.service.CronRuns
import build.servera.core.service.onlyByHand
import build.servera.core.service.ownWords
import build.servera.core.service.sendsRequest
import build.servera.core.service.stopwatch
import build.servera.core.service.title
import build.servera.core.words
import build.servera.design.Button
import build.servera.design.CopyButton
import build.servera.design.Dot
import build.servera.design.EmptyRow
import build.servera.design.Inks
import build.servera.design.Kind
import build.servera.design.LocalWide
import build.servera.design.Medium
import build.servera.design.Pane
import build.servera.design.PaneRow
import build.servera.design.Regular
import build.servera.design.Scale
import build.servera.design.SkeletonRows
import build.servera.design.Step
import build.servera.design.Text
import build.servera.design.WorkButton
import build.servera.design.asSentence
import build.servera.design.coloured
import build.servera.design.now
import build.servera.design.path
import java.time.Duration
import java.time.Instant
import java.util.UUID
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.delay
import kotlinx.serialization.Serializable

/** How many rows a list shows by itself. */
private const val FIRST = 5

private fun seconds(from: Instant, to: Instant): Double = Duration.between(from, to).toMillis() / 1000.0

/** What was printed is not read as a terminal would. */
private val String.uncoloured: String get() = CodePlaces.plain(this)

/** A cron job's runs (ADR 0055): when the next one is due, and how the last ones went. A run folds out what it printed, and goes on printing there while it runs. */
@Composable
fun CronRunsPane(project: ProjectModel, item: CanvasService) {
    val home = LocalHome.current
    val path = "/services/${item.id}/cron-runs"
    var answer by remember(item.id) { mutableStateOf<CronRuns?>(null) }
    var older by remember(item.id) { mutableStateOf<List<CronRun>?>(null) }
    var failure by remember(item.id) { mutableStateOf<String?>(null) }
    var open by remember(item.id) { mutableStateOf(emptySet<UUID>()) }
    var known by remember(item.id) { mutableStateOf<Set<UUID>?>(null) }

    suspend fun more() { older = attempt { project.client.get<CronRuns>(path, project.query) }?.runs ?: older }
    suspend fun load() {
        try {
            val new: CronRuns = project.client.get(path, project.query + ("limit" to "${FIRST + 1}"))
            // One this person started while they look is open at once.
            known?.let { known -> open = open + new.runs.filter { it.id !in known && it.trigger == "manual" && it.triggeredBy == home.session.user?.id }.map { it.id } }
            answer = new
            project.saw(new.runs.any { it.status == "running" }, item)
            val now = new.runs.map { it.id }.toSet()
            known = known.orEmpty() + now
            failure = null
            // A job of every minute leaves a gap between the two after a while, and one that ended would run on among the older ones.
            older?.let { older -> if (older.none { it.id in now } || older.any { it.status == "running" && it.id !in now }) more() }
        } catch (e: CancellationException) { throw e } catch (e: Exception) { failure = e.words }
    }
    /** Soon while one runs, and right after the next one is due. */
    fun pause(): Long {
        val answer = answer ?: return 5000
        if (answer.runs.any { it.status == "running" }) return 2000
        return ((answer.nextRunAt?.let { seconds(Instant.now(), it) } ?: 30.0) + 1.5).coerceIn(1.5, 30.0).times(1000).toLong()
    }
    // One that began is looked at soon, not once the wait for the next one is over.
    WhileSeen(item.id, project.environmentID, answer?.runs.orEmpty().any { it.status == "running" }) { while (true) { load(); delay(pause()) } }
    // One that was just started or stopped is recorded a moment later.
    LaunchedEffect(project.runsAsked) { if (project.runsAsked > 0) for (pause in listOf(200L, 800L)) { delay(pause); load() } }

    val read = answer
    val wrong = failure
    if (read == null) return if (wrong == null) SkeletonRows(3) else Pane { EmptyRow(wrong) { WorkButton("Try Again", scale = Scale.Small) { load() } } }
    val ids = read.runs.map { it.id }.toSet()
    val runs = older?.let { older -> read.runs + older.filter { it.id !in ids } } ?: read.runs.take(FIRST)
    // The schedule goes on without the service, but nothing runs then, and no request is sent from a preview.
    val next = read.nextRunAt?.takeIf { item.condition.serves && !item.onlyByHand(project.environment?.preview != null) }
    if (next == null && runs.isEmpty()) return
    val now = now(Duration.ofSeconds(if (runs.any { it.status == "running" }) 1 else 10), runs.firstOrNull { it.status == "running" }?.startedAt)
    Pane {
        if (next != null) PaneRow(if (runs.isEmpty()) "First run" else "Next run", lead = { NoDot() }, value = if (seconds(now, next) > 30) Format.ago(next, now) else "any moment") { Spacer(Modifier.width(12.dp)) }
        for (run in runs) key(run.id) { RunRow(run, now, item.sendsRequest, run.id in open) { open = if (run.id in open) open - run.id else open + run.id } }
        if (read.runs.size > FIRST && older == null) OlderRow("Show Older") { home.does { more() } }
    }
}

/** `request`: what it printed is an answer; the log of its deployment has the rest. */
@Composable
private fun RunRow(run: CronRun, now: Instant, request: Boolean, open: Boolean, press: () -> Unit) {
    if (run.status == "skipped") return PaneRow(run.title, lead = { NoDot() }, note = run.note, value = Format.ago(run.startedAt, now)) { Spacer(Modifier.width(12.dp)) }
    val running = run.status == "running"
    Column {
        RunFold(if (running) Tone.Warning else if (run.status == "failed") Tone.Danger else null, open, running, run.note, press, { Text(run.title, Step.Body, Medium, Inks.Fg) }) {
            Text(if (running) stopwatch(run.startedAt, now) else Format.ago(run.startedAt, now), Step.Body, ink = if (running) Inks.Warning else Inks.FgMuted, tabular = true, lines = 1)
        }
        Folded(open) { RunOutput(run, request) }
    }
}

@Composable
private fun RunOutput(run: CronRun, request: Boolean) {
    val home = LocalHome.current
    val me = home.session.user?.id
    val (text, cut) = remember(run.output) {
        run.printed.let { (text, cut) -> text.uncoloured to cut }
    }
    val facts = listOfNotNull(
        if (run.trigger == "manual") "Run by ${if (run.triggeredBy != null && run.triggeredBy == me) "you" else run.triggeredByName?.ifEmpty { null } ?: "hand"}" else null,
        run.exitCode?.takeIf { it != 0 }?.let { "Exit code $it" }, Format.dateTime(run.startedAt),
    )
    Column(Modifier.fillMaxWidth().padding(start = if (LocalWide.current) 44.dp else 20.dp, end = 12.dp, bottom = 16.dp), Arrangement.spacedBy(4.dp)) {
        Row(Modifier.heightIn(min = 32.dp), Arrangement.spacedBy(4.dp), Alignment.CenterVertically) {
            Text(facts.joinToString(" · "), Step.Caption, ink = Inks.FgMuted, modifier = Modifier.weight(1f))
            if (cut) run.deploymentId?.let { Button(if (request) "View Log" else "Show All", Kind.Ghost, Scale.Small) { home.route.openDeployment(it) } }
            if (text.isNotEmpty()) CopyButton(text, "Copy Output")
        }
        if (text.isEmpty()) Text(if (run.status == "running") "Nothing printed yet" else "It printed nothing", Step.Body, ink = Inks.FgMuted)
        else Printed(text) { Text(coloured(text, Syntax.Lang.Output), Step.Caption, mono = true, ink = Inks.Fg) }
    }
}

/** What a serverless function was asked lately, and how it went (ADR 0067). Pressing one folds out what it printed meanwhile. */
@Composable
fun FunctionRequests(project: ProjectModel, item: CanvasService) {
    val home = LocalHome.current
    var activity by remember(item.id) { mutableStateOf<FnActivity?>(null) }
    /** A row stays where it is while the next answers come in. */
    var order by remember(item.id) { mutableStateOf(emptyList<String>()) }
    var failure by remember(item.id) { mutableStateOf<String?>(null) }
    var all by remember(item.id) { mutableStateOf(false) }
    suspend fun load() {
        try {
            val new: FnActivity = project.client.get("/services/${item.id}/function-activity", project.query)
            order = new.recent.orEmpty().map { it.key }.distinct().filter { it !in order } + order
            activity = new
            failure = null
        } catch (e: CancellationException) { throw e } catch (e: Exception) { failure = e.words }
    }
    WhileSeen(item.id, project.environmentID) { while (true) { load(); delay(5000) } }

    val read = activity
    val wrong = failure
    if (read == null) return if (wrong == null) SkeletonRows(3) else Pane { EmptyRow(wrong) { WorkButton("Try Again", scale = Scale.Small) { load() } } }
    if (!read.serverless) return
    // One thing it was asked, as it went the last time: each place once per outcome.
    val rows = remember(read, order) { read.recent.orEmpty().distinctBy { it.key }.sortedBy { order.indexOf(it.key) } }
    val shown = if (all) rows else rows.filterIndexed { i, it -> i < FIRST || it.broke }
    val now = now(Duration.ofSeconds(10))
    Pane {
        val error = read.lastError
        if (!error.isNullOrEmpty()) PaneRow("Its last start failed", lead = { Dot(Tone.Danger) }, note = ownWords(error) ?: error.asSentence, tone = Tone.Danger, onClick = { home.route.openService(item.id, ServicePlace.Logs) })
        for (row in shown) key(row.key) { RequestRow(project, item, row, now) }
        if (rows.size > shown.size) OlderRow("Show ${rows.size - shown.size} More") { all = true }
        if (rows.isEmpty()) EmptyRow("No recent requests") {
            if (home.session.deploys(project) && item.config?.source?.mode != "worker") Button("Test", scale = Scale.Small) {
                FnDesk.of(home, item.id, project.environmentID).testing = true
                home.route.openService(item.id, ServicePlace.Code)
            }
        }
    }
}

@Serializable private class PrintedLine(val id: String = "", val message: String = "", val level: String? = null, val replica: String = "")
@Serializable private class PrintedPage(val entries: List<PrintedLine>? = null)

@Composable
private fun RequestRow(project: ProjectModel, item: CanvasService, request: FnInvocation, now: Instant) {
    /** What is folded out is the one that was pressed, also when the next has been answered. */
    var pressed by remember { mutableStateOf<FnInvocation?>(null) }
    var open by remember { mutableStateOf(false) }
    val wide = LocalWide.current
    val r = request
    Column {
        RunFold(
            if (r.broke) Tone.Danger else null, open, note = if (!r.broke) null else if (r.status > 0) "Answered ${r.status}" else "No answer after ${Format.duration(r.durationMs / 1000.0)}",
            press = { if (!open) pressed = r; open = !open },
            title = {
                Text(buildAnnotatedString {
                    withStyle(SpanStyle(Inks.FgMuted.color, fontWeight = Regular)) { append(r.method) }
                    append(" ")
                    append(pressed?.path?.takeIf { open } ?: r.place)
                }, Step.Body, Medium, Inks.Fg, lines = if (open) Int.MAX_VALUE else 1, overflow = if (open) TextOverflow.Clip else TextOverflow.MiddleEllipsis)
            },
        ) {
            Row {
                if (!r.broke && (wide || r.status >= 400)) Text((if (r.cold == true) "cold start, " else "") + if (r.status < 400) Format.latency(r.durationMs.toDouble()) else r.status.toString(), Step.Body, ink = Inks.FgMuted, tabular = true, lines = 1)
                Text(Format.ago(r.date, now), Step.Body, ink = Inks.FgMuted, tabular = true, lines = 1, align = TextAlign.End, modifier = if (wide) Modifier.widthIn(min = 88.dp) else Modifier.padding(start = 12.dp))
            }
        }
        Folded(open) { pressed?.let { RequestOutput(project, item, it) } }
    }
}

@Composable
private fun RequestOutput(project: ProjectModel, item: CanvasService, r: FnInvocation) {
    var lines by remember(r) { mutableStateOf<List<PrintedLine>?>(null) }
    var failed by remember(r) { mutableStateOf(false) }
    LaunchedEffect(r) {
        // A line reaches the store a moment after it was printed.
        do {
            val query = project.query + mapOf("from" to r.date.minusMillis(r.durationMs + 20L).toString(), "until" to r.date.plusMillis(500).toString(), "services" to item.id.toString(), "limit" to "200")
            val page = attempt { project.client.get<PrintedPage>("/projects/${project.id}/logs", query) }
            if (page != null) lines = page.entries.orEmpty().filter { it.replica.endsWith("-${r.instance}") }
            failed = page == null && lines == null
            delay(1000)
        } while (seconds(r.date, Instant.now()) < 10)
    }
    val took = Format.latency(r.durationMs.toDouble())
    val facts = listOfNotNull(if (r.status >= 400) took else if (r.status > 0) "${r.status} in $took" else null, if (r.cold == true) "cold start" else null, Format.dateTime(r.date))
    val side = if (LocalWide.current) 44.dp else 20.dp
    Column(Modifier.fillMaxWidth().padding(start = side - 12.dp, end = 20.dp, top = 2.dp, bottom = 20.dp), Arrangement.spacedBy(8.dp)) {
        Text(facts.joinToString(" · "), Step.Caption, ink = Inks.FgMuted, modifier = Modifier.padding(start = 12.dp))
        val printed = lines
        if (printed.isNullOrEmpty()) Text(if (failed) "Its log could not be read" else if (printed == null) " " else "It printed nothing", Step.Body, ink = Inks.FgMuted, modifier = Modifier.padding(start = 12.dp))
        else Printed(printed.size) {
            val danger = Inks.Danger.color
            for (line in printed) Text(
                coloured(line.message.uncoloured, Syntax.Lang.Output), Step.Caption, mono = true, ink = Inks.Fg,
                modifier = Modifier.fillMaxWidth().then(if (line.level == "error") Modifier.drawBehind { drawRect(danger, size = size.copy(width = 3.dp.toPx())) } else Modifier).padding(start = 12.dp),
            )
        }
    }
}
