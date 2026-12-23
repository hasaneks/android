package build.servera.app.pages.variables

import androidx.compose.animation.animateColorAsState
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.layout.Layout
import androidx.compose.ui.layout.Measurable
import androidx.compose.ui.layout.boundsInWindow
import androidx.compose.ui.layout.layout
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.stateDescription
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.SpanStyle
import androidx.compose.ui.text.style.TextDecoration
import androidx.compose.ui.unit.Constraints
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.offset
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.compose.LifecycleEventEffect
import build.servera.app.model.InstallationHome
import build.servera.app.model.LocalHome
import build.servera.app.pages.service.does
import build.servera.core.Format
import build.servera.core.variables.ListedVariable
import build.servera.core.variables.Reference
import build.servera.core.variables.VariableChange
import build.servera.core.variables.VariableList
import build.servera.core.variables.VariableProblem
import build.servera.design.ActionRow
import build.servera.design.Button
import build.servera.design.CopyButton
import build.servera.design.DrawnCheck
import build.servera.design.Icon
import build.servera.design.Icons
import build.servera.design.Inks
import build.servera.design.Kind
import build.servera.design.LocalWide
import build.servera.design.Medium
import build.servera.design.MenuItem
import build.servera.design.MenuPopup
import build.servera.design.MenuSection
import build.servera.design.Motion
import build.servera.design.Regular
import build.servera.design.RowMenu
import build.servera.design.Scale
import build.servera.design.Size
import build.servera.design.Spinner
import build.servera.design.Step
import build.servera.design.Text
import build.servera.design.Tinted
import build.servera.design.WorkButton
import build.servera.design.largeType
import build.servera.design.layoutWider
import build.servera.design.pressRow
import kotlinx.coroutines.delay

/** Takes more width than it is given, so that the text of a field stands where the text it replaces stood. */
private fun Modifier.outset(start: Dp, end: Dp): Modifier = layout { part, room ->
    val more = (start + end).roundToPx()
    val placed = part.measure(room.offset(horizontal = more))
    layout((placed.width - more).coerceAtLeast(0), placed.height) { placed.place(-start.roundToPx(), 0) }
}

/**
 * Where a row's parts stand: a name, its value beside it, and at the end what can be done. On a phone the
 * value stands under the name; `fills`: a field there takes the whole width.
 */
@Composable
private fun VariableColumns(fills: Boolean, name: @Composable () -> Unit, value: @Composable () -> Unit, end: @Composable () -> Unit) {
    val wide = LocalWide.current
    Layout({
        Box { name() }
        Box { value() }
        Row(horizontalArrangement = Arrangement.spacedBy(4.dp), verticalAlignment = Alignment.CenterVertically) { end() }
    }) { parts, room ->
        val width = room.maxWidth
        val least = 36.dp.roundToPx()
        val last = parts[2].measure(Constraints(maxWidth = width))
        val ends = if (last.width > 0) last.width + (if (wide) 20.dp else 12.dp).roundToPx() else 0
        fun fit(part: Measurable, space: Int) = part.measure(Constraints(maxWidth = space.coerceAtLeast(0)))
        if (wide) {
            val gap = 20.dp.roundToPx()
            val first = (width * 0.4f).toInt()
            val called = fit(parts[0], first)
            val held = fit(parts[1], width - first - gap - ends)
            layout(width, maxOf(least, called.height, held.height)) {
                called.place(0, 0)
                held.place(first + gap, 0)
                last.place(width - last.width, (least - last.height) / 2)
            }
        } else {
            val called = fit(parts[0], width - ends)
            val held = fit(parts[1], if (fills) width else width - ends)
            val height = called.height + held.height
            layout(width, maxOf(height, least)) {
                called.place(0, 0)
                held.place(0, called.height)
                last.place(width - last.width, if (fills) 0 else (height - last.height) / 2)
            }
        }
    }
}

