package build.servera.design

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.IntrinsicSize
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.Stable
import androidx.compose.runtime.compositionLocalOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.drawWithCache
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size as Area
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.StrokeJoin
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.input.pointer.PointerInputScope
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.layout
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.stateDescription
import androidx.compose.ui.text.TextMeasurer
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.drawText
import androidx.compose.ui.text.rememberTextMeasurer
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.zIndex
import build.servera.core.Format
import build.servera.core.charts.ChartAxis
import build.servera.core.charts.ChartSteps
import build.servera.core.charts.ChartUnit
import build.servera.core.charts.TimeTicks
import build.servera.core.charts.after
import build.servera.core.charts.secondsUntil
import java.time.Instant
import kotlin.math.abs
import kotlin.math.roundToInt
import kotlin.math.roundToLong

/**
 * What someone points at, on every chart of a page at once: hand one to the page (`LocalChartClock provides
 * clock`) and a moment pointed at in one chart is marked in all of them.
 */
@Stable
class ChartClock {
    /** The moment; nothing while nobody points at a chart. */
    var at by mutableStateOf<Instant?>(null)
        private set
    /** The chart it is pointed at in: the only one that says its values. */
    internal var chart by mutableStateOf<Any?>(null)
        private set
    /** The line that is lit while the others step back. */
    var line by mutableStateOf<String?>(null)

    internal fun point(at: Instant?, chart: Any?, line: String?) { this.at = at; this.chart = chart; this.line = line }
}

val LocalChartClock = compositionLocalOf<ChartClock?> { null }

/** One line of a chart. */
data class Series(
    val id: String, val name: String,
    /** Its place among the series colours, the same wherever it is drawn. Beyond the eighth they would repeat, so the rest are a quiet grey; without a place it has the colour of the text. */
    val slot: Int? = null,
    /** What it is about, when that is not itself: a volume's line belongs to its service. */
    val of: String? = null,
    val values: List<Double?>,
) {
    internal val owner get() = of ?: id
    internal val isGrey get() = slot != null && !isColored(slot)
    val color: Color @Composable get() = if (slot == null) Inks.Fg.color else colors.getOrNull(slot)?.color ?: Inks.FgSubtle.color.let { it.copy(alpha = it.alpha * 0.4f) }
    /** A grey line that is pointed at stands out from the other grey ones. */
    @Composable internal fun color(lit: String?): Color = if (isGrey && lit == owner) Inks.Fg.color else color

    companion object {
        private val colors = listOf(Inks.Series1, Inks.Series2, Inks.Series3, Inks.Series4, Inks.Series5, Inks.Series6, Inks.Series7, Inks.Series8)
        /** As many lines as have a colour of their own. */
        val colored get() = colors.size
        fun isColored(slot: Int) = slot in colors.indices
    }
}

/** How near a line someone points to mean that line. */
private val NEAR = 26.dp

/**
 * Lines over time: each point at its time, straight lines between them, and nothing where nothing was measured.
 * The axis begins at zero and steps by round numbers. A finger held on it says every value of that moment,
 * highest first.
 */
