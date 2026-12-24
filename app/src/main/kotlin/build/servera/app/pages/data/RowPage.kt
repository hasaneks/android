package build.servera.app.pages.data

import androidx.activity.compose.BackHandler
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.RowScope
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.sizeIn
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.selection.SelectionContainer
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.MutableState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.SpanStyle
import androidx.compose.ui.text.buildAnnotatedString
import androidx.compose.ui.text.font.FontStyle
import androidx.compose.ui.text.style.TextDecoration
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.text.withStyle
import androidx.compose.ui.unit.dp
import build.servera.app.frame.Pictures
import build.servera.app.pages.code.CodeField
import build.servera.app.pages.code.CodeKey
import build.servera.app.pages.logs.rememberHandedFile
import build.servera.core.code.CodeGrammar
import build.servera.core.data.BinaryValue
import build.servera.core.data.DataRow
import build.servera.core.data.GridColumn
import build.servera.core.data.GridValue
import build.servera.core.data.JSONText
import build.servera.core.data.ValueKind
import build.servera.design.Button
import build.servera.design.CopyButton
import build.servera.design.Corner
import build.servera.design.Dialog
import build.servera.design.DialogSize
import build.servera.design.Ground
import build.servera.design.Hairline
import build.servera.design.Icon
import build.servera.design.IconButton
import build.servera.design.Icons
import build.servera.design.Ink
import build.servera.design.Inks
import build.servera.design.Kind
import build.servera.design.LocalDismiss
import build.servera.design.LocalGround
import build.servera.design.LocalPageInsets
import build.servera.design.LocalToasts
import build.servera.design.LocalWide
import build.servera.design.Medium
import build.servera.design.MenuButton
import build.servera.design.MenuItem
import build.servera.design.MenuSection
import build.servera.design.On
import build.servera.design.RowMenu
import build.servera.design.Scale
import build.servera.design.Semibold
import build.servera.design.Size
import build.servera.design.SkeletonRows
import build.servera.design.Step
import build.servera.design.Text
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

/** How the values of the open row are changed. It holds the row itself, not its place, where another may stand by now. */
class RowEditing(
    val desk: DataDesk, val can: (Int) -> Boolean, val set: (Int, String?) -> Unit,
    /** Puts back what the database holds, or leaves a new row's value to it. */
    val reset: (Int) -> Unit,
    val nullable: (Int) -> Boolean = { false }, val choices: (Int) -> List<String>? = { null },
)

/** The full values of a row whose long ones were shortened. */
sealed interface Whole {
    data object None : Whole
    data object Reading : Whole
    data object Failed : Whole
    class Cells(val all: List<String?>) : Whole
}

/** The way to a row's reference in another table. */
class Refers(val label: String, val open: () -> Unit)

/** What came closer out of the page and covers it on a wide window: it takes the presses, and the way back closes it. */
@Composable
fun Covers(close: () -> Unit, content: @Composable () -> Unit) {
    BackHandler(onBack = close)
    Box(Modifier.fillMaxSize().background(Inks.Bg.color).clickable(null, null) { }.padding(top = LocalPageInsets.current.calculateTopPadding())) { content() }
}

/** A sheet as tall as a phone lets it be, for what is read whole. `desk`: with the changes that wait at its foot. */
@Composable
fun TallSheet(close: () -> Unit, desk: DataDesk? = null, locked: Boolean = false, content: @Composable () -> Unit) = Dialog(close, DialogSize.Extra, locked, scrolls = false) {
    Box(Modifier.fillMaxWidth().fillMaxHeight(0.92f).imePadding()) {
        content()
        if (desk != null) HeldPill(desk, Modifier.align(Alignment.BottomCenter).padding(bottom = 12.dp))
    }
}

