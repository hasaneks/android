package build.servera.app.pages.logs

import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.foundation.background
import androidx.compose.foundation.gestures.Orientation
import androidx.compose.foundation.gestures.draggable
import androidx.compose.foundation.gestures.rememberDraggableState
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.draw.clip
import androidx.compose.ui.layout.Layout
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.unit.Constraints
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.dp
import androidx.compose.ui.zIndex
import build.servera.app.frame.KeepsSmall
import build.servera.app.model.LocalHome
import build.servera.design.AfterAMoment
import build.servera.design.Corner
import build.servera.design.Depths
import build.servera.design.Ground
import build.servera.design.Icon
import build.servera.design.Icons
import build.servera.design.Inks
import build.servera.design.LocalPageInsets
import build.servera.design.LocalWide
import build.servera.design.MenuButton
import build.servera.design.Motion
import build.servera.design.On
import build.servera.design.Skeleton
import build.servera.design.depth
import build.servera.design.onPane
import kotlinx.coroutines.launch
import kotlin.math.roundToInt

/** The least a search can be read in. */
private val LEAST = 144.dp

/**
 * What is above the lines: what else can be shown, the search, and the rest at the end. On a phone the first
 * has a row of its own, and the search has all of its row while someone writes.
 */
@Composable
fun LogToolbar(lead: (@Composable () -> Unit)? = null, search: @Composable (Modifier, onWriting: (Boolean) -> Unit) -> Unit, trail: @Composable () -> Unit) = KeepsSmall(1.35f) {
    var writing by remember { mutableStateOf(false) }
    if (LocalWide.current) Row(Modifier.fillMaxWidth().padding(horizontal = 20.dp).heightIn(min = 60.dp), Arrangement.spacedBy(8.dp), Alignment.CenterVertically) {
        if (lead != null) Box(Modifier.padding(end = 4.dp)) { lead() }
        Box(Modifier.weight(1f)) { search(Modifier.fillMaxWidth()) { writing = it } }
        trail()
    } else Column(Modifier.fillMaxWidth().padding(start = 20.dp, end = 20.dp, top = 10.dp), Arrangement.spacedBy(10.dp)) {
        lead?.invoke()
        Layout({
            Box { search(Modifier.fillMaxWidth()) { writing = it } }
            // It stays where it was while someone writes, out of sight and reach.
            Row(if (writing) Modifier.alpha(0f).clearAndSetSemantics { } else Modifier, Arrangement.spacedBy(8.dp), Alignment.CenterVertically) { trail() }
        }, Modifier.fillMaxWidth()) { parts, room ->
            val gap = 8.dp.roundToPx()
            val end = parts[1].measure(Constraints(maxWidth = room.maxWidth))
            val beside = writing || room.maxWidth - end.width - gap >= LEAST.roundToPx()
            val field = parts[0].measure(Constraints.fixedWidth(if (beside && !writing) room.maxWidth - end.width - gap else room.maxWidth))
            layout(room.maxWidth, if (beside) maxOf(field.height, end.height) else field.height + gap + end.height) {
                if (beside) end.place(room.maxWidth - end.width, 0) else end.place(0, field.height + gap)
                // Last, so that it lies over what it covers.
                field.place(0, 0)
            }
        }
    }
}

/** The rest of what can be done with the lines. */
@Composable
fun LogMenu(menu: @Composable () -> Unit) = MenuButton("More", menu = { menu() }) {
    Box(Modifier.size(36.dp).background(Inks.Surface2.color, CircleShape), Alignment.Center) { Icon(Icons.Ellipsis, ink = Inks.Fg) }
}

/**
 * The lines and the open one: beside each other, one over the other, or on a phone in a sheet that leaves the
 * lines above it to be read and pressed.
 */
