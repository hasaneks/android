package build.servera.app.pages.data

import android.graphics.Canvas
import android.graphics.Paint
import android.graphics.Typeface
import android.text.TextPaint
import android.text.TextUtils
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.foundation.gestures.Orientation
import androidx.compose.foundation.gestures.ScrollableState
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.gestures.scrollable
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.overscroll
import androidx.compose.foundation.rememberOverscrollEffect
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.SideEffect
import androidx.compose.runtime.Stable
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableDoubleStateOf
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.runtime.snapshotFlow
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clipToBounds
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.drawscope.inset
import androidx.compose.ui.graphics.nativeCanvas
import androidx.compose.ui.graphics.toArgb
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.ScrollAxisRange
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.horizontalScrollAxisRange
import androidx.compose.ui.semantics.onClick
import androidx.compose.ui.semantics.role
import androidx.compose.ui.semantics.scrollBy
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.stateDescription
import androidx.compose.ui.semantics.verticalScrollAxisRange
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import build.servera.core.data.BinaryValue
import build.servera.core.data.DataRow
import build.servera.core.data.GridColumn
import build.servera.core.data.GridSpot
import build.servera.core.data.GridValue
import build.servera.core.data.GridWidths
import build.servera.core.data.ValueKind
import build.servera.design.Corner
import build.servera.design.Dialog
import build.servera.design.DialogFrame
import build.servera.design.Icons
import build.servera.design.Inks
import build.servera.design.LocalWide
import build.servera.design.MenuItem
import build.servera.design.MenuPopup
import build.servera.design.MenuSection
import build.servera.design.Motion
import build.servera.design.draw
import build.servera.design.speaks
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.launch
import kotlin.math.ceil
import kotlin.math.floor
import build.servera.design.Size as Sizes

/*
 * Rows and columns with nothing around them: the one table of the Data place, for every database. It is drawn
 * by hand. Only the cells in view exist, so a million rows scroll like ten; the names stay above them, and the
 * first column in its place while the others pass under it.
 */

/** A menu said once, for a long press in a grid and the ⋯ of a page. */
sealed interface MenuEntry {
    class Item(val title: String, val danger: Boolean = false, val run: () -> Unit) : MenuEntry
    data object Line : MenuEntry
}

@Composable
fun MenuEntries(entries: List<MenuEntry>) {
    entries.forEachIndexed { i, entry -> if (entry is MenuEntry.Item) if (entries.getOrNull(i - 1) == MenuEntry.Line) MenuSection { Entry(entry) } else Entry(entry) }
}
@Composable private fun Entry(entry: MenuEntry.Item) = MenuItem(entry.title, danger = entry.danger, onClick = entry.run)

/** What a grid shows. Another one is made whenever something in it changed. */
class GridContent(
    val label: String, val columns: List<GridColumn>, val count: Int,
    /** A row, or null while it is on its way. */
    val row: (Int) -> DataRow?,
    val sorted: Int = -1, val desc: Boolean = false,
    /** The rows shown are the ones from before; the new ones are on their way. */
    val dim: Boolean = false,
    /** What the rows were asked by: another order or filter starts at the top again. */
    val top: Any = 0,
    val menu: ((GridSpot) -> List<MenuEntry>)? = null,
    val onRange: ((IntRange) -> Unit)? = null, val onOpen: ((Int) -> Unit)? = null,
)

/** The fonts and measures of the grid, at the size the reader asked for. */
internal class GridLook(private val density: Density) {
    private fun paint(size: Int, face: Typeface) = TextPaint(Paint.ANTI_ALIAS_FLAG or Paint.SUBPIXEL_TEXT_FLAG).apply { textSize = with(this@GridLook.density) { size.sp.toPx() }; typeface = face }
    val value = paint(13, Typeface.MONOSPACE)
    val name = paint(13, Typeface.create("sans-serif-medium", Typeface.NORMAL))
    val type = paint(12, Typeface.SANS_SERIF)
    val word = paint(12, Typeface.create(Typeface.SANS_SERIF, Typeface.ITALIC))
    fun px(dp: Float) = dp * density.density
    /** As high as a finger, and higher with larger type. */
    val row = ceil(maxOf(px(44f), value.fontSpacing + px(24f)))
    val gutter = px(8f)
    val pad = px(12f)
    /** The advance of one character of a value. */
    val mono = value.measureText("0")

