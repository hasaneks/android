package build.servera.app.pages.add

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.KeyboardCapitalization
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import build.servera.app.pages.variables.splits
import build.servera.core.add.ComposePlan
import build.servera.core.add.ComposeValues
import build.servera.core.code.Syntax
import build.servera.design.ActionRow
import build.servera.design.Corner
import build.servera.design.Inks
import build.servera.design.Medium
import build.servera.design.PaneRows
import build.servera.design.Size
import build.servera.design.Step
import build.servera.design.Text
import build.servera.design.codeColours
import build.servera.design.fieldGround
import build.servera.design.type

/** The field that is to take the keyboard: its variable, and how often that was asked. */
data class Wanted(val name: String, val times: Int)

/**
 * What the file leaves open (its ${VARIABLES}), a field each. Secrets that only the file's own services share
 * are made here; those with a default wait behind one row. More than `tallest` scrolls.
 */
@Composable
fun ComposeValuesPane(work: ComposeImport, wanted: Wanted?, tallest: Dp, submit: () -> Unit) {
    var all by remember { mutableStateOf(false) }
    val (open, set) = work.variables.partition { it.required }
    // What has to be typed stands before what is made here.
    val shown = open.filterNot(ComposeValues::madeHere) + open.filter(ComposeValues::madeHere) + if (all) set else emptyList()
    PaneRows(Modifier.heightIn(max = tallest).clip(RoundedCornerShape(Corner.Card.dp)).semantics { contentDescription = "Values" }.verticalScroll(rememberScrollState())) {
        for (v in shown) key(v.name) { ValueRow(v, work, wanted, submit) }
        if (set.isNotEmpty() && !all) ActionRow(if (set.size == 1) "Change 1 Default" else "Change ${set.size} Defaults") { all = true }
    }
}

@Composable
private fun ValueRow(v: ComposePlan.Variable, work: ComposeImport, wanted: Wanted?, submit: () -> Unit) {
    val made = ComposeValues.madeHere(v)
    val text = work.typed[v.name].orEmpty()
    var focused by remember { mutableStateOf(false) }
    val focus = remember { FocusRequester() }
    LaunchedEffect(wanted) { if (wanted?.name == v.name) runCatching { focus.requestFocus() } }
    Row(Modifier.fillMaxWidth().heightIn(min = Size.Row).padding(start = 20.dp, end = 12.dp, top = 6.dp, bottom = 6.dp), Arrangement.spacedBy(16.dp), Alignment.CenterVertically) {
        Text(v.name.splits, Step.Caption, Medium, Inks.Fg, Modifier.weight(1f), mono = true)
        BasicTextField(
            text, { work.typed[v.name] = it }, Modifier.weight(1f).widthIn(max = 224.dp).focusRequester(focus).onFocusChanged { focused = it.isFocused }.semantics { contentDescription = v.name },
            textStyle = type(Step.Caption, mono = true, color = Inks.Fg.color), singleLine = true, cursorBrush = SolidColor(Inks.Fg.color), visualTransformation = codeColours(Syntax.Lang.Value),
            keyboardOptions = KeyboardOptions(KeyboardCapitalization.None, autoCorrectEnabled = false, keyboardType = KeyboardType.Ascii, imeAction = ImeAction.Go), keyboardActions = KeyboardActions(onGo = { submit() }),
            decorationBox = { inner ->
                Row(Modifier.fieldGround(focused, work.asked && v.required && !made && text.isBlank()).heightIn(min = 40.dp).padding(start = 14.dp), verticalAlignment = Alignment.CenterVertically) {
                    Box(Modifier.weight(1f)) {
                        if (text.isEmpty()) Text(if (made) "Generated" else if (v.required) "Required" else v.default.orEmpty().ifEmpty { "Empty" }, Step.Body, ink = Inks.FgSubtle, lines = 1)
                        inner()
                    }
                    // A secret that may be somebody else's: one made here is offered, not assumed.
                    if (v.secret == true && v.required && !made && text.isEmpty()) Text(
                        "Generate", Step.Caption, Medium, Inks.Fg,
                        Modifier.clickable(role = Role.Button) { work.typed[v.name] = ComposeValues.randomSecret() }.padding(horizontal = 12.dp, vertical = 11.dp).semantics { contentDescription = "Generate ${v.name}" },
                    ) else Box(Modifier.padding(end = 14.dp))
                }
            },
        )
    }
}
