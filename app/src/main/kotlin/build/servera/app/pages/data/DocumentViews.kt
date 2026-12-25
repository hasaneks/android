package build.servera.app.pages.data

import androidx.activity.compose.BackHandler
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.SideEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import build.servera.app.pages.code.CodeField
import build.servera.app.pages.code.CodeKey
import build.servera.core.Format
import build.servera.core.code.CodeGrammar
import build.servera.core.code.Refusal
import build.servera.core.data.DBFilter
import build.servera.core.data.DBJSON
import build.servera.core.data.DataRow
import build.servera.core.data.DocumentTable
import build.servera.core.data.DocumentText
import build.servera.core.data.GridColumn
import build.servera.core.data.GridSpot
import build.servera.core.data.Refused
import build.servera.core.data.ValueKind
import build.servera.core.said
import build.servera.design.Button
import build.servera.design.Clipboard
import build.servera.design.Confirm
import build.servera.design.Hairline
import build.servera.design.IconButton
import build.servera.design.Icons
import build.servera.design.Inks
import build.servera.design.Kind
import build.servera.design.LocalDismiss
import build.servera.design.LocalPageInsets
import build.servera.design.LocalToasts
import build.servera.design.LocalWide
import build.servera.design.PageError
import build.servera.design.RowMenu
import build.servera.design.Scale
import build.servera.design.SkeletonRows
import build.servera.design.Spinner
import build.servera.design.Step
import build.servera.design.Text
import build.servera.design.WorkButton
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

/** The documents one under the other, each open as far as it is short. */
@Composable
fun DocumentTree(
    docs: List<DBJSON>, more: Boolean = false, onMore: () -> Unit = {}, open: (Int) -> Unit,
    /** A document's menu, with what opens and closes it in the tree. */
    menu: (Int, List<MenuEntry>) -> List<MenuEntry>,
) {
    val wide = LocalWide.current
    LazyColumn(Modifier.fillMaxSize(), rememberLazyListState(), PaddingValues(bottom = LocalPageInsets.current.calculateBottomPadding() + 60.dp)) {
        items(docs.size, { "$it ${docs[it].documentID}" }) { index ->
            val doc = docs[index]
            if (index > 0) Hairline(Modifier.padding(start = if (wide) 32.dp else 20.dp, end = 20.dp))
            TreeDocument(doc, { open(index) }) { menu(index, it) }
        }
        if (more) item("more") {
            LaunchedEffect(docs.size) { onMore() }
            Box(Modifier.fillMaxWidth().padding(24.dp), Alignment.Center) { Spinner() }
        }
    }
}

@Composable
private fun TreeDocument(doc: DBJSON, open: () -> Unit, menu: (List<MenuEntry>) -> List<MenuEntry>) {
    val wide = LocalWide.current
    val large = doc.tooLarge
    var expand by rememberSaveable { mutableStateOf(Expand.Auto) }
    Row(Modifier.fillMaxWidth().padding(start = if (wide) 32.dp else 20.dp, end = if (wide) 16.dp else 8.dp, top = 12.dp, bottom = 12.dp)) {
        Column(Modifier.weight(1f), Arrangement.spacedBy(8.dp)) {
            val shown = remember(doc) { if (large == null) doc else DBJSON.Object(doc.fields.orEmpty().filter { it.key == "_id" }) }
            key(expand) { JSONTree(shown, Modifier.offset(x = -TREE), expand) }
            if (large != null) Row(horizontalArrangement = Arrangement.spacedBy(12.dp), verticalAlignment = Alignment.CenterVertically) {
                Text(Format.bytes(large), Step.Caption, ink = Inks.FgMuted)
                Button("Open", scale = Scale.Small, onClick = open)
            }
        }
        Box(Modifier.offset(y = (-6).dp)) {
            val all = expand == Expand.All
            RowMenu { MenuEntries(menu(if (large != null) emptyList() else listOf(MenuEntry.Item(if (all) "Collapse All" else "Expand All") { expand = if (all) Expand.None else Expand.All }))) }
        }
    }
}

