package build.servera.app.pages.logs

import androidx.compose.foundation.background
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.geometry.RoundRect
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.drawscope.clipPath
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.layout
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.stateDescription
import androidx.compose.ui.text.drawText
import androidx.compose.ui.text.rememberTextMeasurer
import androidx.compose.ui.unit.Constraints
import androidx.compose.ui.unit.dp
import build.servera.app.frame.KeepsSmall
import build.servera.core.Format
import build.servera.core.Tone
import build.servera.core.charts.TimeTicks
import build.servera.core.logs.LogBars
import build.servera.core.logs.LogSource
import build.servera.core.logs.LogSpan
import build.servera.design.Corner
import build.servera.design.Depths
import build.servera.design.Dot
import build.servera.design.Ground
import build.servera.design.Inks
import build.servera.design.On
import build.servera.design.Step
import build.servera.design.TABULAR
import build.servera.design.Text
import build.servera.design.depth
import build.servera.design.type

private val TALL = 40.dp

/**
 * How much was written over the span, and how much of it failed: a low map of the lines under it. Pressing a
 * bar goes into its step, dragging over some goes into theirs.
 */
@Composable
fun LogHistogram(bars: List<LogSource.Bar>?, modifier: Modifier = Modifier, enabled: Boolean = true, pick: (LogSpan) -> Unit) = KeepsSmall(1.35f) {
    /** From where the finger began to where it is. */
    var held by remember { mutableStateOf<Pair<Int, Int>?>(null) }
    val pointed = held?.takeIf { bars != null && maxOf(it.first, it.second) < bars.size }?.let { minOf(it.first, it.second)..maxOf(it.first, it.second) }
    val haptics = LocalHapticFeedback.current
    LaunchedEffect(held?.second) { if (held != null) haptics.performHapticFeedback(HapticFeedbackType.SegmentFrequentTick) }
    val spoken = remember(bars) { bars?.let { all -> "${Format.plural(all.sumOf { it.total }, "line")}, ${Format.plural(all.sumOf { it.errors }, "error")}" }.orEmpty() }
    val now by rememberUpdatedState(bars.orEmpty())
    val done by rememberUpdatedState(pick)

    BoxWithConstraints(modifier.fillMaxWidth().height(60.dp).clearAndSetSemantics { contentDescription = "Lines over time"; stateDescription = spoken }) {
        val measurer = rememberTextMeasurer(16)
        val words = type(Step.Micro, color = Inks.FgSubtle.color).copy(fontFeatureSettings = TABULAR)
        val density = LocalDensity.current
        val width = maxWidth.value
        val marks = remember(bars, width, density) {
            if (bars.isNullOrEmpty()) emptyList()
            else TimeTicks.marks(bars[0].at, bars.last().at.plusMillis((LogBars.step(bars) * 1000).toLong()), width, scale = density.fontScale.coerceAtLeast(1f)) { measurer.measure(it, words).size.width / density.density }
        }
        val empty = Inks.Surface2.color
        val plain = Inks.FgSubtle.color
        val red = Inks.Danger.color
        Box(
            Modifier.fillMaxSize().then(if (!enabled) Modifier else Modifier.pointerInput(Unit) {
                awaitEachGesture {
                    val down = awaitFirstDown()
                    fun at(x: Float) = LogBars.index(x / size.width, now.size)
                    val start = at(down.position.x)
                    if (start == null || down.position.y > (TALL + 4.dp).toPx()) return@awaitEachGesture
                    held = start to start
                    try {
                        while (true) {
                            val change = awaitPointerEvent().changes.firstOrNull { it.id == down.id } ?: break
                            // A finger that goes far up or down leaves the bars, and picks nothing.
                            if (change.isConsumed || kotlin.math.abs(change.position.y - down.position.y) > 80.dp.toPx()) break
                            change.consume()
                            val end = at(change.position.x) ?: break
                            held = start to end
                            if (!change.pressed) { LogBars.picked(now, minOf(start, end)..maxOf(start, end))?.let(done); break }
                        }
                    } finally { held = null }
                }
            }).drawBehind {
                val tall = TALL.toPx()
                val low = 2.dp.toPx()
                if (bars.isNullOrEmpty()) return@drawBehind drawRoundRect(empty, Offset(0f, tall - low), Size(size.width, low), CornerRadius(low / 2))
                val most = maxOf(1, bars.maxOf { it.total })
                val each = size.width / bars.size
                val apart = if (each > 3.dp.toPx()) 1.dp.toPx() else 0.25.dp.toPx()
                val wide = maxOf(0.5.dp.toPx(), each - 2 * apart)
                bars.forEachIndexed { i, bar ->
                    val on = pointed?.contains(i) == true
                    val share = if (pointed != null && !on) 0.4f else 1f
                    val x = i * each + apart
                    if (bar.total == 0) return@forEachIndexed drawRect(empty.copy(alpha = empty.alpha * share), Offset(x, tall - low), Size(wide, low))
                    val high = maxOf(low, bar.total.toFloat() / most * tall)
                    val round = CornerRadius(minOf(low, high / 2))
                    val shape = Path().apply { addRoundRect(RoundRect(Rect(Offset(x, tall - high), Size(wide, high)), topLeft = round, topRight = round)) }
                    drawPath(shape, plain.copy(alpha = plain.alpha * share * if (on) 0.6f else 0.3f))
                    if (bar.errors > 0) {
                        val part = maxOf(low, bar.errors.toFloat() / bar.total * high)
                        clipPath(shape) { drawRect(red.copy(alpha = red.alpha * share), Offset(x, tall - part), Size(wide, part)) }
                    }
                }
                for (mark in marks) {
                    val name = measurer.measure(mark.name, words)
                    drawText(name, topLeft = Offset(mark.x.dp.toPx() - name.size.width / 2, tall + 12.dp.toPx() - name.size.height / 2))
                }
            },
        )
        if (pointed != null && bars != null) Said(bars, pointed)
    }
}

/** What some bars hold, under them and never over the edges. */
@Composable
private fun Said(bars: List<LogSource.Bar>, range: IntRange) = On(Ground.Over) {
    val seen = bars.subList(range.first, range.last + 1)
    val errors = seen.sumOf { it.errors }
    val shape = RoundedCornerShape(Corner.Control.dp)
    Column(
        Modifier.layout { measurable, room ->
            val box = measurable.measure(Constraints(maxWidth = room.maxWidth))
            layout(0, 0) {
                val middle = (range.first + range.last + 1) / 2f / bars.size * room.maxWidth
                box.place((middle - box.width / 2f).toInt().coerceIn(0, maxOf(0, room.maxWidth - box.width)), 64.dp.roundToPx(), 1f)
            }
        }.depth(Depths.Float, shape).background(Inks.Surface.color, shape).padding(horizontal = 12.dp, vertical = 8.dp),
        Arrangement.spacedBy(2.dp),
    ) {
        Text(LogBars.span(bars, range).name(), Step.Caption, ink = Inks.FgMuted, tabular = true, lines = 1)
        Text(Format.plural(seen.sumOf { it.total }, "line"), Step.Caption, ink = Inks.Fg, tabular = true, lines = 1)
        if (errors > 0) Row(horizontalArrangement = Arrangement.spacedBy(6.dp), verticalAlignment = Alignment.CenterVertically) {
            Dot(Tone.Danger, size = 6.dp)
            Text(Format.plural(errors, "error"), Step.Caption, ink = Inks.Fg, tabular = true, lines = 1)
        }
    }
}
