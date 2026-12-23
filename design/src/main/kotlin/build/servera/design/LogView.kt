package build.servera.design

import android.view.accessibility.AccessibilityManager
import androidx.activity.compose.BackHandler
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.Orientation
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.gestures.scrollable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.ime
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.overscroll
import androidx.compose.foundation.rememberOverscrollEffect
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.SideEffect
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.runtime.snapshotFlow
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clipToBounds
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.graphics.drawscope.drawIntoCanvas
import androidx.compose.ui.graphics.nativeCanvas
import androidx.compose.ui.graphics.toArgb
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.input.pointer.AwaitPointerEventScope
import androidx.compose.ui.input.pointer.PointerId
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.LayoutCoordinates
import androidx.compose.ui.layout.onPlaced
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.layout.positionInRoot
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.platform.LocalTextToolbar
import androidx.compose.ui.semantics.ScrollAxisRange
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.onClick
import androidx.compose.ui.semantics.scrollBy
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.verticalScrollAxisRange
import androidx.compose.ui.text.input.KeyboardCapitalization
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.max
import androidx.compose.ui.unit.sp
import build.servera.core.logs.LogColumn
import build.servera.core.logs.LogLayout
import build.servera.core.logs.LogLine

/*
 * A log, for any page that has one:
 *
 *     LogView(lines, Modifier.weight(1f), grows = true, words = listOf(needle), inset = 20.dp, dated = false, jump = jump)
 *
 * - `lines` are [LogLine]s, oldest first, each with a number of its own (`id`; for a build, its `seq`). Hand it a
 *   new list whenever something came: a list that was given is never changed afterwards, and one that only got
 *   more at its end costs next to nothing. `under` greys what a command printed, `level = "error"` marks a line
 *   red, `place` lets lines of one program read as one message. Take terminal colours out of a text first
 *   (`LogText.plain`).
 * - It needs a height: give it `weight(1f)` or `fillMaxSize()`, never a place inside something that scrolls. Its
 *   lines go under what covers the page's foot (`LocalPageInsets`), and end above it; `foot` says otherwise.
 * - With `grows` it stands on its newest line until someone reads further up; then "Newest" leads back.
 * - `jump` brings a line to the top, each time another [LogJump] is given.
 * - A line held marks its message to be copied, and the finger, or a handle, takes more or less of it.
 * - `onOlder` is called as the reader comes near the first line. Put what is older before the others in the next
 *   list: what was read stays where it is.
 */

/** A line to bring to the top. `time` tells two for the same line apart. */
data class LogJump(val line: Long, val time: Long = System.nanoTime())

/**
 * Lines of a log: the clock time, the message, a red bar beside an error and nothing else coloured. It fills
 * the place it is given and scrolls by itself; hundreds of thousands of lines are no trouble.
 */