/** The documents as rows: a column for every field they have. */
@Composable
fun DocumentGrid(
    docs: List<DBJSON>, look: List<GridColumn>, rows: List<DataRow>, handle: GridHandle,
    /** Whose filter and order its headers read and write; the answer to a query has none. */
    asked: CollectionDesk? = null, open: (Int) -> Unit, menu: (Int) -> List<MenuEntry>,
) {
    val toasts = LocalToasts.current
    val context = LocalContext.current
    val sort = asked?.let { DocumentTable.sort(it.sort) }
    fun entries(spot: GridSpot): List<MenuEntry> {
        val value = docs.getOrNull(spot.row)?.get(look[spot.col].name)
        return buildList {
            if (value != null && value != DBJSON.Null) add(MenuEntry.Item("Copy Value") { Clipboard.copy(context, value.plain); toasts?.show("Value copied") })
            if (value != null && asked != null) add(MenuEntry.Item("Filter by This Value") { asked.ask(filter = DocumentTable.with(asked.filter, look[spot.col].name, value.shellLine)) })
            if (isNotEmpty()) add(MenuEntry.Line)
        } + menu(spot.row)
    }
    val content = GridContent(
        asked?.table?.name ?: "Result", look, rows.size + if (asked?.more == true) 12 else 0, rows::getOrNull, look.indexOfFirst { it.name == sort?.column }, sort?.desc == true,
        top = asked?.filter to asked?.sort, menu = ::entries, onRange = { if (asked != null && asked.failure == null && it.last >= rows.size - 1) asked.readOn() }, onOpen = { if (it in docs.indices) open(it) },
    )
    val foot = LocalPageInsets.current.calculateBottomPadding() + 60.dp
    if (asked == null) DataGrid(content, handle, foot = foot)
    else DataGrid(content, handle, foot = foot) { col, close ->
        val column = look[col]
        fun narrow(f: DBFilter) = asked.ask(filter = DocumentTable.with(asked.filter, f.c, DocumentTable.condition(f, column.type ?: "string")))
        ColumnMenu(column.name, column.type.orEmpty(), if (column.kind == ValueKind.Json) ValueKind.Other else column.kind, if (column.kind == ValueKind.Boolean) listOf("true", "false") else null, sort, { close(); asked.ask(sort = DocumentTable.write(it)) }) { close(); narrow(it) }
    }
}

/** The documents an expression answered with. */
@Composable
fun DocumentAnswer(scene: DataScene, docs: List<DBJSON>) {
    val query = scene.desk.query
    val toasts = LocalToasts.current
    val context = LocalContext.current
    fun menu(index: Int, inside: List<MenuEntry> = emptyList()) = listOf(MenuEntry.Item("Open Document") { query.reading = index }) + inside + DocumentWork.copies(docs[index], toasts, context)
    if (DocumentShape.isTable(scene.desk)) {
        val made by produceState<Pair<List<GridColumn>, List<DataRow>>?>(null, docs) { value = withContext(Dispatchers.Default) { DocumentTable.of(docs) } }
        made?.let { (look, rows) -> DocumentGrid(docs, look, rows, query.handle, open = { query.reading = it }) { menu(it) } }
    } else DocumentTree(docs, open = { query.reading = it }) { index, inside -> menu(index, inside) }
}

/** A document of an answer, read whole. */
@Composable
fun AnswerDocument(query: QueryDesk, docs: List<DBJSON>) {
    val toasts = LocalToasts.current
    val context = LocalContext.current
    var index by remember { mutableIntStateOf(query.reading ?: 0) }
    query.reading?.let { index = it }
    val doc = docs.getOrNull(index) ?: return
    key(index) {
        DocumentPage("Result", doc["_id"]?.plain ?: "Document ${index + 1}", doc, step = { by -> (index + by).takeIf { it in docs.indices }?.let { to -> { query.reading = to } } }, menu = DocumentWork.copies(doc, toasts, context)) { query.reading = null }
    }
}

