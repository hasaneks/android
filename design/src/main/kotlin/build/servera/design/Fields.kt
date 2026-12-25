package build.servera.design

import android.text.InputType
import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.core.animateDpAsState
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.selection.toggleable
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.SideEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.ExperimentalComposeUiApi
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.shadow
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.platform.InterceptPlatformTextInput
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.platform.PlatformTextInputMethodRequest
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.TextRange
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.KeyboardCapitalization
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.text.input.TextFieldValue
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import build.servera.core.code.Syntax

/** One line to type in. `label` says what it is to a screen reader; what is shown above it is a [FormField]'s. */
@Composable
fun Field(
    label: String, text: String, onChange: (String) -> Unit, prompt: String = "", mono: Boolean = false, secure: Boolean = false, wrong: Boolean = false,
    /** It takes the keyboard when it appears. */
    focusesFirst: Boolean = false,
    enabled: Boolean = true, keyboard: KeyboardType = KeyboardType.Text, capitals: KeyboardCapitalization = KeyboardCapitalization.None,
    action: ImeAction? = null, modifier: Modifier = Modifier, lead: (@Composable () -> Unit)? = null, trail: (@Composable () -> Unit)? = null,
    /** What is typed is code, and in what. */
    lang: Syntax.Lang = Syntax.Lang.Text,
    submit: (() -> Unit)? = null,
) = Typed(
    label, text, onChange, prompt, mono, secure, wrong, focusesFirst, enabled,
    KeyboardOptions(
        // A name of the machine's is not a word of the reader's language.
        capitals, autoCorrectEnabled = !mono && capitals != KeyboardCapitalization.None,
        keyboardType = if (secure) KeyboardType.Password else keyboard, imeAction = action ?: if (submit != null || LocalReturns.current != null) ImeAction.Done else ImeAction.Default,
    ), 1..1, modifier, lead, trail, lang, submit,
)

/** What is typed in a field where a number is wanted, for the keys the phone shows. */
enum class Digits(internal val type: Int) {
    /** Also one below nothing, or with a part. */
    Number(InputType.TYPE_CLASS_NUMBER or InputType.TYPE_NUMBER_FLAG_SIGNED or InputType.TYPE_NUMBER_FLAG_DECIMAL),
    Time(InputType.TYPE_CLASS_DATETIME or InputType.TYPE_DATETIME_VARIATION_TIME),
}

/** Has the phone show the keys for `digits` in the fields of `content`: Compose's own kinds of keyboard have no minus and no colon. With null they stay as they are. */
@OptIn(ExperimentalComposeUiApi::class)
@Composable
fun DigitKeys(digits: Digits?, content: @Composable () -> Unit) {
    val wanted by rememberUpdatedState(digits)
    InterceptPlatformTextInput({ asked, next ->
        next.startInputMethod(PlatformTextInputMethodRequest { editor -> asked.createInputConnection(editor).also { wanted?.let { editor.inputType = it.type } } })
    }, content)
}

/** Several lines to type in. */
@Composable
fun TextArea(
    label: String, text: String, onChange: (String) -> Unit, prompt: String = "", mono: Boolean = false, lines: IntRange = 3..12, wrong: Boolean = false,
    focusesFirst: Boolean = false, enabled: Boolean = true, modifier: Modifier = Modifier, lang: Syntax.Lang = Syntax.Lang.Text,
) = Typed(
    label, text, onChange, prompt, mono, false, wrong, focusesFirst, enabled,
    KeyboardOptions(if (mono) KeyboardCapitalization.None else KeyboardCapitalization.Sentences, autoCorrectEnabled = !mono), lines, modifier, null, null, lang, null,
)

