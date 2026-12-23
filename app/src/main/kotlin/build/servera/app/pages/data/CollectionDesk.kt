package build.servera.app.pages.data

import androidx.compose.runtime.Composable
import androidx.compose.runtime.Stable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.core.content.edit
import build.servera.app.model.Store
import build.servera.core.Format
import build.servera.core.Unread
import build.servera.core.data.DBJSON
import build.servera.core.data.DBTable
import build.servera.core.data.DataCalls
import build.servera.core.data.DataRow
import build.servera.core.data.DocumentTable
import build.servera.core.data.GridColumn
import build.servera.design.IconButton
import build.servera.design.Icons
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

/** The documents of a collection, read a page at a time, and what is open over them. */
@Stable
class CollectionDesk(private val desk: DataDesk, val table: DBTable) {
    /** A document by its place, or a new one that begins with this text. */
    sealed interface Opened {
        data class At(val index: Int, val edit: Boolean = false) : Opened
        data class New(val text: String) : Opened
    }

    private class Shown(val docs: List<DBJSON>, val look: List<GridColumn>, val rows: List<DataRow>)
    private var shown by mutableStateOf<Shown?>(null)
    val docs: List<DBJSON>? get() = shown?.docs
    val look: List<GridColumn> get() = shown?.look.orEmpty()
    val rows: List<DataRow> get() = shown?.rows.orEmpty()

    var filter by mutableStateOf("")
        private set
    var sort by mutableStateOf("")
        private set
    var total by mutableStateOf(-1L)
        private set
    private var exact by mutableStateOf(true)
    var more by mutableStateOf(false)
        private set
    var busy by mutableStateOf(false)
        private set
    var waiting by mutableStateOf(false)
        private set
    var failure by mutableStateOf<String?>(null)
        private set
    var opened by mutableStateOf<Opened?>(null)
    val handle = GridHandle()
    private var question = 0

    val words: String? get() = if (docs != null && total > 0 && !waiting) (if (exact) "" else "about ") + "${Format.count(total)} ${if (total == 1L) "document" else "documents"}" else null

    /** While another filter is asked, and when it is refused, the documents from before stay. */
    fun ask(filter: String = this.filter, sort: String = this.sort) {
        this.filter = filter
        this.sort = sort
        waiting = true
        opened = null
        desk.scope.launch { again() }
    }

    suspend fun reload() = desk.scope.launch { again() }.join()

    private suspend fun again() {
        question += 1
        read(0)
    }

    fun readOn() { if (more && !busy) desk.scope.launch { read(docs?.size ?: 0) } }

    private suspend fun read(skip: Int) {
        val mine = question
        busy = true
        try {
            val page = desk.calls.documents(table.id, skip, filter, sort)
            if (mine != question) return
            put((if (skip == 0) emptyList() else docs.orEmpty()) + page.docs)
            if (mine != question) return
            total = page.total
            exact = page.exact
            more = page.docs.size == DataCalls.DOCUMENTS
            failure = null
            waiting = false
        } catch (e: CancellationException) { throw e } catch (e: Exception) { if (mine == question) failure = Unread.why(e) } finally { if (mine == question) busy = false }
    }

    /** A field keeps the width it first had while more documents arrive. */
    private suspend fun put(next: List<DBJSON>) {
        val mine = question
        val known = look.associate { it.name to it.longest }
        val made = withContext(Dispatchers.Default) {
            val (columns, rows) = DocumentTable.of(next)
            Shown(next, columns.map { column -> known[column.name]?.let { column.copy(longest = it) } ?: column }, rows)
        }
        if (mine == question) shown = made
    }

    /** What is written goes on, and is told here, whether its page is still there or not; it is sent once. */
    private suspend fun <T> lasting(work: suspend () -> T): T = desk.scope.async { runCatching { work() } }.await().getOrThrow()

    /** A write shows at once, where the document stands, without reading everything again. */
    suspend fun replace(doc: DBJSON, json: String) = lasting {
        desk.calls.replace(table.id, doc.documentID, json)
        val next = try { DBJSON.parse(json) } catch (_: DBJSON.Unreadable) { null }
        val all = docs.orEmpty()
        val at = all.indexOfFirst { it.documentID == doc.documentID }
        if (doc.tooLarge != null || next == null || at < 0) again()
        else {
            val whole = if (next["_id"] != null) next else DBJSON.Object(listOf(DBJSON.Field("_id", doc["_id"] ?: DBJSON.Null)) + next.fields.orEmpty())
            put(all.mapIndexed { i, old -> if (i == at) whole else old })
        }
    }

    suspend fun add(json: String) = lasting {
        desk.calls.insert(table.id, json)
        again()
    }

    suspend fun remove(doc: DBJSON) = lasting {
        desk.calls.delete(table.id, doc.documentID)
        opened = null
        if (total > 0) total -= 1
        put(docs.orEmpty().filter { it.documentID != doc.documentID })
    }

    /** A document over the limit, whole. */
    suspend fun whole(doc: DBJSON): DBJSON = desk.calls.document(table.id, doc.documentID)

    fun duplicate(doc: DBJSON) { opened = Opened.New(doc.removing("_id").shell()) }
}

/** How a person reads documents here: kept on this device, for what is browsed and what is asked. */
object DocumentShape {
    private const val KEY = "servera.db-shape"
    private var tables by mutableStateOf(Store.settings.getStringSet(KEY, null).orEmpty().toSet())

    fun isTable(desk: DataDesk): Boolean = "${desk.service}" in tables
    fun turn(desk: DataDesk) {
        val id = "${desk.service}"
        tables = if (id in tables) tables - id else tables + id
        Store.settings.edit { putStringSet(KEY, tables) }
    }
}

/** Documents as a tree or as a table: the button shows the other one. */
@Composable
fun ShapeButton(desk: DataDesk) {
    val table = DocumentShape.isTable(desk)
    IconButton(if (table) Icons.ListTree else Icons.Table2, if (table) "Show as Tree" else "Show as Table") { DocumentShape.turn(desk) }
}
