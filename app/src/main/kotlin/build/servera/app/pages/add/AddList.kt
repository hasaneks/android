package build.servera.app.pages.add

import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.foundation.background
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.interaction.collectIsPressedAsState
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawWithContent
import androidx.compose.ui.graphics.BlendMode
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.CompositingStrategy
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.input.nestedscroll.NestedScrollConnection
import androidx.compose.ui.input.nestedscroll.NestedScrollSource
import androidx.compose.ui.input.nestedscroll.nestedScroll
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.input.pointer.PointerEventType
import androidx.compose.ui.input.pointer.PointerType
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalSoftwareKeyboardController
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.onClick
import androidx.compose.ui.semantics.onLongClick
import androidx.compose.ui.semantics.role
import androidx.compose.ui.semantics.selected
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.SpanStyle
import androidx.compose.ui.text.buildAnnotatedString
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.text.withStyle
import androidx.compose.ui.unit.dp
import build.servera.design.Corner
import build.servera.design.Icon
import build.servera.design.Icons
import build.servera.design.Inks
import build.servera.design.LocalWide
import build.servera.design.MenuItem
import build.servera.design.MenuPopup
import build.servera.design.Motion
import build.servera.design.Skeleton
import build.servera.design.Spinner
import build.servera.design.Step
import build.servera.design.Text
import build.servera.design.largeType
import kotlinx.coroutines.delay

/**
 * What the field leads to: one list, steered from the field, the row in view lit. It keeps its height whatever
 * is in it, and fades where it goes on below. `beside`: something stands beside it, and the small hint is said there.
 */
@Composable
fun AddList(add: AddModel, view: AddView, beside: Boolean, modifier: Modifier = Modifier) {
    val list = rememberLazyListState()
    val keyboard = LocalSoftwareKeyboardController.current
    val current = add.current(view)?.id
    // A finger presses rows; only what is typed, or a key, puts one in view.
    val lit = add.picked != null || !add.isEmpty
    LaunchedEffect(add.follows) {
        val at = view.items.indexOfFirst { it.id == add.current(view)?.id }
        if (at < 0) return@LaunchedEffect
        val seen = list.layoutInfo.visibleItemsInfo.firstOrNull { it.index == at }
        if (seen == null || seen.offset < 0 || seen.offset + seen.size > list.layoutInfo.viewportEndOffset) list.scrollToItem(if (at < 4) 0 else at - 3)
    }
    val hides = remember(keyboard) {
        object : NestedScrollConnection {
            override fun onPreScroll(available: Offset, source: NestedScrollSource): Offset { if (source == NestedScrollSource.UserInput) keyboard?.hide(); return Offset.Zero }
        }
    }
    LazyColumn(
        modifier.nestedScroll(hides).graphicsLayer { compositingStrategy = CompositingStrategy.Offscreen }.drawWithContent {
            drawContent()
            val fade = 40.dp.toPx()
            if (list.canScrollForward) drawRect(Brush.verticalGradient(listOf(Color.Black, Color.Transparent), size.height - fade, size.height), Offset(0f, size.height - fade), blendMode = BlendMode.DstIn)
        }.semantics { contentDescription = view.ask },
        list, PaddingValues(start = 8.dp, end = 8.dp, bottom = 8.dp),
    ) {
        items(view.items, { it.id }) { item ->
            val shown = lit && item.id == current
            Column(Modifier.pointerInput(item.id) { awaitEachGesture { val event = awaitPointerEvent(); if (event.type == PointerEventType.Move && event.changes.any { it.type == PointerType.Mouse && !it.pressed }) add.point(item.id) } }) {
                if (item.heading != null) Box(Modifier.heightIn(min = if (item === view.items.first()) 32.dp else 40.dp).padding(start = 10.dp, end = 10.dp, bottom = 6.dp), Alignment.BottomStart) {
                    Text(item.heading, Step.Caption, ink = Inks.FgSubtle, header = true)
                }
                AddRow(item, shown, add.busy == item.id, add.failed?.takeIf { it.id == item.id }?.text ?: item.problem, item.hint ?: item.small.takeIf { !beside }) { add.choose(item) }
            }
            // What the row in view will need is read while it is looked at.
            if (shown) LaunchedEffect(item.id) { val ahead = item.ahead ?: return@LaunchedEffect; delay(250); ahead() }
        }
        if (view.waiting) item("waiting") { AddWaiting() }
    }
}

