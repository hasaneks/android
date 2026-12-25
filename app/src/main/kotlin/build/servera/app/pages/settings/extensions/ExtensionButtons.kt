package build.servera.app.pages.settings.extensions

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.text.selection.SelectionContainer
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateMapOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.KeyboardCapitalization
import androidx.compose.ui.unit.dp
import build.servera.app.model.LocalHome
import build.servera.core.Tone
import build.servera.core.extensions.ExtUI
import build.servera.core.extensions.ExtensionPressing
import build.servera.design.DialogButton
import build.servera.design.DialogFrame
import build.servera.design.DigitKeys
import build.servera.design.Digits
import build.servera.design.Field
import build.servera.design.FormField
import build.servera.design.Inks
import build.servera.design.Kind
import build.servera.design.LocalAway
import build.servera.design.LocalDismiss
import build.servera.design.Medium
import build.servera.design.MenuItem
import build.servera.design.MenuSection
import build.servera.design.PickerButton
import build.servera.design.RowMenu
import build.servera.design.Scale
import build.servera.design.Size
import build.servera.design.Spinner
import build.servera.design.Step
import build.servera.design.Switch
import build.servera.design.Text
import build.servera.design.TextArea
import build.servera.design.WorkButton
import build.servera.design.ink
import kotlinx.coroutines.launch

/** An extension that does not answer has its buttons off: a press would wait for nobody. */
@Composable
internal fun takesPresses(screen: ExtensionScreen): Boolean = screen.ext?.let { it.answers && !it.isLeaving } == true && !LocalAway.current

/** Opens a button's dialog, or does what it does: it goes on without the page. */
@Composable
internal fun begins(screen: ExtensionScreen, follow: (ExtUI.Way) -> Unit): (ExtUI.Button) -> Unit {
    val home = LocalHome.current
    return { button -> if (button.asks) { screen.forget(button); screen.asking = button } else home.saving.launch { screen.run(button, home.toasts, follow = follow) } }
}

/** A button of an extension: it asks first where it has something to ask, and works in place. */
@Composable
fun ExtensionButton(screen: ExtensionScreen, button: ExtUI.Button, kind: Kind, scale: Scale = Scale.Regular, follow: (ExtUI.Way) -> Unit) {
    val home = LocalHome.current
    val begin = begins(screen, follow)
    WorkButton(button.label, if (button.danger) Kind.Destructive else kind, scale, goesOn = screen.isWorking(button), enabled = takesPresses(screen)) {
        if (button.asks) begin(button) else screen.run(button, home.toasts, follow = follow)
    }
}

/** The rest of what can be done, behind ⋯; while one of it works, that is said in its place. */
@Composable
fun ExtensionMenu(screen: ExtensionScreen, menu: List<ExtUI.Button>, of: String, follow: (ExtUI.Way) -> Unit) {
    if (screen.isWorking(menu)) return Box(Modifier.size(Size.Target), Alignment.Center) { Spinner(16.dp) }
    val begin = begins(screen, follow)
    val (last, plain) = menu.partition { it.danger }
    RowMenu("More for $of", enabled = takesPresses(screen)) {
        for (button in plain) MenuItem(button.label) { begin(button) }
        if (last.isNotEmpty()) MenuSection(first = plain.isEmpty()) { for (button in last) MenuItem(button.label, danger = true) { begin(button) } }
    }
}

/**
 * What a button asks: a question, its fields, or both. Whose question it is, and whether anybody read its code, is
 * said by us in each.
 */