    fun headWidth(column: GridColumn) = name.measureText(column.name) + (column.type?.let { type.measureText(it) + px(6f) } ?: 0f) + px(20f)
    /** The width that shows the name, the type and the longest value whole. */
    fun natural(column: GridColumn) = maxOf(px(GridWidths.NARROWEST), ceil(maxOf(headWidth(column), column.longest * mono) + 2 * pad))
}

internal class GridInks(val bg: Color, val subtle: Color, val selected: Color, val line: Color, val strong: Color, val fg: Color, val faint: Color, val change: Color, val soft: Color)

/** Where the grid is, kept by whoever shows it, and the way to send it somewhere. */
@Stable
class GridHandle {
    private var x by mutableFloatStateOf(0f)
    // Rows beyond the hundred thousandth stand further down than a Float can tell apart.
    private var y by mutableDoubleStateOf(0.0)
    private var spot by mutableStateOf<GridSpot?>(null)
    /** Raised when what is drawn is another. */
    private var version by mutableIntStateOf(0)
    private var width by mutableFloatStateOf(0f)
    private var height by mutableFloatStateOf(0f)
    internal var pressed by mutableIntStateOf(-1)
    internal var pressedHead by mutableIntStateOf(-1)

    internal var content: GridContent? = null
        private set
    private var look: GridLook? = null
    private var density: Density? = null
    private var foot = 0f
    private var top: Any? = null

    private var natural = emptyList<Float>()
    private var widths = emptyList<Float>()
    private var lefts = FloatArray(0)
    private var total = 0f

    internal val vertical = ScrollableState { by -> val from = y; y = (y - by).coerceIn(0.0, farthest); (from - y).toFloat() }
    internal val horizontal = ScrollableState { by -> val from = x; x = (x - by).coerceIn(0f, widest); from - x }

    private val row: Float get() = look?.row ?: 1f
    private val farthest: Double get() = maxOf(0.0, count * row.toDouble() + foot - (height - row))
    private val widest: Float get() = maxOf(0f, total + (look?.px(20f) ?: 0f) - width)
    private val count: Int get() = content?.count ?: 0
    /** Where the first column ends: the others pass under it. */
    private val frozen: Float get() = (look?.gutter ?: 0f) + (widths.firstOrNull() ?: 0f)

    internal fun update(next: GridContent, density: Density, foot: Float) {
        if (next === content && density == this.density && foot == this.foot) return
        if (density != this.density) { this.density = density; look = GridLook(density); natural = emptyList() }
        val other = content?.columns != next.columns || natural.isEmpty()
        content = next
        this.foot = foot
        lines.clear()
        spot?.let { if (it.row >= next.count || it.col >= next.columns.size) spot = null }
        if (other) { natural = next.columns.map(look!!::natural); measure() }
        if (top != next.top) { if (top != null) y = 0.0; top = next.top }
        if (height > 0) { y = y.coerceIn(0.0, farthest); x = x.coerceIn(0f, widest) }
        version += 1
    }

    internal fun resized(width: Float, height: Float) {
        val other = width != this.width
        this.width = width
        this.height = height
        if (other) { lines.clear(); measure() }
        if (look != null) { y = y.coerceIn(0.0, farthest); x = x.coerceIn(0f, widest) }
        version += 1
    }

    private fun measure() {
        val look = look ?: return
        val unit = look.px(1f)
        val fitted = GridWidths.fit(natural.map { it / unit }, (width - look.gutter) / unit - 20).map { it * unit }.toMutableList()
        // On a phone the first column stays in view, and leaves room for the others.
        if (width / unit < Sizes.Wide.value && fitted.isNotEmpty()) fitted[0] = minOf(fitted[0], maxOf(look.px(148f), look.mono * 16))
        widths = fitted
        lefts = FloatArray(fitted.size)
        var at = look.gutter
        for (i in fitted.indices) { lefts[i] = at; at += fitted[i] }
        total = at
    }

    // What is where

    /** The columns to be seen beside the first. */
    private fun seen(): IntRange {
        val from = (1 until widths.size).firstOrNull { lefts[it] + widths[it] > x + frozen } ?: return IntRange.EMPTY
        return from..((from until widths.size).lastOrNull { lefts[it] < x + width } ?: from)
    }
    private fun left(col: Int) = if (col == 0) 0f else lefts[col] - x
    private fun wide(col: Int) = if (col == 0) frozen else widths[col]
    private fun top(index: Int): Float = (index * row.toDouble() - y).toFloat() + row