@Composable
private fun AddRow(item: AddItem, lit: Boolean, busy: Boolean, problem: String?, hint: String?, choose: () -> Unit) {
    val wide = LocalWide.current
    val large = largeType
    val leaves = item.leaves || item.act is AddItem.Act.Open
    var asks by remember { mutableStateOf(false) }
    val press = remember { MutableInteractionSource() }
    val pressed by press.collectIsPressedAsState()
    val (muted, strong) = Inks.FgMuted.color to Inks.Fg.color
    val name = remember(item, muted, strong) {
        buildAnnotatedString {
            withStyle(SpanStyle(muted)) { item.verb?.let { append("$it ") }; append(item.of.orEmpty()) }
            withStyle(SpanStyle(strong)) { append(item.name) }
        }
    }
    val menu = item.delete?.let { { asks = true } }
    val spoken = listOfNotNull(name.text, hint, problem).joinToString(", ") + if (leaves) ". Opens in the browser" else ""
    Row(
        Modifier.fillMaxWidth().clip(RoundedCornerShape(Corner.Menu.dp)).background(if (lit || pressed) Inks.Surface2.color else Color.Transparent)
            .combinedClickable(press, null, onLongClick = menu, onClick = choose)
            .clearAndSetSemantics { contentDescription = spoken; role = Role.Button; selected = lit; onClick { choose(); true }; if (menu != null) onLongClick("Show Menu") { menu(); true } }
            .heightIn(min = 44.dp).padding(horizontal = 10.dp, vertical = if (wide) 4.dp else 5.dp),
        Arrangement.spacedBy(12.dp), Alignment.CenterVertically,
    ) {
        Box(Modifier.size(24.dp), Alignment.Center) { if (busy) Spinner(18.dp) else item.mark?.let { AddMark(it) } }
        Column(Modifier.weight(1f)) {
            if (wide) Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                Text(name, Step.Lead, lines = 1, overflow = TextOverflow.MiddleEllipsis, modifier = Modifier.weight(1f, fill = false).alignByBaseline())
                if (hint != null) Text(hint, Step.Body, ink = Inks.FgSubtle, lines = 1, modifier = Modifier.weight(1f, fill = false).alignByBaseline())
            } else {
                Text(name, Step.Lead, lines = if (large) 4 else 2)
                if (hint != null) Text(hint, Step.Caption, ink = Inks.FgSubtle, lines = if (large) 3 else 1)
            }
            if (problem != null) Text(problem, if (wide) Step.Body else Step.Caption, ink = Inks.Danger, modifier = Modifier.padding(bottom = 4.dp))
        }
        if (leaves) Icon(Icons.ArrowUpRight, 16.dp, Inks.FgSubtle) else when (val end = item.end) {
            is AddItem.End.Said -> Text(end.text, if (wide) Step.Body else Step.Caption, ink = Inks.FgSubtle)
            // The largest text needs the room for the words.
            is AddItem.End.Logos -> if (!large) AddChoiceLogos(end.choice)
            null -> {}
        }
        item.delete?.let { delete -> MenuPopup(asks, { asks = false }) { MenuItem("Delete ${item.name}…", danger = true, onClick = delete) } }
    }
}

/** The shapes of rows, once waiting has lasted long enough to be noticed. */
@Composable
private fun AddWaiting() {
    var shown by remember { mutableStateOf(false) }
    LaunchedEffect(Unit) { delay(200); shown = true }
    val there by animateFloatAsState(if (shown) 1f else 0f, Motion.press(), label = "waiting")
    Column(Modifier.graphicsLayer { alpha = there }.clearAndSetSemantics { contentDescription = "Loading" }) {
        for (i in 0 until 7) Row(Modifier.fillMaxWidth().height(44.dp).padding(horizontal = 12.dp), Arrangement.spacedBy(14.dp), Alignment.CenterVertically) {
            Skeleton(20.dp, 20.dp, 10.dp)
            Skeleton(listOf(160.dp, 224.dp, 128.dp, 192.dp, 176.dp)[i % 5])
            Spacer(Modifier.weight(1f))
        }
    }
}
