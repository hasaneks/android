package build.servera.app.pages.service

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size as Area
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.SpanStyle
import androidx.compose.ui.text.buildAnnotatedString
import androidx.compose.ui.text.withStyle
import androidx.compose.ui.unit.dp
import build.servera.app.frame.KeepsSmall
import build.servera.app.frame.WhileSeen
import build.servera.app.model.ProjectModel
import build.servera.core.CanvasService
import build.servera.core.Format
import build.servera.core.Tone
import build.servera.core.Unread
import build.servera.core.VolumeSummary
import build.servera.core.attempt
import build.servera.core.backups.BackupTime
import build.servera.core.charts.ChartSteps
import build.servera.core.charts.ChartUnit
import build.servera.core.charts.VolumeHistory
import build.servera.core.health.HealthAnswer
import build.servera.core.servers.DiskRoom
import build.servera.core.servers.ServerCalls
import build.servera.core.servers.ServerNode
import build.servera.design.ChartClock
import build.servera.design.Dot
import build.servera.design.Groups
import build.servera.design.Inks
import build.servera.design.LocalChartClock
import build.servera.design.LocalWide
import build.servera.design.Medium
import build.servera.design.Page
import build.servera.design.PaneRow
import build.servera.design.PaneRows
import build.servera.design.Scale
import build.servera.design.Segmented
import build.servera.design.Semibold
import build.servera.design.Series
import build.servera.design.Skeleton
import build.servera.design.Step
import build.servera.design.Text
import build.servera.design.TimeChart
import build.servera.design.WorkButton
import build.servera.design.asSentence
import build.servera.design.ink
import build.servera.design.onPane
import java.time.Duration
import java.time.Instant
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.delay

private val ranges = listOf(Triple(1, "1 hr", "last hour"), Triple(6, "6 hr", "last 6 hours"), Triple(24, "24 hr", "last 24 hours"), Triple(168, "7 days", "last 7 days"))

/** How full a volume is, how it grew, and the disk it stands on: the space it can grow into. */
@Composable
fun VolumeUsagePage(project: ProjectModel, item: CanvasService, volume: VolumeSummary) {
    // A week, or for a volume younger than that the shortest range that holds all of its life.
    var hours by remember { mutableIntStateOf(volume.createdAt?.let { made -> ranges.firstOrNull { Duration.between(made, Instant.now()) < Duration.ofHours(it.first.toLong()) }?.first } ?: 168) }
    // A range was chosen: the way back from an empty one stays.
    var chosen by remember { mutableStateOf(false) }
    var usage by remember { mutableStateOf<VolumeHistory?>(null) }
    var failure by remember { mutableStateOf<String?>(null) }
    var servers by remember { mutableStateOf(emptyList<ServerNode>()) }

    suspend fun load() {
        try {
            val range = ranges.first { it.first == hours }.third
            val answer: HealthAnswer.Series = project.client.get("/projects/${project.id}/observability", project.query + mapOf("metric" to "disk", "since" to "${hours}h", "services" to "${item.id}"))
            val mine = answer.series?.firstOrNull { it.id.equals("${volume.id}", ignoreCase = true) }
            usage = VolumeHistory(answer.times.orEmpty(), mine?.values.orEmpty(), answer.step?.let(ChartSteps::seconds) ?: 0.0, range)
            failure = null
        } catch (e: CancellationException) { throw e } catch (e: Exception) { if (usage == null) failure = Unread.why(e).asSentence }
    }
    WhileSeen(hours) { while (true) { load(); delay(60_000) } }
    WhileSeen(project) {
        val calls = ServerCalls(project.client)
        while (true) { attempt { calls.list() }?.let { servers = it }; delay(30_000) }
    }

    val newest = volume.usedBytes?.toDouble()
    val history = remember(usage, newest) { usage?.ending(newest) }
    val server = servers.firstOrNull { it.id == volume.nodeId }
    val used = history?.points?.lastOrNull()?.value ?: newest ?: 0.0
    val measured = used > 0 || history?.points?.isNotEmpty() == true
    val free = server?.capacity?.diskFree
    val total = server?.capacity?.diskBytes?.takeIf { it > 0 }
    val full = DiskRoom.tight(free, total)
    val name = volume.name ?: "This volume"
    Page {
        Groups {
            Head(if (measured) "${Format.bytes(used)} used" else "Not measured yet", full ?: if (measured) Tone.Success else Tone.Neutral, if (full != null && server != null) "${server.name} is almost full" else null)
            if (measured || failure != null) {
                // None where there is nothing to choose between.
                val picks = chosen || history?.let { it.points.size > 1 } ?: (failure == null)
                Chart(name, history, volume.createdAt, failure, if (picks) hours else null, { hours = it; chosen = true }) { load() }
            }
            if (server != null && free != null && total != null) DiskPane(if (measured) name else null, server.name, used, free, total, full)
        }
    }
}

