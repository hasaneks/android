package build.servera.app.pages.code

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.text.BasicText
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.text.selection.SelectionContainer
import androidx.compose.foundation.verticalScroll
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.SideEffect
import androidx.compose.runtime.Stable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.runtime.snapshotFlow
import androidx.compose.runtime.withFrameNanos
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.PathEffect
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.input.key.KeyEventType
import androidx.compose.ui.input.key.isCtrlPressed
import androidx.compose.ui.input.key.isMetaPressed
import androidx.compose.ui.input.key.isShiftPressed
import androidx.compose.ui.input.key.key
import androidx.compose.ui.input.key.onPreviewKeyEvent
import androidx.compose.ui.input.key.type
import androidx.compose.ui.layout.layout
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.role
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.ParagraphStyle
import androidx.compose.ui.text.SpanStyle
import androidx.compose.ui.text.TextLayoutResult
import androidx.compose.ui.text.TextRange
import androidx.compose.ui.text.buildAnnotatedString
import androidx.compose.ui.text.drawText
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.KeyboardCapitalization
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.input.OffsetMapping
import androidx.compose.ui.text.input.TextFieldValue
import androidx.compose.ui.text.input.TransformedText
import androidx.compose.ui.text.input.VisualTransformation
import androidx.compose.ui.text.rememberTextMeasurer
import androidx.compose.ui.text.style.LineHeightStyle
import androidx.compose.ui.text.withStyle
import androidx.compose.ui.unit.Constraints
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.TextUnit
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.min
import androidx.compose.ui.unit.sp
import build.servera.core.backups.at
import build.servera.core.backups.write
import build.servera.core.code.CodeGrammar
import build.servera.core.code.CodeNote
import build.servera.core.code.CodeRole
import build.servera.core.code.CodeText
import build.servera.core.code.Refusal
import build.servera.core.held
import build.servera.design.Inks
import build.servera.design.Step
import build.servera.design.type
import kotlinx.coroutines.flow.collect
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.drop
import kotlinx.coroutines.flow.first

/*
 * Text in the letters of a machine, coloured as it is typed and as tall as it is long, up to a limit where it
 * scrolls. Nothing is corrected, and a new line keeps the indent of the one before.
 *
 *     var sql by remember { mutableStateOf("select 1") }
 *     val editor = remember { CodeHandle() }
 *     CodeField(sql, { sql = it }, CodeGrammar.Sql, "Query", prompt = "select …", handle = editor, refusal = refused,
 *         onKey = { if (it == CodeKey.Run) { run(); true } else false })
 *
 * - `grammar`: CodeGrammar.Plain, Sql, Redis, Shell, Json, Document, CodeGrammar.value(text) for one value, or
 *   CodeGrammar.file("compose.yaml") for a file by its name.
 * - `handle`: what is selected, the caret, and ways to put text where that is; a KeyRow over the keyboard uses it.
 * - `refusal`: what is wrong with it. Where its place is known, that is underlined and the words stand under
 *   its line; without a place they are the page's to say.
 * - `fills`: it takes all the room it is given and scrolls in it, `inset` staying free around the text; else it
 *   grows with its text within `heights`. `lineNumbers` puts a gutter before the text.
 * - It draws no ground of its own: put it in a Pane, or on Modifier.fieldGround.
 */

/** A key that may be meant for the page: Ctrl or ⌘ with Enter or with S, Esc, Enter. */
enum class CodeKey { Run, Save, Leave, Enter }

/** The way from a page to its editor. */
@Stable
class CodeHandle {
    internal var value by mutableStateOf(TextFieldValue())
    internal var change: (TextFieldValue) -> Unit = {}
    internal var leave: () -> Unit = {}
    internal val focus = FocusRequester()

    /** It has the keyboard. */
    var focused by mutableStateOf(false)
        internal set

    /** What is selected now, or nothing. */
    val selection: String? get() = value.selection.takeIf { !it.collapsed }?.let { value.text.substring(it.min, it.max) }
    /** Where the caret is; null while something is selected. */
    val caret: Int? get() = value.selection.takeIf { it.collapsed }?.start

    fun focus() { runCatching { focus.requestFocus() } }
    fun blur() = leave()

    /** Types text at the caret, as the keyboard would. */
    fun insert(text: String) = replace(value.selection.min, value.selection.max, text)

    fun replace(from: Int, to: Int, text: String) = change(TextFieldValue(value.text.replaceRange(from, to, text), TextRange(from + text.length)))

    /** Marks a part of the text, which comes into view. */
    fun select(from: Int, to: Int = from) {
        val end = value.text.length
        value = value.copy(selection = TextRange(from.coerceIn(0, end), to.coerceIn(0, end)), composition = null)
    }

