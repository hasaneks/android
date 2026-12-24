package build.servera.app.pages.logs

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.isImeVisible
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.input.key.KeyEventType
import androidx.compose.ui.input.key.key
import androidx.compose.ui.input.key.onPreviewKeyEvent
import androidx.compose.ui.input.key.type
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.selected
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.TextRange
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.KeyboardCapitalization
import androidx.compose.ui.text.input.TextFieldValue
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.Popup
import androidx.compose.ui.window.PopupProperties
import build.servera.core.logs.LogQuery
import build.servera.design.Corner
import build.servera.design.Depths
import build.servera.design.Ground
import build.servera.design.Icon
import build.servera.design.Icons
import build.servera.design.Inks
import build.servera.design.On
import build.servera.design.Round
import build.servera.design.Spinner
import build.servera.design.Step
import build.servera.design.Text
import build.servera.design.depth
import build.servera.design.type
import kotlinx.coroutines.delay

/** How long after the last key a search runs by itself. */
private const val PAUSE = 350L

/**
 * The search over the lines. It searches as one types, once the last word can be read; with a vocabulary it
 * suggests tags, fields and their values.
 */
@OptIn(ExperimentalLayoutApi::class)
@Composable
fun LogSearchField(
    value: String, modifier: Modifier = Modifier, vocabulary: LogQuery.Vocabulary? = null, /** The answer is taking a moment. */ busy: Boolean = false,
    onWriting: (Boolean) -> Unit = {}, search: (String) -> Unit,
) {
    var field by remember { mutableStateOf(TextFieldValue(value)) }
    var open by remember { mutableStateOf(false) }
    var active by remember { mutableStateOf<Int?>(null) }
    var slow by remember { mutableStateOf(false) }
    var focused by remember { mutableStateOf(false) }
    val focus = LocalFocusManager.current
    val asker = remember { FocusRequester() }
    val now by rememberUpdatedState(value)
    val text = field.text

    val offers = if (open && focused && vocabulary != null) remember(text, vocabulary) { LogQuery.suggestions(text, vocabulary) } else emptyList()
    // The offer that Return takes: while a tag is written the first is meant; a plain word means itself.
    val meant = when {
        offers.isEmpty() -> null
        active != null -> minOf(active!!, offers.size - 1)
        else -> LogQuery.lastWord(text).let { if (it.startsWith("@") || it.startsWith("-@")) 0 else null }
    }

    fun write(it: String) { field = TextFieldValue(it, TextRange(it.length)) }
    fun run(q: String) { val asked = q.trim(); if (asked != now) search(asked) }
    fun take(s: LogQuery.Suggestion) {
        write(LogQuery.taken(field.text, s))
        active = null
        if (s.whole) { run(field.text); open = false }
    }
    fun move(by: Int): Boolean {
        if (offers.isEmpty()) return false
        active = if (meant != null) (meant + by + offers.size) % offers.size else if (by > 0) 0 else offers.size - 1
        return true
    }

    // A search set elsewhere, by a line's field or a link, is written here.
    LaunchedEffect(value) { if (field.text.trim() != value) write(value) }
    LaunchedEffect(text) {
        if (text.trim() == now || !LogQuery.readable(text, vocabulary)) return@LaunchedEffect
        delay(PAUSE)
        run(text)
    }
    LaunchedEffect(busy) { slow = false; if (busy) { delay(250); slow = true } }
    // Who puts the keyboard away has done writing.
    val typing = WindowInsets.isImeVisible
    var typed by remember { mutableStateOf(false) }
    LaunchedEffect(typing) { if (typed && !typing && focused) focus.clearFocus(); typed = typing }

    Box(modifier.widthIn(max = 560.dp)) {
        val ink = Inks.Fg.color
        Row(
            Modifier.fillMaxWidth().heightIn(min = 36.dp).clip(CircleShape).background((if (focused) Inks.Bg else Inks.Field).color)
                .then(if (focused) Modifier.border(1.5.dp, ink, CircleShape) else Modifier)
                .clickable(null, null) { asker.requestFocus(); open = true }.padding(start = 14.dp, end = 4.dp),
            Arrangement.spacedBy(10.dp), Alignment.CenterVertically,
        ) {
            Box(Modifier.size(16.dp), Alignment.Center) { if (busy && slow) Spinner(14.dp) else Icon(Icons.Search, 16.dp, Inks.FgSubtle) }
            BasicTextField(
                field, { next ->
                    // What a phone's keyboard makes of a quote.
                    val plain = next.text.replace('“', '"').replace('”', '"')
                    if (plain != field.text) { open = true; active = null }
                    field = if (plain == next.text) next else next.copy(text = plain)
                },
                Modifier.weight(1f).focusRequester(asker)
                    .onFocusChanged { if (it.isFocused != focused) { focused = it.isFocused; open = focused; active = null; onWriting(focused) } }
                    .onPreviewKeyEvent { event ->
                        if (event.type != KeyEventType.KeyDown) return@onPreviewKeyEvent false
                        when (event.key) {
                            Key.DirectionDown -> move(1)
                            Key.DirectionUp -> move(-1)
                            Key.Tab -> if (meant != null) { take(offers[meant]); true } else false
                            // One step at a time: the offers, the search, the field.
                            Key.Escape -> { if (offers.isNotEmpty()) open = false else if (text.isNotEmpty()) { write(""); run("") } else focus.clearFocus(); true }
                            else -> false
                        }
                    }.semantics { contentDescription = "Search" },
                singleLine = true, textStyle = type(Step.Caption, mono = true, color = ink), cursorBrush = SolidColor(ink),
                keyboardOptions = KeyboardOptions(KeyboardCapitalization.None, autoCorrectEnabled = false, imeAction = ImeAction.Search),
                keyboardActions = KeyboardActions(onSearch = { if (meant != null) take(offers[meant]) else { open = false; run(text); focus.clearFocus() } }),
                decorationBox = { inner -> Box(contentAlignment = Alignment.CenterStart) { if (text.isEmpty()) Text("Search", Step.Body, ink = Inks.FgSubtle, lines = 1); inner() } },
            )
            if (text.isNotEmpty()) Round("Clear Search", modifier = Modifier.size(28.dp), onClick = { write(""); run("") }) { Icon(Icons.X, 16.dp, Inks.FgMuted) }
        }
        if (offers.isNotEmpty()) Popup(offset = with(LocalDensity.current) { IntOffset(0, 44.dp.roundToPx()) }, properties = PopupProperties(focusable = false)) { Offers(offers, meant, ::take) }
    }
}

