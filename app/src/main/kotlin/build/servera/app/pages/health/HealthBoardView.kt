package build.servera.app.pages.health

import androidx.compose.animation.ExperimentalSharedTransitionApi
import androidx.compose.animation.animateBounds
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.VectorConverter
import androidx.compose.foundation.background
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.gestures.awaitTouchSlopOrCancellation
import androidx.compose.foundation.gestures.drag
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.relocation.BringIntoViewRequester
import androidx.compose.foundation.relocation.bringIntoViewRequester
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.Layout
import androidx.compose.ui.layout.LookaheadScope
import androidx.compose.ui.layout.Placeable
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.selected
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.Constraints
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.round
import androidx.compose.ui.zIndex
import build.servera.core.health.HealthBlock
import build.servera.core.health.moved
import build.servera.design.Corner
import build.servera.design.Depths
import build.servera.design.Dialog
import build.servera.design.DialogButton
import build.servera.design.DialogFrame
import build.servera.design.Field
import build.servera.design.FormField
import build.servera.design.Hairline
import build.servera.design.Icon
import build.servera.design.Icons
import build.servera.design.Inks
import build.servera.design.Kind
import build.servera.design.LocalDismiss
import build.servera.design.Medium
import build.servera.design.MenuButton
import build.servera.design.MenuItem
import build.servera.design.MenuSection
import build.servera.design.Motion
import build.servera.design.PickerButton
import build.servera.design.RowMenu
import build.servera.design.Segmented
import build.servera.design.Step
import build.servera.design.Switch
import build.servera.design.Text
import build.servera.design.depth
import build.servera.design.pressRow
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch

/** From how wide a page on a pane shares its row with another. */
private val TWO = 700.dp

/** Lines need the whole width of a tablet. */
private fun own(block: HealthBlock) = if (block.kind == HealthBlock.LINES || block.kind == HealthBlock.ASKED) 940.dp else TWO

/** A block on its way to another place: it follows the finger over the others. */
private class Held(val id: String, /** Where it was taken. */ val from: Rect) {
    val by = Animatable(Offset.Zero, Offset.VectorConverter)
    /** The block it last made way for: it moves on only once another one is reached. */
    var over: String? = null
}

/**
 * What stands on Health, two by two where there is room. While it is arranged each block has a menu and is moved
 * by its head, since the rest of it scrolls the page.
 */
