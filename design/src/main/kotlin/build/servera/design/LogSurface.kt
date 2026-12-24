package build.servera.design

import android.graphics.Canvas
import android.graphics.Paint
import android.graphics.Typeface
import androidx.compose.animation.core.animate
import androidx.compose.foundation.MutatePriority
import androidx.compose.foundation.gestures.ScrollableState
import androidx.compose.runtime.Stable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableDoubleStateOf
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.unit.IntSize
import build.servera.core.Format
import build.servera.core.logs.LogClock
import build.servera.core.logs.LogLayout
import build.servera.core.logs.LogLine
import build.servera.core.logs.LogType
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.launch
import kotlin.math.roundToInt

/** The colours lines are drawn in, as the page has them. */
internal data class LogInks(val fg: Int, val muted: Int, val subtle: Int, val danger: Int, val lit: Int, val found: Int, val marked: Int, val handle: Int)

/** What a list of lines is given, and whom it tells. */
internal class LogProps(
    val lines: List<LogLine> = emptyList(),
    val look: LogLayout.Look = LogLayout.Look(),
    /** Stays at the newest line until someone reads further up. */
    val follows: Boolean = true,
    /** The line to begin at, instead of the newest. */
    val start: Long? = null,
    /** A line to bring to the top. */
    val jump: LogJump? = null,
    val selected: Long? = null,
    /** What covers the foot of the list, and what stands at its end, in pixels. */
    val foot: Int = 0,
    /** There is more after the last line. */
    val further: Boolean = false,
    val still: Boolean = false,
    val onSelect: ((Long?) -> Unit)? = null,
    val onOlder: (() -> Unit)? = null,
    val onNewer: (() -> Unit)? = null,
    /** Whether someone reads what is there, or the list follows what comes. */
    val onReading: ((Boolean) -> Unit)? = null,
)

/** The screen's own fixed-width face. */
internal class LogFace : LogType {
    val paint = Paint(Paint.ANTI_ALIAS_FLAG or Paint.SUBPIXEL_TEXT_FLAG or Paint.LINEAR_TEXT_FLAG).apply { typeface = Typeface.MONOSPACE; hinting = Paint.HINTING_OFF }
    val word = Paint(Paint.ANTI_ALIAS_FLAG or Paint.SUBPIXEL_TEXT_FLAG).apply { typeface = Typeface.create("sans-serif-medium", Typeface.NORMAL) }

    override fun letter(size: Float): Float { paint.textSize = size; return paint.measureText("aaaaaaaaaaaaaaaa") / 16 }
    override fun fits(text: String, start: Int, end: Int, size: Float, width: Float): Int {
        paint.textSize = size
        // A row holds no more letters than this, however narrow they are: a long line is not measured whole for each of its rows.
        val until = minOf(end, start + (width / size * 8).toInt() + 8)
        val count = paint.breakText(text, start, until, true, width + 0.5f, null)
        return if (count > 0) count else if (text[start].isHighSurrogate() && start + 1 < end) 2 else 1
    }

    /** Where a letter of a row begins, from the row's own beginning. */
    fun x(shape: LogLayout.Shape, row: Int, at: Int, letter: Float): Float {
        val start = shape.start(row)
        return if (shape.even || at <= start) (at - start) * letter else paint.getRunAdvance(shape.text, start, shape.end(row), start, shape.end(row), false, at)
    }

    fun letter(shape: LogLayout.Shape, row: Int, x: Float, letter: Float): Int {
        val (start, end) = shape.start(row) to shape.end(row)
        return if (shape.even || start == end) (start + (x / letter).roundToInt()).coerceIn(start, end)
        else paint.getOffsetForAdvance(shape.text, start, end, start, end, false, maxOf(0f, x))
    }
}

/**
 * The lines of a log as one surface. Its place is known to the pixel: it stands on its newest line and follows
 * it, and whoever reads further up, or opens a line, stays where they are while lines come at either end.
 */
@Stable
internal class LogDriver(private val scope: CoroutineScope) {
    private val face = LogFace()
    val layout = LogLayout(face)
    private var props = LogProps()
    var inks by mutableStateOf<LogInks?>(null)
        private set