@Composable
fun ExtensionDialog(screen: ExtensionScreen, asked: ExtUI.Button, follow: (ExtUI.Way) -> Unit) {
    val home = LocalHome.current
    val dismiss = LocalDismiss.current
    var button by remember { mutableStateOf(asked) }
    // The row it is about, as it was when it was pressed: it may go while the question stands.
    var about by remember { mutableStateOf(screen.view?.rowOf(asked)) }
    val row = about
    val typed = remember { mutableStateMapOf<String, String>().apply { for (field in asked.fields) put(field.id, field.typed) } }
    val wrong = remember { mutableStateMapOf<String, String>() }
    val said = screen.said(button.spot)?.takeIf { it.by == button.id }
    val working = screen.isWorking(button)
    // It takes longer than a moment: it goes on by itself, and nobody has to wait for it here.
    val goesOn = working && said != null
    // What was read here is not said again on the page.
    DisposableEffect(Unit) { onDispose { screen.forget(button) } }

    var over by remember { mutableStateOf(false) }
    val leave by rememberUpdatedState(dismiss)
    // While it works the dialog is held: it closes once that has been seen to end.
    LaunchedEffect(over) { if (over) leave() }

    DialogFrame(button.name, actions = listOf(
        { DialogButton(if (goesOn) "Close" else "Cancel", leaves = true, enabled = !working || goesOn) { dismiss() } },
        {
            WorkButton(button.submit ?: button.name, if (button.danger) Kind.Danger else Kind.Primary, goesOn = working, enabled = takesPresses(screen)) {
                wrong.clear()
                val end = screen.run(button, home.toasts, if (button.fields.isEmpty()) null else button.fields.associate { it.id to it.answer(typed[it.id].orEmpty()) }, follow)
                // Closed in the meantime, it is said on the page.
                if (screen.asking?.id == button.id) when (end) {
                    // Where it leads, the page goes, and this with it.
                    is ExtensionPressing.End.Done -> if (end.open == null) over = true else screen.asking = null
                    is ExtensionPressing.End.Failed -> wrong.putAll(end.fields)
                    ExtensionPressing.End.Changed -> {
                        val now = screen.view?.like(button)
                        if (now == null) { home.toasts.show(ExtensionPressing.MOVED, Tone.Warning); over = true } else {
                            for (field in now.fields) if (field.id !in typed) typed[field.id] = field.typed
                            // What is confirmed next is what stands here now.
                            about = screen.view?.rowOf(now)
                            button = now
                        }
                    }
                    is ExtensionPressing.End.Unheard, null -> {}
                }
            }
        },
    )) {
        Column(verticalArrangement = Arrangement.spacedBy(20.dp)) {
            // Somebody else's words, so no link is made of what looks like one.
            if (row != null || !button.confirm.isNullOrEmpty()) Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
                if (row != null) Text(row, Step.Body, Medium, Inks.Fg)
                button.confirm?.ifEmpty { null }?.let { Text(it, Step.Body, ink = Inks.FgMuted) }
            }
            screen.ext?.let { StandingLine(it.standing, it.name) }
            button.fields.forEachIndexed { i, field ->
                Answer(field, typed[field.id].orEmpty(), wrong[field.id], i == 0, isLast = i == button.fields.lastIndex, returns = !button.danger, enabled = !working) { typed[field.id] = it; wrong.remove(field.id) }
            }
            if (said != null) SelectionContainer { Text(said.text, Step.Body, ink = said.tone?.ink ?: Inks.FgMuted) }
            // It fell silent while this was open: that is why its button is off.
            else if (screen.ext?.answers == false) Text("It is not answering", Step.Body, ink = Inks.Warning)
        }
    }
}

/** One field of a form, in the app's own controls. */
@Composable
private fun Answer(field: ExtUI.Field, typed: String, error: String?, isFirst: Boolean, isLast: Boolean, returns: Boolean, enabled: Boolean, change: (String) -> Unit) {
    val focus = LocalFocusManager.current
    FormField(field.label, hint = if (field.required || !field.isKnown || field.kind == "switch" || field.kind == "choice") null else "Optional", error = error, wants = field.wants(typed)) {
        // The keyboard goes from one to the next. The last one answers, except where something would be gone.
        val action = if (isLast) ImeAction.Done else ImeAction.Next
        val submit: (() -> Unit)? = if (isLast && !returns) ({ focus.clearFocus() }) else null
        when (field.kind) {
            "text" -> Field(field.label, typed, change, wrong = error != null, focusesFirst = isFirst, enabled = enabled, capitals = KeyboardCapitalization.Sentences, action = action, submit = submit)
            "number" -> DigitKeys(Digits.Number) { Field(field.label, typed, change, wrong = error != null, focusesFirst = isFirst, enabled = enabled, action = action, modifier = Modifier.widthIn(max = 160.dp), submit = submit) }
            "lines" -> TextArea(field.label, typed, change, wrong = error != null, enabled = enabled)
            "switch" -> Switch(typed == "true", field.label, enabled) { change(if (it) "true" else "") }
            "choice" -> PickerButton(field.label, typed, (if (field.required) emptyList() else listOf("" to "None")) + field.options.map { it.value to it.label }, asField = true, enabled = enabled, onSelect = change)
            else -> Text(ExtUI.NEWER, Step.Body, ink = Inks.FgMuted)
        }
    }
}
