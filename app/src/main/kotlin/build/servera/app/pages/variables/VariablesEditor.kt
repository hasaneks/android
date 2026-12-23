package build.servera.app.pages.variables

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.SideEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.draw.clip
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalWindowInfo
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.KeyboardCapitalization
import androidx.compose.ui.unit.dp
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.compose.LifecycleEventEffect
import build.servera.app.frame.WhileSeen
import build.servera.app.model.LocalHome
import build.servera.app.model.ProjectModel
import build.servera.core.Format
import build.servera.core.said
import build.servera.core.variables.VariableList
import build.servera.core.variables.VariableProblem
import build.servera.design.ActionRow
import build.servera.design.Dialog
import build.servera.design.DialogButton
import build.servera.design.DialogFrame
import build.servera.design.DialogSize
import build.servera.design.EmptyRow
import build.servera.design.Icon
import build.servera.design.Icons
import build.servera.design.Inks
import build.servera.design.Kind
import build.servera.design.LocalDismiss
import build.servera.design.LocalWide
import build.servera.design.MenuItem
import build.servera.design.PageError
import build.servera.design.PaneRows
import build.servera.design.QuestionFrame
import build.servera.design.Round
import build.servera.design.RowMenu
import build.servera.design.Size
import build.servera.design.SkeletonRows
import build.servera.design.Step
import build.servera.design.Text
import build.servera.design.WorkButton
import build.servera.design.type
import java.util.UUID
import kotlinx.coroutines.CancellationException

/** With more than this a list has a field to find one in. */
private const val MANY = 12

/**
 * Variables: a list of names and values and nothing more, of a service or those a project shares. With a
 * laptop's room everything is done in the rows; on a phone a press opens a sheet for one variable. What
 * concerns all of them is in the menu.
 */
@Composable
fun VariablesEditor(project: ProjectModel, service: UUID? = null, watch: PressWatch? = null) = key(project.id, project.environmentID, service) {
    val home = LocalHome.current
    val context = LocalContext.current.applicationContext
    val store = remember { VariableStore(project, home, context, service) }
    var sheet by remember { mutableStateOf<SheetOf?>(null) }
    val own = remember { PressWatch() }
    val presses = watch ?: own

    val deleted = home.model.deleted?.items.orEmpty().filter { it.kind == "service" && it.projectId == project.id }.map { VariableProblem.Gone(it.id, it.name) }
    LaunchedEffect(deleted) { store.deleted = deleted }
    WhileSeen(store) { store.run() }
    DisposableEffect(store) { store.came(); onDispose { store.went() } }
    LifecycleEventEffect(Lifecycle.Event.ON_STOP) { store.hide() }

    Column(Modifier.fillMaxWidth().then(if (watch == null) Modifier.leavesFields(own) else Modifier), Arrangement.spacedBy(16.dp)) {
        val list = store.list
        val failure = store.failure
        if (store.refused) PaneRows { EmptyRow("Viewers cannot see variables") }
        else if (list == null && failure != null) PageError(failure) { store.load() }
        else {
            // It comes with its list, and has its place before.
            if (if (list == null) store.lastCount > MANY else store.rows.size > MANY || store.find.isNotEmpty())
                FindVariable(store.find, list != null) { store.find = it }
            // The last ones are Add Variable, and what Servera provides to a service.
            if (list == null) SkeletonRows(minOf(store.lastCount, 20) + if (service == null) 1 else 2)
            else VariableRows(store, list, presses) { sheet = it }
        }
    }

    Dialog(store.question, { store.question = null }, DialogSize.Small) { question ->
        val dismiss = LocalDismiss.current
        QuestionFrame(question.title, question.action, question.text, danger = question.danger) { question.yes(); dismiss() }
    }
    Dialog(store.text, { store.text?.let(store::closed) }, DialogSize.Extra) { AsTextDialog(store, it) }
    Dialog(sheet, { sheet = null }) { VariableSheet(store, it) }
}