    /** The rows in view, and some above and below them. */
    internal val range by derivedStateOf {
        version
        val first = maxOf(0, floor(y / row).toInt() - 6)
        first until maxOf(first, minOf(count, ceil((y + height - row) / row).toInt() + 6))
    }

    private fun column(at: Float): Int? = if (at < frozen) 0.takeIf { widths.isNotEmpty() } else (1 until widths.size).firstOrNull { at + x >= lefts[it] && at + x < lefts[it] + widths[it] }
    internal fun head(at: Offset): Int? = if (at.y < row) column(at.x) else null
    internal fun cell(at: Offset): GridSpot? {
        if (at.y < row) return null
        val index = floor((at.y - row + y) / row).toInt()
        if (index !in 0 until count || content?.row(index) == null) return null
        return GridSpot(index, column(at.x) ?: maxOf(0, widths.size - 1))
    }

    /** The name's capsule. */
    internal fun capsule(col: Int): Rect {
        version
        val look = look ?: return Rect.Zero
        val column = content?.columns?.getOrNull(col) ?: return Rect.Zero
        if (col >= widths.size) return Rect.Zero
        val from = left(col) + if (col == 0) look.gutter else 0f
        val to = left(col) + wide(col)
        val wanted = minOf(ceil(look.headWidth(column) + if (content?.sorted == col) look.px(20f) else 0f), to - from - look.px(4f))
        val tall = minOf(row - look.px(8f), look.px(28f) * maxOf(1f, row / look.px(44f)))
        val start = if (column.end) to - look.px(2f) - wanted else from + look.px(2f)
        return Rect(start, (row - tall) / 2, start + wanted, (row + tall) / 2)
    }
    internal fun place(index: Int) = Rect(0f, top(index), width, top(index) + row)

    // Going somewhere

    /** Puts the hand on a cell, and brings it into view. */
    fun select(next: GridSpot) {
        spot = next
        val look = look ?: return
        val at = next.row * row.toDouble()
        val room = height - row - look.px(56f)
        if (at < y) y = at else if (at + row > y + room) y = at + row - room
        y = y.coerceIn(0.0, farthest)
        if (next.col !in 1 until widths.size) { x = 0f; return }
        val from = lefts[next.col]
        val to = from + widths[next.col] + look.px(20f)
        if (from - frozen < x) x = from - frozen else if (to > x + width) x = minOf(to - width, from - frozen)
        x = x.coerceIn(0f, widest)
    }

    /** The new rows at the top went to their places: what was chosen stays chosen. */
    fun lost(rows: Int) { if (rows > 0) spot = spot?.let { at -> GridWidths.after(rows, at.row)?.let { at.copy(row = it) } } }

    // Drawing

    /** A row's words, each cut to its column, made the first time it is seen. */
    private class Line(val row: DataRow?, size: Int) { val cells = arrayOfNulls<Cell>(size) }
    private class Cell(val text: String, val width: Float, val word: Boolean)
    private val lines = HashMap<Int, Line>()

    private fun line(index: Int): Line {
        if (lines.size > 300) lines.keys.retainAll { it in range }
        return lines.getOrPut(index) { Line(content?.row(index), widths.size) }
    }

    /** What stands in a cell, in one line, and whether it is a value or a word about one. */
    private fun words(row: DataRow, col: Int): Pair<String, Boolean>? = when (val cell = row.cells.getOrNull(col)) {
        null, GridValue.None -> row.blank.getOrNull(col)?.takeIf { it.isNotEmpty() }?.let { it to true }
        GridValue.Null -> "NULL" to true
        is GridValue.Text -> {
            val binary = if (content?.columns?.getOrNull(col)?.kind == ValueKind.Binary) BinaryValue.of(cell.value, col in row.cut) else null
            if (cell.value.isEmpty()) "empty" to true
            else if (binary != null) binary.text to true
            // More than this never fits a cell.
            else cell.value.take(200).replace(breaks, " ") to false
        }
    }

