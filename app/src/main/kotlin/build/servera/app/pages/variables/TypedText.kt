package build.servera.app.pages.variables

import android.view.inputmethod.EditorInfo
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.Stable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.ExperimentalComposeUiApi
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.input.key.KeyEventType
import androidx.compose.ui.input.key.isShiftPressed
import androidx.compose.ui.input.key.key
import androidx.compose.ui.input.key.onPreviewKeyEvent
import androidx.compose.ui.input.key.type
import androidx.compose.ui.input.pointer.PointerEventPass
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.boundsInWindow
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.layout.positionInWindow
import androidx.compose.ui.platform.InterceptPlatformTextInput
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.SpanStyle
import androidx.compose.ui.text.TextLayoutResult
import androidx.compose.ui.text.TextRange
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.KeyboardCapitalization
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.input.OffsetMapping
import androidx.compose.ui.text.input.TextFieldValue
import androidx.compose.ui.text.input.TransformedText
import androidx.compose.ui.text.input.VisualTransformation
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import build.servera.app.model.LocalHome
import build.servera.core.variables.Reference
import build.servera.core.variables.ReferenceMatch
import build.servera.core.variables.References
import build.servera.core.variables.TypedReference
import build.servera.core.variables.VariableList
import build.servera.design.Inks
import build.servera.design.Regular
import build.servera.design.Size
import build.servera.design.Step
import build.servera.design.Text
import build.servera.design.fieldGround
import build.servera.design.type
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch

/**
 * What is typed in one field of a variable: its text, where the caret stands, and the variables it could lead
 * to. A `$` opens them; the arrows move, Enter or Tab takes one, Esc closes them.
 */
