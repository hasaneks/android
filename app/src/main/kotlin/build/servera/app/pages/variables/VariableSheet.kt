package build.servera.app.pages.variables

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.relocation.BringIntoViewRequester
import androidx.compose.foundation.relocation.bringIntoViewRequester
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.unit.dp
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.compose.LifecycleEventEffect
import build.servera.app.model.LocalHome
import build.servera.core.said
import build.servera.core.variables.Dotenv
import build.servera.core.variables.VariableList
import build.servera.design.DialogFrame
import build.servera.design.FormField
import build.servera.design.Inks
import build.servera.design.Kind
import build.servera.design.LocalDismiss
import build.servera.design.LocalReturns
import build.servera.design.Medium
import build.servera.design.QuestionFrame
import build.servera.design.RowMenu
import build.servera.design.Step
import build.servera.design.Text
import build.servera.design.WorkButton
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch

/** What a sheet is about. `key`: none is a new one, which may have a `name` already. */
class SheetOf(val key: String? = null, val name: String = "")

/**
 * One variable on a phone: its name, its value in the open, and what the value can lead to as a list. A new
 * one takes a whole .env file as well.
 */
@Composable
fun VariableSheet(store: VariableStore, of: SheetOf) {
    val home = LocalHome.current
    val dismiss = LocalDismiss.current
    val returns = LocalReturns.current
    val v = of.key?.let { store.list?.get(it) }
    val name = remember { TypedText(of.key ?: of.name, true, if (of.key == null && of.name.isEmpty()) TypedText.Start.End else null) }
    val value = remember {
        // A value that is there is looked at first; one that is not is typed.
        val choosing = of.key?.let { store.problems[it] }?.let { if (it.fix == null && it.gone == null) it.at else null }
        TypedText(
            v?.value.orEmpty(), false, choosing?.let(TypedText.Start::At) ?: if (v?.isSealed == true || of.key == null && of.name.isNotEmpty()) TypedText.Start.End else null,
            store.refs, store.own, of.key ?: of.name,
        )
    }
    var error by remember { mutableStateOf<String?>(null) }
    var asked by remember { mutableStateOf(false) }
    var question by remember { mutableStateOf<Question?>(null) }

    question?.let { q -> return QuestionFrame(q.title, q.action, q.text, danger = q.danger) { q.yes(); dismiss() } }

    // Why the name cannot be, or the value.
    fun refusal(): String? = name.text.let { if (it != of.key && store.list?.get(it) != null) "$it exists already" else VariableList.refusal(it, value.text) }
    fun changed(): Boolean = when {
        of.key == null || v == null -> name.text.isNotEmpty()
        v.isSealed -> value.text.isNotEmpty()
        else -> name.text != of.key || value.text != v.value
    }
    /** One variable fills the fields; a whole file is added, and this is done. */
    fun paste(text: String, single: Boolean): Boolean {
        val env = Dotenv.pasted(text) ?: return false
        if (env.values.size == 1 && single) VariableStore.fill(env, name, value)
        else {
            dismiss()
            // The question it may ask, and what it says, stand on the page.
            home.saving.launch { delay(450); store.paste(env) }
        }
        return true
    }
    DisposableEffect(name, value) {
        name.onChange = { asked = false; error = null; VariableStore.splitTyped(name, value) }
        name.onEnter = { value.focus() }
        // Return on what was only looked at closes it.
        value.onEnter = { if (of.key != null && !changed()) dismiss() else returns?.press() }
        value.onChange = { error = null }
        if (of.key == null) {
            name.onPaste = { paste(it, name.text.isEmpty()) }
            value.onPaste = { name.text.isEmpty() && value.text.isEmpty() && paste(it, true) }
        }
        onDispose { }
    }
    // Looked at and left: it is not in the open when the app comes back.
    LifecycleEventEffect(Lifecycle.Event.ON_STOP) { if (of.key != null && !changed()) dismiss() }

    val why = if (asked) refusal() else null
    Box {
        DialogFrame(if (of.key == null) "Add Variable" else if (v?.isSealed == true) "Replace Value" else "Edit Variable", actions = listOf {
            WorkButton(if (of.key == null) "Add" else "Save", Kind.Primary, enabled = changed() && why == null, modifier = Modifier.testTag("variable-add")) {
                asked = true
                if (refusal() != null) return@WorkButton
                try {
                    if (of.key == null || v == null) store.addNow(name.text, value.text)
                    else if (name.text != of.key) store.rename(of.key, name.text, if (v.isSealed || value.text == v.value) null else value.text)
                    else store.set(of.key, value.text)
                    dismiss()
                } catch (e: CancellationException) { throw e } catch (e: Exception) { error = e.said }
            }
        }) {
            Column(verticalArrangement = Arrangement.spacedBy(20.dp)) {
                if (of.key != null && v?.isSealed == true) Text(of.key, Step.Caption, Medium, Inks.Fg, mono = true)
                else FormField("Name", error = why) {
                    TypedField("Name", name, Modifier.testTag("variable-key"), if (of.key == null) "NAME, or paste a .env file" else "NAME", why != null, Medium, tall = true)
                }
                Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    Row(Modifier.fillMaxWidth(), Arrangement.SpaceBetween, Alignment.CenterVertically) {
                        Text("Value", Step.Body, Medium, Inks.Fg)
                        // The keyboard of a phone hides its $.
                        if (store.refs != null && !value.offers) Text("Reference", Step.Body, ink = Inks.FgMuted, modifier = Modifier.clickable(null, null, role = Role.Button) { value.offer() })
                    }
                    TypedField(
                        "Value", value, Modifier.coveredWhileAway().testTag("variable-value"), if (v?.isSealed == true) "New value" else "Value, or $ for a reference", error != null, tall = true,
                    )
                    val list = store.list
                    val wrong = error
                    if (wrong != null) Text(wrong, Step.Caption, ink = Inks.Danger)
                    else if (value.offers) SheetOffers(value)
                    else if (v != null && list != null && value.text == v.value) LeadsTo(list, v, store.problems[v.key], Modifier.coveredWhileAway())
                }
            }
        }
        if (v != null) Box(Modifier.align(Alignment.TopEnd).padding(top = 18.dp, end = 60.dp)) {
            RowMenu("More for ${v.key}") { VariableFates(store, v, home, { question = it }, dismiss) }
        }
    }
}

@Composable
private fun SheetOffers(value: TypedText) {
    val sight = remember { BringIntoViewRequester() }
    // In large text the list would open behind the keyboard.
    LaunchedEffect(Unit) { delay(400); sight.bringIntoView() }
    OfferList(value, Modifier.fillMaxWidth().bringIntoViewRequester(sight).height(minOf(44.dp * value.matches.size, 154.dp)), plain = true)
}