@Composable
private fun VariableRows(store: VariableStore, list: VariableList, watch: PressWatch, open: (SheetOf) -> Unit) {
    val wide = LocalWide.current
    val looked = store.find.trim()
    val rows = remember(store.rows, looked) { if (looked.isEmpty()) store.rows else store.rows.filter { it.found(looked) } }
    val provided = remember(list, looked) { if (looked.isEmpty()) list.provided else list.provided.filter { VariableList.named(it, looked) } }
    // One the service has itself, or had until the next deploy, stands among its own.
    val shared = remember(list, store.rows, looked) { list.shared.filter { name -> VariableList.named(name, looked) && store.rows.none { it.key == name } } }
    val nothing = looked.isNotEmpty() && rows.isEmpty() && provided.isEmpty() && shared.isEmpty()
    PaneRows {
        for (row in rows) key(row.id) {
            val v = row.variable
            val gone = row.gone
            if (v != null) VariableRow(store, list, v, watch) { open(SheetOf(v.key)) }
            else if (gone != null) DeletedVariableRow(store, gone)
        }
        for (words in store.further) key(words) {
            Box(Modifier.fillMaxWidth().heightIn(min = Size.Row).padding(horizontal = 20.dp, vertical = 10.dp), Alignment.CenterStart) { Text(words, Step.Body, ink = Inks.Warning) }
        }
        if (nothing) EmptyRow("Nothing is called “$looked”")
        val adding = store.adding
        if (adding != null) AddingRow(store, adding, watch)
        else ActionRow("Add Variable", Icons.Plus, end = { ListMenu(store) }) {
            // Someone looked for it, and it is not there: that is its name.
            val name = if (nothing) VariableList.asName(looked).uppercase() else ""
            if (wide) store.add(name) else open(SheetOf(name = name))
        }
        if (provided.isNotEmpty() || shared.isNotEmpty()) ProvidedVariables(shared, provided, list.resolved, list.unreadable, looked.isNotEmpty(), store.shown)
    }
}

/** What can be done with all of them at once. */
@Composable
private fun ListMenu(store: VariableStore) = RowMenu("More for All Variables") {
    val some = store.list?.variables?.isNotEmpty() == true
    MenuItem("Edit as Text…") { store.editAsText() }
    MenuItem("Copy All", enabled = some) { store.copyAll() }
    MenuItem(if (store.shown) "Hide Values" else "Show Values", enabled = some) { store.shown = !store.shown }
}

@Composable
private fun FindVariable(text: String, ready: Boolean, onChange: (String) -> Unit) {
    var focused by remember { mutableStateOf(false) }
    val asker = remember { FocusRequester() }
    val ink = Inks.Fg.color
    Row(
        Modifier.fillMaxWidth().alpha(if (ready) 1f else 0f).heightIn(min = Size.Button).clip(CircleShape).background((if (focused) Inks.Bg else Inks.Surface2).color)
            .then(if (focused) Modifier.border(1.5.dp, ink, CircleShape) else Modifier).clickable(null, null, ready) { asker.requestFocus() }.padding(start = 14.dp, end = 5.dp),
        Arrangement.spacedBy(10.dp), Alignment.CenterVertically,
    ) {
        Icon(Icons.Search, 16.dp, Inks.FgSubtle)
        BasicTextField(
            text, onChange, Modifier.weight(1f).focusRequester(asker).onFocusChanged { focused = it.isFocused }.semantics { contentDescription = "Search variables" }, ready,
            textStyle = type(Step.Body, color = ink), cursorBrush = SolidColor(ink), singleLine = true,
            keyboardOptions = KeyboardOptions(KeyboardCapitalization.None, autoCorrectEnabled = false, imeAction = ImeAction.Search),
            decorationBox = { inner -> Box(contentAlignment = Alignment.CenterStart) { if (text.isEmpty()) Text("Search", Step.Body, ink = Inks.FgSubtle, lines = 1); inner() } },
        )
        if (text.isNotEmpty()) Round("Clear", modifier = Modifier.size(28.dp), onClick = { onChange(""); asker.requestFocus() }) { Icon(Icons.X, 14.dp, Inks.FgMuted) }
    }
}

/**
 * The whole list as the text of a .env file. A line that is gone deletes its variable; what would change is
 * said before it is saved.
 */
@Composable
private fun AsTextDialog(store: VariableStore, text: ListAsText) {
    val wide = LocalWide.current
    val dismiss = LocalDismiss.current
    val (patch, errors) = text.edit
    val ahead = text.ahead(patch)
    val wrong = text.error ?: errors.firstOrNull()?.let { "Line ${it.line}: ${it.why}" + if (errors.size > 1) ", and ${Format.plural(errors.size - 1, "more line")}" else "" }
    val room = with(LocalDensity.current) { LocalWindowInfo.current.containerSize.height.toDp() }
    SideEffect { text.typed.onEscape = dismiss }
    DialogFrame("Edit as Text", actions = listOfNotNull(if (wide) { { DialogButton("Cancel", leaves = true) { text.done = true; dismiss() } } } else null, {
        WorkButton("Save", Kind.Primary, enabled = errors.isEmpty() && ahead.isNotEmpty()) {
            try {
                store.save(text)
                text.done = true
                dismiss()
            } catch (e: CancellationException) { throw e } catch (e: Exception) {
                text.error = e.said
                text.typed.focus()
            }
        }
    })) {
        TypedField(
            "Variables as text", text.typed, Modifier.coveredWhileAway(), "NAME=value", text.error != null,
            height = (room * if (wide) 0.5f else 0.38f).coerceIn(200.dp, 420.dp), floats = true,
        )
        Text(wrong ?: ahead.ifEmpty { " " }, Step.Caption, ink = if (wrong == null) Inks.FgMuted else Inks.Danger, lines = 2, modifier = Modifier.padding(top = 10.dp))
    }
}