    /** Shows a line, the caret at its column, both from 1. */
    fun go(line: Int, column: Int) { focus(); select(CodeText.place(value.text, line, column)) }
}

@Composable
fun CodeField(
    text: String, onText: (String) -> Unit, grammar: CodeGrammar, label: String, modifier: Modifier = Modifier, prompt: String = "",
    handle: CodeHandle = remember { CodeHandle() },
    refusal: Refusal? = null,
    /** The line that is wrong, from 1, where the words stand elsewhere: it is tinted, and comes into view. */
    mark: Int? = null,
    /** A value beside others has their size; an editor by itself is a step larger. */
    small: Boolean = false,
    heights: ClosedRange<Dp> = 20.dp..400.dp, fills: Boolean = false, inset: PaddingValues = PaddingValues(0.dp), lineNumbers: Boolean = false,
    /** It takes the keyboard when it appears, the caret at its end; in a text to read first, at the start of that. */
    focusesFirst: Boolean = false,
    readOnly: Boolean = false,
    /** What the Tab key types, where it is code. */
    indent: String = "  ",
    /** A line that ends with a colon holds the ones after it, a step further in. */
    colonOpens: Boolean = false,
    onSelect: (Boolean) -> Unit = {}, onLeave: () -> Unit = {},
    /** Answers whether the key was meant for the page. */
    onKey: (CodeKey) -> Boolean = { false },
) {
    val density = LocalDensity.current
    val focusManager = LocalFocusManager.current
    val scroll = rememberScrollState()
    val style = type(if (small) Step.Caption else Step.Body, mono = true, color = Inks.Fg.color).let { base ->
        val size = if (small) 13.sp else 14.sp
        // Every line has its whole height, the first and the last too: the numbers and the note measure in lines.
        base.copy(fontSize = size, lineHeight = if (small) 20.sp else 21.sp, letterSpacing = 0.sp, lineHeightStyle = LineHeightStyle(LineHeightStyle.Alignment.Center, LineHeightStyle.Trim.None))
    }
    // The caret and what is selected are the handle's; the text is whoever holds it's.
    val held = handle.value
    val shown = if (held.text == text) held else TextFieldValue(text, TextRange(held.selection.start.coerceAtMost(text.length), held.selection.end.coerceAtMost(text.length)))
    SideEffect { if (handle.value.text != text) handle.value = shown }

    val select by rememberUpdatedState(onSelect)
    val left by rememberUpdatedState(onLeave)
    val key by rememberUpdatedState(onKey)
    val write by rememberUpdatedState(onText)
    fun change(next: TextFieldValue) {
        val before = handle.value
        handle.value = next
        if (next.text != before.text) write(next.text)
    }
    SideEffect { handle.change = { if (!readOnly) change(it) }; handle.leave = { focusManager.clearFocus() } }
    LaunchedEffect(handle) { snapshotFlow { !handle.value.selection.collapsed }.drop(1).distinctUntilChanged().collect { select(it) } }
    if (focusesFirst) LaunchedEffect(handle) {
        handle.focus()
        val start = if (!fills || '\n' !in text) text.length else if (text.startsWith("{\n  ")) 4 else 0
        handle.value = TextFieldValue(text, TextRange(start))
    }

    // What is wrong, under the line it is about.
    val note = remember(text, refusal) { CodeNote.of(text, refusal) }
    val measurer = rememberTextMeasurer(128)
    var width by remember { mutableIntStateOf(0) }
    val caption = type(Step.Caption).copy(lineHeight = 20.sp)
    val muted = Inks.FgMuted.color
    val words = remember(refusal, muted) { refusal?.let { buildAnnotatedString { append(it.text); it.more?.let { more -> withStyle(SpanStyle(muted)) { append("\n$more") } } } } }
    val tall = remember(note == null, words, width, density) { if (note == null || words == null || width == 0) 0 else measurer.measure(words, caption, constraints = Constraints(maxWidth = width)).size.height + with(density) { 8.dp.roundToPx() } }

    val inks = CodeRole.entries.associateWith { role ->
        when (role) {
            CodeRole.Quiet -> Inks.FgSubtle
            CodeRole.String -> Inks.SyntaxString
            CodeRole.Number -> Inks.SyntaxNumber
            CodeRole.Literal -> Inks.SyntaxLiteral
            CodeRole.Type -> Inks.SyntaxType
            CodeRole.Heading -> Inks.SyntaxLiteral
            CodeRole.Variable -> Inks.Warning
        }.color
    }
    val room = with(density) { tall.toSp() }
    val painter = remember(grammar, note, room, inks) { Painter(grammar, note, room, inks) }

    var layout by remember { mutableStateOf<TextLayoutResult?>(null) }
    // A note is told once: in a long text its line may be out of view.
    LaunchedEffect(refusal, tall > 0) {
        val at = note?.at ?: return@LaunchedEffect
        if (tall == 0) return@LaunchedEffect
        withFrameNanos {}
        val result = layout ?: return@LaunchedEffect
        val top = result.getLineTop(result.getLineForOffset(at.coerceAtMost(result.layoutInput.text.length)))
        if (top < scroll.value || top + tall > scroll.value + scroll.viewportSize) scroll.animateScrollTo(top.toInt())
    }

    val starts = remember(text) { CodeText.starts(text) }
    val tint = Inks.DangerSoft.color
    // Whoever types there sees the line already.
    LaunchedEffect(mark) {
        if (mark == null || handle.focused) return@LaunchedEffect
        withFrameNanos {}
        val result = layout ?: return@LaunchedEffect
        val top = result.getLineTop(result.getLineForOffset(starts.getOrNull(mark - 1)?.coerceAtMost(result.layoutInput.text.length) ?: return@LaunchedEffect))
        if (top < scroll.value || top > scroll.value + scroll.viewportSize * 0.8f) scroll.animateScrollTo((top - scroll.viewportSize / 3).toInt().coerceAtLeast(0))
    }
    val gutter = if (lineNumbers) (maxOf(2, starts.size.toString().length) * 8 + 22).dp else 0.dp
    val current = remember(starts, shown.selection) { CodeText.line(starts, shown.selection.start) }
    val number = type(Step.Micro).copy(fontSize = 11.sp, lineHeight = 14.sp, fontFeatureSettings = "tnum")
    val (bright, dim) = Inks.Fg.color to Inks.FgSubtle.color
    val danger = Inks.Danger.color
    val top = with(density) { inset.calculateTopPadding().toPx() }

    BoxWithConstraints(modifier.fillMaxWidth()) {
        val least = if (fills) maxHeight else heights.start
        BasicTextField(
            shown,
            { next ->
                val before = handle.value
                val at = if (before.text == next.text) null else CodeText.newLine(before.text, before.selection.min, before.selection.max, next.text)
                if (at == null) change(next)
                else if (!key(CodeKey.Enter)) {
                    val step = CodeText.indent(before.text, at) + if (colonOpens && before.text.substring(0, at).trimEnd(' ').endsWith(':')) indent else ""
                    change(if (step.isEmpty()) next else TextFieldValue(next.text.replaceRange(at + 1, at + 1, step), TextRange(at + 1 + step.length)))
                }
            },
            (if (fills) Modifier.fillMaxSize() else Modifier.heightIn(heights.start, heights.endInclusive).fillMaxWidth()).verticalScroll(scroll).heightIn(min = least).fillMaxWidth()
                .focusRequester(handle.focus).onFocusChanged { if (handle.focused && !it.isFocused) left(); handle.focused = it.isFocused }
                .onPreviewKeyEvent { press ->
                    val meant = when {
                        press.key == Key.Enter && (press.isCtrlPressed || press.isMetaPressed) -> CodeKey.Run
                        press.key == Key.S && (press.isCtrlPressed || press.isMetaPressed) -> CodeKey.Save
                        press.key == Key.Escape -> CodeKey.Leave
                        press.key == Key.Tab && !grammar.isPlain && !readOnly -> {
                            if (press.type == KeyEventType.KeyDown) {
                                val now = handle.value
                                if (!press.isShiftPressed) handle.insert(indent)
                                else CodeText.outdent(now.text, now.selection.min, now.selection.max, indent.length).let { (text, at) -> change(TextFieldValue(text, TextRange(at.first, at.last))) }
                            }
                            return@onPreviewKeyEvent true
                        }
                        else -> return@onPreviewKeyEvent false
                    }
                    press.type == KeyEventType.KeyDown && key(meant)
                }.semantics { contentDescription = label },
            readOnly = readOnly, textStyle = style, visualTransformation = painter, onTextLayout = { layout = it }, cursorBrush = SolidColor(Inks.Fg.color),
            keyboardOptions = KeyboardOptions(KeyboardCapitalization.None, autoCorrectEnabled = false, keyboardType = if (grammar.isPlain) KeyboardType.Text else KeyboardType.Ascii, imeAction = ImeAction.Default),
            decorationBox = { inner ->
                Box(
                    Modifier.padding(inset).drawBehind {
                        val result = layout ?: return@drawBehind
                        if (mark != null) starts.getOrNull(mark - 1)?.takeIf { it <= result.layoutInput.text.length }?.let { from ->
                            val top = result.getLineTop(result.getLineForOffset(from))
                            val end = (starts.getOrNull(mark)?.minus(1) ?: text.length).coerceIn(from, result.layoutInput.text.length)
                            drawRect(tint, Offset(0f, top), Size(size.width, result.getLineBottom(result.getLineForOffset(end)) - top))
                        }
                        refusal?.at?.takeIf { it.first >= 0 && it.last < text.length }?.let { place -> dots(result, note?.shown(place.first) ?: place.first, note?.shown(place.last + 1) ?: (place.last + 1), gutter.toPx(), danger) }
                        if (!lineNumbers) return@drawBehind
                        // Only the numbers in view are written.
                        val from = scroll.value - top
                        val first = CodeText.line(starts, (result.getLineStart(result.getLineForVerticalPosition(from))).let { note?.original(it) ?: it }.coerceIn(0, text.length))
                        for (i in first..starts.lastIndex) {
                            val row = result.getLineForOffset((note?.shown(starts[i]) ?: starts[i]).coerceAtMost(result.layoutInput.text.length))
                            val y = result.getLineTop(row)
                            if (y > from + scroll.viewportSize) break
                            val digits = measurer.measure("${i + 1}", number)
                            drawText(digits, if (i == current) bright else dim, Offset(gutter.toPx() - 10.dp.toPx() - digits.size.width, y + (result.getLineBottom(row) - y - digits.size.height) / 2))
                        }
                    }.padding(start = gutter),
                ) {
                    Box(Modifier.onSizeChanged { width = it.width }.fillMaxWidth()) {
                        if (text.isEmpty()) BasicText(prompt, Modifier.clearAndSetSemantics {}, style.copy(color = Inks.FgSubtle.color))
                        inner()
                        if (note != null && words != null && tall > 0) SelectionContainer(Modifier.offset {
                            val result = layout
                            // The layout of the text before still stands while the next one is made.
                            if (result == null || note.at + 1 >= result.layoutInput.text.length) IntOffset.Zero else IntOffset(0, result.getLineTop(result.getLineForOffset(note.at + 1)).toInt() + 4.dp.roundToPx())
                        }) { BasicText(words, style = caption.copy(color = danger)) }
                    }
                }
            },
        )
    }
}