@Composable
fun LogView(
    lines: List<LogLine>,
    modifier: Modifier = Modifier,
    /** More lines come: it stays at the newest until someone reads further up. */
    grows: Boolean = false,
    empty: String = "No lines yet",
    /** Has a search over its lines. */
    searches: Boolean = false,
    /** The columns between the time and the message; without any, a line's `source` has one. */
    columns: List<LogColumn>? = null,
    wraps: Boolean = true,
    /** Only the beginning of a very long message, for a list whose lines can be opened. */
    brief: Boolean = false,
    showsFields: Boolean = true,
    /** What was searched for, marked where it stands. */
    words: List<String> = emptyList(),
    /** The line to begin at, instead of the newest. */
    start: Long? = null,
    /** The line that is open, with all of its message. With `onSelect`, pressing a line opens it. */
    selected: Long? = null,
    onSelect: ((Long?) -> Unit)? = null,
    /** Reads further back, or further on; left out when there is nothing more. */
    onOlder: (() -> Unit)? = null,
    onNewer: (() -> Unit)? = null,
    /** Leads to the newest line when it is not in the list. */
    onNewest: (() -> Unit)? = null,
    /** Whether someone reads what is there, or the list follows what comes. */
    onReading: ((Boolean) -> Unit)? = null,
    /** What is wrong with the list while it shows: a server that has stopped answering. */
    note: String? = null,
    /** How far its words stand from its edges; without one, as far as a page's. */
    inset: Dp? = null,
    /** Says the day of its lines, unless they are all of today. */
    dated: Boolean = true,
    jump: LogJump? = null,
    /** What covers its foot; without one, what covers the page's, and the keyboard. */
    foot: Dp? = null,
) {
    val wide = LocalWide.current
    var search by remember { mutableStateOf("") }
    val word = search.trim()
    val shown = remember(lines, word, columns == null) {
        val fitting = if (word.isEmpty()) lines else lines.filter { it.text.contains(word, true) }
        if (columns == null && fitting.any { it.source != null }) fitting.map { line -> line.source?.let { line.with(mapOf("source" to it)) } ?: line } else fitting
    }
    val cols = columns ?: remember(lines) { lines.maxOfOrNull { it.source?.length ?: 0 }?.takeIf { it > 0 }?.let { listOf(LogColumn("source", minOf(it, 20))) } ?: emptyList() }
    val density = LocalDensity.current
    val side = inset ?: if (wide) 32.dp else 20.dp
    val typing = with(density) { WindowInsets.ime.getBottom(this).toDp() }
    val under = foot ?: max(LocalPageInsets.current.calculateBottomPadding(), typing)
    val look = with(density) {
        LogLayout.Look(cols, wraps, if (brief) 6 else Int.MAX_VALUE, showsFields, if (word.isEmpty()) words else listOf(word), !wide, side.toPx(), size = 13.sp.toPx(), dated = dated, unit = density.density)
    }
    Column(modifier) {
        if (searches && lines.isNotEmpty()) LogFilter(search, { search = it }, Modifier.padding(horizontal = inset ?: 20.dp, vertical = 12.dp))
        if (shown.isEmpty()) Box(Modifier.fillMaxWidth().then(if (searches) Modifier.weight(1f) else Modifier).padding(vertical = 24.dp), Alignment.Center) {
            Text(if (word.isEmpty()) empty else "Nothing matches", Step.Body, ink = Inks.FgMuted)
        } else {
            val scope = rememberCoroutineScope()
            val driver = remember { LogDriver(scope) }
            val props = LogProps(shown, look, grows, start, jump, selected, with(density) { (under + 12.dp).roundToPx() }, onNewer != null, stillMotion, onSelect, onOlder, onNewer, onReading)
            Box(Modifier.weight(1f).fillMaxWidth()) {
                LogSurface(driver, props)
                Row(Modifier.align(Alignment.BottomEnd).padding(end = inset ?: 20.dp, bottom = under + if (wide) 24.dp else 12.dp), Arrangement.spacedBy(8.dp)) {
                    // What it said stays while it leaves.
                    var said by remember { mutableStateOf(note) }
                    if (note != null) said = note
                    AnimatedVisibility(note != null, enter = fadeIn(Motion.surface()), exit = fadeOut(Motion.leave())) {
                        Row(Modifier.glass(CircleShape).heightIn(min = 36.dp).padding(horizontal = 16.dp), Arrangement.spacedBy(8.dp), Alignment.CenterVertically) {
                            Dot(build.servera.core.Tone.Warning)
                            Text(said.orEmpty(), Step.Caption, Medium, Inks.FgMuted)
                        }
                    }
                    AnimatedVisibility(driver.away && grows, enter = fadeIn(Motion.surface()), exit = fadeOut(Motion.leave())) {
                        Row(
                            Modifier.glass(CircleShape).clickable { if (onNewer != null) onNewest?.invoke(); driver.newest() }.heightIn(min = 36.dp).padding(start = 12.dp, end = 16.dp),
                            Arrangement.spacedBy(8.dp), Alignment.CenterVertically,
                        ) { Icon(Icons.ArrowDown, 16.dp); Text("Newest", Step.Caption, Medium, Inks.Fg) }
                    }
                }
            }
        }
    }
}