@Composable
private fun Typed(
    label: String, text: String, onChange: (String) -> Unit, prompt: String, mono: Boolean, secure: Boolean, wrong: Boolean, focusesFirst: Boolean, enabled: Boolean,
    options: KeyboardOptions, lines: IntRange, modifier: Modifier, lead: (@Composable () -> Unit)?, trail: (@Composable () -> Unit)?, lang: Syntax.Lang, submit: (() -> Unit)?,
) {
    var focused by remember { mutableStateOf(false) }
    val focus = remember { FocusRequester() }
    val asked = LocalAsked.current
    val wants = LocalWants.current
    val returns = LocalReturns.current
    LaunchedEffect(asked) { if (asked > 0) runCatching { focus.requestFocus() } }
    if (focusesFirst) LaunchedEffect(Unit) { runCatching { focus.requestFocus() } }
    val one = lines.last == 1
    // A text that is put in shape as it is typed, as a code that gets its dash, keeps the caret behind what was typed last.
    var held by remember { mutableStateOf(TextFieldValue(text, TextRange(text.length))) }
    val shown = if (held.text == text) held else TextFieldValue(text, TextRange(if (held.selection.end == held.text.length) text.length else held.selection.end.coerceAtMost(text.length)))
    SideEffect { held = shown }
    BasicTextField(
        shown, { next -> held = next; if (next.text != text) { onChange(next.text); wants?.forget() } },
        modifier.fillMaxWidth().focusRequester(focus).onFocusChanged { focused = it.isFocused }.semantics { contentDescription = label },
        enabled = enabled, textStyle = type(Step.Body, mono = mono, color = Inks.Fg.color), keyboardOptions = options,
        keyboardActions = KeyboardActions(onDone = { if (submit != null) submit() else if (returns != null) returns.press() else defaultKeyboardAction(ImeAction.Done) }, onSearch = { submit?.invoke() }, onGo = { submit?.invoke() }, onSend = { submit?.invoke() }),
        singleLine = one, minLines = lines.first, maxLines = lines.last,
        visualTransformation = if (secure) PasswordVisualTransformation() else codeColours(lang), cursorBrush = SolidColor(Inks.Fg.color),
        decorationBox = { inner ->
            Row(
                Modifier.fieldGround(focused, wrong || asked > 0, enabled).heightIn(min = Size.Field)
                    .padding(start = 14.dp, end = if (trail == null) 14.dp else 6.dp, top = if (one) 0.dp else 13.dp, bottom = if (one) 0.dp else 13.dp),
                Arrangement.spacedBy(10.dp), if (one) Alignment.CenterVertically else Alignment.Top,
            ) {
                lead?.invoke()
                Box(Modifier.weight(1f)) {
                    if (text.isEmpty()) Text(prompt, Step.Body, ink = Inks.FgSubtle, mono = mono, lines = if (one) 1 else lines.last)
                    inner()
                }
                trail?.invoke()
            }
        },
    )
}

/**
 * The ground of anything typed in: a step from what it stands on, a line around it while it has the keyboard,
 * a red one while what it holds cannot be taken.
 */
@Composable
fun Modifier.fieldGround(focused: Boolean, wrong: Boolean = false, enabled: Boolean = true): Modifier {
    val shape = RoundedCornerShape(Corner.Control.dp)
    val ground by animateColorAsState((if (focused) Inks.Bg else Inks.Field).color, Motion.press(), label = "field")
    return alpha(if (enabled) 1f else 0.6f).clip(shape).background(ground)
        .then(if (focused || wrong) Modifier.border(1.5.dp, (if (wrong) Inks.Danger else Inks.Fg).color, shape) else Modifier)
}

/** Short fields side by side, or under each other where the largest text leaves them no room. */
@Composable
fun FieldRow(modifier: Modifier = Modifier, spacing: Dp = 12.dp, vararg fields: @Composable (Modifier) -> Unit) {
    if (largeType) Column(modifier.fillMaxWidth(), Arrangement.spacedBy(20.dp)) { fields.forEach { it(Modifier.fillMaxWidth()) } }
    else Row(modifier.fillMaxWidth(), Arrangement.spacedBy(spacing), Alignment.Top) { fields.forEach { it(Modifier.weight(1f)) } }
}

/** A field with its name over it, and under it what is wrong or, rarely, a word of help, which may hold a link. */
@Composable
fun FormField(
    label: String, hint: String? = null, error: String? = null,
    /** What it still wants, said when the dialog's button is pressed. */
    wants: String? = null,
    modifier: Modifier = Modifier, content: @Composable () -> Unit,
) = Box(modifier) {
    Wanting(label, wants) { said ->
        Column(Modifier.fillMaxWidth(), Arrangement.spacedBy(8.dp)) {
            Text(label, Step.Body, Medium, Inks.Fg)
            content()
            val wrong = error ?: said
            if (wrong != null) Text(wrong, Step.Caption, ink = Inks.Danger, modifier = Modifier.semantics { liveRegion = LiveRegionMode.Assertive })
            else if (hint != null) LinkedText(hint, Step.Caption, Inks.FgSubtle)
        }
    }
}