/** A line of the list: every kind stands on the same two columns, a field exactly where its text was. */
@Composable
private fun VariableLine(
    name: @Composable () -> Unit, value: @Composable () -> Unit, modifier: Modifier = Modifier, fresh: Boolean = false, label: String = "",
    /** What its copy button copies. */
    copies: String? = null, copyLabel: String = "Copy Value", fills: Boolean = false, press: (() -> Unit)? = null, onLong: (() -> Unit)? = null,
    under: @Composable ColumnScope.() -> Unit = {}, end: @Composable () -> Unit = {},
) {
    val wide = LocalWide.current
    val lit by animateColorAsState(Inks.SuccessSoft.color.let { if (fresh) it else it.copy(alpha = 0f) }, Motion.surface(), label = "fresh")
    // The whole line is pressed, except what stands at its end, and says itself what it is.
    val quiet = if (press == null) Modifier else Modifier.clearAndSetSemantics {}
    Column(
        modifier.fillMaxWidth().drawBehind { drawRect(lit) }.then(if (press != null) Modifier.pressRow(onLong = onLong, onClick = press).semantics { contentDescription = label } else Modifier)
            .padding(horizontal = 20.dp, vertical = if (wide) 8.dp else 10.dp),
    ) {
        VariableColumns(fills, { Box(quiet) { name() } }, { Box(quiet) { value() } }) {
            end()
            if (copies != null) Box(if (wide) Modifier else Modifier.outset(0.dp, 12.dp)) { CopyButton(copies, copyLabel, secret = true) }
        }
        under()
    }
}

/** A line of text in a column, as high as the field that opens in its place. */
@Composable
private fun InColumn(content: @Composable () -> Unit) = Box(Modifier.padding(vertical = if (LocalWide.current) TypedMetrics.room else 3.dp)) { content() }

@Composable
private fun VariableName(name: String, quiet: Boolean = false, gone: Boolean = false, /** Its project's. */ shared: Boolean = false) = InColumn {
    Row(Modifier.clearAndSetSemantics { contentDescription = if (shared) "$name, shared by the project" else name }, Arrangement.spacedBy(8.dp)) {
        Text(
            AnnotatedString(name.splits, SpanStyle(textDecoration = if (gone) TextDecoration.LineThrough else null)), Step.Caption, if (quiet || gone) Regular else Medium,
            if (gone) Inks.FgSubtle else if (quiet) Inks.FgMuted else Inks.Fg, Modifier.weight(1f, fill = false), mono = true,
        )
        if (shared) Box(Modifier.height(TypedMetrics.line), Alignment.Center) { Icon(Icons.Globe, 16.dp, Inks.FgMuted) }
    }
}

/** `open`: on a phone, its sheet. */
@Composable
fun VariableRow(store: VariableStore, list: VariableList, v: ListedVariable, watch: PressWatch, open: () -> Unit) {
    val home = LocalHome.current
    val wide = LocalWide.current
    val cell = store.cell?.takeIf { it.key == v.key }
    // In very large text a phone has no room for a word beside the name.
    val stacks = !wide && largeType
    val fresh = v.key in store.fresh
    val change = list.changes[v.key]
    val copies = if (cell == null) list.copied(v) else null
    var menu by remember { mutableStateOf(false) }
    val sight = remember { BooleanArray(1) { true } }
    LaunchedEffect(fresh) {
        if (!fresh) return@LaunchedEffect
        delay(500)
        if (!sight[0]) store.unseen(v.key)
    }
    Box(Modifier.onGloballyPositioned { sight[0] = it.boundsInWindow().height * 2 >= it.size.height }) {
        VariableLine(
            name = {
                if (cell?.part == OpenCell.Part.Name) TypedField(
                    "Name of ${v.key}", cell.typed, Modifier.outset(12.dp, if (wide) 0.dp else 12.dp).staysOnPress(watch, cell.typed), wrong = cell.error != null, weight = Medium, floats = true,
                ) else VariableName(v.key)
            },
            value = {
                if (cell?.part == OpenCell.Part.Value) OpenValue(store, list, v, cell, watch) else InColumn { VariableValue(store, list, v) }
            },
            fresh = fresh, label = "${v.key}: ${VariableList.spoken(v, store.shown)}", copies = copies, copyLabel = if (wide) "Copy Value" else "Copy ${v.key}",
            fills = cell?.part == OpenCell.Part.Value, press = if (cell != null) null else { { if (wide) store.open(v.key) else open() } }, onLong = { menu = true },
            under = {
                if (stacks && cell == null && change != null) Box(Modifier.padding(vertical = 3.dp)) { ChangeWord(change) }
                val problem = store.problems[v.key]
                if (cell?.part == OpenCell.Part.Name) cell.error?.let { Text(it, Step.Caption, ink = Inks.Danger, modifier = Modifier.padding(top = 4.dp, bottom = 6.dp)) }
                else if (cell == null && problem != null) Problem(store, v, problem, open)
            },
        ) {
            when {
                v.key in store.busy -> Box(Modifier.padding(horizontal = 4.dp)) { Tinted(Inks.FgSubtle) { Spinner(14.dp) } }
                v.key in store.saved -> Row(horizontalArrangement = Arrangement.spacedBy(4.dp), verticalAlignment = Alignment.CenterVertically) {
                    DrawnCheck(14.dp, Inks.Success)
                    if (wide) Text("Saved", Step.Caption, ink = Inks.Success)
                }
                cell == null && !stacks && change != null -> ChangeWord(change)
            }
            if (wide) RowMenu("More for ${v.key}") { VariableActions(store, list, v, home, null) }
        }
        MenuPopup(menu, { menu = false }) { VariableActions(store, list, v, home, if (wide) null else open) }
    }
}