@Stable
class TypedText(
    text: String = "",
    /** A name has one line, and only what a name can have. */
    val isName: Boolean = false,
    /** The field takes the keyboard once it is on the screen. */
    internal var start: Start? = null,
    references: References? = null,
    /** The service the value belongs to, none for a shared one. */
    val service: String? = null, name: String = "",
) {
    sealed interface Start {
        data object All : Start
        data object End : Start
        data class At(val range: IntRange) : Start
    }
    enum class Press { Enter, Escape, Tab, BackTab, Up, Down }

    internal var value by mutableStateOf(TextFieldValue(text, TextRange(text.length)))
        private set
    val text: String get() = value.text
    var focused by mutableStateOf(false)
        internal set

    // What it can lead to

    var references: References? = references
        set(next) { if (next != field) { field = next; candidates = null; look() } }
    /** The variable's name: what suits it is offered first, and never the variable itself. */
    var name: String = name
        set(next) { if (next != field) { field = next; candidates = null; look() } }
    var typed by mutableStateOf<TypedReference?>(null)
        private set
    var matches by mutableStateOf(emptyList<ReferenceMatch>())
        private set
    var active by mutableIntStateOf(0)
    /** Another one is chosen in the place of the one that stands here; typing looks for it. */
    private var replacing: IntRange? = (start as? Start.At)?.range
    private val replaces = start is Start.At
    private var closed: Int? = null
    private var candidates: List<References.Candidate>? = null

    val offers: Boolean get() = typed != null && matches.isNotEmpty()

    // Whose it is

    var onEnter: () -> Unit = {}
    var onEscape: () -> Unit = {}
    /** Tab, where the list is closed; true: it went somewhere. */
    var onTab: (back: Boolean) -> Boolean = { false }
    var onBlur: () -> Unit = {}
    var onChange: () -> Unit = {}
    /** What was pasted; true: it was taken as something else than text. */
    var onPaste: (String) -> Boolean = { false }
    /** Another reference was taken in the place of one, and that was all there was to do here. */
    var onReplaced: (() -> Unit)? = null
    internal val asker = FocusRequester()

    init { look() }

    fun set(next: String) {
        value = TextFieldValue(next, TextRange(next.length))
        look()
    }

    fun focus() { runCatching { asker.requestFocus() } }

    internal fun select(range: TextRange) { value = value.copy(selection = range, composition = null) }

    /** Opens the list where the caret is, for a keyboard that hides its `$`. */
    fun offer() {
        focus()
        if (typed != null) return
        val at = value.selection
        val before = text.getOrNull(at.min - 1)
        put(at.min, at.max, if (before != null && (before in 'a'..'z' || before in 'A'..'Z' || before in '0'..'9' || before == '$')) "\${{" else "$")
    }

    fun take(candidate: References.Candidate) {
        val range = typed?.range ?: return
        active = 0
        replacing = null
        put(range.first, range.last + 1, Reference.written(candidate.path))
        focus()
        if (replaces) onReplaced?.invoke()
    }

    private fun put(from: Int, to: Int, with: String) = changed(TextFieldValue(text.replaceRange(from, to, with), TextRange(from + with.length)))

    /** True: the key was the list's, or its owner's. */
    internal fun press(key: Press): Boolean {
        if (offers && focused) when (key) {
            Press.Up, Press.Down -> { active = (active + (if (key == Press.Down) 1 else -1) + matches.size) % matches.size; return true }
            Press.Enter, Press.Tab -> { take(matches[active.coerceAtMost(matches.size - 1)].candidate); return true }
            Press.Escape -> { closed = typed?.range?.first; replacing = null; look(); return true }
            Press.BackTab -> {}
        }
        return when (key) {
            Press.Enter -> { onEnter(); true }
            Press.Escape -> { onEscape(); true }
            Press.Tab -> onTab(false)
            Press.BackTab -> onTab(true)
            Press.Up, Press.Down -> false
        }
    }

    /** What the keyboard made of it. `many`: Enter begins a line there. */
    internal fun type(next: TextFieldValue, many: Boolean) {
        val chunk = inserted(next)
        if (chunk == "\n" && (offers || !many)) { press(Press.Enter); return }
        // More than a letter at once was pasted, or is as good as pasted.
        if (chunk != null && chunk.length > 1 && onPaste(chunk)) return
        if (!isName) return changed(next)
        val name = VariableList.asName(next.text)
        changed(if (name == next.text) next else TextFieldValue(name, TextRange(next.selection.end.coerceAtMost(name.length))))
    }

    /** What came in the place of what was selected, when that is all that is different. */
    private fun inserted(next: TextFieldValue): String? {
        val (from, to) = value.selection.min to value.selection.max
        val size = next.text.length - (text.length - (to - from))
        if (size < 1 || next.text.length < from + size || !next.text.startsWith(text.substring(0, from)) || !next.text.endsWith(text.substring(to))) return null
        return next.text.substring(from, from + size)
    }

    internal fun line() = put(value.selection.min, value.selection.max, "\n")

    private fun changed(next: TextFieldValue) {
        val same = next.text == text
        value = next
        val old = replacing
        if (!same) {
            active = 0
            replacing = null
            val caret = next.selection.end
            // What is typed over a reference that is to be replaced looks for another one.
            if (old != null && caret > old.first && !next.text.startsWith("$", old.first))
                value = TextFieldValue(next.text.replaceRange(old.first, old.first, "\${{"), TextRange(caret + 3))
            onChange()
        } else if (old != null && next.selection != TextRange(old.first, old.last + 1)) replacing = null
        look()
    }

    private fun look() {
        val refs = references
        val at = value.selection
        val next = if (isName || refs == null) null else replacing?.let { TypedReference(it, "") } ?: if (at.collapsed) TypedReference.at(at.start, text) else null
        if (next == null && refs != null) closed = null
        if (next == null || refs == null || closed == next.range.first) {
            typed = null
            matches = emptyList()
            return
        }
        val all = candidates ?: refs.candidates(service, name).also { candidates = it }
        matches = ReferenceMatch.rank(next.query, all, name)
        typed = next
        active = active.coerceIn(0, maxOf(0, matches.size - 1))
    }
}

/** The measures of a value's text, in a field as in the list. */
object TypedMetrics {
    val line: Dp @Composable get() = with(LocalDensity.current) { 20.sp.toDp() }
    /** Over and under a value in a row, which the largest text makes higher than 36. */
    val room: Dp @Composable get() = maxOf(6.dp, (36.dp - line) / 2)
    /** A long value scrolls in its own field from here on. */
    val highest = 260.dp

    @Composable fun style(weight: FontWeight = Regular) = type(Step.Caption, weight, mono = true, color = Inks.Fg.color).copy(lineHeight = 20.sp)
}

