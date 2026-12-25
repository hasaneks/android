package build.servera.app.pages.data

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.selection.SelectionContainer
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.selected
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import build.servera.core.data.DBFilter
import build.servera.core.data.DataSort
import build.servera.core.data.ValueKind
import build.servera.design.Button
import build.servera.design.Corner
import build.servera.design.Dialog
import build.servera.design.DialogFrame
import build.servera.design.DigitKeys
import build.servera.design.Digits
import build.servera.design.Field
import build.servera.design.Hairline
import build.servera.design.Icon
import build.servera.design.Icons
import build.servera.design.Inks
import build.servera.design.LocalWide
import build.servera.design.Medium
import build.servera.design.MenuPopup
import build.servera.design.PickerButton
import build.servera.design.Scale
import build.servera.design.Size
import build.servera.design.Step
import build.servera.design.Text
import build.servera.design.layoutWider
import build.servera.design.pressRow

/** What a column's name opens: what it is, its order, and the rows to look for in it. In a card on a wide window, in a sheet on a phone. */
@Composable
fun ColumnMenu(name: String, facts: String = "", kind: ValueKind, choices: List<String>? = null, sort: DataSort?, order: (DataSort?) -> Unit, filter: (DBFilter) -> Unit) {
    val wide = LocalWide.current
    Column(Modifier.fillMaxWidth()) {
        if (facts.isNotEmpty()) SelectionContainer {
            Text(facts, Step.Caption, ink = Inks.FgSubtle, modifier = if (wide) Modifier.padding(horizontal = 10.dp, vertical = 6.dp) else Modifier.padding(bottom = 10.dp))
        }
        Column(if (wide) Modifier else Modifier.layoutWider(10.dp)) { SortItems(name, sort, order) }
        Hairline(Modifier.padding(vertical = 8.dp, horizontal = if (wide) 10.dp else 0.dp))
        Box(if (wide) Modifier.padding(6.dp) else Modifier.padding(top = 8.dp)) { FilterForm(name, kind, choices, done = filter) }
    }
}

/** A column's two orders. The one in use, pressed again, gives the first order back. */
@Composable
fun SortItems(name: String, sort: DataSort?, order: (DataSort?) -> Unit) {
    for (desc in listOf(false, true)) {
        val on = sort == DataSort(name, desc)
        Row(
            Modifier.fillMaxWidth().clip(RoundedCornerShape(Corner.Control.dp)).pressRow { order(if (on) null else DataSort(name, desc)) }.semantics { selected = on }
                .heightIn(min = Size.Target).padding(horizontal = 10.dp),
            Arrangement.spacedBy(10.dp), Alignment.CenterVertically,
        ) {
            Icon(if (desc) Icons.ArrowDown else Icons.ArrowUp, 16.dp, Inks.FgMuted)
            Text(if (desc) "Sort Descending" else "Sort Ascending", Step.Body, ink = Inks.Fg, modifier = Modifier.weight(1f))
            if (on) Icon(Icons.Check, 16.dp, Inks.FgMuted)
        }
    }
}

/** One condition: what to compare, and with what. */
@Composable
fun FilterForm(column: String, kind: ValueKind, choices: List<String>? = null, start: DBFilter? = null, done: (DBFilter) -> Unit) {
    val conditions = DBFilter.conditions(if (choices == null) kind else ValueKind.Choice)
    var op by remember { mutableStateOf(start?.op ?: conditions[0]) }
    var value by remember { mutableStateOf(start?.v ?: choices?.firstOrNull().orEmpty()) }
    fun send() = done(DBFilter(column, op, if (DBFilter.needsValue(op)) value else null))
    Column(Modifier.fillMaxWidth(), Arrangement.spacedBy(8.dp)) {
        PickerButton("Condition", op, conditions.map { it to DBFilter.word(it, kind) }, asField = true, modifier = Modifier.fillMaxWidth()) { op = it }
        if (DBFilter.needsValue(op)) {
            if (choices != null) PickerButton("Value", value, choices.map { it to it.ifEmpty { "empty" } }, asField = true, modifier = Modifier.fillMaxWidth()) { value = it }
            else DigitKeys(Digits.Number.takeIf { kind == ValueKind.Number }) { Field("Value", value, { value = it }, if (kind == ValueKind.Time) "2026-12-01" else "", submit = ::send) }
        }
        Button("Filter", scale = Scale.Tall, fill = true) { send() }
    }
}

/** The conditions the rows were chosen by: each one can be changed, or taken away. */
@Composable
fun FilterTokens(rows: TableRows, modifier: Modifier = Modifier) {
    Row(modifier.horizontalScroll(rememberScrollState()), Arrangement.spacedBy(6.dp)) {
        rows.filters.forEachIndexed { index, filter ->
            val col = rows.look.indexOfFirst { it.name == filter.c }
            val kind = rows.look.getOrNull(col)?.kind ?: ValueKind.Other
            key(filter) {
                DataToken(filter.c, DBFilter.word(filter.op, kind), if (DBFilter.needsValue(filter.op)) filter.v.orEmpty() else null, { rows.filter(rows.filters - filter) }) { close ->
                    FilterForm(filter.c, kind, if (col < 0) null else rows.choices(col), filter) { next ->
                        close()
                        rows.filter(rows.filters.mapIndexed { i, old -> if (i == index) next else old })
                    }
                }
            }
        }
    }
}

/** One thing the rows were narrowed or ordered by, in words: "status is paid". */
@Composable
fun DataToken(name: String, condition: String, value: String? = null, remove: () -> Unit, form: @Composable (close: () -> Unit) -> Unit) {
    var open by remember { mutableStateOf(false) }
    val close = { open = false }
    Row(Modifier.clip(CircleShape).background(Inks.Surface2.color), verticalAlignment = Alignment.CenterVertically) {
        Row(Modifier.clickable(role = Role.Button) { open = true }.height(Size.Button).padding(start = 14.dp, end = 4.dp), Arrangement.spacedBy(6.dp), Alignment.CenterVertically) {
            Text(name, Step.Caption, Medium, Inks.Fg, lines = 1)
            Text(condition, Step.Caption, ink = Inks.FgMuted, lines = 1)
            if (value != null) Text(value.ifEmpty { "\"\"" }, Step.Caption, ink = Inks.Fg, mono = true, lines = 1, modifier = Modifier.widthIn(max = 160.dp))
        }
        Box(Modifier.clickable(role = Role.Button, onClick = remove).semantics { contentDescription = "Remove $name $condition ${value.orEmpty()}" }.size(Size.Button), Alignment.Center) { Icon(Icons.X, 14.dp, Inks.FgMuted) }
        if (open && LocalWide.current) MenuPopup(true, close) { Box(Modifier.width(300.dp).padding(horizontal = 14.dp, vertical = 6.dp)) { form(close) } }
        else if (open) Dialog(close) { DialogFrame(name) { form(close) } }
    }
}