    /** How far it is scrolled. A fraction of a pixel is kept, or a slow finger would move nothing. */
    var offset by mutableDoubleStateOf(0.0)
        private set
    /** Counts what changed besides the place: the drawing asks for it. */
    var version by mutableIntStateOf(0)
        private set
    /** The newest line is out of sight. */
    var away by mutableStateOf(false)
        private set
    /** What was marked to be copied. */
    var marked by mutableStateOf<Marked?>(null)

    private var size = IntSize.Zero
    private var follows = true
    /** Closing the line that was opened at the end goes back to following. */
    private var resumes = false
    private var began = false
    private var reading: Boolean? = null
    private var width = 0
    /** Where a way that is under way began: what is loaded above moves it too. */
    private var glideFrom: Double? = null

    /** What a finger does to the list; whatever it was gliding to is given up. */
    val scroll = ScrollableState { delta ->
        val next = (offset - delta).coerceIn(0.0, last.toDouble())
        val used = offset - next
        if (used != 0.0) { offset = next; moved() }
        used.toFloat()
    }

    /** How near the first or the last line someone comes before more is read. */
    private val near get() = 1500 * layout.look.unit
    /** At the newest line, give or take a little. */
    private val atEnd get() = 24 * layout.look.unit
    private fun px(points: Int) = (points * props.look.unit).roundToInt()

    val height: Int get() = size.height
    val contentHeight: Int get() = layout.height + props.foot
    private val last: Int get() = maxOf(0, contentHeight - size.height)
    private val top: Int get() = offset.roundToInt()

    fun update(next: LogProps, inks: LogInks) {
        val before = props
        props = next
        if (inks != this.inks) this.inks = inks
        // An opened line stays where it is, even as something comes over the foot of the list.
        if (before.selected == null && next.selected != null && began) { resumes = follows; follows = false }
        if (before.lines !== next.lines || before.look != next.look || before.foot != next.foot || !began) lay()
        if (before.selected != next.selected) select()
        val jump = next.jump
        if (jump != null && jump != before.jump) layout.place(jump.line)?.let { reach(jump.line) }
        look()
    }

    fun resized(now: IntSize) {
        if (now == size) return
        size = now
        if (now.width == 0) return
        if (now.width != width || !began) lay() else if (follows) put(last)
        look()
    }

    private fun put(to: Int) {
        offset = to.toDouble()
        version++
    }

    private fun lay() {
        if (size.width == 0 || size.height == 0) return
        width = size.width
        // What was read stays where it was.
        var held: Pair<Long, Double>? = null
        if (began && !follows) {
            val selected = props.selected?.let(layout::place)?.let(layout.items::get)?.takeIf { it.y < top + size.height && it.bottom > top }
            val seen = selected ?: layout.item(top + px(24))?.let(layout.items::get)
            if (seen != null) held = seen.line.id to layout.rowsY(seen) - offset
        }
        layout.lay(props.lines, props.look.copy(width = width.toFloat()))
        version++
        if (!began) {
            if (layout.items.isEmpty()) return
            began = true
            follows = props.follows
            val at = (props.start ?: props.selected)?.let(layout::place)
            if (at != null) { follows = false; centre(layout.span(layout.message(at))) } else if (follows) put(last)
        } else if (follows) {
            if (glideFrom == null) put(last)
        } else if (held != null) {
            // A line that was let go leaves its neighbour in its place.
            layout.items.getOrNull(layout.place(held.first) ?: 0)?.let { item ->
                val to = (layout.rowsY(item) - held.second).coerceIn(0.0, last.toDouble())
                glideFrom = glideFrom?.plus(to - offset)
                offset = to
            }
        }
    }

    /** Puts a message in the middle, or its beginning at the top when it is longer than the list. */
    private fun centre(span: IntRange) = put(minOf(last, maxOf(0, span.first - maxOf(px(40), (size.height - props.foot - (span.last - span.first)) / 2))))