@OptIn(ExperimentalSharedTransitionApi::class)
@Composable
fun HealthBoardView(blocks: List<HealthBlock>, view: HealthView, model: HealthModel, board: HealthBoard, editing: Boolean, services: List<Pair<String, String>>, /** The one to bring into view. */ wanted: String?, brought: () -> Unit) {
    val frames = remember { HashMap<String, Rect>() }
    var held by remember { mutableStateOf<Held?>(null) }
    var order by remember { mutableStateOf<List<String>?>(null) }
    var edited by remember { mutableStateOf<HealthBlock?>(null) }
    var width by remember { mutableStateOf(0.dp) }
    val scope = rememberCoroutineScope()
    val haptics = LocalHapticFeedback.current
    val density = LocalDensity.current
    val now by rememberUpdatedState(blocks)
    val shown = order?.mapNotNull { id -> blocks.firstOrNull { it.id == id } } ?: blocks

    fun drop(it: Held) {
        val ids = order
        scope.launch {
            it.by.animateTo((frames[it.id] ?: it.from).topLeft - it.from.topLeft, Motion.panel())
            if (held === it) { held = null; order = null }
        }
        if (ids != null && ids != now.map { b -> b.id }) board.change { all -> ids.mapNotNull { id -> all.firstOrNull { b -> b.id == id } } }
    }
    fun makeWay(it: Held, at: Offset) {
        val ids = order ?: return
        val over = ids.firstOrNull { id -> frames[id]?.contains(at) == true } ?: return
        if (over == it.id) { it.over = null; return }
        if (over == it.over) return
        val to = ids.indexOf(over)
        it.over = over
        order = ids.filter { id -> id != it.id }.toMutableList().apply { add(minOf(to, size), it.id) }
        haptics.performHapticFeedback(HapticFeedbackType.SegmentTick)
    }

    LaunchedEffect(editing) { if (!editing) { held = null; order = null } }
    // The gesture is the board's: a block that makes way under the finger would take it along.
    Box(Modifier.fillMaxWidth().then(if (!editing) Modifier else Modifier.pointerInput(Unit) {
        awaitEachGesture {
            val down = awaitFirstDown()
            val (id, frame) = frames.entries.firstOrNull { (id, f) -> f.contains(down.position) && now.any { it.id == id } } ?: return@awaitEachGesture
            // By its head, which is never its menu.
            if (down.position.y > frame.top + 48.dp.toPx() || down.position.x > frame.right - 60.dp.toPx()) return@awaitEachGesture
            val start = awaitTouchSlopOrCancellation(down.id) { change, _ -> change.consume() } ?: return@awaitEachGesture
            val one = Held(id, frame)
            order = now.map { it.id }
            held = one
            haptics.performHapticFeedback(HapticFeedbackType.GestureThresholdActivate)
            fun follow(at: Offset) { scope.launch { one.by.snapTo(at - down.position) }; makeWay(one, at) }
            follow(start.position)
            drag(start.id) { change -> change.consume(); follow(change.position) }
            drop(one)
        }
    })) {
        LookaheadScope {
            BlockGrid(shown.map { if (it.wide) Dp.Infinity else own(it) }, { width = with(density) { it.toDp() } }, { i, frame -> shown.getOrNull(i)?.let { frames[it.id] = frame } }) {
                for (block in shown) key(block.id) {
                    val sight = remember { BringIntoViewRequester() }
                    LaunchedEffect(wanted == block.id) { if (wanted == block.id) { delay(120); sight.bringIntoView(); brought() } }
                    HealthBlockView(
                        block, view, model, editing,
                        Modifier.animateBounds(this@LookaheadScope, boundsTransform = { _, _ -> Motion.panel() })
                            .bringIntoViewRequester(sight).alpha(if (held?.id == block.id) 0.25f else 1f),
                        if (!editing) null else { { BlockMenu(block, blocks, board, width >= own(block)) { edited = block } } },
                    )
                }
            }
        }
        held?.let { one ->
            val block = blocks.firstOrNull { it.id == one.id } ?: return@let
            val shape = RoundedCornerShape(Corner.Card.dp)
            Box(
                Modifier.zIndex(1f).offset { (one.from.topLeft + one.by.value).round() }.size(with(density) { one.from.width.toDp() }, with(density) { one.from.height.toDp() })
                    .depth(Depths.Float, shape).background(Inks.Surface.color, shape).clip(shape).clearAndSetSemantics { },
            ) { HealthBlockView(block, view, model, true, Modifier.matchParentSize()) }
        }
    }
    edited?.let { block -> Dialog({ edited = null }) { HealthBlockForm(block, services) { next -> board.change { all -> all.map { if (it.id == next.id) next else it } } } } }
}

@Composable
private fun BlockMenu(block: HealthBlock, blocks: List<HealthBlock>, board: HealthBoard, shares: Boolean, edit: () -> Unit) {
    val at = blocks.indexOfFirst { it.id == block.id }
    RowMenu("${block.shownTitle}: More") {
        MenuItem("Edit…", onClick = edit)
        // Nothing to choose where it has a row to itself anyway.
        if (shares) MenuItem(if (block.wide) "Half Width" else "Full Width") { board.change { all -> all.map { if (it.id == block.id) it.wide(!it.wide) else it } } }
        MenuItem("Move Up", enabled = at > 0) { board.change { it.moved(block.id, at - 1) } }
        MenuItem("Move Down", enabled = at < blocks.size - 1) { board.change { it.moved(block.id, at + 1) } }
        MenuSection { MenuItem("Remove", danger = true) { board.remove(block) } }
    }
}

/**
 * Panes side by side, two in a row where each has room, equally high. `rooms`: from how wide a page on each
 * shares its row with another.
 */
@Composable
fun BlockGrid(rooms: List<Dp>, measured: (Int) -> Unit = {}, placed: (Int, Rect) -> Unit = { _, _ -> }, content: @Composable () -> Unit) = Layout(content, Modifier.fillMaxWidth()) { parts, room ->
    val space = 12.dp.roundToPx()
    val width = room.maxWidth
    measured(width)
    fun shares(i: Int) = rooms[i].let { it != Dp.Infinity && width >= it.roundToPx() }
    val rows = ArrayList<List<Int>>()
    for (i in parts.indices) {
        val last = rows.lastOrNull()
        if (shares(i) && last?.size == 1 && shares(last[0])) rows[rows.size - 1] = last + i else rows += listOf(i)
    }
    val spots = ArrayList<Triple<Placeable, Int, Int>>()
    var y = 0
    for (row in rows) {
        val wide = if (shares(row[0])) (width - space) / 2 else width
        val high = row.maxOf { parts[it].maxIntrinsicHeight(wide) }
        row.forEachIndexed { n, i ->
            val x = n * (wide + space)
            spots += Triple(parts[i].measure(Constraints(wide, wide, high, high)), x, y)
            placed(i, Rect(Offset(x.toFloat(), y.toFloat()), Size(wide.toFloat(), high.toFloat())))
        }
        y += high + space
    }
    layout(width, maxOf(0, y - space)) { for ((one, x, top) in spots) one.placeRelative(x, top) }
}

