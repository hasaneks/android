package build.servera.app.pages.data

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.wrapContentHeight
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.pulltorefresh.PullToRefreshBox
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.clipToBounds
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.input.key.KeyEventType
import androidx.compose.ui.input.key.key
import androidx.compose.ui.input.key.onPreviewKeyEvent
import androidx.compose.ui.input.key.type
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.selected
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import build.servera.core.Tone
import build.servera.core.data.DBTable
import build.servera.design.AfterAMoment
import build.servera.design.Dot
import build.servera.design.Hairline
import build.servera.design.Icon
import build.servera.design.Icons
import build.servera.design.Inks
import build.servera.design.LocalPageInsets
import build.servera.design.LocalWide
import build.servera.design.Medium
import build.servera.design.Round
import build.servera.design.Size
import build.servera.design.Skeleton
import build.servera.design.Step
import build.servera.design.Text
import build.servera.design.pressRow
import build.servera.design.type
import kotlinx.coroutines.launch

/** From this many names on, a field to find one. */
private const val MANY = 12

/**
 * The tables of a database, or a MongoDB's collections: their names, by schema when there are several. Beside
 * what is open on a wide window, a page of its own on a phone.
 */
@Composable
fun NamesList(
    label: String, /** What the field searches, read out: "Search tables". */ find: String, tables: List<DBTable>?, open: String?,
    /** Tables with changes that are not applied yet. */
    edited: Set<String> = emptySet(),
    /** A pull on a phone reads the names again. */
    reload: suspend () -> Unit, choose: (DBTable) -> Unit,
) {
    val wide = LocalWide.current
    if (tables == null) {
        AfterAMoment(Modifier.clearAndSetSemantics { contentDescription = "Loading" }) {
            Column(Modifier.padding(start = if (wide) 20.dp else 6.dp)) {
                for (width in listOf(96, 128, 80, 112, 64)) Box(Modifier.height(Size.Target).padding(horizontal = 14.dp), Alignment.CenterStart) { Skeleton(width.dp) }
            }
        }
        return
    }
    var text by remember { mutableStateOf("") }
    // A schema's name stands where the grid beside it has its names, a table is as high as a row.
    val found = remember(tables, text) { tables.filter { it.id.contains(text.trim(), ignoreCase = true) } }
    val lines = remember(tables, found) {
        val several = tables.distinctBy { it.schema }.size > 1
        found.groupBy { it.schema }.flatMap { (schema, own) -> (if (several) listOf<Any>(schema) else emptyList()) + own }
    }
    val list = rememberLazyListState(remember { if (wide) maxOf(0, lines.indexOfFirst { it is DBTable && it.id == open } - 4) else 0 })
    Column(Modifier.fillMaxSize().semantics { contentDescription = label }) {
        if (tables.size > MANY) FindField(find, text, { text = it }, Modifier.padding(start = 20.dp, end = if (wide) 12.dp else 20.dp, bottom = 8.dp)) { found.firstOrNull()?.let(choose) }
        Pulls(!wide, reload) {
            LazyColumn(Modifier.fillMaxSize(), list, PaddingValues(start = if (wide) 20.dp else 6.dp, end = if (wide) 12.dp else 6.dp, bottom = LocalPageInsets.current.calculateBottomPadding() + 88.dp)) {
                items(lines, { if (it is DBTable) it.id else it }, { it is DBTable }) { line ->
                    if (line is DBTable) Name(line, line.id == open, line.id in edited) { choose(line) }
                    else Text(line as String, Step.Caption, ink = Inks.FgSubtle, lines = 1, header = true, modifier = Modifier.padding(start = 14.dp, end = 14.dp, top = 10.dp, bottom = 4.dp))
                }
                if (found.isEmpty()) item { Text("No name matches", Step.Body, ink = Inks.FgMuted, modifier = Modifier.padding(horizontal = 14.dp, vertical = 8.dp)) }
            }
        }
    }
}

/** On a phone a pull at the top reads again what is there. */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun Pulls(on: Boolean, reload: suspend () -> Unit, content: @Composable () -> Unit) {
    if (!on) return content()
    val scope = rememberCoroutineScope()
    var pulled by remember { mutableStateOf(false) }
    PullToRefreshBox(pulled, { pulled = true; scope.launch { try { reload() } finally { pulled = false } } }, Modifier.fillMaxSize()) { content() }
}