/** The braces of a reference step back, and one that leads nowhere is amber. */
private class ReferenceInks(private val typed: TypedText, private val references: References?, private val quiet: Color, private val broken: Color) : VisualTransformation {
    override fun filter(text: AnnotatedString): TransformedText {
        if (typed.isName || "\${{" !in text.text) return TransformedText(text, OffsetMapping.Identity)
        val out = AnnotatedString.Builder(text.text)
        for (part in Reference.split(text.text)) {
            val r = part.reference ?: continue
            val inside = part.text.substring(3, part.text.length - 2)
            val from = part.at + 3 + inside.length - inside.trimStart().length
            val to = part.at + 3 + inside.trimEnd().length
            out.addStyle(SpanStyle(quiet), part.at, from)
            out.addStyle(SpanStyle(quiet), to, part.at + part.text.length)
            if (references?.gap(r, typed.service) != null) out.addStyle(SpanStyle(broken), from, to)
        }
        return TransformedText(out.toAnnotatedString(), OffsetMapping.Identity)
    }

    // A new one with the same words and colours is the same: the field lays its text out once.
    override fun equals(other: Any?) = other is ReferenceInks && other.typed === typed && other.references === references && other.quiet == quiet && other.broken == broken
    override fun hashCode() = typed.hashCode()
}

/**
 * A field for a name, a value, or a text of many lines. It stands exactly where the text it opens over stood,
 * and grows with what is typed.
 */
@OptIn(ExperimentalComposeUiApi::class)
@Composable
fun TypedField(
    label: String, typed: TypedText, modifier: Modifier = Modifier, prompt: String = "", wrong: Boolean = false, weight: FontWeight = Regular,
    /** As high as this, whatever is in it: a text of many lines. */
    height: Dp? = null,
    /** A field of a form is higher than one that opens in a row. */
    tall: Boolean = false,
    /** Its list floats over the page; without that its owner shows it. */
    floats: Boolean = false,
) = key(typed) {
    val home = LocalHome.current
    val many = height != null
    val inset = if (tall) PaddingValues(14.dp, maxOf(10.dp, (Size.Field - TypedMetrics.line) / 2)) else PaddingValues(12.dp, TypedMetrics.room)
    val style = TypedMetrics.style(weight)
    val inks = ReferenceInks(typed, typed.references, Inks.FgSubtle.color, Inks.Warning.color)
    val scroll = rememberScrollState()
    var layout by remember { mutableStateOf<TextLayoutResult?>(null) }
    var bounds by remember { mutableStateOf(Rect.Zero) }
    LaunchedEffect(typed) {
        val start = typed.start ?: return@LaunchedEffect
        typed.start = null
        // A sheet on its way up does not give the keyboard yet.
        for (i in 0 until 20) { typed.focus(); if (typed.focused) break; delay(80) }
        when (start) {
            TypedText.Start.All -> typed.select(TextRange(0, typed.text.length))
            TypedText.Start.End -> typed.select(TextRange(typed.text.length))
            is TypedText.Start.At -> if (start.range.last < typed.text.length) typed.select(TextRange(start.range.first, start.range.last + 1))
        }
    }
    val top = with(LocalDensity.current) { inset.calculateTopPadding().toPx() }
    // What is typed here may let someone in: the keyboard is asked to learn nothing from it.
    InterceptPlatformTextInput({ request, next ->
        next.startInputMethod { info -> request.createInputConnection(info).also { info.imeOptions = info.imeOptions or EditorInfo.IME_FLAG_NO_PERSONALIZED_LEARNING } }
    }) {
        BasicTextField(
            typed.value, { typed.type(it, many) },
            modifier.fillMaxWidth().onGloballyPositioned { bounds = it.boundsInWindow() }.fieldGround(typed.focused, wrong)
                .then(if (height != null) Modifier.height(height) else Modifier.heightIn(max = TypedMetrics.highest)).verticalScroll(scroll).fillMaxWidth()
                .focusRequester(typed.asker).onFocusChanged {
                    if (it.isFocused) typed.focused = true
                    else if (typed.focused) {
                        typed.focused = false
                        // By then it is known whether the keyboard only moved within what is typed.
                        home.saving.launch { delay(30); if (!typed.focused) typed.onBlur() }
                    }
                }.onPreviewKeyEvent { event ->
                    val press = when (event.key) {
                        Key.Enter, Key.NumPadEnter -> if (event.isShiftPressed && !typed.isName) { if (event.type == KeyEventType.KeyDown) typed.line(); return@onPreviewKeyEvent true } else if (many && !typed.offers) null else TypedText.Press.Enter
                        Key.Escape -> TypedText.Press.Escape
                        Key.Tab -> if (event.isShiftPressed) TypedText.Press.BackTab else TypedText.Press.Tab
                        Key.DirectionUp -> TypedText.Press.Up
                        Key.DirectionDown -> TypedText.Press.Down
                        else -> null
                    }
                    if (press == null) false
                    // Esc is a way back too, when it is let go.
                    else if (event.type != KeyEventType.KeyDown) press == TypedText.Press.Escape
                    else typed.press(press) || typed.isName && (press == TypedText.Press.Tab || press == TypedText.Press.BackTab)
                }.semantics { contentDescription = label },
            textStyle = style, visualTransformation = inks, onTextLayout = { layout = it }, cursorBrush = SolidColor(Inks.Fg.color),
            keyboardOptions = KeyboardOptions(
                if (typed.isName) KeyboardCapitalization.Characters else KeyboardCapitalization.None, autoCorrectEnabled = false, keyboardType = KeyboardType.Ascii,
                imeAction = if (many) ImeAction.Default else if (typed.isName) ImeAction.Next else ImeAction.Done,
            ),
            keyboardActions = KeyboardActions(onNext = { typed.press(TypedText.Press.Enter) }, onDone = { typed.press(TypedText.Press.Enter) }),
            decorationBox = { inner ->
                Box(Modifier.padding(inset)) {
                    if (typed.text.isEmpty()) Text(prompt, Step.Caption, ink = Inks.FgSubtle, mono = typed.isName, lines = 1, modifier = Modifier.clearAndSetSemantics {})
                    inner()
                }
            },
        )
    }
    if (floats && typed.focused && typed.offers) {
        // In a text of many lines the list stands at the line, not at the field.
        val place = if (!many) bounds else typed.typed?.range?.first?.let { at -> layout?.takeIf { at <= it.layoutInput.text.length }?.getCursorRect(at) }
            ?.translate(bounds.left, bounds.top + top - scroll.value) ?: bounds
        FloatingOffers(typed, place, bounds, many)
    }
}