@Composable
fun LogPlaces(
    open: Long?, close: () -> Unit, head: @Composable () -> Unit,
    /** Given whether the open line stands beside them, and how much of their foot it covers. */
    list: @Composable (beside: Boolean, foot: Dp?) -> Unit,
    detail: @Composable (id: Long, beside: Boolean) -> Unit,
) {
    val wide = LocalWide.current
    val route = LocalHome.current.route
    val leaves by rememberUpdatedState(close)
    // The system's way back closes the line before it leaves the page.
    DisposableEffect(open != null, route.place.near) {
        val escape: () -> Unit = { leaves() }
        if (open != null) route.escape = escape
        onDispose { if (route.escape === escape) route.escape = null }
    }
    // What is on its way out still shows what it was.
    var last by remember { mutableStateOf(open) }
    if (open != null) last = open
    val insets = LocalPageInsets.current
    BoxWithConstraints(Modifier.fillMaxSize().background(Inks.Bg.color)) {
        val beside = wide && maxWidth >= 1000.dp
        val room = maxHeight - insets.calculateTopPadding()
        val half = maxHeight * 0.5f
        Column(Modifier.fillMaxSize().padding(top = insets.calculateTopPadding())) {
            // What it says of a bar lies over the lines.
            Column(Modifier.zIndex(1f)) { head() }
            Row(Modifier.weight(1f).fillMaxWidth()) {
                Box(Modifier.weight(1f).fillMaxHeight()) { list(beside, if (!wide && open != null) half else null) }
                if (beside) AnimatedVisibility(open != null, enter = fadeIn(Motion.surface()), exit = fadeOut(Motion.leave())) {
                    Box(Modifier.padding(end = 16.dp, bottom = 16.dp + insets.calculateBottomPadding()).width((this@BoxWithConstraints.maxWidth * 0.34f).coerceIn(380.dp, 560.dp)).fillMaxHeight().onPane()) {
                        On(Ground.Pane) { last?.let { detail(it, true) } }
                    }
                }
            }
        }
        if (wide && !beside) AnimatedVisibility(open != null, enter = fadeIn(Motion.surface()), exit = fadeOut(Motion.leave())) {
            Box(Modifier.fillMaxSize().background(Inks.Bg.color).padding(top = insets.calculateTopPadding() + 8.dp)) { last?.let { detail(it, false) } }
        }
        if (!wide) DetailSheet(open != null, half, room, close, Modifier.align(Alignment.BottomCenter)) { last?.let { detail(it, false) } }
    }
}

/** Half the screen first, so that the lines stay in sight and another one can be pressed; drawn up, all of it. */
@Composable
private fun DetailSheet(open: Boolean, half: Dp, full: Dp, close: () -> Unit, modifier: Modifier, content: @Composable () -> Unit) {
    val density = LocalDensity.current
    val (low, high) = with(density) { half.toPx() to full.toPx() }
    val height = remember { Animatable(0f) }
    var tall by remember { mutableStateOf(false) }
    val scope = rememberCoroutineScope()
    LaunchedEffect(open, low, high) { height.animateTo(if (!open) 0f else if (tall) high else low, Motion.panel()); if (!open) tall = false }
    if (!open && height.value < 1f) return
    val pull = rememberDraggableState { by -> scope.launch { height.snapTo((height.value - by).coerceIn(0f, high)) } }
    val shape = RoundedCornerShape(topStart = Corner.Dialog.dp, topEnd = Corner.Dialog.dp)
    On(Ground.Over) {
        // It is as high as it will be, and slides: its words are not laid out anew at each step.
        Box(
            modifier.fillMaxWidth().height(with(density) { maxOf(height.targetValue, height.value).toDp() })
                .offset { IntOffset(0, (maxOf(height.targetValue, height.value) - height.value).roundToInt()) }
                .depth(Depths.Float, shape).background(Inks.Surface.color, shape).clip(shape)
                .draggable(pull, Orientation.Vertical, onDragStopped = { speed ->
                    val aim = height.value - speed * 0.15f
                    when {
                        aim < low * 0.6f -> close()
                        else -> { tall = aim > (low + high) / 2; height.animateTo(if (tall) high else low, Motion.panel()) }
                    }
                }),
        ) {
            Box(Modifier.padding(top = 6.dp).size(36.dp, 4.dp).background(Inks.Surface3.color, CircleShape).align(Alignment.TopCenter))
            Box(Modifier.fillMaxSize().padding(top = 8.dp)) { content() }
        }
    }
}

/** Lines on their way. `stacks`: on a phone each has words of its own above it. */
@Composable
fun LogShapes(stacks: Boolean = false) {
    val wide = LocalWide.current
    val stacked = stacks && !wide
    AfterAMoment(Modifier.fillMaxSize()) {
        Column(Modifier.padding(start = 20.dp, end = 20.dp, top = 8.dp).clearAndSetSemantics { contentDescription = "Loading" }) {
            repeat(12) { i ->
                val long = (if (wide) 520 else if (stacked) 260 else 180).dp * floatArrayOf(0.75f, 1f, 0.5f, 0.9f)[i % 4]
                if (stacked) Column(Modifier.height(48.dp), Arrangement.spacedBy(10.dp, Alignment.CenterVertically)) { Skeleton(96.dp, 10.dp); Skeleton(long, 10.dp) }
                else Row(Modifier.height(24.dp), Arrangement.spacedBy(16.dp), Alignment.CenterVertically) { Skeleton(56.dp, 10.dp); Skeleton(long, 10.dp) }
            }
        }
    }
}