    private fun select() {
        version++
        val selected = props.selected
        if (selected == null) {
            if (resumes && props.follows) { follows = true; put(last) }
            resumes = false
            return
        }
        val span = layout.span(layout.message(layout.place(selected) ?: return))
        val from = top + px(40)
        val until = top + size.height - props.foot - px(24)
        // Where it is out of sight, or longer than the list, it is put in place; where a part is in sight, only that far.
        if (span.first > top + size.height || span.last < top) centre(span)
        else if (span.last - span.first > until - from) { if (span.first > until - px(60)) put(minOf(last, span.first - px(40))) }
        else if (span.first < from) put(maxOf(0, span.first - px(40)))
        else if (span.last > until) put(minOf(last, span.last + px(24) + props.foot - size.height))
    }

    /** Brings a line to the top, and stays there while lines come. */
    private fun reach(line: Long) {
        follows = false
        glide { layout.place(line)?.let { layout.items[it].y - px(12) } ?: top }
    }

    /** Goes to a place that may move on the way, unless a finger takes over. */
    private fun glide(to: () -> Int) {
        fun target() = to().coerceIn(0, last)
        if (props.still) { put(target()); return arrived() }
        scope.launch {
            try {
                scroll.scroll(MutatePriority.Default) {
                    glideFrom = offset
                    animate(0f, 1f, animationSpec = Motion.travel()) { part, _ ->
                        val from = glideFrom ?: offset
                        offset = from + (target() - from) * part
                        look()
                    }
                }
                glideFrom = null
                arrived()
            } catch (e: CancellationException) { glideFrom = null; throw e }
        }
    }

    /** The list was moved by a person. */
    private fun moved() {
        follows = props.follows && offset >= last - atEnd && (props.selected == null || !resumes)
        if (!follows) resumes = false
        look()
    }

    /** It came to where it was told to go. Lines that arrived on the way have moved the end. */
    private fun arrived() { if (follows) put(last); look() }

    fun newest() {
        follows = props.follows
        resumes = false
        // From far away only the end of the way is shown.
        if (last - offset > size.height) put(last - size.height)
        glide { last }
        look()
    }

    fun scrollBy(delta: Float): Boolean {
        val before = offset
        scroll.dispatchRawDelta(-delta)
        return offset != before
    }

    private fun look() {
        if (!began) return
        val below = last - offset
        away = below > atEnd || props.further
        val isReading = !follows
        if (isReading != reading) { reading = isReading; props.onReading?.invoke(isReading) }
        if (offset < near) props.onOlder?.invoke()
        if (below < near) props.onNewer?.invoke()
    }

    // Asked of it

    /** Any line of a message opens it, and pressing the open one closes it. */
    fun press(line: Long) {
        val message = layout.messageOf(line) ?: return
        val isOpen = props.selected?.let(layout::place)?.let(message::contains) ?: false
        props.onSelect?.invoke(if (isOpen) null else layout.items[message[0]].line.id)
    }
    val opens: Boolean get() = props.onSelect != null

    /** The lines in sight. */
    val seen: IntRange get() {
        if (layout.items.isEmpty()) return IntRange.EMPTY
        return layout.item(top)!!..layout.item(top + size.height)!!
    }

    // Letters

    data class Spot(val line: Long, val letter: Int)

    sealed interface Marked {
        /** All of one message, also where another program wrote in between. */
        data class Message(val lines: List<Long>) : Marked
        /** From a letter of a line to one of another. */
        data class Letters(val from: Spot, val to: Spot) : Marked
    }

    /** The line at a point of the list's place on the screen; nothing under the last one. */
    fun line(at: Offset): Int? = (at.y + top).toInt().takeIf { it < layout.height }?.let(layout::item)

    /** The letter nearest to a point. */
    fun spot(at: Offset): Spot? {
        val y = (at.y + top).toInt()
        val item = layout.items[layout.item(y) ?: return null]
        val shape = item.shape
        val row = (y - layout.rowsY(item)).floorDiv(layout.row)
        return Spot(item.line.id, if (row < 0) 0 else if (row >= shape.rows) shape.end(shape.rows - 1) else face.letter(shape, row, at.x - layout.textX, layout.letter))
    }

