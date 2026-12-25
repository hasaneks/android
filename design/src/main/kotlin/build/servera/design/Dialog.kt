package build.servera.design

import androidx.activity.compose.BackHandler
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.WindowInsetsSides
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.only
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawing
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.selection.SelectionContainer
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.ModalBottomSheetProperties
import androidx.compose.material3.SheetValue
import androidx.compose.material3.rememberModalBottomSheetState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.Stable
import androidx.compose.runtime.compositionLocalOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.layout.Layout
import androidx.compose.ui.semantics.paneTitle
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.Constraints
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import build.servera.core.code.Syntax
import build.servera.core.said
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.launch

enum class DialogSize(val width: Dp) { Small(440.dp), Medium(480.dp), Large(600.dp), Extra(720.dp) }

/** Closes the dialog this is in. */
val LocalDismiss = compositionLocalOf<() -> Unit> { {} }
/** The dialog scrolls as a whole. In one that does not, a part of it does: `ScrollsWithin`. */
internal val LocalScrolls = compositionLocalOf { true }
/** The dialog stays while it works. */
val LocalLocked = compositionLocalOf { false }

/** The buttons at the end that close the dialog: with one there is no X, which would be the same twice. */
@Stable
internal class WayOut { var count by mutableIntStateOf(0) }
internal val LocalWayOut = compositionLocalOf<WayOut?> { null }

/** The dialog says in itself what a toast would say. */
@Stable
internal class SaysNotes { var on by mutableStateOf(false) }
internal val LocalSaysNotes = compositionLocalOf<SaysNotes?> { null }

/**
 * Asks for something over the page, for as long as it is composed: on a phone a sheet as tall as what is in
 * it, on a wide window a dialog in its middle. It keeps the shape it opened with when the phone is turned or
 * unfolded: in the other one its content would be made anew, without what was typed and what is under way.
 * `locked` keeps it open while it works.
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun Dialog(onClose: () -> Unit, size: DialogSize = DialogSize.Medium, locked: Boolean = false, scrolls: Boolean = true, content: @Composable () -> Unit) {
    val toasts = LocalToasts.current
    val place = remember { Toasts.Place() }
    val says = remember { SaysNotes() }
    val returns = remember { Returns() }
    val close by rememberUpdatedState(onClose)
    val held by rememberUpdatedState(locked)
    val here = rememberHere()
    val opened = LocalWide.current
    val wide = remember { opened }
    DisposableEffect(toasts) {
        toasts?.show(place)
        onDispose { toasts?.closed(); toasts?.leave(place) }
    }
    @Composable fun inside(leave: () -> Unit, scroll: Boolean) = On(Ground.Over) {
        CompositionLocalProvider(
            LocalNotePlace provides place, LocalSaysNotes provides says, LocalReturns provides returns, LocalLocked provides locked, LocalScrolls provides scrolls, LocalWide provides wide,
            // Work that outlived the dialog has nothing to close: what is open by then is another one.
            LocalDismiss provides { if (!held && here()) leave() },
        ) {
            Column((if (scroll && scrolls) Modifier.verticalScroll(rememberScrollState()) else Modifier)) {
                content()
                if (!says.on) DialogNotes(Modifier.padding(start = 24.dp, end = 24.dp, bottom = 24.dp))
            }
        }
    }
    val over = Inks.Surface.on(Ground.Over, LocalDark.current)
    if (wide) {
        Dialog({ if (!held) close() }, DialogProperties(usePlatformDefaultWidth = false)) {
            Box(Modifier.imePadding().padding(24.dp).widthIn(max = size.width).fillMaxWidth().clip(RoundedCornerShape(Corner.Dialog.dp)).background(over)) { inside({ close() }, true) }
        }
    } else {
        val state = rememberModalBottomSheetState(skipPartiallyExpanded = true, confirmValueChange = { it != SheetValue.Hidden || !held })
        val scope = rememberCoroutineScope()
        // It ends below the status bar. Left to the sheet, the room for it depends on where the sheet is, and where
        // the sheet is on how high it is with that room: a tall one goes under the bar and trembles when it is moved.
        ModalBottomSheet(
            { close() }, Modifier.windowInsetsPadding(WindowInsets.safeDrawing.only(WindowInsetsSides.Top)).padding(top = 12.dp), sheetState = state, shape = RoundedCornerShape(topStart = Corner.Dialog.dp, topEnd = Corner.Dialog.dp), containerColor = over,
            scrimColor = Inks.Overlay.on(Ground.Page, LocalDark.current), dragHandle = null, properties = ModalBottomSheetProperties(shouldDismissOnBackPress = !locked),
        ) {
            inside({ scope.launch { state.hide() }.invokeOnCompletion { if (!state.isVisible) close() } }, true)
        }
    }
}

/** The dialog for something, while there is something. */
@Composable
fun <T : Any> Dialog(item: T?, onClose: () -> Unit, size: DialogSize = DialogSize.Medium, locked: Boolean = false, content: @Composable (T) -> Unit) {
    if (item != null) Dialog(onClose, size, locked) { content(item) }
}

