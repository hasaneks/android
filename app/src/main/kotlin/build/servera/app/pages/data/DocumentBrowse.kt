package build.servera.app.pages.data

import android.content.Context
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.RowScope
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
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
import androidx.compose.ui.draw.clip
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.unit.dp
import build.servera.app.frame.NotHere
import build.servera.app.model.LocalRoute
import build.servera.app.pages.service.FirstFit
import build.servera.core.Unread
import build.servera.core.code.Syntax
import build.servera.core.data.DBJSON
import build.servera.core.data.DocumentTable
import build.servera.core.data.GridSpot
import build.servera.core.data.Refused
import build.servera.design.Button
import build.servera.design.Clipboard
import build.servera.design.Confirm
import build.servera.design.Dialog
import build.servera.design.DialogFrame
import build.servera.design.EmptyState
import build.servera.design.Field
import build.servera.design.Icon
import build.servera.design.IconButton
import build.servera.design.Icons
import build.servera.design.Inks
import build.servera.design.Kind
import build.servera.design.LocalToasts
import build.servera.design.LocalWide
import build.servera.design.Medium
import build.servera.design.MenuPopup
import build.servera.design.Motion
import build.servera.design.PageError
import build.servera.design.Round
import build.servera.design.Scale
import build.servera.design.Size
import build.servera.design.Step
import build.servera.design.Text
import build.servera.design.Toasts
import build.servera.design.codeColours
import build.servera.design.type
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.launch

// Browse, for MongoDB: the collections, and the documents of the one that is open, as a tree or as a table.

@Composable
fun RowScope.DocumentControls(scene: DataScene) {
    val wide = LocalWide.current
    val table = scene.table(wide)
    if (table == null || !wide && !scene.pushed) return
    val docs = scene.desk.collection(table)
    if (wide) {
        DocumentFilter(docs, Modifier.weight(1f, fill = false).widthIn(max = 560.dp))
        DocumentOrder(docs)
    }
    docs.words?.takeIf { !wide }?.let { words -> FirstFit(Modifier.weight(1f, fill = false), { Counted(words) }, { }) }
    if (wide) { Spacer(Modifier.weight(0.001f)); docs.words?.let { Counted(it) } }
    ShapeButton(scene.desk)
    if (wide) ReloadButton(docs.busy) { scene.desk.scope.launch { scene.desk.changed(); docs.reload() } }
    if (scene.admin && table.kind != "view") Button("Add Document") { docs.opened = CollectionDesk.Opened.New("{\n  \n}") }
}

@Composable
fun DocumentBrowse(scene: DataScene) {
    val desk = scene.desk
    val wide = LocalWide.current
    val route = LocalRoute.current
    val failure = desk.tablesFailure
    if (desk.tables == null && failure != null) return PageError(failure, "The collections could not be read") { desk.loadTables() }
    if (desk.tables?.isEmpty() == true) return EmptyState("No collections yet") {
        if (scene.admin) Button("Create Collection", Kind.Primary, Scale.Tall) { scene.ask("db.createCollection(\"notes\")", route) }
    }
    val table = scene.table(wide)
    DataSplit(scene.pushed, names = {
        NamesList("Collections", "Search collections", desk.tables, if (wide) table?.id else null, reload = desk::loadTables) { route.browse(it.id, wide) }
    }) {
        if (table != null) key(table.id) { DocumentsView(scene, desk.collection(table)) }
        else if (desk.tables != null) NotHere({ it.copy(open = null) }) { EmptyState("This collection is gone") }
        else WaitingRows()
    }
}

/** What can be done with a document, for its menus and its page. */
class DocumentWork(private val docs: CollectionDesk, val admin: Boolean, private val toasts: Toasts?, private val context: Context, private val delete: (DBJSON) -> Unit) {
    fun menu(index: Int, open: Boolean, inside: List<MenuEntry> = emptyList()): List<MenuEntry> {
        val doc = docs.docs?.getOrNull(index) ?: return emptyList()
        val whole = doc.tooLarge == null
        return buildList {
            if (open) add(MenuEntry.Item("Open Document") { docs.opened = CollectionDesk.Opened.At(index) })
            if (admin && whole && (open || inside.isNotEmpty())) add(MenuEntry.Item("Edit") { docs.opened = CollectionDesk.Opened.At(index, edit = true) })
            addAll(inside + copies(doc, toasts, context))
            if (admin && whole) add(MenuEntry.Item("Duplicate") { docs.duplicate(doc) })
            if (admin) { add(MenuEntry.Line); add(MenuEntry.Item("Delete…", danger = true) { delete(doc) }) }
        }
    }