@Composable
private fun OpenValue(store: VariableStore, list: VariableList, v: ListedVariable, cell: OpenCell, watch: PressWatch) =
    Column(Modifier.padding(top = if (LocalWide.current) 0.dp else 6.dp, bottom = 6.dp), Arrangement.spacedBy(6.dp)) {
        TypedField(
            "Value of ${v.key}", cell.typed, Modifier.layoutWider(12.dp).coveredWhileAway().staysOnPress(watch, cell.typed),
            if (v.isSealed) "New value" else "Value, or $ for a reference", cell.error != null, floats = true,
        )
        val error = cell.error
        if (error != null) Text(error, Step.Caption, ink = Inks.Danger)
        // Its place stays while something else is typed, so nothing moves.
        else LeadsTo(list, v, store.problems[v.key], Modifier.coveredWhileAway().alpha(if (cell.typed.text == v.value) 1f else 0f))
    }

@Composable
private fun Problem(store: VariableStore, v: ListedVariable, problem: VariableProblem, open: () -> Unit) {
    val home = LocalHome.current
    val wide = LocalWide.current
    FlowRow(Modifier.padding(bottom = 4.dp), Arrangement.spacedBy(12.dp), Arrangement.spacedBy(4.dp), Alignment.CenterVertically) {
        Text(problem.text, Step.Caption, ink = Inks.Warning, modifier = Modifier.padding(vertical = 6.dp))
        val gone = problem.gone
        val fix = problem.fix
        if (gone != null && home.session.isWorkspaceAdmin) WorkButton("Put Back", scale = Scale.Small) {
            home.model.putBack(gone.id, gone.name, home.toasts)
            store.load()
        } else if (fix != null) Button("Use ${fix.path}", scale = Scale.Small) { store.mend(v.key, fix.value) }
        else Button("Choose Another", scale = Scale.Small) { if (wide) store.open(v.key, replacing = problem.at) else open() }
    }
}

/** What can be done with one, in its menu. `open`: on a phone its value and its name are changed in its sheet. */
@Composable
private fun VariableActions(store: VariableStore, list: VariableList, v: ListedVariable, home: InstallationHome, open: (() -> Unit)?) {
    MenuItem(if (v.isSealed) "Replace Value" else "Edit Value") { if (open != null) open() else store.open(v.key) }
    if (list.copied(v) != null) MenuItem("Copy Value") { store.copy(v) }
    if (!v.isSealed && open == null) MenuItem("Rename") { store.open(v.key, OpenCell.Part.Name) }
    VariableFates(store, v, home, { store.question = it })
}

/** What nobody does every day: seal it, give it back what it had, delete it. */
@Composable
internal fun VariableFates(store: VariableStore, v: ListedVariable, home: InstallationHome, ask: (Question) -> Unit, done: () -> Unit = {}) {
    if (!v.isSealed && v.value.isNotEmpty() && Reference.whole(v.value) == null) MenuItem("Seal…") { ask(store.sealing(v)) }
    if (store.canPutBack(v.key)) MenuItem("Put Back") { home.does { store.putBack(v.key) }; done() }
    // Said on a deployment that was held back for it; here it is seen, and taken back.
    if (store.list?.public?.contains(v.key) == true) MenuItem("Meant to Be Public", Icons.Check) { store.noLongerPublic(v.key); done() }
    MenuSection {
        if (store.irreplaceable(v)) MenuItem("Delete…", danger = true) { ask(store.deleting(v)) }
        else MenuItem("Delete", danger = true) { store.delete(v); done() }
    }
}

