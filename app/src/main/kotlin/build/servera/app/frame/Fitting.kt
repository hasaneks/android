package build.servera.app.frame

import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.layout.IntrinsicMeasurable
import androidx.compose.ui.layout.IntrinsicMeasureScope
import androidx.compose.ui.layout.Layout
import androidx.compose.ui.layout.LayoutModifier
import androidx.compose.ui.layout.Measurable
import androidx.compose.ui.layout.MeasureResult
import androidx.compose.ui.layout.MeasureScope
import androidx.compose.ui.unit.Constraints
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp

/** Says how wide something would like to be, for content that is composed by the room it gets and so cannot be asked. */
private class Ideal(val width: Int, val height: Int) : LayoutModifier {
    override fun MeasureScope.measure(measurable: Measurable, constraints: Constraints): MeasureResult {
        val placed = measurable.measure(constraints)
        return layout(placed.width, placed.height) { placed.place(0, 0) }
    }
    override fun IntrinsicMeasureScope.minIntrinsicWidth(measurable: IntrinsicMeasurable, height: Int) = width
    override fun IntrinsicMeasureScope.maxIntrinsicWidth(measurable: IntrinsicMeasurable, height: Int) = width
    override fun IntrinsicMeasureScope.minIntrinsicHeight(measurable: IntrinsicMeasurable, width: Int) = height
    override fun IntrinsicMeasureScope.maxIntrinsicHeight(measurable: IntrinsicMeasurable, width: Int) = height
}

/** Content that chooses by the room there is, in pixels; `ideal` is what it takes when there is enough. */
@Composable
fun ByRoom(ideal: Int, height: Int, modifier: Modifier = Modifier, content: @Composable (room: Int) -> Unit) =
    BoxWithConstraints(modifier.then(Ideal(ideal, height)), Alignment.CenterStart) { content(constraints.maxWidth) }

enum class Turn { First, Next, Last, Never }

/** A name of the path: when it gives way, and what it keeps to be known by. */
class PathPart(val turn: Turn, val keeps: Dp = 0.dp, val content: @Composable () -> Unit)

/** What a name keeps: never more than it fills, which would leave a gap after a short one. */
fun known(name: String, most: Dp): Dp = minOf(most, (name.length * 0.4f * 17).dp)
/** The number of a pull request with its mark and its arrow, and the first of its title. */
val NUMBER = 136.dp
/** More than any name is wide: it gives nothing away. */
val WHOLE = 4000.dp

fun share(room: Int, wants: List<Int>, turns: List<Turn>, keeps: List<Int>): List<Int> {
    val widths = wants.toMutableList()
    var over = widths.sum() - room
    for (turn in listOf(Turn.First, Turn.Next, Turn.Last)) for (i in widths.indices) if (turns[i] == turn && over > 0) {
        val given = minOf(over, maxOf(0, widths[i] - keeps[i]))
        widths[i] -= given
        over -= given
    }
    return widths
}

/** The names of the path beside each other. Where they have less room than they want, one after the other gives way. */
@Composable
fun PathRow(parts: List<PathPart>, modifier: Modifier = Modifier) = Layout({ for (part in parts) androidx.compose.foundation.layout.Box { part.content() } }, modifier) { measurables, constraints ->
    val gap = 2.dp.roundToPx()
    val room = if (constraints.hasBoundedWidth) constraints.maxWidth - gap * maxOf(0, measurables.size - 1) else Int.MAX_VALUE / 2
    val widths = share(room, measurables.map { it.maxIntrinsicWidth(constraints.maxHeight) }, parts.map { it.turn }, parts.map { it.keeps.roundToPx() })
    val placed = measurables.mapIndexed { i, it -> it.measure(Constraints(maxWidth = widths[i].coerceAtLeast(0), maxHeight = constraints.maxHeight)) }
    val width = placed.sumOf { it.width } + gap * maxOf(0, placed.size - 1)
    val height = placed.maxOfOrNull { it.height } ?: 0
    layout(width.coerceIn(constraints.minWidth, maxOf(constraints.minWidth, constraints.maxWidth)), height) {
        var x = 0
        for (one in placed) { one.place(x, (height - one.height) / 2); x += one.width + gap }
    }
}

/** Where the places start and how wide they are, and how wide the path is. */
fun fitBar(width: Int, path: Int, places: Int, actions: Int, gap: Int, leastPath: Int): Triple<Int, Int, Int> {
    val end = maxOf(0, width - actions - gap)
    val shown = minOf(places, maxOf(0, end - gap - minOf(path, leastPath)))
    val left = minOf(path, maxOf(0, end - gap - shown))
    return Triple(left, maxOf(left + gap, minOf((width - shown) / 2, end - shown)), shown)
}

/**
 * The path, the places and the actions on one line that is never wider than its room: the places stand in the
 * middle for as long as the path has room beside them, then the path gives way, then they scroll.
 */
@Composable
fun BarRow(modifier: Modifier = Modifier, path: @Composable () -> Unit, places: @Composable () -> Unit, actions: @Composable () -> Unit) = Layout({
    androidx.compose.foundation.layout.Box { path() }; androidx.compose.foundation.layout.Box { places() }; androidx.compose.foundation.layout.Box { actions() }
}, modifier) { all, constraints ->
    val gap = 8.dp.roundToPx()
    val end = all[2].measure(Constraints(maxHeight = constraints.maxHeight))
    val (left, start, middle) = fitBar(constraints.maxWidth, all[0].maxIntrinsicWidth(constraints.maxHeight), all[1].maxIntrinsicWidth(constraints.maxHeight), end.width, gap, 140.dp.roundToPx())
    val first = all[0].measure(Constraints(maxWidth = left, maxHeight = constraints.maxHeight))
    val second = all[1].measure(Constraints(maxWidth = middle, maxHeight = constraints.maxHeight))
    val height = constraints.maxHeight
    layout(constraints.maxWidth, height) {
        first.place(0, (height - first.height) / 2)
        second.place(start, (height - second.height) / 2)
        end.place(constraints.maxWidth - end.width, (height - end.height) / 2)
    }
}