    private fun cell(line: Line, col: Int, room: Float): Cell? {
        line.cells[col]?.let { return it }
        val look = look ?: return null
        val (text, word) = words(line.row ?: return null, col) ?: return null
        val paint = if (word) look.word else look.value
        val whole = paint.measureText(text)
        val shown = if (whole <= room + 0.5f) text else TextUtils.ellipsize(text, paint, room, TextUtils.TruncateAt.END).toString()
        return Cell(shown, if (whole <= room + 0.5f) whole else paint.measureText(shown), word).also { line.cells[col] = it }
    }

    /** The row read out: each name with its value. */
    internal fun spoken(index: Int): String {
        val row = line(index).row ?: return "Loading"
        val columns = content?.columns.orEmpty()
        return (listOfNotNull(
            if (row.changed.isNotEmpty()) "Changed, not applied" else null,
            if (row.state == DataRow.State.Removed) "Will be deleted" else if (row.state == DataRow.State.New) "New row, not applied" else null,
        ) + columns.indices.take(12).mapNotNull { col -> words(row, col)?.let { "${columns[col].name}: ${it.first}" } }).joinToString(", ")
    }

    internal fun paint(scope: DrawScope, inks: GridInks, open: Int, alpha: Float): Unit = with(scope) {
        version
        val look = look ?: return
        if (widths.isEmpty() || width <= 0) return
        val canvas = drawContext.canvas.nativeCanvas
        val columns = seen()
        val first = maxOf(0, floor(y / row).toInt())
        val shown = first until minOf(count, ceil((y + height - row) / row).toInt())
        canvas.save()
        canvas.clipRect(0f, row, width, height)
        if (alpha < 1f) canvas.saveLayerAlpha(0f, row, width, height, (alpha * 255).toInt())
        for (index in shown) {
            val line = line(index)
            val at = top(index)
            val ground = if (line.row?.state != null) inks.soft else if (pressed == index) inks.selected else if (spot?.row == index) inks.subtle else null
            if (ground != null) drawRect(ground, Offset(0f, at), Size(width, row))
        }
        canvas.save()
        canvas.clipRect(frozen, row, width, height)
        for (index in shown) for (col in columns) cell(look, canvas, inks, index, col)
        canvas.restore()
        for (index in shown) {
            cell(look, canvas, inks, index, 0)
            drawRect(inks.line, Offset(0f, top(index) + row - look.px(1f)), Size(width, look.px(1f)))
        }
        if (alpha < 1f) canvas.restore()
        canvas.restore()

        canvas.save()
        canvas.clipRect(frozen, 0f, width, row)
        for (col in columns) name(look, canvas, inks, col, open)
        canvas.restore()
        name(look, canvas, inks, 0, open)
        drawRect(inks.line, Offset(0f, row - look.px(1f)), Size(width, look.px(1f)))
        if (x > 0) drawRect(inks.strong, Offset(frozen - look.px(1f), 0f), Size(look.px(1f), minOf(height, maxOf(row, top(count)))))
    }

    private fun DrawScope.cell(look: GridLook, canvas: Canvas, inks: GridInks, index: Int, col: Int) {
        val line = line(index)
        val row = line.row
        val whole = row?.state != null
        val changed = !whole && row != null && col in row.changed
        val from = left(col)
        val at = top(index)
        if (changed) drawRect(inks.soft, Offset(from, at), Size(wide(col), look.row))
        val start = from + look.pad + if (col == 0) look.gutter else 0f
        val end = from + wide(col) - look.pad
        val middle = at + (look.row - look.px(1f)) / 2
        if (row == null) {
            if (col < 8) drawRoundRect(inks.selected, Offset(start, middle - look.px(4f)), Size((end - start) / 2, look.px(8f)), CornerRadius(look.px(4f)))
        } else cell(line, col, end - start)?.let { cell ->
            val ink = if (whole || changed) inks.change else if (cell.word) inks.faint else inks.fg
            val x = if (content?.columns?.get(col)?.end == true) end - cell.width else start
            write(canvas, cell.text, x, middle, if (cell.word) look.word else look.value, ink)
            if (row.state == DataRow.State.Removed) drawRect(ink, Offset(x, middle), Size(cell.width, look.px(1f)))
        }
        if (spot?.row == index && spot?.col == col) {
            val ring = look.px(1.5f)
            val edge = if (col == 0) look.gutter else from
            drawRoundRect(inks.fg, Offset(edge + ring / 2, at + ring / 2), Size(from + wide(col) - edge - ring, look.row - look.px(1f) - ring), CornerRadius(look.px(Corner.Xs)), Stroke(ring))
        }
    }