@Composable
private fun LogSurface(driver: LogDriver, props: LogProps) {
    val inks = LogInks(
        Inks.Fg.color.toArgb(), Inks.FgMuted.color.toArgb(), Inks.FgSubtle.color.toArgb(), Inks.Danger.color.toArgb(), Inks.Surface2.color.toArgb(),
        Inks.Fg.color.copy(alpha = 0.15f).toArgb(), Inks.Series1.color.copy(alpha = 0.3f).toArgb(), Inks.Series1.color.toArgb(),
    )
    SideEffect { driver.update(props, inks) }
    val focus = LocalFocusManager.current
    val haptics = LocalHapticFeedback.current
    val density = LocalDensity.current
    val typing by rememberUpdatedState(WindowInsets.ime.getBottom(density) > 0)
    var holding by remember { mutableStateOf(false) }
    var place by remember { mutableStateOf<LayoutCoordinates?>(null) }
    CopyMenu(driver, holding) { place }

    val ground = LocalGround.current
    val edge = (if (ground == Ground.Pane || ground == Ground.OverPane) Inks.Pane else if (ground == Ground.Over) Inks.Surface else Inks.Bg).color
    val bar by animateFloatAsState(if (driver.scroll.isScrollInProgress) 0.35f else 0f, Motion.surface(), label = "bar")
    val barInk = Inks.Fg.color
    val overscroll = rememberOverscrollEffect()
    Box(
        Modifier.fillMaxSize().clipToBounds().onSizeChanged(driver::resized).onPlaced { place = it }
            .semantics {
                verticalScrollAxisRange = ScrollAxisRange({ driver.offset.toFloat() }, { maxOf(0, driver.contentHeight - driver.height).toFloat() })
                scrollBy { _, y -> driver.scrollBy(y) }
            }
            .overscroll(overscroll).scrollable(driver.scroll, Orientation.Vertical, overscrollEffect = overscroll)
            .pointerInput(driver) {
                awaitEachGesture {
                    val down = awaitFirstDown()
                    val reach = 26.dp.toPx()
                    val ends = driver.ends()
                    // The nearer handle, of those a finger can mean.
                    val grabbed = ends?.toList()?.mapNotNull { spot -> driver.corner(spot)?.let { spot to (it + Offset(0f, 6.dp.toPx()) - down.position).getDistance() } }?.filter { it.second < reach }?.minByOrNull { it.second }?.first
                    if (ends != null && grabbed != null) {
                        down.consume()
                        val other = if (grabbed == ends.first) ends.second else ends.first
                        // The finger is under the letter it moves.
                        val above = (driver.corner(grabbed) ?: down.position) - down.position - Offset(0f, driver.layout.row / 2f)
                        holding = true
                        drags(driver, down.id) { at -> driver.spot(at + above)?.let { driver.marked = LogDriver.Marked.Letters(other, it) } }
                        holding = false
                        return@awaitEachGesture
                    }
                    var moved = false
                    val lifted = withTimeoutOrNull(viewConfiguration.longPressTimeoutMillis) {
                        while (true) {
                            val change = awaitPointerEvent().changes.firstOrNull { it.id == down.id } ?: return@withTimeoutOrNull
                            if (change.isConsumed || (change.position - down.position).getDistance() > viewConfiguration.touchSlop) { moved = true; return@withTimeoutOrNull }
                            if (!change.pressed) { change.consume(); return@withTimeoutOrNull }
                        }
                    } != null
                    if (moved) return@awaitEachGesture
                    val line = driver.line(down.position)
                    if (lifted) {
                        // While someone writes in the search, a tap beside it leaves it and opens nothing.
                        if (driver.marked != null) driver.marked = null else if (typing) focus.clearFocus() else if (line != null && driver.opens) driver.press(driver.layout.items[line].line.id)
                        return@awaitEachGesture
                    }
                    if (line == null) return@awaitEachGesture
                    haptics.performHapticFeedback(HapticFeedbackType.LongPress)
                    val from = driver.spot(down.position)
                    driver.markMessage(line)
                    holding = true
                    var far = false
                    drags(driver, down.id) { at ->
                        far = far || (at - down.position).getDistance() > viewConfiguration.touchSlop
                        val to = driver.spot(at)
                        if (far && from != null && to != null && from != to) driver.marked = LogDriver.Marked.Letters(from, to)
                    }
                    holding = false
                }
            }
            .drawBehind {
                driver.version; driver.marked
                drawIntoCanvas { driver.draw(it.nativeCanvas) }
                // Lines go under the top edge as if they faded out there.
                drawRect(Brush.verticalGradient(listOf(edge, edge.copy(alpha = 0f)), endY = 12.dp.toPx()), size = size.copy(height = 12.dp.toPx()))
                val all = driver.contentHeight.toFloat()
                if (bar > 0 && all > size.height) {
                    val tall = maxOf(36.dp.toPx(), size.height / all * size.height)
                    val y = (driver.offset / (all - size.height)).toFloat() * (size.height - tall)
                    drawRoundRect(barInk.copy(alpha = bar), Offset(size.width - 5.dp.toPx(), y), size.copy(width = 3.dp.toPx(), height = tall), CornerRadius(1.5.dp.toPx()))
                }
            },
    ) { if (speaks()) SpokenLines(driver, props.onSelect != null) }
}

/** Follows a finger until it is lifted; at an edge the list goes on under it. */
private suspend fun AwaitPointerEventScope.drags(driver: LogDriver, id: PointerId, to: (Offset) -> Unit) {
    var at: Offset? = null
    while (true) {
        val here = at
        val edge = 48.dp.toPx()
        val beyond = if (here == null) 0f else if (here.y < edge) here.y - edge else if (here.y > size.height - edge) here.y - (size.height - edge) else 0f
        val event = if (beyond == 0f) awaitPointerEvent() else withTimeoutOrNull(16) { awaitPointerEvent() }
        if (event == null) { driver.scrollBy(beyond / 3); to(here!!); continue }
        val change = event.changes.firstOrNull { it.id == id } ?: return
        if (!change.pressed) { change.consume(); return }
        if (change.position != change.previousPosition) { at = change.position; to(change.position) }
        change.consume()
    }
}