@Composable
fun TimeChart(
    label: String, times: List<Instant>, series: List<Series>, unit: ChartUnit,
    modifier: Modifier = Modifier,
    /** How long one value covers, in seconds. */
    step: Double = 60.0,
    /** From when to when it reaches, when that is more than what was measured. */
    span: ClosedRange<Instant>? = null,
    /** The most there can be: a hairline, and the axis reaches it. */
    limit: Double? = null,
    height: Dp = 220.dp,
    /** Names the lines under them, when there are several. */
    legend: Boolean = true,
    empty: String = "Nothing measured in this range",
    /** Said in the part before the first measured moment, when that is empty by design. */
    note: String? = null,
    /** Only the line and how high it goes, from edge to edge of its pane, with when it begins and ends under it: the page itself says the moment pointed at ([ChartClock]). */
    bare: Boolean = false,
    /** A value as it is said, "65 MB"; without it, as its unit is. */
    format: ((Double) -> String)? = null,
) {
    val say = format ?: { v -> when (unit) {
        ChartUnit.Count -> Format.count(v.roundToLong())
        ChartUnit.Percent -> Format.percent(v)
        ChartUnit.Bytes -> Format.bytes(v)
        ChartUnit.Milliseconds -> Format.latency(v)
        ChartUnit.Cores -> Format.cores(v)
    } }
    val id = remember { Any() }
    val own = remember { ChartClock() }
    val clock = LocalChartClock.current ?: own
    DisposableEffect(clock) { onDispose { if (clock.chart === id) clock.point(null, null, null) } }
    val measured = remember(series) { series.any { s -> s.values.any { it != null } } }
    val axis = remember(series, limit, unit) { ChartAxis.upTo(maxOf(series.maxOfOrNull { s -> s.values.maxOfOrNull { it ?: 0.0 } ?: 0.0 } ?: 0.0, limit ?: 0.0), unit) }
    val spoken = remember(series, measured) {
        if (!measured) empty else series.take(8).mapNotNull { s ->
            val last = s.values.lastOrNull { it != null } ?: return@mapNotNull null
            "${if (series.size > 1) "${s.name} " else ""}${say(last)}, up to ${say(s.values.maxOf { it ?: 0.0 })}"
        }.joinToString("; ")
    }
    Column(modifier.fillMaxWidth().clearAndSetSemantics { contentDescription = label; stateDescription = spoken }, Arrangement.spacedBy(12.dp)) {
        // What is not readable at this size is spoken.
        val density = LocalDensity.current
        val gutter = 54.dp * density.fontScale.coerceIn(1f, 4 / 3f)
        val foot = 26.dp * density.fontScale.coerceIn(1f, 4 / 3f)
        CompositionLocalProvider(LocalDensity provides Density(density.density, minOf(density.fontScale, 4 / 3f))) {
            BoxWithConstraints(Modifier.fillMaxWidth().height(height).zIndex(1f)) {
                val plot = remember(maxWidth, height, gutter, times, span, axis, bare) {
                    val now = Instant.now()
                    val from = listOfNotNull(span?.start, times.firstOrNull()).minOrNull() ?: now.minusSeconds(3600)
                    val until = maxOf(listOfNotNull(span?.endInclusive, times.lastOrNull()).maxOrNull() ?: now, from.plusSeconds(1))
                    val left = if (bare) 0f else gutter.value
                    val top = if (bare) foot.value else 8f
                    Plot(left, top, maxOf(1f, maxWidth.value - left), maxOf(1f, height.value - top - foot.value), from, until, axis)
                }
                if (bare) Edges(plot, measured, say) else Grid(plot, measured, limit, foot.value)
                if (!measured) Words(empty, plot.left + plot.width / 2, plot.top + plot.tall / 2)
                else {
                    val first = times.firstOrNull()
                    if (note != null && first != null && plot.x(first) - plot.left > 160) Words(note, (plot.left + plot.x(first)) / 2, plot.top + plot.tall / 2)
                    Lines(plot, times, series, clock)
                    Pointed(plot, times, series, clock, id, step) { i, x ->
                        if (!bare) Reading(plot, x, times[i], i, step, series, height, legend, limit, litOf(series, clock), say)
                    }
                }
                Pointing(plot, times, series, clock, id, measured)
            }
        }
        if (legend && series.size > 1) Names(series, clock, if (bare) 0.dp else gutter)
    }
}

/** The line that is lit, when it is one of this chart's. */
private fun litOf(series: List<Series>, clock: ChartClock): String? = clock.line?.takeIf { line -> series.any { it.owner == line } }

/** Where the points of a chart stand, in dp. */
private class Plot(val left: Float, val top: Float, val width: Float, val tall: Float, val from: Instant, val until: Instant, val axis: ChartAxis) {
    private val length = from.secondsUntil(until)
    fun x(date: Instant) = left + (from.secondsUntil(date) / length).toFloat() * width
    fun y(value: Double) = top + tall - (value / axis.top).toFloat() * tall
    fun date(x: Float): Instant = from.after((x - left) / width * length)
}

@Composable
private fun micro(): TextStyle = type(Step.Micro, color = Inks.FgSubtle.color).copy(fontFeatureSettings = TABULAR)