    fun markMessage(place: Int) { marked = Marked.Message(layout.message(place).map { layout.items[it].line.id }) }
    fun markAll() {
        val (first, last) = (layout.items.firstOrNull() ?: return) to layout.items.last()
        marked = Marked.Letters(Spot(first.line.id, 0), Spot(last.line.id, last.shape.text.length))
    }

    /** Both ends of what is marked, the first one first. */
    fun ends(): Pair<Spot, Spot>? = when (val m = marked) {
        null -> null
        is Marked.Message -> layout.place(m.lines.last())?.let { Spot(m.lines.first(), 0) to Spot(m.lines.last(), layout.items[it].shape.text.length) }
        is Marked.Letters -> {
            val a = layout.place(m.from.line)
            val b = layout.place(m.to.line)
            if (a == null || b == null) null else if (a > b || a == b && m.from.letter > m.to.letter) m.to to m.from else m.from to m.to
        }
    }

    /** Where a letter's lower corner is on the screen: a handle hangs there. */
    fun corner(spot: Spot): Offset? {
        val item = layout.items[layout.place(spot.line) ?: return null]
        val shape = item.shape
        val row = (0 until shape.rows).firstOrNull { spot.letter <= shape.end(it) } ?: (shape.rows - 1)
        return Offset(layout.textX + face.x(shape, row, spot.letter.coerceIn(shape.start(row), shape.end(row)), layout.letter), (layout.rowsY(item) + (row + 1) * layout.row - top).toFloat())
    }

    /** The letters of a line that are marked. */
    private fun marks(place: Int, ends: Pair<Spot, Spot>?): IntRange? {
        val m = marked ?: return null
        val item = layout.items[place]
        val length = item.shape.text.length
        if (m is Marked.Message) return if (item.line.id in m.lines) 0 until length else null
        val a = layout.place(ends?.first?.line ?: return null) ?: return null
        val b = layout.place(ends.second.line) ?: return null
        if (place !in a..b) return null
        val start = if (place == a) minOf(ends.first.letter, length) else 0
        val end = if (place == b) minOf(ends.second.letter, length) else length
        return if (start < end || place > a && place < b) start until end else null
    }

    /** What Copy takes. */
    fun markedText(): String? = when (val m = marked) {
        null -> null
        is Marked.Message -> layout.text(m.lines.mapNotNull(layout::place))
        is Marked.Letters -> {
            val ends = ends()
            val a = ends?.first?.line?.let(layout::place)
            val b = ends?.second?.line?.let(layout::place)
            if (a == null || b == null) null else (a..b).mapNotNull { i -> marks(i, ends)?.let { layout.items[i].shape.text.substring(it.first, it.last + 1) } }.joinToString("\n")
        }
    }?.ifEmpty { null }

    // Drawing

    private val fill = Paint()

    fun draw(canvas: Canvas) {
        val inks = inks ?: return
        if (layout.items.isEmpty()) return
        val y = top
        val lit = layout.messageOf(props.selected)?.toHashSet().orEmpty()
        val ends = ends()
        face.paint.textSize = layout.look.size
        face.word.textSize = layout.look.size
        val metrics = face.paint.fontMetrics
        val baseline = (layout.row - (metrics.descent - metrics.ascent)) / 2 - metrics.ascent
        for (i in seen) draw(canvas, layout.items[i], y, baseline, inks, i in lit, marks(i, ends))
        if (ends != null) for (spot in listOf(ends.first, ends.second)) corner(spot)?.let { at ->
            fill.color = inks.handle
            fill.isAntiAlias = true
            canvas.drawRect(at.x - px(1), at.y - layout.row, at.x + px(1), at.y, fill)
            canvas.drawCircle(at.x, at.y + px(6), px(7).toFloat(), fill)
        }
    }

    private fun box(canvas: Canvas, color: Int, x: Float, y: Int, width: Float, height: Int) {
        fill.isAntiAlias = false
        fill.color = color
        canvas.drawRect(x, y.toFloat(), x + width, (y + height).toFloat(), fill)
    }

    private fun write(canvas: Canvas, text: String, paint: Paint, color: Int, x: Float, y: Float) { paint.color = color; canvas.drawText(text, x, y, paint) }