/** What a block shows, for which services, and under what name. */
@Composable
private fun HealthBlockForm(given: HealthBlock, services: List<Pair<String, String>>, save: (HealthBlock) -> Unit) {
    // One that is gone from the project is no longer chosen.
    var block by remember { mutableStateOf(given.services(given.services.map { it.lowercase() }.filter { id -> services.any { it.first == id } })) }
    var name by remember { mutableStateOf(if (given.isNamed) given.title else "") }
    val dismiss = LocalDismiss.current
    val finish = { save(block.finished(name)); dismiss() }
    @Composable fun end(label: String, control: @Composable () -> Unit) = Row(horizontalArrangement = Arrangement.spacedBy(16.dp), verticalAlignment = Alignment.CenterVertically) {
        Text(label, Step.Body, Medium, Inks.Fg, Modifier.weight(1f))
        control()
    }
    DialogFrame("Edit ${HealthBlock.inMenu(given.usual)}", actions = listOf({ DialogButton("Cancel", leaves = true) { dismiss() } }, { DialogButton("Save", Kind.Primary, onClick = finish) })) {
        // No longer than the server keeps.
        Column(verticalArrangement = Arrangement.spacedBy(20.dp)) {
            FormField("Name") { Field("Name", name, { name = it.take(120) }, prompt = block.usual, submit = finish) }
            FormField("Shows") { PickerButton("Shows", block.kind, HealthBlock.kinds.map { it to HealthBlock.inMenu(HealthBlock.name(it)) }, asField = true) { block = block.kind(it) } }
            if (block.kind != HealthBlock.USAGE && services.size > 1) FormField("Services") { ChosenServices(block, services) { block = it } }
            if (block.kind == HealthBlock.LINES) {
                FormField("Search") { Field("Search", block.query, { block = block.query(it.take(200)) }, prompt = "timeout", mono = true, submit = finish) }
                end("Errors only") { Switch(block.errorsOnly, "Errors only") { block = block.errorsOnly(it) } }
            }
            if (block.kind == HealthBlock.ASKED) end("Status") { Segmented("Status", block.status, listOf("" to "All", "2xx" to "2xx", "4xx" to "4xx", "5xx" to "5xx")) { block = block.status(it) } }
            FormField("Description") { Field("Description", block.description, { block = block.description(it.take(500)) }, prompt = "Optional", submit = finish) }
        }
    }
}

/** Some of the services, or all: the menu stays while they are chosen. */
@Composable
private fun ChosenServices(block: HealthBlock, services: List<Pair<String, String>>, change: (HealthBlock) -> Unit) {
    val chosen = if (block.services.isEmpty()) "All" else services.filter { it.first in block.services }.joinToString(", ") { it.second }
    MenuButton("Services: $chosen", menu = {
        Ticked("All", block.services.isEmpty()) { change(block.services(emptyList())) }
        Hairline(Modifier.padding(vertical = 4.dp))
        for ((id, name) in services) Ticked(name, id in block.services) { change(block.services(if (id in block.services) block.services - id else block.services + id)) }
    }) {
        Row(
            Modifier.fillMaxWidth().clip(RoundedCornerShape(Corner.Control.dp)).background(Inks.Field.color).heightIn(min = build.servera.design.Size.Field).padding(horizontal = 14.dp),
            Arrangement.spacedBy(6.dp), Alignment.CenterVertically,
        ) {
            Text(chosen, Step.Body, ink = Inks.Fg, lines = 1, modifier = Modifier.weight(1f))
            Icon(Icons.ChevronDown, 14.dp, Inks.FgSubtle)
        }
    }
}

@Composable
internal fun Ticked(title: String, on: Boolean, press: () -> Unit) = Row(
    Modifier.fillMaxWidth().pressRow(onClick = press).semantics { selected = on }.heightIn(min = 46.dp).padding(horizontal = 16.dp, vertical = 8.dp),
    Arrangement.spacedBy(12.dp), Alignment.CenterVertically,
) {
    Box(Modifier.size(16.dp)) { if (on) Icon(Icons.Check, 16.dp) }
    Text(title, Step.Body, ink = Inks.Fg, lines = 2, modifier = Modifier.weight(1f))
}
