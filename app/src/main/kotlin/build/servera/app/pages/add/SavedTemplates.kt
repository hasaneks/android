package build.servera.app.pages.add

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableStateMapOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import build.servera.core.add.SavedTemplate
import build.servera.core.code.Syntax
import build.servera.core.said
import build.servera.design.CancelButton
import build.servera.design.Dialog
import build.servera.design.DialogFrame
import build.servera.design.DialogSize
import build.servera.design.FormField
import build.servera.design.Hairline
import build.servera.design.IconButton
import build.servera.design.Icons
import build.servera.design.Inks
import build.servera.design.Kind
import build.servera.design.LocalDismiss
import build.servera.design.LocalReturns
import build.servera.design.Medium
import build.servera.design.QuestionFrame
import build.servera.design.Size
import build.servera.design.Step
import build.servera.design.Text
import build.servera.design.TextArea
import build.servera.design.WorkButton
import build.servera.design.fieldGround
import kotlinx.coroutines.CancellationException
import java.util.UUID

/** The values a saved template was saved without, asked for before it is created. */
@Composable
fun AskedValuesDialog(add: AddModel, template: SavedTemplate) {
    // Secrets among them: they are kept nowhere but here.
    val values = remember { mutableStateMapOf<String, String>() }
    var problem by remember { mutableStateOf<String?>(null) }
    // The field that is to take the keyboard, and how often one was asked to.
    var next by remember { mutableStateOf("" to 0) }
    val returns = LocalReturns.current

    /** The keyboard's own key goes to the next value, and only from the last one does it create. */
    fun enter(from: SavedTemplate.Ask) {
        val after = template.asks.drop(template.asks.indexOf(from) + 1).firstOrNull { !SavedTemplate.several(values[it.id].orEmpty()) }
        if (after == null) returns?.press() else next = after.id to next.second + 1
    }

    DialogFrame(template.name, "It was saved without these values. One left empty can be set later.", actions = listOf({ CancelButton() }, {
        WorkButton("Create", Kind.Primary) {
            problem = null
            try { add.make(template.name) { saved(template, values.toMap()) } } catch (e: CancellationException) { throw e } catch (e: Exception) { problem = e.said }
        }
    })) {
        Column(verticalArrangement = Arrangement.spacedBy(20.dp)) {
            for (ask in template.asks) key(ask.id) {
                FormField(ask.key, hint = ask.hint) {
                    AskedValue(ask, values[ask.id].orEmpty(), if (next.first == ask.id) next.second else 0, { values[ask.id] = it; problem = null }) { enter(ask) }
                }
            }
            problem?.let { Text(it, Step.Body, ink = Inks.Danger) }
        }
    }
}

/** One value: of a secret with several lines, as a key file is, only how many there are. */
@Composable
private fun AskedValue(ask: SavedTemplate.Ask, value: String, asked: Int, write: (String) -> Unit, enter: () -> Unit) {
    val several = SavedTemplate.several(value)
    val change = { text: String -> write(SavedTemplate.lines(text)) }
    if (ask.secret && several) Row(Modifier.fillMaxWidth().fieldGround(false).heightIn(min = Size.Field).padding(start = 14.dp), verticalAlignment = Alignment.CenterVertically) {
        Text("${value.trim().lines().size} lines", Step.Body, ink = Inks.Fg, modifier = Modifier.weight(1f).semantics { contentDescription = "${ask.key}, hidden, ${value.trim().lines().size} lines" })
        IconButton(Icons.X, "Remove") { write("") }
    }
    else if (!several) PasteLine(ask.key, value, change, secure = ask.secret, asked = asked, paste = change, enter = enter)
    else TextArea(ask.key, value, change, mono = true, lines = 1..6, lang = Syntax.Lang.Value)
}

/** Whether a saved template should go, wherever it is listed. */
@Composable
fun DeleteTemplateDialog(template: SavedTemplate, delete: suspend () -> Unit) =
    QuestionFrame("Delete ${template.name}?", "Delete", "It cannot be put back. Projects created from it stay as they are.") { delete() }

/** The projects the workspace saved as templates, for who may delete them. They are used from Add. */
@Composable
fun TemplatesDialog(shelf: AddShelf, workspace: UUID) {
    val dismiss = LocalDismiss.current
    val templates = shelf.saved(workspace).data.orEmpty()
    var deleting by remember { mutableStateOf<SavedTemplate?>(null) }
    // With the last one gone from it, the list has nothing left to do.
    LaunchedEffect(templates.isEmpty(), deleting) { if (templates.isEmpty() && deleting == null) dismiss() }
    DialogFrame("Templates") {
        for ((i, template) in templates.withIndex()) {
            if (i > 0) Hairline()
            Row(Modifier.fillMaxWidth().heightIn(min = Size.Row).padding(vertical = 8.dp), Arrangement.spacedBy(12.dp), Alignment.CenterVertically) {
                Column(Modifier.weight(1f).semantics(mergeDescendants = true) { }, Arrangement.spacedBy(2.dp)) {
                    Text(template.name, Step.Body, Medium, Inks.Fg)
                    Text(template.about, Step.Caption, ink = Inks.FgMuted, lines = 2)
                }
                IconButton(Icons.Trash2, "Delete ${template.name}…") { deleting = template }
            }
        }
    }
    Dialog(deleting, { deleting = null }, DialogSize.Small) { template -> DeleteTemplateDialog(template) { shelf.delete(template, workspace); deleting = null } }
}
