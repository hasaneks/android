package build.servera.app.pages.data

import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.expandVertically
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.shrinkVertically
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.text.selection.SelectionContainer
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.draw.rotate
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.stateDescription
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.SpanStyle
import androidx.compose.ui.text.buildAnnotatedString
import androidx.compose.ui.text.withStyle
import androidx.compose.ui.unit.dp
import build.servera.core.Format
import build.servera.core.data.DBJSON
import build.servera.design.Icon
import build.servera.design.Icons
import build.servera.design.Ink
import build.servera.design.Inks
import build.servera.design.Medium
import build.servera.design.Motion
import build.servera.design.Step
import build.servera.design.Text

enum class Expand { Auto, All, None }

/** How far a tree's names stand in from its edge: whoever shows one takes that back, so that its words start with those above. */
val TREE = 18.dp

/**
 * A value as a tree: objects and arrays open and close, values are coloured by kind, and typed ones stand in
 * MongoDB's notation. The first levels open; deeper or long ones start closed and say what they hold.
 */
@Composable
fun JSONTree(value: DBJSON, modifier: Modifier = Modifier, expand: Expand = Expand.Auto) = Column(modifier.fillMaxWidth()) {
    val entries = remember(value) { value.entries }
    if (entries != null) Entries(entries, value is DBJSON.Array, 0, expand) else Leaf(value)
}

@Composable
private fun Entries(entries: List<DBJSON.Field>, list: Boolean, depth: Int, expand: Expand) {
    if (entries.isEmpty()) return Text(if (list) "[]" else "{}", Step.Caption, ink = Inks.FgSubtle, mono = true)
    // A list of thousands shows its beginning first.
    var shown by rememberSaveable { mutableIntStateOf(200) }
    entries.take(shown).forEach { Node(it.key, list, it.value, depth, expand) }
    if (entries.size > shown) Small("Show ${Format.count(minOf(1000, entries.size - shown))} More", Modifier.padding(start = TREE)) { shown += 1000 }
}

@Composable
private fun Small(title: String, modifier: Modifier = Modifier, press: () -> Unit) =
    Text(title, Step.Micro, Medium, Inks.FgMuted, modifier.clickable(role = Role.Button, onClick = press).padding(vertical = 6.dp))

@Composable
private fun Node(name: String, list: Boolean, value: DBJSON, depth: Int, expand: Expand) {
    val quiet = SpanStyle(Inks.FgSubtle.color)
    val key = buildAnnotatedString {
        withStyle(if (list) quiet else SpanStyle(Inks.Fg.color)) { append(if (list) name else DBJSON.shellKey(name)) }
        withStyle(quiet) { append(":") }
    }
    val entries = remember(value) { value.entries?.takeIf { it.isNotEmpty() && !value.isShortList } }
    if (entries == null) {
        Row(Modifier.padding(start = TREE, top = 2.dp, bottom = 2.dp), Arrangement.spacedBy(7.dp)) {
            Text(key, Step.Caption, mono = true, lines = 1)
            Leaf(value)
        }
        return
    }
    var open by rememberSaveable { mutableStateOf(expand == Expand.All || expand == Expand.Auto && depth < 2 && entries.size <= 25) }
    val inner = value is DBJSON.Array
    val holds = Format.plural(entries.size, if (inner) "item" else "field")
    val turn by animateFloatAsState(if (open) 90f else 0f, Motion.surface(), label = "turn")
    Column {
        Row(
            Modifier.clickable(null, null, role = Role.Button) { open = !open }.semantics(mergeDescendants = true) {
                contentDescription = "$name, $holds"
                stateDescription = if (open) "Open" else "Closed"
            }.padding(vertical = 2.dp),
            Arrangement.spacedBy(2.dp), Alignment.CenterVertically,
        ) {
            Box(Modifier.width(16.dp), Alignment.Center) { Icon(Icons.ChevronRight, 14.dp, Inks.FgSubtle, Modifier.rotate(turn)) }
            Text(buildAnnotatedString { append(key); withStyle(quiet) { append(if (inner) " [" else " {"); if (!open) append(if (inner) " … ]" else " … }") } }, Step.Caption, mono = true, lines = 1)
            if (!open) Text(holds, Step.Micro, ink = Inks.FgSubtle, modifier = Modifier.padding(start = 4.dp))
        }
        AnimatedVisibility(open, enter = expandVertically(Motion.surface()) + fadeIn(Motion.surface()), exit = shrinkVertically(Motion.surface()) + fadeOut(Motion.leave())) {
            Column {
                val line = Inks.Border.color
                Column(Modifier.fillMaxWidth().drawBehind { drawRect(line, Offset(7.5f.dp.toPx(), 0f), Size(1.dp.toPx(), size.height)) }.padding(start = TREE)) { Entries(entries, inner, depth + 1, expand) }
                Text(if (inner) "]" else "}", Step.Caption, ink = Inks.FgSubtle, mono = true, modifier = Modifier.padding(start = TREE, top = 2.dp, bottom = 2.dp))
            }
        }
    }
}

private const val LONG = 280

/** A value that does not open. */
@Composable
private fun Leaf(value: DBJSON) {
    val text = (value as? DBJSON.Text)?.value
    if (text == null || text.length <= LONG) return SelectionContainer { Text(written(value), Step.Caption, mono = true) }
    var all by rememberSaveable { mutableStateOf(false) }
    Column(verticalArrangement = Arrangement.spacedBy(2.dp)) {
        SelectionContainer { Text(if (all) DBJSON.quote(text) else DBJSON.quote(text.take(LONG)).dropLast(1) + "…", Step.Caption, ink = Inks.SyntaxString, mono = true) }
        Small(if (all) "Show Less" else "Show All ${Format.count(text.length)} Characters") { all = !all }
    }
}

@Composable
private fun written(value: DBJSON): AnnotatedString = buildAnnotatedString {
    @Composable fun plain(text: String, ink: Ink) = withStyle(SpanStyle(ink.color)) { append(text) }
    when (value) {
        DBJSON.Null -> plain("null", Inks.SyntaxLiteral)
        is DBJSON.Bool -> plain("${value.value}", Inks.SyntaxLiteral)
        is DBJSON.Number -> plain(value.text, Inks.SyntaxNumber)
        is DBJSON.Text -> plain(DBJSON.quote(value.value), Inks.SyntaxString)
        is DBJSON.Array -> if (value.items.isEmpty()) plain("[]", Inks.FgSubtle) else {
            plain("[ ", Inks.FgSubtle)
            value.items.forEachIndexed { i, item -> if (i > 0) plain(", ", Inks.FgSubtle); append(written(item)) }
            plain(" ]", Inks.FgSubtle)
        }
        is DBJSON.Object -> {
            // How many bits a number has shows where it is written, not where it is read.
            val long = value.all.singleOrNull()?.takeIf { it.key == "\$numberLong" }?.value?.string
            val wrapper = value.wrapper
            if (long != null) plain(long, Inks.SyntaxNumber)
            else if (wrapper == null) plain(if (value.all.isEmpty()) "{}" else value.shell(), Inks.FgSubtle)
            else {
                plain(wrapper.name, Inks.SyntaxType)
                plain("(", Inks.FgSubtle)
                plain(wrapper.arg, if (wrapper.kind == DBJSON.Wrapper.Arg.String) Inks.SyntaxString else Inks.SyntaxNumber)
                plain(")", Inks.FgSubtle)
            }
        }
    }
}