/** One document over the page: read as a tree, written as text in the shell's notation. */
@Composable
fun DocumentPage(
    context: String, title: String, /** Null while it is on its way, and for a new one. */ doc: DBJSON?, failure: String? = null, retry: suspend () -> Unit = {},
    /** The text of a new document. */
    start: String? = null,
    /** It was opened to be written: when that is done it closes. */
    edit: Boolean = false,
    /** Something was written that is not saved: whoever shows this keeps it open. */
    writes: (Boolean) -> Unit = {},
    /** Takes the document as Extended JSON. Without it a document is only read. */
    save: (suspend (String) -> Unit)? = null,
    step: ((Int) -> (() -> Unit)?)? = null, menu: List<MenuEntry> = emptyList(), close: () -> Unit,
) {
    val wide = LocalWide.current
    var was by remember { mutableStateOf(start ?: if (edit) doc?.shell() else null) }
    var text by remember { mutableStateOf(was) }
    var wrong by remember { mutableStateOf<Refusal?>(null) }
    /** Whether the question about what was written closes the page, too. */
    var asking by remember { mutableStateOf<Boolean?>(null) }
    var saved by remember { mutableIntStateOf(0) }
    var saving by remember { mutableStateOf(false) }
    val scope = rememberCoroutineScope()
    val dismiss = LocalDismiss.current
    val writing = text != null
    val changed = writing && text != was
    SideEffect { writes(changed || saving) }

    fun end(closes: Boolean) {
        wrong = null
        if (closes || start != null || edit) { writes(false); close() } else text = null
    }
    /** What was written is not thrown away by one key. */
    fun leave(closes: Boolean) { if (changed) asking = closes else if (writing || closes) end(closes) }
    suspend fun submit() {
        val now = text ?: return
        if (saving) return
        if (start == null && now == was) return end(false)
        saving = true
        try {
            save?.invoke(DocumentText.read(now))
            saved += 1
            end(false)
        } catch (e: CancellationException) { throw e } catch (e: DocumentText.Stop) { wrong = e.refusal } catch (e: Exception) { wrong = Refused.of(e.said).said } finally { saving = false }
    }

    val room = if (wide) 32.dp else 20.dp
    val page: @Composable () -> Unit = {
        Column(Modifier.fillMaxSize(), horizontalAlignment = Alignment.CenterHorizontally) {
            OpenLine(context, title, { leave(closes = true) }, closes = !writing) {
                if (writing) Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    Button("Cancel", enabled = !saving) { end(false) }
                    WorkButton(if (start == null) "Save" else "Add", Kind.Primary) { submit() }
                } else {
                    Answered("Saved", saved)
                    if (save != null && doc != null) Button("Edit", modifier = Modifier.padding(horizontal = 4.dp)) { text = doc.shell(); was = text }
                    if (step != null) {
                        val back = step(-1)
                        val on = step(1)
                        IconButton(Icons.ChevronUp, "Previous Document", enabled = back != null) { back?.invoke() }
                        IconButton(Icons.ChevronDown, "Next Document", enabled = on != null) { on?.invoke() }
                    }
                    if (menu.isNotEmpty()) RowMenu { MenuEntries(menu) }
                }
            }
            val now = text
            if (now != null) {
                // Where its place in the text is known, it stands there.
                wrong?.takeIf { it.at == null }?.let { Said(it, Modifier.widthIn(max = 880.dp).fillMaxWidth().padding(horizontal = room).padding(bottom = 10.dp)) }
                CodeField(
                    now, { text = it; wrong = null }, CodeGrammar.Document, "Document", Modifier.weight(1f).widthIn(max = 880.dp).padding(horizontal = room).padding(top = 8.dp), refusal = wrong, fills = true, focusesFirst = true, readOnly = saving,
                    onKey = { key ->
                        when (key) { CodeKey.Run, CodeKey.Save -> scope.launch { submit() }; CodeKey.Leave -> leave(closes = false); CodeKey.Enter -> return@CodeField false }
                        true
                    },
                )
            } else if (failure != null) PageError(failure, "The document could not be read", retry)
            else Column(Modifier.weight(1f).verticalScroll(rememberScrollState()), horizontalAlignment = Alignment.CenterHorizontally) {
                Box(Modifier.widthIn(max = 880.dp).fillMaxWidth().padding(horizontal = room).padding(top = 12.dp, bottom = 52.dp)) {
                    if (doc == null) SkeletonRows(8)
                    else JSONTree(doc, Modifier.offset(x = -TREE), remember(doc) { if (doc.text().length < 6000) Expand.All else Expand.Auto })
                }
            }
        }
    }
    if (wide) Covers({ leave(closes = true) }, page) else page()
    // On a phone the sheet stays while something is written: the way back asks.
    if (!wide) BackHandler(changed) { asking = true }
    if (asking != null) Confirm("Discard What You Wrote?", "Discard", { asking = null }) {
        val closes = asking == true
        asking = null
        end(closes)
        if (!wide && closes) dismiss()
    }
}
