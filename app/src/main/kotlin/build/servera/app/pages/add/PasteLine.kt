package build.servera.app.pages.add

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.KeyboardCapitalization
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.unit.dp
import build.servera.core.code.Syntax
import build.servera.design.Inks
import build.servera.design.Size
import build.servera.design.Step
import build.servera.design.Text
import build.servera.design.codeColours
import build.servera.design.fieldGround
import build.servera.design.type

/**
 * A line to type a value in that hands over a paste of several lines whole, which a line cannot hold, and hears
 * the keyboard's own key itself. Shown as it is, or as dots. It takes the keyboard whenever `asked` changes.
 */
@Composable
fun PasteLine(
    label: String, text: String, write: (String) -> Unit, prompt: String = "", secure: Boolean = false, wrong: Boolean = false, asked: Int = 0, paste: (String) -> Unit, lang: Syntax.Lang = Syntax.Lang.Value, enter: () -> Unit,
) {
    var focused by remember { mutableStateOf(false) }
    val focus = remember { FocusRequester() }
    LaunchedEffect(asked) { if (asked > 0) runCatching { focus.requestFocus() } }
    BasicTextField(
        text, { now -> pasted(text, now)?.let { paste(it.first) } ?: write(now) },
        Modifier.fillMaxWidth().focusRequester(focus).onFocusChanged { focused = it.isFocused }.semantics { contentDescription = label },
        textStyle = type(Step.Body, mono = true, color = Inks.Fg.color),
        keyboardOptions = KeyboardOptions(KeyboardCapitalization.None, autoCorrectEnabled = false, keyboardType = if (secure) KeyboardType.Password else KeyboardType.Text, imeAction = ImeAction.Next),
        keyboardActions = KeyboardActions(onNext = { enter() }), singleLine = true,
        visualTransformation = if (secure) PasswordVisualTransformation() else codeColours(lang), cursorBrush = SolidColor(Inks.Fg.color),
        decorationBox = { inner ->
            Box(Modifier.fieldGround(focused, wrong).heightIn(min = Size.Field).padding(horizontal = 14.dp), Alignment.CenterStart) {
                if (text.isEmpty()) Text(prompt, Step.Body, ink = Inks.FgSubtle, mono = true, lines = 1)
                inner()
            }
        },
    )
}