/** The line over something that came closer: on a wide window the way back, what it is, and its own controls; on a phone's sheet its name, and the X at the end. */
@Composable
fun OpenLine(context: String?, title: String, close: () -> Unit, /** What is being written closes with a button of its own. */ closes: Boolean = true, controls: @Composable RowScope.() -> Unit = {}) {
    if (LocalWide.current) Row(Modifier.fillMaxWidth().heightIn(min = 60.dp).padding(horizontal = 20.dp), Arrangement.spacedBy(4.dp), Alignment.CenterVertically) {
        IconButton(Icons.ChevronLeft, "Back", modifier = Modifier.offset(x = (-8).dp), onClick = close)
        Row(Modifier.weight(1f).semantics(mergeDescendants = true) { heading() }, Arrangement.spacedBy(6.dp), Alignment.CenterVertically) {
            if (context != null) Text(context, Step.Subtitle, ink = Inks.FgMuted, lines = 1)
            Text(title, Step.Subtitle, Semibold, Inks.Fg, lines = 1, overflow = TextOverflow.MiddleEllipsis)
        }
        controls()
    } else {
        val dismiss = LocalDismiss.current
        Row(Modifier.fillMaxWidth().padding(start = 20.dp, end = if (closes) 8.dp else 16.dp, top = 20.dp, bottom = 8.dp), verticalAlignment = Alignment.CenterVertically) {
            Column(Modifier.weight(1f).padding(end = 12.dp)) {
                Text(title, Step.Subtitle, Semibold, Inks.Fg, lines = 1, overflow = TextOverflow.MiddleEllipsis, header = true)
                if (context != null) Text(context, Step.Caption, ink = Inks.FgMuted, lines = 1)
            }
            controls()
            if (closes) IconButton(Icons.X, "Close", 20.dp) { dismiss() }
        }
    }
}