/** On or off, in black and white: green says that something is alive, not that it is switched on. */
@Composable
fun Switch(on: Boolean, label: String, enabled: Boolean = true, onChange: (Boolean) -> Unit) {
    val haptics = LocalHapticFeedback.current
    val ground by animateColorAsState((if (on) Inks.Accent else Inks.Surface3).color, Motion.surface(), label = "ground")
    val knob by animateDpAsState(if (on) 20.dp else 2.dp, Motion.surface(), label = "knob")
    Box(
        Modifier.toggleable(on, enabled = enabled, role = Role.Switch, interactionSource = null, indication = null) {
            haptics.performHapticFeedback(if (it) HapticFeedbackType.ToggleOn else HapticFeedbackType.ToggleOff); onChange(it)
        }.semantics { contentDescription = label }.heightIn(min = Size.Target).alpha(if (enabled) 1f else 0.5f),
        Alignment.Center,
    ) {
        Box(Modifier.size(44.dp, 26.dp).background(ground, CircleShape), Alignment.CenterStart) {
            Box(Modifier.offset(x = knob).size(22.dp).shadow(1.5.dp, CircleShape).background(if (on) Inks.AccentFg.color else Color.White, CircleShape))
        }
    }
}

/** Views of the same thing, or a value with two to four choices: the chosen one is a raised piece. */
@Composable
fun <T> Segmented(label: String, selection: T, options: List<Pair<T, String>>, modifier: Modifier = Modifier, onSelect: (T) -> Unit) {
    val haptics = LocalHapticFeedback.current
    Row(modifier.clip(CircleShape).background(Inks.Surface2.color).horizontalScroll(rememberScrollState()).padding(2.dp).semantics { contentDescription = label }, Arrangement.spacedBy(2.dp)) {
        for ((value, name) in options) {
            val on = value == selection
            val thumb = if (on) Modifier.depth(Depths.Raised, CircleShape).background(Inks.Segment.color, CircleShape) else Modifier
            Box(
                Modifier.then(thumb).selectable(on, null, null, role = Role.Tab) { if (!on) { haptics.performHapticFeedback(HapticFeedbackType.SegmentTick); onSelect(value) } }
                    .heightIn(min = 34.dp).padding(horizontal = 14.dp),
                Alignment.Center,
            ) { Text(name, Step.Caption, Medium, if (on) Inks.Fg else Inks.FgMuted, lines = 1) }
        }
    }
}

/** One of a few answers that need a line to tell them apart; the chosen one is outlined. */
@Composable
fun Choice(title: String, on: Boolean, text: String? = null, badge: String? = null, enabled: Boolean = true, modifier: Modifier = Modifier, onSelect: () -> Unit) {
    val shape = RoundedCornerShape(Corner.Card.dp)
    Column(
        modifier.fillMaxWidth().alpha(if (enabled) 1f else 0.5f).clip(shape).background(Inks.Surface2.color)
            .then(if (on) Modifier.border(1.5.dp, Inks.Fg.color, shape) else Modifier)
            .selectable(on, enabled = enabled, role = Role.RadioButton, onClick = onSelect).padding(horizontal = 16.dp, vertical = 14.dp),
        Arrangement.spacedBy(4.dp),
    ) {
        Ends(10.dp, first = { Text(title, Step.Body, Semibold, Inks.Fg) }, second = badge?.let { { Text(it, Step.Caption, ink = Inks.FgMuted) } })
        if (text != null) Text(text, Step.Caption, ink = Inks.FgMuted)
    }
}

/** A value picked from a list, in a row or a form: what is chosen, and a menu. */
@Composable
fun <T> PickerButton(
    label: String, selection: T, options: List<Pair<T, String>>,
    /** As a field of a form: its ground, and the width it is given. */
    asField: Boolean = false,
    enabled: Boolean = true, modifier: Modifier = Modifier, onSelect: (T) -> Unit,
) {
    val chosen = options.firstOrNull { it.first == selection }?.second ?: "Choose"
    MenuButton("$label: $chosen", modifier, enabled = enabled, menu = {
        for ((value, name) in options) MenuItem(name, checked = value == selection) { onSelect(value) }
    }) {
        Row(
            (if (asField) Modifier.fillMaxWidth().clip(RoundedCornerShape(Corner.Control.dp)).background(Inks.Field.color).heightIn(min = Size.Field).padding(horizontal = 14.dp) else Modifier.heightIn(min = Size.Target)),
            Arrangement.spacedBy(6.dp), Alignment.CenterVertically,
        ) {
            Text(chosen, Step.Body, ink = if (asField) Inks.Fg else Inks.FgMuted, lines = if (largeType) Int.MAX_VALUE else 1, modifier = Modifier.weight(1f, fill = asField))
            Icon(Icons.ChevronDown, 14.dp, Inks.FgSubtle)
        }
    }
}