/** Under the place that is wrong, a line of dots. */
private fun DrawScope.dots(layout: TextLayoutResult, from: Int, to: Int, left: Float, ink: Color) {
    val length = layout.layoutInput.text.length
    if (from >= to || to > length) return
    for (row in layout.getLineForOffset(from)..layout.getLineForOffset(to - 1)) {
        val a = if (row == layout.getLineForOffset(from)) layout.getHorizontalPosition(from, true) else layout.getLineLeft(row)
        val b = if (row == layout.getLineForOffset(to - 1)) layout.getBoundingBox(to - 1).right else layout.getLineRight(row)
        val y = layout.getLineBaseline(row) + 4.dp.toPx()
        drawLine(ink, Offset(left + a, y), Offset(left + b, y), 2.dp.toPx(), StrokeCap.Round, PathEffect.dashPathEffect(floatArrayOf(0.1f, 4.dp.toPx())))
    }
}

/** Colours the text and makes the room for a note in it. */
private class Painter(private val grammar: CodeGrammar, private val note: CodeNote?, private val room: TextUnit, private val inks: Map<CodeRole, Color>) : VisualTransformation {
    override fun filter(text: AnnotatedString): TransformedText {
        // A note of the text before does not fit this one.
        val fits = note?.takeIf { room.value > 0 && it.at <= text.length }
        val out = AnnotatedString.Builder(fits?.room(text.text)?.toString() ?: text.text)
        fun at(place: Int) = fits?.shown(place) ?: place
        for (span in grammar.spans(text.text)) out.addStyle(SpanStyle(inks.getValue(span.role), fontWeight = if (span.role == CodeRole.Heading) FontWeight.Medium else null), at(span.start), at(span.end))
        if (fits != null) out.addStyle(ParagraphStyle(lineHeight = room, lineHeightStyle = LineHeightStyle(LineHeightStyle.Alignment.Center, LineHeightStyle.Trim.None)), fits.at + 1, fits.at + 2)
        return TransformedText(out.toAnnotatedString(), if (fits == null) OffsetMapping.Identity else object : OffsetMapping {
            override fun originalToTransformed(offset: Int) = fits.shown(offset)
            override fun transformedToOriginal(offset: Int) = fits.original(offset)
        })
    }
}