/** One that the next deploy takes away; until then it can be put back. */
@Composable
fun DeletedVariableRow(store: VariableStore, change: VariableChange) {
    val wide = LocalWide.current
    VariableLine(
        name = { VariableName(change.key, gone = true) },
        // On a phone the word stands where the value did.
        value = { if (!wide) InColumn { ChangeWord(change) } },
    ) {
        if (wide) Box(Modifier.padding(end = 8.dp)) { ChangeWord(change) }
        WorkButton("Put Back", scale = Scale.Small) { store.putBack(change.key) }
    }
}

/** What was done to it since the last deploy; who and when, to who listens. */
@Composable
private fun ChangeWord(change: VariableChange) {
    val word = when (change.change) {
        VariableChange.Kind.Added -> "Added"
        VariableChange.Kind.Edited -> "Edited"
        VariableChange.Kind.Removed -> "Deleted"
    }
    val by = listOfNotNull(change.by, change.at?.let { Format.ago(it) }, "not deployed yet").joinToString(", ")
    Text(word, Step.Caption, ink = Inks.Change, lines = 1, modifier = Modifier.semantics { contentDescription = "$word, $by" })
}

// A new one

@Composable
fun AddingRow(store: VariableStore, adding: Adding, watch: PressWatch) {
    val wide = LocalWide.current
    val why = store.refusal(adding)
    val name = adding.name.text
    VariableLine(
        name = { TypedField("Name", adding.name, Modifier.outset(12.dp, if (wide) 0.dp else 12.dp).testTag("variable-key"), "NAME", adding.asked && why != null, Medium) },
        value = {
            TypedField("Value", adding.value, Modifier.padding(top = if (wide) 0.dp else 8.dp).layoutWider(12.dp).coveredWhileAway().testTag("variable-value"), "Value, or $ for a reference", floats = true)
        },
        modifier = Modifier.staysOnPress(watch, adding.name, adding.value), fills = true,
        under = {
            val error = (if (adding.asked) why else null) ?: adding.error
            if (error != null) Row(Modifier.padding(top = 4.dp).heightIn(min = Size.Small), Arrangement.spacedBy(12.dp), Alignment.CenterVertically) {
                Text(error, Step.Caption, ink = Inks.Danger, modifier = Modifier.weight(1f, fill = false))
                if (store.list?.get(name) != null) Button("Edit It", scale = Scale.Small) {
                    val value = adding.value.text
                    store.stopAdding()
                    store.find = ""
                    store.open(name, draft = value.ifEmpty { null })
                }
            }
        },
    ) { Button("Add", Kind.Primary, enabled = name.isNotEmpty() && why == null, modifier = Modifier.testTag("variable-add")) { store.addTyped() } }
}

// From elsewhere

/**
 * What a service receives beside its own variables: one folded row, since nobody has to do anything with them
 * here. `shared` are those of the project, which are changed in its settings, `names` those of Servera.
 */
@Composable
fun ProvidedVariables(
    shared: List<String>, names: List<String>, values: Map<String, String>, /** Names whose value nobody may read. */ sealed: Set<String>,
    /** Looked for by name, the ones that match show without a press. */
    open: Boolean, shown: Boolean,
) {
    var unfolded by remember { mutableStateOf(false) }
    var seen by remember { mutableStateOf(emptySet<String>()) }
    LifecycleEventEffect(Lifecycle.Event.ON_STOP) { seen = emptySet() }
    val out = unfolded || open
    Box(Modifier.semantics { stateDescription = if (out) "Open" else "Closed" }) {
        ActionRow(VariableList.fromElsewhere(shared.size, names.size), if (out) Icons.ChevronDown else Icons.ChevronRight) { unfolded = !unfolded }
    }
    if (out) for ((name, ours) in shared.map { it to true } + names.map { it to false }) key(name) {
        val value = values[name].orEmpty()
        val closed = name in sealed
        // A name or an address stands in the open; what lets someone in is behind dots.
        val secret = (ours || !VariableList.isFact(name)) && !shown && value.isNotEmpty() && !closed
        VariableLine(
            name = { VariableName(name, quiet = true, shared = ours) },
            value = {
                InColumn {
                    if (closed) SealedWord() else if (value.isEmpty()) Text("Empty", Step.Caption, ink = Inks.FgSubtle)
                    else if (secret && name !in seen) MaskedValue() else ShownValue(value)
                }
            },
            label = "${if (name in seen) "Hide" else "Show"} $name", copies = if (value.isEmpty() || closed) null else value, copyLabel = "Copy $name",
            press = if (secret) { { seen = if (name in seen) seen - name else seen + name } } else null,
        )
    }
}