/** How it is, in one line, and beside it what is wrong. */
@Composable
private fun Head(title: String, tone: Tone, trouble: String?) = Row(Modifier.fillMaxWidth().semantics(mergeDescendants = true) { heading() }, Arrangement.spacedBy(14.dp), Alignment.CenterVertically) {
    Dot(tone, size = 12.dp)
    FlowRow(Modifier.weight(1f), Arrangement.spacedBy(12.dp), itemVerticalAlignment = Alignment.CenterVertically) {
        Text(title, Step.Heading, Semibold, Inks.Fg, tabular = true)
        if (trouble != null) Text(trouble, Step.Lead, ink = tone.ink)
    }
}

/** The line of a volume. What is missing in it was not measured. */
@Composable
private fun Chart(name: String, history: VolumeHistory?, made: Instant?, failure: String?, hours: Int?, choose: (Int) -> Unit, retry: suspend () -> Unit) {
    if (failure != null && history == null) return PaneRows { PaneRow("How full it was", failure, Tone.Danger) { WorkButton("Try Again", scale = Scale.Small, action = retry) } }
    val clock = remember { ChartClock() }
    val drawn = history == null || history.points.size > 1
    @Composable fun words() { if (history == null) Skeleton(176.dp, 20.dp) else Said(history, made, clock) }
    @Composable fun range() { if (hours != null) KeepsSmall(1.35f) { Segmented("Time range", hours, ranges.map { it.first to it.second }, onSelect = choose) } }
    Column(Modifier.fillMaxWidth().onPane().padding(top = 16.dp, bottom = if (drawn) 0.dp else 16.dp), Arrangement.spacedBy(12.dp)) {
        if (LocalWide.current) Row(Modifier.padding(horizontal = 20.dp), Arrangement.spacedBy(16.dp), Alignment.CenterVertically) { Box(Modifier.weight(1f)) { words() }; range() }
        else Column(Modifier.padding(horizontal = 20.dp), Arrangement.spacedBy(12.dp)) { words(); range() }
        if (drawn) CompositionLocalProvider(LocalChartClock provides clock) {
            TimeChart(
                "Usage over time", history?.times.orEmpty(), listOf(Series("used", name, values = history?.values.orEmpty())), ChartUnit.Bytes,
                step = history?.step ?: 60.0, height = 232.dp, empty = "", bare = true,
            )
        }
    }
}

/** The moment pointed at, else how it grew. */
@Composable
private fun Said(history: VolumeHistory, made: Instant?, clock: ChartClock) {
    val at = clock.at
    val value = at?.let { history.times.indexOf(it) }?.takeIf { it >= 0 }?.let { history.values[it] }
    val strong = Inks.Fg.color
    val words = if (at != null && value != null) buildAnnotatedString {
        withStyle(SpanStyle(strong, fontWeight = Medium)) { append(Format.bytes(value)) }
        append(" ${history.clock(at)}")
    } else buildAnnotatedString {
        append(history.grew(made) ?: history.points.firstOrNull()?.let { "First measured ${history.first(made)?.let { first -> BackupTime.inSentence(first) } ?: history.clock(it.at)}" } ?: "Not measured in the ${history.range}")
    }
    Text(words, Step.Body, ink = Inks.FgMuted, tabular = true, lines = 2)
}

/** The disk of its server: this volume's part of it, whose size the title says, everything else, and what is free. */
@Composable
private fun DiskPane(
    /** None until it was measured. */
    volume: String?, server: String, used: Double, free: Double, total: Double, full: Tone?,
) {
    val rest = maxOf(0.0, total - free - used)
    val own = Inks.Fg.color
    val other = Inks.FgSubtle.color.copy(alpha = 0.5f)
    Column(Modifier.fillMaxWidth().onPane().semantics(mergeDescendants = true) { }.padding(horizontal = 20.dp, vertical = 16.dp), Arrangement.spacedBy(12.dp)) {
        FlowRow(Modifier.fillMaxWidth(), Arrangement.SpaceBetween, Arrangement.spacedBy(2.dp)) {
            Text("The disk of $server", Step.Body, Medium, Inks.Fg, Modifier.padding(end = 16.dp), lines = 3)
            Text("${Format.bytes(free)} free of ${Format.bytes(total)}", Step.Body, ink = full?.ink ?: Inks.FgMuted, tabular = true, lines = 3)
        }
        Box(Modifier.fillMaxWidth().height(6.dp).clip(CircleShape).background(Inks.Surface3.color).drawBehind {
            // A few points at least: megabytes on a disk of terabytes are still there.
            val first = if (used > 0) maxOf(4.dp.toPx(), size.width * (used / total).coerceAtMost(1.0).toFloat()) else 0f
            drawRect(own, size = Area(first, size.height))
            drawRect(other, Offset(if (first > 0) first + 1.dp.toPx() else 0f, 0f), Area(size.width * (rest / total).coerceAtMost(1.0).toFloat(), size.height))
        })
        FlowRow(horizontalArrangement = Arrangement.spacedBy(20.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
            if (volume != null) Key(own, volume)
            Key(other, "Everything else ${Format.bytes(rest)}")
        }
    }
}

@Composable
private fun Key(color: Color, words: String) = Row(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalAlignment = Alignment.CenterVertically) {
    Box(Modifier.size(8.dp).background(color, CircleShape))
    Text(words, Step.Caption, ink = Inks.FgMuted, tabular = true, lines = 1)
}