    private fun DrawScope.name(look: GridLook, canvas: Canvas, inks: GridInks, col: Int, open: Int) {
        val content = content ?: return
        val column = content.columns[col]
        val at = capsule(col)
        if (open == col || pressedHead == col) drawRoundRect(inks.selected, at.topLeft, at.size, CornerRadius(at.height / 2))
        val start = at.left + look.px(10f)
        var room = at.width - look.px(20f)
        if (content.sorted == col) {
            val side = look.px(14f)
            val left = start + room - side
            inset(left, at.center.y - side / 2, size.width - left - side, size.height - at.center.y - side / 2) { draw(if (content.desc) Icons.ArrowDown else Icons.ArrowUp, inks.fg) }
            room -= look.px(20f)
        }
        val whole = look.name.measureText(column.name)
        write(canvas, cut(column.name, whole, room, look.name), start, at.center.y, look.name, inks.fg)
        val left = room - whole - look.px(6f)
        if (column.type != null && left > look.px(18f)) write(canvas, cut(column.type!!, look.type.measureText(column.type), left, look.type), start + whole + look.px(6f), at.center.y, look.type, inks.faint)
    }
    private fun cut(text: String, whole: Float, room: Float, paint: TextPaint) = if (whole <= room + 1f) text else TextUtils.ellipsize(text, paint, maxOf(0f, room), TextUtils.TruncateAt.END).toString()

    private fun write(canvas: Canvas, text: String, x: Float, middle: Float, paint: TextPaint, ink: Color) {
        paint.color = ink.toArgb()
        canvas.drawText(text, x, middle - (paint.ascent() + paint.descent()) / 2, paint)
    }

    /** Where the bar at the end stands, and how long it is; null when all is in view. */
    internal fun bar(least: Float): Pair<Float, Float>? {
        val room = height - row - foot
        val all = count * row.toDouble()
        if (farthest <= 0 || room <= least) return null
        val long = maxOf(least, (room / all * room).toFloat())
        return row + (y / farthest).toFloat() * (room - long) to long
    }
    internal val down: ScrollAxisRange get() = ScrollAxisRange({ y.toFloat() }, { farthest.toFloat() })
    internal val across: ScrollAxisRange get() = ScrollAxisRange({ x }, { widest })

    private companion object { val breaks = Regex("\\s*\\n\\s*|\\t") }
}

/**
 * The grid of `content`. `foot`: what must stay clear at its end, the pill of changes and the places of a phone.
 * `head`: what a column's name opens, in a card on a wide window and in a sheet on a phone.
 */