/** Words at a point: `x` and `y` say where in them it is, from 0 to 1. */
private fun DrawScope.words(measurer: TextMeasurer, text: String, style: TextStyle, at: Offset, x: Float, y: Float) {
    val laid = measurer.measure(text, style, softWrap = false, maxLines = 1)
    drawText(laid, topLeft = Offset(at.x.dp.toPx() - laid.size.width * x, at.y.dp.toPx() - laid.size.height * y))
}

private fun DrawScope.hairline(color: Color, plot: Plot, y: Float) =
    drawRect(color, Offset(plot.left.dp.toPx(), y.dp.toPx().roundToInt() - 0.5.dp.toPx()), Area(plot.width.dp.toPx(), 1.dp.toPx()))

@Composable
private fun Grid(plot: Plot, measured: Boolean, limit: Double?, foot: Float) {
    val measurer = rememberTextMeasurer(24)
    val style = micro()
    val border = Inks.Border.color
    val strong = Inks.BorderStrong.color
    val subtle = Inks.FgSubtle.color
    val density = LocalDensity.current
    val marks = remember(plot, density) {
        TimeTicks.marks(plot.from, plot.until, plot.width, plot.left, density.fontScale.coerceAtLeast(1f)) { measurer.measure(it, style, maxLines = 1).size.width / density.density }
    }
    Canvas(Modifier.fillMaxSize()) {
        for (tick in if (measured) plot.axis.ticks else plot.axis.ticks.take(1)) {
            hairline(if (tick.at == 0.0) strong else border, plot, plot.y(tick.at))
            if (measured) words(measurer, tick.label, style, Offset(0f, plot.y(tick.at)), 0f, 0.5f)
        }
        for (mark in marks) words(measurer, mark.name, style, Offset(plot.left + mark.x, plot.top + plot.tall + foot / 2 + 3), 0.5f, 0.5f)
        if (limit != null) hairline(subtle, plot, plot.y(limit))
    }
}

@Composable
private fun Edges(plot: Plot, measured: Boolean, say: (Double) -> String) {
    val measurer = rememberTextMeasurer()
    val style = micro()
    val border = Inks.Border.color
    Canvas(Modifier.fillMaxSize()) {
        hairline(border, plot, plot.top)
        hairline(border, plot, plot.top + plot.tall)
        if (!measured) return@Canvas
        words(measurer, say(plot.axis.top), style, Offset(plot.width - 20, plot.top - 5), 1f, 1f)
        // Over a day both ends have the same time: only their days tell them apart.
        fun name(at: Instant) = if (plot.from.secondsUntil(plot.until) > 80_000) Format.dayTime(at) else Format.time(at, false)
        words(measurer, name(plot.from), style, Offset(20f, plot.top + plot.tall + 8), 0f, 0f)
        words(measurer, name(plot.until), style, Offset(plot.width - 20, plot.top + plot.tall + 8), 1f, 0f)
    }
}

/** Words in the middle of a chart. */
@Composable
private fun Words(text: String, x: Float, y: Float) {
    val measurer = rememberTextMeasurer(1)
    val style = type(Step.Caption, color = Inks.FgSubtle.color)
    Canvas(Modifier.fillMaxSize()) { words(measurer, text, style, Offset(x, y), 0.5f, 0.5f) }
}

@Composable
private fun Lines(plot: Plot, times: List<Instant>, series: List<Series>, clock: ChartClock) {
    val lit = litOf(series, clock)
    val colors = series.map { it.color(lit) }
    Box(Modifier.fillMaxSize().drawWithCache {
        class Drawn(val owner: String, val grey: Boolean, val color: Color, val line: Path, val ground: Path, val dots: List<Offset>)
        val drawn = series.mapIndexed { n, s ->
            val line = Path()
            val ground = Path()
            val dots = ArrayList<Offset>()
            for (run in ChartSteps.runs(s.values)) {
                val points = run.filter { it in times.indices }.map { Offset(plot.x(times[it]).dp.toPx(), plot.y(s.values[it]!!).dp.toPx()) }
                if (points.size == 1) dots += points[0]
                if (points.size < 2) continue
                points.forEachIndexed { i, p -> if (i == 0) line.moveTo(p.x, p.y) else line.lineTo(p.x, p.y) }
                if (series.size == 1) {
                    val zero = plot.y(0.0).dp.toPx()
                    ground.moveTo(points[0].x, zero); points.forEach { ground.lineTo(it.x, it.y) }; ground.lineTo(points.last().x, zero); ground.close()
                }
            }
            Drawn(s.owner, s.isGrey, colors[n], line, ground, dots)
        }.sortedBy { if (it.owner == lit) 2 else if (it.grey) 0 else 1 } // The grey ones are the ground the coloured ones stand on, and the lit one is over all.
        onDrawBehind {
            for (d in drawn) {
                val share = if (lit == null || d.owner == lit) 1f else 0.2f
                drawPath(d.ground, d.color.copy(alpha = d.color.alpha * 0.06f * share))
                drawPath(d.line, d.color.copy(alpha = d.color.alpha * share), style = Stroke((if (d.grey && d.owner != lit) 1.dp else 1.5.dp).toPx(), cap = StrokeCap.Round, join = StrokeJoin.Round))
                for (dot in d.dots) drawCircle(d.color.copy(alpha = d.color.alpha * share), 2.dp.toPx(), dot)
            }
        }
    })
}