/**
 * A dialog's content: its title, what it asks for, and its actions at the end, the main one last. On a phone
 * the actions stand under each other, the main one first.
 */
@Composable
fun DialogFrame(
    title: String, text: String? = null,
    /** Something went wrong, and the question is about going on anyway. */
    warning: Boolean = false,
    /** It went well: a check is drawn beside its title. */
    isDone: Boolean = false,
    /** Off for what is shown once: it ends with its own button only. */
    closes: Boolean = true,
    /** The buttons at the end, in the order they stand on a wide window: the way out first. */
    actions: List<@Composable () -> Unit> = emptyList(),
    content: (@Composable ColumnScope.() -> Unit)? = null,
) {
    val wayOut = remember { WayOut() }
    val wants = remember { Wants() }
    val dismiss = LocalDismiss.current
    val locked = LocalLocked.current
    val says = LocalSaysNotes.current
    DisposableEffect(says) { says?.on = true; onDispose { says?.on = false } }
    CompositionLocalProvider(LocalWayOut provides wayOut, LocalWants provides wants) {
        Column(Modifier.fillMaxWidth().padding(24.dp).semantics { paneTitle = title }) {
            Row(horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                Column(Modifier.weight(1f), Arrangement.spacedBy(6.dp)) {
                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalAlignment = Alignment.CenterVertically) {
                        if (warning) Icon(Icons.TriangleAlert, ink = Inks.Danger)
                        if (isDone) DrawnCheck(20.dp, Inks.Success)
                        Text(title, Step.Title, Semibold, Inks.Fg, header = true)
                    }
                    if (text != null) LinkedText(text, Step.Body, Inks.FgMuted)
                }
                if (closes && wayOut.count == 0) IconButton(Icons.X, "Close", 20.dp, enabled = !locked, modifier = Modifier.offset(x = 8.dp, y = (-6).dp)) { dismiss() }
            }
            if (content != null) Column((if (LocalScrolls.current) Modifier else Modifier.weight(1f, fill = false)).fillMaxWidth().padding(top = 20.dp), content = content)
            DialogNotes(Modifier.padding(top = 16.dp))
            if (actions.isNotEmpty()) DialogActions(actions, Modifier.padding(top = 24.dp))
        }
    }
}

/**
 * A long list in a dialog with `scrolls = false`: it takes the room that is left and scrolls in it, so the title
 * and the buttons stay in view. In a dialog that scrolls as a whole it is a plain column.
 */
@Composable
fun ColumnScope.ScrollsWithin(modifier: Modifier = Modifier, arrangement: Arrangement.Vertical = Arrangement.Top, content: @Composable ColumnScope.() -> Unit) =
    Column((if (LocalScrolls.current) Modifier else Modifier.weight(1f, fill = false).verticalScroll(rememberScrollState())).then(modifier).fillMaxWidth(), arrangement, content = content)

/** The buttons at the end of a dialog: in a row at the right, or on a phone one under the other with the main one first. */
@Composable
fun DialogActions(actions: List<@Composable () -> Unit>, modifier: Modifier = Modifier) {
    if (LocalWide.current) ActionRow(modifier) { actions.forEach { it() } }
    else CompositionLocalProvider(LocalFills provides true) {
        Column(modifier.fillMaxWidth(), Arrangement.spacedBy(10.dp)) { actions.asReversed().forEach { it() } }
    }
}

/**
 * Buttons in a row at the right, or one under the other with the last one first where the row has no room: a dialog
 * from a wide window keeps its shape when the phone is turned. They stay the same buttons either way, so what one
 * of them is doing goes on. `apart`: the first one stands at the left, out of the row's edge by this much.
 */
@Composable
fun ActionRow(modifier: Modifier = Modifier, apart: Dp? = null, content: @Composable () -> Unit) {
    var stacked by remember { mutableStateOf(false) }
    CompositionLocalProvider(LocalFills provides stacked) {
        Layout(content, modifier.fillMaxWidth()) { buttons, room ->
            val width = room.maxWidth
            val gap = (if (stacked) 10.dp else 8.dp).roundToPx()
            stacked = buttons.sumOf { it.maxIntrinsicWidth(Constraints.Infinity) } + gap * (buttons.size - 1) > width
            val placed = buttons.map { it.measure(Constraints(maxWidth = width)) }
            if (stacked) layout(width, placed.sumOf { it.height } + gap * (placed.size - 1)) {
                var y = 0
                for (button in placed.asReversed()) { button.placeRelative((width - button.width) / 2, y); y += button.height + gap }
            } else {
                val height = placed.maxOfOrNull { it.height } ?: 0
                layout(width, height) {
                    var x = width
                    for ((i, button) in placed.withIndex().reversed()) {
                        x -= button.width
                        button.placeRelative(if (i == 0 && apart != null) -apart.roundToPx() else x, (height - button.height) / 2)
                        x -= gap
                    }
                }
            }
        }
    }
}