    companion object {
        fun copies(doc: DBJSON, toasts: Toasts?, context: Context): List<MenuEntry> = listOfNotNull(
            doc["_id"]?.let { id -> MenuEntry.Item("Copy ID") { Clipboard.copy(context, id.plain); toasts?.show("ID copied") } },
            if (doc.tooLarge == null) MenuEntry.Item("Copy as JSON") { Clipboard.copy(context, doc.text(pretty = true)); toasts?.show("Document copied") } else null,
        )
    }
}

/** What is done with documents, and the question before one is deleted. */
@Composable
private fun documentWork(scene: DataScene, docs: CollectionDesk): DocumentWork {
    val toasts = LocalToasts.current
    var deleting by remember { mutableStateOf<DBJSON?>(null) }
    deleting?.let { doc ->
        val closes = docs.opened != null
        Confirm("Delete This Document?", "Delete", { deleting = null }, "Only a backup brings it back.") {
            docs.remove(doc)
            if (closes) toasts?.show("Document deleted")
        }
    }
    return DocumentWork(docs, scene.admin && docs.table.kind != "view", toasts, LocalContext.current) { deleting = it }
}

@Composable
private fun DocumentsView(scene: DataScene, docs: CollectionDesk) {
    val wide = LocalWide.current
    val work = documentWork(scene, docs)
    LaunchedEffect(docs) {
        scene.desk.last = docs.table.id
        if (docs.docs == null) docs.reload()
    }
    Column(Modifier.fillMaxSize()) {
        if (!wide) Row(Modifier.padding(start = 20.dp, end = 12.dp, bottom = 10.dp), Arrangement.spacedBy(4.dp), Alignment.CenterVertically) { DocumentFilter(docs, Modifier.weight(1f)); DocumentOrder(docs) }
        val failure = docs.failure
        val all = docs.docs
        if (all != null && failure != null) Said(Refused.of(failure).said, Modifier.padding(horizontal = if (wide) 32.dp else 20.dp).padding(bottom = 12.dp), more = null)
        val dim by animateFloatAsState(if (docs.waiting) 0.5f else 1f, Motion.surface(), label = "waiting")
        Box(Modifier.weight(1f).fillMaxWidth().alpha(dim)) {
            if (all == null) { if (failure != null) PageError(failure, "${docs.table.name} could not be read") { docs.reload() } else WaitingRows() }
            else if (all.isEmpty()) {
                if (docs.filter.isEmpty()) EmptyState("No documents yet") else EmptyState("No document matches") { Button("Clear Filter") { docs.ask(filter = "") } }
            } else if (DocumentShape.isTable(scene.desk)) DocumentGrid(all, docs.look, docs.rows, docs.handle, docs, { docs.opened = CollectionDesk.Opened.At(it) }) { work.menu(it, open = true) }
            else DocumentTree(all, docs.more && docs.failure == null, docs::readOn, { docs.opened = CollectionDesk.Opened.At(it) }) { index, inside -> work.menu(index, open = false, inside) }
        }
    }
    if (!wide && docs.opened != null) {
        var writes by remember { mutableStateOf(false) }
        TallSheet({ docs.opened = null }, locked = writes) { OpenDocument(docs, work) { writes = it } }
    }
}

/** The document that is open over the list on a wide window, or a new one. */
@Composable
fun DocumentOver(scene: DataScene) {
    val docs = scene.table(wide = true)?.let(scene.desk::collection) ?: return
    if (docs.opened != null) OpenDocument(docs, documentWork(scene, docs)) { }
}

/** A document that is open, with the ones over the limit read whole first. */
@Composable
private fun OpenDocument(docs: CollectionDesk, work: DocumentWork, writes: (Boolean) -> Unit) {
    val wide = LocalWide.current
    val toasts = LocalToasts.current
    // It is still there while its sheet leaves.
    var last by remember { mutableStateOf(docs.opened) }
    docs.opened?.let { last = it }
    when (val opened = last) {
        is CollectionDesk.Opened.New -> key(opened.text) {
            DocumentPage(docs.table.name, "New Document", null, start = opened.text, writes = writes, save = { docs.add(it); toasts?.show("Document added") }) { docs.opened = null }
        }
        is CollectionDesk.Opened.At -> {
            val all = docs.docs.orEmpty()
            val doc = all.getOrNull(opened.index) ?: return
            val large = doc.tooLarge != null
            key(doc.documentID) {
                var whole by remember { mutableStateOf<DBJSON?>(null) }
                var failure by remember { mutableStateOf<String?>(null) }
                suspend fun load() {
                    failure = null
                    try { whole = docs.whole(doc) } catch (e: CancellationException) { throw e } catch (e: Exception) { failure = Unread.why(e) }
                }
                if (large) LaunchedEffect(doc) { load() }
                DocumentPage(
                    docs.table.name, (doc["_id"] ?: DBJSON.Null).plain, if (large) whole else doc, if (large && whole == null) failure else null, ::load, edit = opened.edit, writes = writes,
                    save = if (work.admin) { json -> docs.replace(doc, json); if (large) load() } else null,
                    step = { by -> (opened.index + by).takeIf { it in all.indices }?.let { to -> { docs.opened = CollectionDesk.Opened.At(to) } } }, menu = work.menu(opened.index, open = false),
                ) {
                    docs.opened = null
                    if (wide) docs.handle.select(GridSpot(opened.index, 0))
                }
            }
        }
        null -> Unit
    }
}