@Composable
fun DataGrid(content: GridContent, handle: GridHandle, modifier: Modifier = Modifier, foot: Dp = 0.dp, head: (@Composable ColumnScope.(col: Int, close: () -> Unit) -> Unit)? = null) {
    val density = LocalDensity.current
    val haptics = LocalHapticFeedback.current
    SideEffect { handle.update(content, density, with(density) { foot.toPx() }) }
    LaunchedEffect(handle, content) { snapshotFlow { handle.range }.distinctUntilChanged().collect { if (!it.isEmpty()) content.onRange?.invoke(it) } }

    val inks = GridInks(Inks.Bg.color, Inks.BgSubtle.color, Inks.Surface2.color, Inks.Border.color, Inks.BorderStrong.color, Inks.Fg.color, Inks.FgSubtle.color, Inks.Change.color, Inks.ChangeSoft.color)
    val dim by animateFloatAsState(if (content.dim) 0.4f else 1f, Motion.surface(), label = "rows")
    val bar by animateFloatAsState(if (handle.vertical.isScrollInProgress) 0.35f else 0f, Motion.surface(), label = "bar")
    val overscroll = rememberOverscrollEffect()
    var asked by remember(handle) { mutableStateOf<Int?>(null) }
    var held by remember(handle) { mutableStateOf<Pair<Offset, List<MenuEntry>>?>(null) }
    val opens = head != null
    val work = rememberCoroutineScope()

    Box(modifier.fillMaxSize().clipToBounds()) {
        Box(
            Modifier.fillMaxSize().onSizeChanged { handle.resized(it.width.toFloat(), it.height.toFloat()) }
                .semantics {
                    contentDescription = content.label
                    verticalScrollAxisRange = handle.down
                    horizontalScrollAxisRange = handle.across
                    scrollBy { x, y -> handle.vertical.dispatchRawDelta(-y); handle.horizontal.dispatchRawDelta(-x); true }
                }
                .overscroll(overscroll)
                // Each finger goes one way: across or down, whichever it began with.
                .scrollable(handle.vertical, Orientation.Vertical, overscrollEffect = overscroll)
                .scrollable(handle.horizontal, Orientation.Horizontal)
                .pointerInput(handle, opens) {
                    detectTapGestures(
                        onPress = { at ->
                            // A finger that begins to scroll lights nothing.
                            val light = work.launch {
                                delay(80)
                                handle.head(at)?.takeIf { opens }?.let { handle.pressedHead = it }
                                handle.cell(at)?.takeIf { handle.content?.onOpen != null }?.let { handle.pressed = it.row }
                            }
                            tryAwaitRelease()
                            light.cancel()
                            handle.pressed = -1
                            handle.pressedHead = -1
                        },
                        onLongPress = { at ->
                            val entries = handle.cell(at)?.let { handle.content?.menu?.invoke(it) }
                            if (!entries.isNullOrEmpty()) { haptics.performHapticFeedback(HapticFeedbackType.LongPress); held = at to entries }
                        },
                        onTap = { at ->
                            val col = handle.head(at)
                            if (col != null) { if (opens) asked = col } else handle.cell(at)?.let { handle.content?.onOpen?.invoke(it.row) }
                        },
                    )
                }
                .drawBehind {
                    drawRect(inks.bg)
                    handle.paint(this, inks, asked ?: -1, dim)
                    if (bar > 0f) handle.bar(36.dp.toPx())?.let { (at, long) -> drawRoundRect(inks.fg.copy(alpha = bar), Offset(size.width - 5.dp.toPx(), at), Size(3.dp.toPx(), long), CornerRadius(1.5.dp.toPx())) }
                },
        ) { if (speaks()) Spoken(handle, content, opens) { asked = it } }

        // What is asked of a cell hangs where the finger was.
        held?.let { (at, entries) ->
            Box(Modifier.offset { IntOffset(at.x.toInt(), at.y.toInt()) }.size(1.dp)) { MenuPopup(true, { held = null }) { MenuEntries(entries) } }
        }
        val col = asked
        if (col != null && head != null && col < content.columns.size) {
            if (LocalWide.current) {
                val rect = handle.capsule(col)
                Box(Modifier.offset { IntOffset(rect.left.toInt(), rect.top.toInt()) }.size(with(density) { rect.width.toDp() }, with(density) { rect.height.toDp() }), Alignment.BottomStart) {
                    MenuPopup(true, { asked = null }) { Column(Modifier.width(288.dp).padding(horizontal = 8.dp)) { head(col) { asked = null } } }
                }
            } else Dialog({ asked = null }) { DialogFrame(content.columns[col].name) { head(col) { asked = null } } }
        }
    }
}

/** The names and the rows in view one by one, for whoever hears them. */
@Composable
private fun Spoken(handle: GridHandle, content: GridContent, opens: Boolean, ask: (Int) -> Unit) {
    val density = LocalDensity.current
    @Composable fun Said(at: () -> Rect, words: String, press: (() -> Unit)?, state: String? = null, heads: Boolean = false) {
        val size = at()
        Box(Modifier.offset { at().let { IntOffset(it.left.toInt(), it.top.toInt()) } }.size(with(density) { size.width.toDp() }, with(density) { size.height.toDp() }).semantics {
            contentDescription = words
            if (state != null) stateDescription = state
            if (heads) heading()
            if (press != null) { role = Role.Button; onClick { press(); true } }
        })
    }
    content.columns.forEachIndexed { col, column ->
        Said({ handle.capsule(col) }, column.name, if (opens) ({ ask(col) }) else null, if (content.sorted == col) (if (content.desc) "Descending" else "Ascending") else null, heads = !opens)
    }
    for (index in handle.range) Said({ handle.place(index) }, remember(content, index) { handle.spoken(index) }, content.onOpen?.let { { it(index) } })
}