/** The moment pointed at, in this chart or another: a line, and a dot on each value. */
@Composable
private fun Pointed(plot: Plot, times: List<Instant>, series: List<Series>, clock: ChartClock, id: Any, step: Double, reading: @Composable (Int, Float) -> Unit) {
    val at = clock.at ?: return
    val i = (if (clock.chart === id) times.indexOf(at).takeIf { it >= 0 } else ChartSteps.holding(at, times, step)) ?: return
    if (series.none { it.values.getOrNull(i) != null }) return
    val lit = litOf(series, clock)
    val x = plot.x(times[i])
    val subtle = Inks.FgSubtle.color
    val ground = when (LocalGround.current) { Ground.Page -> Inks.Bg; Ground.Over -> Inks.Surface; else -> Inks.Pane }.color
    val dots = series.filter { lit == null || lit == it.owner }.mapNotNull { s -> s.values.getOrNull(i)?.let { s.color(lit) to it } }
    Canvas(Modifier.fillMaxSize()) {
        drawRect(subtle, Offset((x - 0.5f).dp.toPx(), plot.top.dp.toPx()), Area(1.dp.toPx(), plot.tall.dp.toPx()))
        for ((color, value) in dots) {
            val centre = Offset(x.dp.toPx(), plot.y(value).dp.toPx())
            drawCircle(ground, 5.5.dp.toPx(), centre)
            drawCircle(color, 3.5.dp.toPx(), centre)
        }
    }
    if (clock.chart === id) reading(i, x)
}

/** The values of a moment, on the side of it that has more room. */
@Composable
private fun Reading(
    plot: Plot, x: Float, at: Instant, i: Int, step: Double, series: List<Series>, height: Dp, legend: Boolean, limit: Double?, lit: String?, say: (Double) -> String,
) {
    val said = series.mapNotNull { s -> s.values.getOrNull(i)?.let { s to it } }.sortedByDescending { it.second }
    val most = ((height.value / 22).toInt() - 3).coerceIn(3, 10)
    var shown = if (said.size > most + 1) said.take(most) else said
    // The one that is pointed at is said even when many are higher.
    said.firstOrNull { it.first.owner == lit }?.let { one -> if (shown.none { it.first.id == one.first.id }) shown = shown.dropLast(1) + one }
    On(Ground.Over) {
        val shape = RoundedCornerShape(Corner.Control.dp)
        Column(
            Modifier.layout { measurable, constraints ->
                val box = measurable.measure(constraints.copy(minWidth = 0, minHeight = 0, maxHeight = androidx.compose.ui.unit.Constraints.Infinity))
                layout(0, 0) {
                    val right = x - plot.left < plot.width / 2
                    val to = if (right) minOf((x + 12).dp.roundToPx(), (plot.left + plot.width).dp.roundToPx() - box.width) else maxOf(0, (x - 12).dp.roundToPx() - box.width)
                    box.place(to, plot.top.dp.roundToPx())
                }
            }.depth(Depths.Float, shape).background(Inks.Surface.color, shape).padding(horizontal = 12.dp, vertical = 8.dp).width(IntrinsicSize.Max),
            Arrangement.spacedBy(3.dp),
        ) {
            Text(ChartSteps.name(at, step), Step.Caption, ink = Inks.FgMuted, tabular = true, modifier = Modifier.padding(bottom = 1.dp))
            for ((s, value) in shown) {
                val ink = if (lit == null || lit == s.owner) Inks.Fg else Inks.FgMuted
                Row(Modifier.fillMaxWidth(), Arrangement.spacedBy(8.dp), Alignment.CenterVertically) {
                    if (series.size > 1 || !legend && s.slot != null) {
                        Box(Modifier.size(12.dp, 2.dp).background(s.color(lit), CircleShape))
                        Box(Modifier.weight(1f).padding(end = 12.dp)) { Text(s.name, Step.Caption, ink = ink, lines = 1, overflow = TextOverflow.MiddleEllipsis, modifier = Modifier.widthIn(max = 140.dp)) }
                    }
                    Text(say(value), Step.Caption, Medium, ink, tabular = true, lines = 1)
                }
            }
            if (shown.size < said.size) Text("${said.size - shown.size} more", Step.Caption, ink = Inks.FgMuted)
            if (limit != null) Text("of ${say(limit)}", Step.Caption, ink = Inks.FgMuted, tabular = true)
        }
    }
}