/** A press outside what is being typed in takes the keyboard from it, once whatever was pressed has done its work. */
@Stable
class PressWatch {
    /** What is open, and where it stands in the window. */
    internal var fields: List<TypedText> = emptyList()
    internal var inside = Rect.Zero
}

/** The page whose presses may leave a field. */
@Composable
fun Modifier.leavesFields(watch: PressWatch): Modifier {
    val focus = LocalFocusManager.current
    val scope = rememberCoroutineScope()
    var origin by remember { mutableStateOf(Offset.Zero) }
    return onGloballyPositioned { origin = it.positionInWindow() }.pointerInput(watch) {
        awaitEachGesture {
            val down = awaitFirstDown(requireUnconsumed = false, pass = PointerEventPass.Initial)
            val outside = !watch.inside.contains(down.position + origin)
            // A page that is only moved leaves nothing.
            var moved = false
            while (true) {
                val change = awaitPointerEvent(PointerEventPass.Final).changes.firstOrNull { it.id == down.id } ?: break
                if ((change.position - down.position).getDistance() > viewConfiguration.touchSlop) moved = true
                if (!change.pressed) break
            }
            if (!moved && outside && watch.fields.any { it.focused }) scope.launch {
                delay(80)
                if (watch.fields.any { it.focused }) focus.clearFocus()
            }
        }
    }
}

/** What is typed in stands here: a press in it leaves nothing. */
@Composable
fun Modifier.staysOnPress(watch: PressWatch, vararg fields: TypedText): Modifier {
    DisposableEffect(watch, *fields) { watch.fields = fields.toList(); onDispose { if (watch.fields.firstOrNull() === fields[0]) watch.fields = emptyList() } }
    return onGloballyPositioned { watch.inside = it.boundsInWindow() }
}
