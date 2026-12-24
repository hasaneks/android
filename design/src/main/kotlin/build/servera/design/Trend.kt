package build.servera.design

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.StrokeJoin
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.stateDescription
import androidx.compose.ui.unit.dp
import build.servera.core.Format
import java.time.Duration
import java.time.Instant

data class Reading(val at: Instant, val value: Double)

/** What was measured within the window, in order, cut where nothing was measured for longer than usual. */
fun stretches(points: List<Reading>, window: ClosedRange<Instant>): List<List<Reading>> {
    val all = points.filter { it.at in window && it.value.isFinite() }
    val steps = all.zipWithNext { a, b -> Duration.between(a.at, b.at).toMillis() }
    val usual = if (steps.size > 1) steps.sorted()[(steps.size - 1) / 2] else Long.MAX_VALUE / 4
    val out = ArrayList<ArrayList<Reading>>()
    all.forEachIndexed { i, reading -> if (i == 0 || steps[i - 1] > 2.5 * usual) out += arrayListOf(reading) else out.last() += reading }
    return out
}

/**
 * A figure and its line: what it is, how much now, and how it went. The line is drawn in the text's colour,
 * without axes: its shape is the point. Its points stand at their time, and a span nobody measured stays
 * empty. A finger held on it puts the value and the time under it in the figure's place.
 */
@Composable
fun Trend(
    label: String,
    /** Now, in words; null while it is read, "—" when nobody can say. */
    figure: String?,
    points: List<Reading>,
    /** What the line stands in: charts beside each other have the same one. */
    window: ClosedRange<Instant>,
    /** The most there can be: a hairline, and the scale reaches it. */
    limit: Double? = null,
    modifier: Modifier = Modifier, format: (Double) -> String,
) {
    var at by remember { mutableStateOf<Instant?>(null) }
    val lines = remember(points, window) { stretches(points, window) }
    val all = lines.flatten()
    val peak = maxOf(all.maxOfOrNull { it.value } ?: 0.0, 0.0)
    val top = maxOf(limit ?: 0.0, peak)
    val held = at?.let { t -> all.minByOrNull { Duration.between(it.at, t).abs() } }
    val haptics = LocalHapticFeedback.current
    LaunchedEffect(held?.at) { if (held != null) haptics.performHapticFeedback(HapticFeedbackType.SegmentFrequentTick) }
    val span = maxOf(Duration.between(window.start, window.endInclusive).toMillis(), 1)
    val spoken = (if (figure == "—") "Unknown" else figure ?: "Loading") + if (all.isEmpty()) "" else ", up to ${format(peak)}"
    Column(modifier.fillMaxWidth().onPane().clearAndSetSemantics { contentDescription = label; stateDescription = spoken }) {
        On(LocalGround.current.withPane) {
            Column(Modifier.padding(start = 20.dp, end = 20.dp, top = 16.dp)) {
                Text(held?.let { Format.time(it.at, false) } ?: label, Step.Caption, ink = Inks.FgMuted, tabular = true, lines = 1)
                val now = held?.let { format(it.value) } ?: figure
                Box(contentAlignment = Alignment.CenterStart) {
                    Text(now ?: " ", Step.Title, Semibold, Inks.Fg, tabular = true, lines = 1)
                    if (now == null) Skeleton(56.dp, 17.dp)
                }
            }
            val fg = Inks.Fg.color
            val border = Inks.BorderStrong.color
            val subtle = Inks.FgSubtle.color
            Canvas(Modifier.fillMaxWidth().padding(top = 12.dp).height(56.dp).pointerInput(window) {
                fun date(x: Float) = window.start.plusMillis((x / maxOf(size.width, 1) * span).toLong())
                holds({ at = date(it.x) }) { at = null }
            }) {
                fun x(t: Instant) = Duration.between(window.start, t).toMillis().toFloat() / span * size.width
                // A little air under the line and above its highest point.
                fun y(v: Double) = size.height - 10.dp.toPx() - (v / (if (top == 0.0) 1.0 else top)).toFloat() * (size.height - 13.dp.toPx())
                for (line in lines.filter { it.size > 1 }) {
                    val path = Path().apply { line.forEachIndexed { i, r -> if (i == 0) moveTo(x(r.at), y(r.value)) else lineTo(x(r.at), y(r.value)) } }
                    val under = Path().apply { addPath(path); lineTo(x(line.last().at), size.height); lineTo(x(line.first().at), size.height); close() }
                    drawPath(under, fg.copy(alpha = 0.05f))
                    drawPath(path, fg, style = Stroke(1.5.dp.toPx(), cap = StrokeCap.Round, join = StrokeJoin.Round))
                }
                if (limit != null && all.isNotEmpty()) drawLine(border, Offset(0f, y(limit)), Offset(size.width, y(limit)), 1.dp.toPx())
                // The first reading of all is the figure itself: a dot of it says nothing.
                if (all.size > 1) for (alone in lines.filter { it.size == 1 }.map { it[0] }) drawCircle(fg, 2.dp.toPx(), Offset(x(alone.at).coerceIn(3.dp.toPx(), size.width - 3.dp.toPx()), y(alone.value)))
                if (held != null) drawLine(subtle, Offset(x(held.at), 0f), Offset(x(held.at), size.height), 1.dp.toPx())
            }
        }
    }
}