/** A row, read whole: every value in full, one under the other, and changed where it stands. Over the place on a wide window, a sheet on a phone. */
@Composable
fun RowPage(
    context: String, title: String, columns: List<GridColumn>, /** Null while it is on its way. */ row: DataRow?,
    /** Which row it is, whatever its place: what is being typed belongs to this one. */
    id: Any, whole: Whole = Whole.None,
    /** To the row before (-1) or after (1), where there is one. */
    step: (Int) -> (() -> Unit)?, menu: List<MenuEntry> = emptyList(), edit: RowEditing? = null,
    /** The row a value stands for in another table, and how to go there. */
    refers: (Int, String) -> Refers? = { _, _ -> null }, close: () -> Unit,
) {
    val wide = LocalWide.current
    Column(Modifier.fillMaxSize()) {
        OpenLine(context, title, close) {
            val back = step(-1)
            val on = step(1)
            IconButton(Icons.ChevronUp, "Previous Row", enabled = back != null) { back?.invoke() }
            IconButton(Icons.ChevronDown, "Next Row", enabled = on != null) { on?.invoke() }
            if (menu.isNotEmpty()) RowMenu { MenuEntries(menu) }
        }
        if (row == null || whole == Whole.Reading) return@Column Box(Modifier.padding(horizontal = if (wide) 32.dp else 20.dp, vertical = 4.dp)) { SkeletonRows(minOf(columns.size, 12)) }
        // A new row on a phone is there to be written.
        val first = if (!wide && row.state == DataRow.State.New && row.cells.all { it == GridValue.None }) row.blank.indexOf("required").takeIf { it >= 0 } ?: columns.indices.firstOrNull { edit?.can?.invoke(it) == true } else null
        val ground = if (LocalGround.current == Ground.Over) Ground.OverPane else Ground.Pane
        key(id) {
            // The field that is to be written first is in view, and takes the keyboard once: not again when it is scrolled back to.
            val begun = remember { mutableStateOf(first == null) }
            LazyColumn(Modifier.fillMaxSize(), rememberLazyListState(first ?: 0), contentPadding = PaddingValues(start = if (wide) 32.dp else 20.dp, end = if (wide) 32.dp else 20.dp, top = if (wide) 8.dp else 4.dp, bottom = 96.dp), horizontalAlignment = Alignment.CenterHorizontally) {
                items(columns.size, { it }) { col ->
                    val round = Corner.Card.dp
                    val shape = RoundedCornerShape(if (col == 0) round else 0.dp, if (col == 0) round else 0.dp, if (col == columns.lastIndex) round else 0.dp, if (col == columns.lastIndex) round else 0.dp)
                    Column(Modifier.widthIn(max = 880.dp).fillMaxWidth().clip(shape).background(Inks.Pane.color)) {
                        On(ground) {
                            if (col > 0) Hairline()
                            val read = (whole as? Whole.Cells)?.takeIf { col in row.cut }
                            val value = if (read != null) GridValue.of(read.all[col]) else row.cells[col]
                            val cut = col in row.cut && read == null
                            val gone = row.state == DataRow.State.Removed
                            RowField(
                                columns[col], value, row.blank.getOrNull(col).orEmpty(), cut, changed = col in row.changed || row.state == DataRow.State.New && row.cells[col] != GridValue.None, gone,
                                edit.takeIf { !gone && !cut && edit?.can?.invoke(col) == true }, col, begun.takeIf { first == col }, value.written?.takeIf { it.isNotEmpty() }?.let { refers(col, it) },
                            )
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun RowField(column: GridColumn, value: GridValue, blank: String, cut: Boolean, changed: Boolean, gone: Boolean, edit: RowEditing?, col: Int, /** Whether the typing here began by itself; null where it does not. */ begun: MutableState<Boolean>?, refers: Refers?) {
    val wide = LocalWide.current
    val written = value.written
    val binary = remember(value, cut) { if (column.kind == ValueKind.Binary) written?.let { BinaryValue.of(it, cut) } else null }
    val choices = edit?.choices?.invoke(col)
    var editing by remember { mutableStateOf(false) }
    var start by remember { mutableStateOf("") }
    var draft by remember { mutableStateOf("") }
    // What the value was when the typing began: should somebody else change it meanwhile, this must not go over that unasked.
    var was by remember { mutableStateOf("") }
    var by by remember { mutableStateOf<RowEditing?>(null) }

    fun begin() {
        val text = written.orEmpty()
        was = text
        by = edit
        start = if (column.kind == ValueKind.Json) JSONText.pretty(text) ?: text else text
        draft = start
        editing = true
    }
    fun end(keep: Boolean) {
        if (!editing) return
        editing = false
        if (!keep || draft == start) return
        if (column.kind == ValueKind.Json && was.isNotEmpty() && JSONText.same(was, draft)) return
        val none = draft.isEmpty() && column.kind != ValueKind.Text && by?.nullable?.invoke(col) == true
        by?.set?.invoke(col, if (none) null else JSONText.rewrite(was, draft))
    }
    val leave by rememberUpdatedState(::end)
    LaunchedEffect(Unit) { if (begun?.value == false) { begun.value = true; if (choices == null) begin() } }
    // The page closed, went to the next row, or everything is applied, in the middle of it.
    if (editing) DisposableEffect(Unit) {
        val desk = by?.desk
        val takes = { leave(true) }
        desk?.writing = takes
        onDispose { takes(); if (desk?.writing === takes) desk.writing = null }
    }

    @Composable fun Name() = Row(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalAlignment = Alignment.CenterVertically) {
        Text(column.name, Step.Body, Medium, Inks.Fg, Modifier.weight(1f, fill = false), lines = 1, overflow = TextOverflow.MiddleEllipsis)
        column.type?.let { Text(it, Step.Caption, ink = Inks.FgSubtle, lines = 1) }
    }
    val shown: @Composable () -> Unit = { Box(Modifier.heightIn(min = 32.dp).padding(top = if (wide) 13.dp else 6.dp, bottom = 6.dp)) { Shown(value, blank, cut, changed, gone, binary) } }
    val content: @Composable (Modifier) -> Unit = { modifier ->
        // A value of several lines keeps Enter for its lines.
        val lines = column.kind == ValueKind.Json || '\n' in start
        val shape = RoundedCornerShape(Corner.Xs.dp)
        if (editing) CodeField(
            draft, { draft = it }, if (column.kind == ValueKind.Json) CodeGrammar.Shell else CodeGrammar.Plain, column.name,
            modifier.offset(x = (-12).dp).background(Inks.Bg.color, shape).border(1.5.dp, Inks.Change.color, shape).padding(horizontal = 12.dp, vertical = if (wide) 11.dp else 6.dp),
            small = true, heights = 20.dp..420.dp, focusesFirst = true, onLeave = { end(true) },
            onKey = { key ->
                if (key == CodeKey.Enter && lines) return@CodeField false
                end(keep = key != CodeKey.Leave)
                true
            },
        )
        else if (choices != null) MenuButton(column.name, modifier, menu = {
            choices.forEach { choice -> MenuItem(choice.ifEmpty { "empty" }, checked = value == GridValue.Text(choice)) { edit.set(col, choice) } }
            if (edit.nullable(col)) MenuSection { MenuItem("NULL", checked = value == GridValue.Null) { edit.set(col, null) } }
        }) { Row(horizontalArrangement = Arrangement.spacedBy(6.dp), verticalAlignment = Alignment.CenterVertically) { shown(); Icon(Icons.ChevronDown, 14.dp, Inks.FgSubtle) } }
        else if (edit != null && binary == null) Box(modifier.clickable(null, null, onClickLabel = "Changes the value", role = Role.Button) { begin() }) { shown() }
        else SelectionContainer(modifier) { shown() }
    }
    val actions: @Composable () -> Unit = {
        val scope = rememberCoroutineScope()
        val file = rememberHandedFile()
        val toasts = LocalToasts.current
        Row(verticalAlignment = Alignment.CenterVertically) {
            if (edit != null && value != GridValue.Null && !changed && edit.nullable(col)) Button("Set NULL", Kind.Ghost, Scale.Small) { editing = false; edit.set(col, null) }
            if (changed && edit != null) IconButton(Icons.Undo2, "Put Back", 16.dp) { end(false); edit.reset(col) }
            if (binary != null && !cut && written != null) IconButton(Icons.Download, "Download", 16.dp) {
                scope.launch { try { file.give(withContext(Dispatchers.Default) { BinaryValue.bytes(written) }, "${column.name}.${binary.ending}") } catch (e: CancellationException) { throw e } catch (e: Exception) { toasts?.fail(e) } }
            }
            if (!written.isNullOrEmpty() && !cut && binary == null) CopyButton(written)
            if (refers != null) IconButton(Icons.ArrowUpRight, refers.label, 16.dp) { refers.open() }
        }
    }

    if (wide) Row(Modifier.fillMaxWidth().heightIn(min = Size.Row).padding(start = 20.dp, end = 12.dp, top = 4.dp, bottom = 4.dp), Arrangement.spacedBy(24.dp)) {
        Box(Modifier.width(240.dp).heightIn(min = Size.Target), Alignment.CenterStart) { Name() }
        content(Modifier.weight(1f))
        actions()
    } else Column(Modifier.fillMaxWidth().heightIn(min = Size.Row).padding(start = 20.dp, end = 12.dp, top = 10.dp, bottom = 10.dp)) {
        Row(Modifier.fillMaxWidth().heightIn(min = 36.dp), verticalAlignment = Alignment.CenterVertically) {
            Box(Modifier.weight(1f).padding(end = 8.dp)) { Name() }
            actions()
        }
        content(Modifier.fillMaxWidth())
    }
}

/** The value whole: JSON as a tree, a picture as one, other bytes in words. */
@Composable
private fun Shown(value: GridValue, blank: String, cut: Boolean, changed: Boolean, gone: Boolean, binary: BinaryValue?) {
    val ink = if (changed || gone) Inks.Change else null
    val text = value.written
    when {
        binary != null -> Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
            if (binary.image && !cut && text != null) PictureOf(text) { BinaryValue.bytes(text) }
            Word(binary.text, ink, gone)
        }
        text == null -> Word(if (value == GridValue.Null) "NULL" else blank, ink, gone)
        text.isEmpty() -> Word("empty", ink, gone)
        else -> {
            val json = remember(text, changed, gone, cut) { if (changed || gone || cut) null else JSONText.parse(text) }
            if (json != null) JSONTree(json, if (json.entries.isNullOrEmpty()) Modifier else Modifier.offset(x = -TREE), if (text.length < 1500) Expand.All else Expand.Auto)
            else Text(buildAnnotatedString {
                withStyle(SpanStyle(textDecoration = if (gone) TextDecoration.LineThrough else null)) { append(text) }
                if (cut) withStyle(SpanStyle(Inks.FgSubtle.color)) { append(" …") }
            }, Step.Caption, ink = ink ?: Inks.Fg, mono = true)
        }
    }
}

/** A word about a value, not one of its own. */
@Composable
fun Word(text: String, ink: Ink? = null, struck: Boolean = false) =
    Text(buildAnnotatedString { withStyle(SpanStyle(fontStyle = FontStyle.Italic, textDecoration = if (struck) TextDecoration.LineThrough else null)) { append(text) } }, Step.Caption, ink = ink ?: Inks.FgSubtle)

/** A picture as large as it is, up to a limit. `key` tells it from another one. */
@Composable
fun PictureOf(key: String, bytes: () -> ByteArray) {
    val picture by produceState<androidx.compose.ui.graphics.ImageBitmap?>(null, key) { value = runCatching { Pictures.read(withContext(Dispatchers.Default) { bytes() }) }.getOrNull() }
    picture?.let {
        Image(it, "Picture", Modifier.sizeIn(maxWidth = minOf(it.width, 480).dp, maxHeight = minOf(it.height, 320).dp).clip(RoundedCornerShape(Corner.Control.dp)), Alignment.TopStart, ContentScale.Fit)
    }
}