    private fun draw(canvas: Canvas, item: LogLayout.Item, top: Int, baseline: Float, inks: LogInks, lit: Boolean, marked: IntRange?) {
        val look = layout.look
        var y = item.y - top
        item.day?.let { day ->
            write(canvas, Format.dayLabel(day), face.word, inks.muted, look.inset, y + layout.dayHeight - 12 * look.unit)
            y += layout.dayHeight
        }
        val height = item.bottom - top - y
        if (lit) box(canvas, inks.lit, 0f, y, look.width, height)
        if (item.mark.fails) box(canvas, inks.danger, look.inset / 2 - if (look.inset > 24 * look.unit) 0f else 2 * look.unit, y, 3 * look.unit, height)
        val rowsY = layout.rowsY(item) - top
        val stacks = layout.stacks
        val headY = rowsY - if (stacks) layout.head(item) else 0
        if ((!stacks || layout.head(item) > 0) && !item.mark.goesOn) {
            // Several lines of one second say it once; opening one says it again.
            if (lit || stacks || !item.mark.sameTime) write(canvas, LogClock.text(item.line.at), face.paint, inks.subtle, look.inset, headY + baseline)
            look.columns.forEachIndexed { i, column ->
                var word = item.line.cells[column.id] ?: return@forEachIndexed
                if (word.length > column.letters && !stacks) word = word.take(column.letters - 1) + "…"
                val under = stacks && layout.headRows > 1
                val x = layout.columnX[i + 1] + (if (column.end && !stacks) (column.letters - word.length) * layout.letter else 0f) - if (under) layout.columnX[1] - look.inset else 0f
                val room = ((look.width - look.inset - x) / layout.letter).toInt()
                if (stacks && word.length > room) { if (room <= 1) return@forEachIndexed; word = word.take(room - 1) + "…" }
                write(canvas, word, face.paint, inks.muted, x, headY + baseline + if (under) layout.row else 0)
            }
        }
        rows(canvas, item, rowsY, baseline, inks, marked)
    }

    private fun rows(canvas: Canvas, item: LogLayout.Item, y: Int, baseline: Float, inks: LogInks, marked: IntRange?) {
        val shape = item.shape
        val plain = if (item.line.aside) inks.subtle else if (item.line.under) inks.muted else inks.fg
        val found = shape.found(layout.look.words)
        // Of a message with thousands of rows only those in sight are drawn.
        val first = maxOf(0, -y / layout.row)
        val last = minOf(shape.rows - 1, (size.height - y) / layout.row)
        for (row in first..last) {
            val rowY = y + row * layout.row
            val (start, end) = shape.start(row) to shape.end(row)
            fun fill(range: IntRange, color: Int) {
                val from = maxOf(range.first, start)
                val until = minOf(range.last + 1, end)
                if (from >= until) return
                val x = face.x(shape, row, from, layout.letter)
                box(canvas, color, layout.textX + x, rowY, face.x(shape, row, until, layout.letter) - x, layout.row)
            }
            if (start == end) { if (marked != null) box(canvas, inks.marked, layout.textX, rowY, layout.letter, layout.row); continue }
            for (hit in found) fill(hit, inks.found)
            if (marked != null) fill(marked, inks.marked)
            var at = start
            fun run(until: Int, color: Int) {
                if (until <= at) return
                face.paint.color = color
                canvas.drawText(shape.text, at, until, layout.textX + face.x(shape, row, at, layout.letter), rowY + baseline, face.paint)
                at = until
            }
            for (span in shape.spans) if (span.end > start && span.start < end) {
                run(maxOf(span.start, start), plain)
                run(minOf(span.end, end), if (span.value) inks.muted else inks.subtle)
            }
            run(end, plain)
            if (shape.cut && row == shape.rows - 1) write(canvas, "…", face.paint, inks.subtle, layout.textX + face.x(shape, row, end, layout.letter), rowY + baseline)
        }
    }

    /** A line as it is read aloud. */
    fun spoken(item: LogLayout.Item): String =
        (listOfNotNull(if (item.mark.fails) "Error" else null, LogClock.text(item.line.at)) + item.line.cells.toSortedMap().values + item.shape.text).filter { it.isNotEmpty() }.joinToString(", ")
}