@Composable
private fun Name(table: DBTable, on: Boolean, edited: Boolean, choose: () -> Unit) {
    val word = when (table.kind) { "view", "materialized" -> "view"; "foreign" -> "foreign"; else -> null }
    NameRow(on, choose) {
        Text(table.name, Step.Body, Medium, if (on || !LocalWide.current) Inks.Fg else Inks.FgMuted, Modifier.weight(1f, fill = false), lines = 1, overflow = TextOverflow.MiddleEllipsis)
        if (word != null) Text(word, Step.Micro, ink = Inks.FgSubtle, lines = 1)
        Box(Modifier.weight(0.001f))
        if (edited) Dot(Tone.Change, label = "Changed")
    }
}

/** A name in a list beside what it opens. */
@Composable
fun NameRow(on: Boolean, press: () -> Unit, content: @Composable androidx.compose.foundation.layout.RowScope.() -> Unit) = Row(
    Modifier.fillMaxWidth().clip(CircleShape).background(if (on) Inks.Surface2.color else Color.Transparent).pressRow(onClick = press).semantics { selected = on }
        .heightIn(min = Size.Target).padding(horizontal = 14.dp),
    Arrangement.spacedBy(8.dp), Alignment.CenterVertically, content,
)

/** Esc on a keyboard of its own; where there is nothing to take back it is the page's. */
fun Modifier.onEscape(holds: Boolean, clear: () -> Unit) = onPreviewKeyEvent { if (it.key != Key.Escape || !holds) false else { if (it.type == KeyEventType.KeyDown) clear(); true } }

/** A field that narrows the list under it. It says "Search": what is searched stands under it, and its label tells whoever hears it. */
@Composable
fun FindField(label: String, text: String, onChange: (String) -> Unit, modifier: Modifier = Modifier, prompt: String = "Search", /** Return opens the first that was found. */ enter: (() -> Unit)? = null) {
    var focused by remember { mutableStateOf(false) }
    BasicTextField(
        text, onChange, modifier.fillMaxWidth().onFocusChanged { focused = it.isFocused }.onEscape(text.isNotEmpty()) { onChange("") }.semantics { contentDescription = label }, singleLine = true,
        textStyle = type(Step.Body, color = Inks.Fg.color), cursorBrush = SolidColor(Inks.Fg.color),
        keyboardOptions = KeyboardOptions(autoCorrectEnabled = false, imeAction = ImeAction.Search), keyboardActions = KeyboardActions { enter?.invoke() },
        decorationBox = { inner ->
            Row(
                Modifier.heightIn(min = Size.Button).clip(CircleShape).background((if (focused) Inks.Bg else Inks.Field).color)
                    .then(if (focused) Modifier.border(1.5.dp, Inks.Fg.color, CircleShape) else Modifier).padding(start = 14.dp, end = 6.dp),
                Arrangement.spacedBy(10.dp), Alignment.CenterVertically,
            ) {
                Icon(Icons.Search, 16.dp, Inks.FgSubtle)
                Box(Modifier.weight(1f)) {
                    if (text.isEmpty()) Text(prompt, Step.Body, ink = Inks.FgSubtle, lines = 1)
                    inner()
                }
                if (text.isNotEmpty()) Round("Clear", modifier = Modifier.size(28.dp), onClick = { onChange("") }) { Icon(Icons.X, 14.dp, Inks.FgMuted) }
            }
        },
    )
}

/** The names on the left, what is open on the right; on a phone one of the two. */
@Composable
fun DataSplit(pushed: Boolean, width: Dp = 232.dp, names: @Composable () -> Unit, content: @Composable () -> Unit) {
    if (LocalWide.current) Row(Modifier.fillMaxSize()) {
        Box(Modifier.width(width).fillMaxHeight()) { names() }
        Box(Modifier.weight(1f).fillMaxHeight()) { content() }
    } else if (pushed) content() else names()
}

/** Rows on their way: the lines of a grid, and a word or two in each. */
@Composable
fun WaitingRows(count: Int = 28) {
    val wide = LocalWide.current
    AfterAMoment(Modifier.fillMaxSize().clipToBounds().clearAndSetSemantics { contentDescription = "Loading" }) {
        // As many as fit: what does not is cut, and takes no room.
        Column(Modifier.wrapContentHeight(Alignment.Top, unbounded = true).padding(top = Size.Target)) {
            repeat(count) { i ->
                Row(Modifier.fillMaxWidth().height(43.dp).padding(horizontal = if (wide) 48.dp else 20.dp), Arrangement.spacedBy(48.dp), Alignment.CenterVertically) {
                    Skeleton(24.dp)
                    Skeleton(listOf(144.dp, 176.dp, 120.dp, 160.dp)[i % 4])
                    if (wide) { Skeleton(listOf(96.dp, 72.dp, 112.dp)[i % 3]); Skeleton(listOf(64.dp, 88.dp)[i % 2]) }
                }
                Hairline()
            }
        }
    }
}