/** The system's own menu over what is marked, while nothing moves. */
@Composable
private fun CopyMenu(driver: LogDriver, holding: Boolean, place: () -> LayoutCoordinates?) {
    val toolbar = LocalTextToolbar.current
    val context = LocalContext.current
    val unit = LocalDensity.current
    BackHandler(driver.marked != null) { driver.marked = null }
    LaunchedEffect(driver, holding) {
        snapshotFlow { Triple(driver.marked, driver.scroll.isScrollInProgress, driver.offset) }.collect { (marked, moving, _) ->
            val ends = if (marked == null || holding || moving) null else driver.ends()
            val at = place()?.takeIf { it.isAttached }
            if (ends == null || at == null) return@collect toolbar.hide()
            val root = at.positionInRoot()
            val (from, to) = (driver.corner(ends.first) ?: return@collect) to (driver.corner(ends.second) ?: return@collect)
            val height = at.size.height.toFloat()
            val top = (from.y - driver.layout.row).coerceIn(0f, height)
            val bottom = (to.y + with(unit) { 14.dp.toPx() }).coerceIn(top, height)
            toolbar.showMenu(Rect(root.x, root.y + top, root.x + at.size.width, root.y + bottom), onCopyRequested = {
                driver.markedText()?.let { Clipboard.copy(context, it) }
                driver.marked = null
            }, onSelectAllRequested = { driver.markAll() })
        }
    }
    DisposableEffect(toolbar) { onDispose { toolbar.hide() } }
}

/** Someone hears the screen: only then the lines in sight are also there one by one. */
@Composable
private fun speaks(): Boolean {
    val manager = LocalContext.current.getSystemService(AccessibilityManager::class.java)
    var on by remember { mutableStateOf(manager.isTouchExplorationEnabled) }
    DisposableEffect(manager) {
        val listener = AccessibilityManager.TouchExplorationStateChangeListener { on = it }
        manager.addTouchExplorationStateChangeListener(listener)
        onDispose { manager.removeTouchExplorationStateChangeListener(listener) }
    }
    return on
}

@Composable
private fun SpokenLines(driver: LogDriver, opens: Boolean) {
    val seen by remember(driver) { derivedStateOf { driver.version; driver.offset; driver.seen } }
    val density = LocalDensity.current
    for (i in seen) {
        val item = driver.layout.items.getOrNull(i) ?: continue
        key(item.line.id) {
            Spacer(
                Modifier.offset { IntOffset(0, item.y - driver.offset.toInt()) }.fillMaxWidth().height(with(density) { item.height.toDp() }).semantics {
                    contentDescription = driver.spoken(item)
                    if (opens) onClick { driver.press(item.line.id); true }
                },
            )
        }
    }
}

/** The search over lines that are all here. */
@Composable
fun LogFilter(text: String, onChange: (String) -> Unit, modifier: Modifier = Modifier, prompt: String = "Search") {
    var focused by remember { mutableStateOf(false) }
    Row(
        modifier.widthIn(max = 560.dp).fillMaxWidth().heightIn(min = Size.Button).background(Inks.Field.color, CircleShape)
            .border(1.5.dp, if (focused) Inks.Fg.color else Color.Transparent, CircleShape).padding(start = 14.dp, end = 4.dp),
        Arrangement.spacedBy(10.dp), Alignment.CenterVertically,
    ) {
        Icon(Icons.Search, 16.dp, Inks.FgSubtle)
        BasicTextField(
            text, onChange, Modifier.weight(1f).onFocusChanged { focused = it.isFocused }.semantics { contentDescription = prompt }, singleLine = true,
            textStyle = type(Step.Caption, mono = true, color = Inks.Fg.color), cursorBrush = SolidColor(Inks.Fg.color),
            keyboardOptions = KeyboardOptions(KeyboardCapitalization.None, autoCorrectEnabled = false),
            decorationBox = { field -> Box(contentAlignment = Alignment.CenterStart) { if (text.isEmpty()) Text(prompt, Step.Body, ink = Inks.FgSubtle, lines = 1); field() } },
        )
        if (text.isNotEmpty()) Round("Clear Search", onClick = { onChange("") }) { Box(Modifier.size(28.dp), Alignment.Center) { Icon(Icons.X, 16.dp, Inks.FgMuted) } }
    }
}