/** A finger that stays for a moment points; one that moves on at once scrolls the page. */
@Composable
private fun Pointing(plot: Plot, times: List<Instant>, series: List<Series>, clock: ChartClock, id: Any, measured: Boolean) {
    val haptics = LocalHapticFeedback.current
    val here = if (clock.chart === id) clock.at else null
    LaunchedEffect(here) { if (here != null) haptics.performHapticFeedback(HapticFeedbackType.SegmentFrequentTick) }
    // New values come while a finger is held: they do not end what it does.
    val point by rememberUpdatedState { x: Float, y: Float ->
        val i = if (!measured) null else ChartSteps.nearest(times, plot.date(x)) { i -> series.any { it.values.getOrNull(i) != null } }
        if (i != null) {
            val nearest = series.mapNotNull { s -> s.values.getOrNull(i)?.let { s.owner to abs(plot.y(it) - y) } }.minByOrNull { it.second }
            clock.point(times[i], id, if (series.size > 1) nearest?.takeIf { it.second <= NEAR.value }?.first else null)
        }
    }
    Box(Modifier.fillMaxSize().pointerInput(clock) {
        holds({ point(it.x / density, it.y / density) }) { if (clock.chart === id) clock.point(null, null, null) }
    })
}

/** Follows a finger that was held still for a moment, until it is lifted. */
internal suspend fun PointerInputScope.holds(point: (Offset) -> Unit, leave: () -> Unit) = awaitEachGesture {
    val down = awaitFirstDown(requireUnconsumed = false)
    val left = withTimeoutOrNull(150) {
        while (true) {
            val change = awaitPointerEvent().changes.firstOrNull { it.id == down.id } ?: return@withTimeoutOrNull
            if (!change.pressed || change.isConsumed || (change.position - down.position).getDistance() > viewConfiguration.touchSlop) return@withTimeoutOrNull
        }
    }
    if (left != null) return@awaitEachGesture
    try {
        point(down.position)
        while (true) {
            val change = awaitPointerEvent().changes.firstOrNull { it.id == down.id } ?: break
            change.consume()
            if (!change.pressed) break
            point(change.position)
        }
    } finally { leave() }
}

@Composable
private fun Names(series: List<Series>, clock: ChartClock, start: Dp) {
    var all by remember { mutableStateOf(false) }
    val shown = if (all || series.size <= 12) series else series.take(10)
    FlowRow(Modifier.padding(start = start), Arrangement.spacedBy(16.dp), Arrangement.spacedBy(6.dp)) {
        for (s in shown) Row(
            Modifier.clickable(null, null) { clock.line = if (clock.line == s.owner) null else s.owner }, Arrangement.spacedBy(8.dp), Alignment.CenterVertically,
        ) {
            Box(Modifier.size(12.dp, 2.dp).background(s.color, CircleShape))
            Text(s.name, Step.Caption, ink = if (clock.line == s.owner) Inks.Fg else Inks.FgMuted, lines = 1)
        }
        if (shown.size < series.size) Text("${series.size - shown.size} More", Step.Caption, Medium, Inks.FgMuted, Modifier.clickable(null, null) { all = true })
    }
}