/** A plain button at the end of a dialog, as its width asks. One that `leaves` closes it. */
@Composable
fun DialogButton(title: String, kind: Kind = Kind.Secondary, leaves: Boolean = false, enabled: Boolean = true, onClick: () -> Unit) {
    val way = LocalWayOut.current
    if (leaves && way != null) DisposableEffect(way) { way.count++; onDispose { way.count-- } }
    val fills = LocalFills.current
    Button(title, kind, if (fills) Scale.Tall else Scale.Regular, fill = fills, enabled = enabled, onClick = onClick)
}

/** "Cancel", which closes the dialog. */
@Composable
fun CancelButton(title: String = "Cancel") {
    val dismiss = LocalDismiss.current
    DialogButton(title, leaves = true, enabled = !LocalLocked.current) { dismiss() }
}

/** A dialog's main button where there is no work to wait for: "Done". */
@Composable
fun MainButton(title: String, leaves: Boolean = false, enabled: Boolean = true, onClick: () -> Unit) {
    val wants = LocalWants.current
    DialogButton(title, Kind.Primary, leaves, enabled) { if (wants?.isMissing() != true) onClick() }
}

/**
 * The last question before something that matters: what will happen, then Cancel and the action. With
 * `typing`, the name must be typed first. `perform` closes it.
 */
@Composable
fun QuestionFrame(
    title: String, action: String, text: String? = null, warning: Boolean = false,
    /** The words of whatever went wrong, as they came. */
    details: String? = null,
    danger: Boolean = true, typing: String? = null,
    /** What it does is known; until then it cannot be done. */
    ready: Boolean = true,
    more: (@Composable ColumnScope.() -> Unit)? = null, perform: suspend () -> Unit,
) {
    var typed by remember { mutableStateOf("") }
    // Why it could not be done, said where it was asked.
    var failure by remember { mutableStateOf<String?>(null) }
    val here = rememberHere()
    val parts = details != null || typing != null || failure != null || more != null
    DialogFrame(title, text, warning, actions = listOf(
        { CancelButton() },
        {
            WorkButton(action, if (danger) Kind.Danger else Kind.Primary, enabled = ready) {
                failure = null
                try { perform() } catch (e: CancellationException) { throw e } catch (e: Exception) { if (here()) failure = e.said else throw e }
            }
        },
    ), content = if (!parts) null else { {
        Column(verticalArrangement = Arrangement.spacedBy(16.dp)) {
            more?.invoke(this)
            if (details != null) CodeBlock(details, lang = Syntax.Lang.Output)
            if (typing != null) FormField("Type $typing to confirm", wants = if (typed == typing) null else if (typed.isEmpty()) "Type the name" else "That is another name") {
                Field("Name", typed, { typed = it }, mono = true, focusesFirst = true)
            }
            failure?.let { SelectionContainer { Text(it, Step.Body, ink = Inks.Danger) } }
        }
    } })
}

/** Whether what asks is still there: work goes on without it, and what became of it is then said elsewhere. */
@Composable
fun rememberHere(): () -> Boolean {
    val here = remember { booleanArrayOf(true) }
    DisposableEffect(here) { here[0] = true; onDispose { here[0] = false } }
    return remember(here) { { here[0] } }
}

/** The question as a dialog of its own, which closes when it is done. */
@Composable
fun Confirm(
    title: String, action: String, onClose: () -> Unit, text: String? = null, danger: Boolean = true, typing: String? = null, perform: suspend () -> Unit,
) = Dialog(onClose, DialogSize.Small) {
    val dismiss = LocalDismiss.current
    QuestionFrame(title, action, text, danger = danger, typing = typing) { perform(); dismiss() }
}

/** What floats over a wide page without a window of its own: Search, the list of what needs someone. A press beside it closes it. */
@Composable
fun FloatLayer(close: () -> Unit, align: Alignment = Alignment.TopCenter, dims: Boolean = false, modifier: Modifier = Modifier, content: @Composable () -> Unit) {
    BackHandler(onBack = close)
    val shape = RoundedCornerShape(Corner.Panel.dp)
    Box(Modifier.fillMaxSize().background(if (dims) Inks.Overlay.color else androidx.compose.ui.graphics.Color.Transparent).clickable(null, null, onClick = close), align) {
        On(Ground.Over) {
            Box(modifier.depth(Depths.Float, shape).clip(shape).background(Inks.Surface.color).clickable(null, null) {}) { content() }
        }
    }
}