// What to look for, and in which order

/** What to look for, in the words of a query. Return asks. */
@Composable
private fun DocumentFilter(docs: CollectionDesk, modifier: Modifier = Modifier) {
    // A column's menu writes another one.
    var text by remember(docs.filter) { mutableStateOf(docs.filter) }
    var focused by remember { mutableStateOf(false) }
    val wanted = DocumentTable.filter(text)
    fun find() {
        val next = wanted
        text = next
        docs.ask(filter = next)
    }
    BasicTextField(
        text, { text = it }, modifier.fillMaxWidth().onFocusChanged { focused = it.isFocused }.onEscape(text != docs.filter) { text = docs.filter }.semantics { contentDescription = "Filter" }, singleLine = true,
        textStyle = type(Step.Caption, mono = true, color = Inks.Fg.color), cursorBrush = SolidColor(Inks.Fg.color),
        keyboardOptions = KeyboardOptions(autoCorrectEnabled = false, keyboardType = KeyboardType.Ascii, imeAction = ImeAction.Search), keyboardActions = KeyboardActions { find() },
        visualTransformation = codeColours(Syntax.Lang.Mongo),
        decorationBox = { inner ->
            Row(
                Modifier.heightIn(min = Size.Button).clip(CircleShape).background((if (focused) Inks.Bg else Inks.Field).color)
                    .then(if (focused) Modifier.border(1.5.dp, Inks.Fg.color, CircleShape) else Modifier).padding(start = 14.dp, end = 5.dp),
                Arrangement.spacedBy(4.dp), Alignment.CenterVertically,
            ) {
                Box(Modifier.weight(1f)) {
                    if (text.isEmpty()) Text("{ status: \"active\" }", Step.Caption, ink = Inks.FgSubtle, mono = true, lines = 1)
                    inner()
                }
                if (wanted != docs.filter) Box(Modifier.clip(CircleShape).background(Inks.Surface3.color).clickable(role = Role.Button) { find() }.height(28.dp).padding(horizontal = 12.dp), Alignment.Center) { Text("Find", Step.Caption, Medium, Inks.Fg) }
                else if (docs.filter.isNotEmpty()) Round("Clear Filter", modifier = Modifier.size(28.dp), onClick = { docs.ask(filter = "") }) { Icon(Icons.X, 14.dp, Inks.FgMuted) }
            }
        },
    )
}

/** The order of the documents: by one field in words, by several as they are written. */
@Composable
private fun DocumentOrder(docs: CollectionDesk) {
    // Newest first is what is asked most.
    @Composable fun Form(close: () -> Unit) {
        var text by remember { mutableStateOf(docs.sort.ifEmpty { "{ _id: -1 }" }) }
        fun done() { docs.ask(sort = DocumentTable.order(text)); close() }
        Column(Modifier.fillMaxWidth(), Arrangement.spacedBy(8.dp)) {
            Field("Sort by", text, { text = it }, mono = true, focusesFirst = true, keyboard = KeyboardType.Ascii, submit = ::done)
            Button("Sort", scale = Scale.Tall, fill = true) { done() }
        }
    }
    if (docs.sort.isNotEmpty()) {
        val one = DocumentTable.sort(docs.sort)
        return DataToken(one?.column ?: "Order", if (one == null) docs.sort else if (one.desc) "descending" else "ascending", remove = { docs.ask(sort = "") }) { Form(it) }
    }
    var open by remember { mutableStateOf(false) }
    val close = { open = false }
    Box {
        IconButton(Icons.ArrowDownUp, "Sort", 16.dp) { open = true }
        if (LocalWide.current) MenuPopup(open, close) { Box(Modifier.width(300.dp).padding(horizontal = 14.dp, vertical = 6.dp)) { Form(close) } }
        else if (open) Dialog(close) { DialogFrame("Sort") { Form(close) } }
    }
}