@Composable
private fun Offers(offers: List<LogQuery.Suggestion>, meant: Int?, take: (LogQuery.Suggestion) -> Unit) = On(Ground.Over) {
    val shape = RoundedCornerShape(Corner.Menu.dp)
    val list = rememberLazyListState()
    LaunchedEffect(meant) { if (meant != null && list.layoutInfo.visibleItemsInfo.none { it.index == meant }) list.scrollToItem(meant) }
    LazyColumn(
        Modifier.width(288.dp).heightIn(max = 320.dp).depth(Depths.Float, shape).background(Inks.Surface.color, shape).clip(shape).padding(horizontal = 6.dp).semantics { contentDescription = "Suggestions" }, list,
        contentPadding = PaddingValues(vertical = 6.dp),
    ) {
        itemsIndexed(offers, key = { _, it -> it.text }) { i, offer ->
            Box(
                Modifier.fillMaxWidth().height(40.dp).clip(RoundedCornerShape(10.dp)).then(if (i == meant) Modifier.background(Inks.Surface3.color) else Modifier)
                    .clickable { take(offer) }.semantics { selected = i == meant }.padding(horizontal = 10.dp),
                Alignment.CenterStart,
            ) { Text(offer.text, Step.Caption, ink = Inks.Fg, mono = true, lines = 1, overflow = TextOverflow.MiddleEllipsis) }
        }
    }
}
