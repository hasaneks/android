package build.servera.app.pages.data

import androidx.compose.runtime.Stable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.core.content.edit
import build.servera.app.model.InstallationHome
import build.servera.app.model.ProjectModel
import build.servera.app.model.Store
import build.servera.core.APIError
import build.servera.core.CanvasService
import build.servera.core.Format
import build.servera.core.Unread
import build.servera.core.attempt
import build.servera.core.code.Refusal
import build.servera.core.data.BinaryValue
import build.servera.core.data.ColumnType
import build.servera.core.data.DBColumn
import build.servera.core.data.DBFilter
import build.servera.core.data.DBRowsPage
import build.servera.core.data.DBTable
import build.servera.core.data.DataCalls
import build.servera.core.data.DataCatalog
import build.servera.core.data.DataPlace
import build.servera.core.data.DataRow
import build.servera.core.data.DataSort
import build.servera.core.data.GridColumn
import build.servera.core.data.GridValue
import build.servera.core.data.GridWidths
import build.servera.core.data.Held
import build.servera.core.data.Refused
import build.servera.core.data.RowKey
import build.servera.core.data.RowValues
import build.servera.core.data.TableEdits
import build.servera.core.data.ValueKind
import build.servera.core.data.byName
import build.servera.core.data.held
import build.servera.core.data.withoutPublic
import build.servera.core.said
import build.servera.design.asSentence
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.async
import kotlinx.coroutines.delay
import kotlinx.coroutines.joinAll
import kotlinx.coroutines.launch
import java.util.UUID
import kotlin.math.abs

/**
 * Everything the Data place of one database holds while the app runs: what was read, what is open, and the
 * changes that wait to be applied. Going to another view, or a page back, loses none of it.
 */
@Stable
class DataDesk private constructor(home: InstallationHome, val service: UUID, environment: Map<String, String>) {
    /** What is begun here ends with the installation, not with the page it was begun on: a write is never cut short. */
    val scope: CoroutineScope = home.scope
    val calls = DataCalls(home.client, service, environment)
    /** For what is kept on this device. It names the installation, so that it goes with it (AppModel.forget). */
    val key = "${home.installation.id}.$service.${environment["environment"].orEmpty()}"

    var engine by mutableStateOf<String?>(null)
    var asked by mutableStateOf(false)
        private set
    var failure by mutableStateOf<String?>(null)
        private set

    var tables by mutableStateOf<List<DBTable>?>(null)
        private set
    var tablesFailure by mutableStateOf<String?>(null)
        private set
    var catalog by mutableStateOf<DataCatalog?>(null)
        private set

    /** Changes by table, until they are applied. */
    var edits by mutableStateOf(emptyMap<String, TableEdits>())
        private set
    private val before = ArrayDeque<Map<String, TableEdits>>()
    var applying by mutableStateOf(false)
        private set
    /** How many were applied a moment ago, said where Apply was pressed. */
    var applied by mutableStateOf<Int?>(null)
        private set
    var refused by mutableStateOf<Refusal?>(null)
        private set
    /** Refused because somebody changed the same rows since they were read. */
    var met by mutableStateOf<DataCalls.Meanwhile?>(null)
        private set
    /** Takes what is still being typed into a value; whoever types there leaves this here. */
    var writing: (() -> Unit)? = null

    var view by mutableStateOf(DataPlace.Browse)
    private val lastKey = "servera.db-open.$service"
    private var open by mutableStateOf(Store.settings.getString(lastKey, null))
    /** The table, key or collection seen last. A table is remembered for the next visit; a key, which may not live as long, only while the app runs. */
    var last: String?
        get() = open
        set(value) {
            if (value == open) return
            open = value
            if (engine != null && engine != "redis") Store.settings.edit { putString(lastKey, value) }
        }

    private val rows = HashMap<String, TableRows>()
    private val collections = HashMap<String, CollectionDesk>()
    val query by lazy { QueryDesk(this, environment["environment"].orEmpty()) }
    val health by lazy { HealthDesk(this) }
    val keys by lazy { KeysDesk(this) }

    val sql: Boolean get() = engine == "postgres" || engine == "mysql"

    // Reading

    suspend fun start() = scope.launch {
        if (engine == null) {
            try {
                engine = calls.support()?.engine
                asked = true
                failure = null
            } catch (e: CancellationException) { throw e } catch (e: Exception) { failure = Unread.why(e); return@launch }
        }
        if (!sql && engine != "mongo") return@launch
        readTables()
        if (catalog == null) catalog = attempt { calls.catalog(engine) }
    }.join()

    suspend fun loadTables() = scope.launch { readTables() }.join()

    private suspend fun readTables() {
        try {
            val read = calls.tables()
            tables = if (engine == "mongo") read.byName() else read
            tablesFailure = null
        } catch (e: CancellationException) { throw e } catch (e: Exception) { tablesFailure = Unread.why(e) }
    }

    fun rows(table: DBTable): TableRows = rows.getOrPut(table.id) { TableRows(this, table) }
    fun collection(table: DBTable): CollectionDesk = collections.getOrPut(table.id) { CollectionDesk(this, table) }

    /** After something changed what is in the database: everything that was read may be old. */
    suspend fun changed() {
        loadTables()
        rows.values.filter { it.columns != null }.map { scope.launch { it.reload() } }.joinAll()
    }

    // Changes that wait

    val changes: Int get() = edits.values.sumOf { it.count }

    fun edit(table: String, change: TableEdits.Draft.() -> Unit) {
        val now = edits[table] ?: TableEdits()
        val next = now.edit(change)
        if (next == now) return
        remember()
        put(table, next)
        settled()
    }

    private fun put(table: String, next: TableEdits?) { edits = if (next == null || next.count == 0) edits - table else edits + (table to next) }
    /** After what they change is gone itself. */
    fun forget(id: String) = put(id, null)
    private fun settled() { refused = null; met = null }

    private fun remember() {
        before.addLast(edits)
        if (before.size > 100) before.removeFirst()
    }

    fun undo() {
        if (applying) return
        edits = before.removeLastOrNull() ?: return
        settled()
    }

    fun discard() {
        remember()
        edits = emptyMap()
        settled()
    }

    /** The changes to one table, or to what one key holds: all of them, or none. */
    private suspend fun write(id: String, held: TableEdits): Int = if (engine == "redis") { keys.write(id, held); held.count } else calls.apply(id, held)

    /** Leaves what others wrote meanwhile, or writes over it. */
    fun settle(mine: Boolean) {
        val now = met ?: return
        if (applying) return
        edit(now.table) { if (mine) overwrite(now.met) else keepTheirs(now.met) }
        if (mine) apply()
    }

    fun apply() {
        writing?.invoke()
        if (applying || changes == 0) return
        applying = true
        settled()
        scope.launch {
            var done = 0
            try {
                for ((id, held) in edits.toSortedMap()) {
                    if (held.count > DataCalls.MOST) {
                        throw APIError(400, if (sql) "Apply at most ${DataCalls.MOST} changes to a table at once: ${id.withoutPublic} has ${held.count}." else "Apply at most ${DataCalls.MOST} changes to a key at once.")
                    }
                    done += write(id, held)
                    // Until its new values are here these stay: the old ones would show in between.
                    if (sql) rows[id]?.reload() else keys.named(id)?.load()
                    val left = edits[id]?.without(held)
                    if (sql) rows[id]?.lost(held.added.size) else keys.named(id)?.lost(held.added.size)
                    put(id, left)
                    before.clear()
                }
                say(done)
            } catch (e: CancellationException) { throw e } catch (e: DataCalls.Meanwhile) {
                refused = Refused.of(e.error.message).said
                if (e.met.isNotEmpty()) met = e
            } catch (e: Exception) { refused = Refused.of(e.said).said } finally { applying = false }
            // Then what else a change may reach: other tables, the counts and the sizes.
            if (sql) changed() else keys.reload()
        }
    }

    suspend fun backUp() = scope.async { runCatching { calls.backUp() } }.await().getOrThrow()

    private fun say(done: Int) {
        applied = done
        scope.launch { delay(1600); applied = null }
    }

    companion object {
        fun of(home: InstallationHome, project: ProjectModel, item: CanvasService): DataDesk =
            home.keep("data ${item.id} ${project.environmentID} ${project.id}") { DataDesk(home, item.id, project.query) }
    }
}

/** The rows of a table, read a page at a time for the part of it that is on the screen. */
@Stable
class TableRows(private val desk: DataDesk, val table: DBTable) {
    val handle = GridHandle()
    var sort by mutableStateOf<DataSort?>(null)
        private set
    var filters by mutableStateOf(emptyList<DBFilter>())
        private set
    var columns by mutableStateOf<List<DBColumn>?>(null)
        private set
    /** How the grid shows them; the widths are those of the first rows it had. */
    var look by mutableStateOf(emptyList<GridColumn>())
        private set
    var failure by mutableStateOf<String?>(null)
        private set
    /** The rows shown are the ones from before. */
    var waiting by mutableStateOf(false)
        private set
    var busy by mutableStateOf(false)
        private set
    /** How many rows the scrollbar stands for, and whether that is their number. */
    var count by mutableIntStateOf(0)
        private set
    private var sure by mutableStateOf(true)
    private var unknown by mutableStateOf(false)
    /** The row that is open. */
    var reading by mutableStateOf<Int?>(null)
    /** Raised whenever other rows are here. */
    var version by mutableIntStateOf(0)
        private set

    private class Read(val rows: DBRowsPage) { val cuts = rows.cuts }
    private val pages = HashMap<Int, Read>()
    private val asking = HashSet<Int>()
    private var question = 0
    private var resting: Job? = null
    private var end: Int? = null

    // Asking

    fun order(next: DataSort?) { sort = next; ask() }
    fun filter(next: List<DBFilter>) { filters = next; ask() }

    /** Another order or filter shows the rows from before until its own arrive. */
    private fun ask() {
        waiting = true
        reading = null
        desk.scope.launch { load() }
    }

    suspend fun reload() = desk.scope.launch { load() }.join()

    private suspend fun load() {
        val mine = ++question
        resting?.cancel()
        asking.clear()
        busy = true
        try {
            val first = read(0)
            if (mine != question) return
            pages.clear()
            pages[0] = Read(first)
            end = null
            if (columns != first.columns) {
                columns = first.columns
                look = first.columns.mapIndexed { i, c ->
                    val kind = ValueKind.of(c.type)
                    GridColumn(c.name, c.type?.let(ColumnType::short), kind, if (kind == ValueKind.Binary) 22 else maxOf(4, first.rows.maxOfOrNull { it.getOrNull(i)?.length ?: 4 } ?: 4))
                }
            }
            failure = null
            measure()
        } catch (e: CancellationException) { throw e } catch (e: Exception) {
            if (mine != question) return
            failure = Unread.why(e)
        }
        waiting = false
        busy = false
        version += 1
    }

    private suspend fun read(n: Int): DBRowsPage = desk.calls.rows(table.id, n, sort, filters)

    /**
     * A count that took too long comes back as the planner's estimate for the whole table: near enough to
     * scroll by, unless a filter leaves a part of it. Then the end moves on while rows keep coming, until a
     * page comes back short.
     */
    private fun measure() {
        val first = pages[0]?.rows ?: return
        var reached = 0
        for ((n, page) in pages) {
            val size = page.rows.rows.size
            if (size == PAGE) reached = maxOf(reached, (n + 1) * PAGE) else if (size > 0 || n == 0) end = minOf(end ?: Int.MAX_VALUE, n * PAGE + size)
        }
        val total = first.total.coerceAtMost(Int.MAX_VALUE.toLong()).toInt()
        val last = end
        if (first.exact) { count = total; sure = true }
        else if (last != null) { count = last; sure = true }
        else {
            unknown = filters.isNotEmpty() || total < 0
            count = if (unknown) reached + PAGE else maxOf(total, reached + PAGE)
            sure = false
        }
    }

    /** The rows in view, by their place in the table. */
    fun show(range: IntRange) {
        if (pages[0]?.rows?.rows?.size != PAGE || waiting || range.isEmpty()) return
        val wanted = (maxOf(1, range.first / PAGE)..maxOf(1, range.last / PAGE)).filter { it !in pages && it !in asking && it * PAGE < count }
        resting?.cancel()
        if (wanted.isEmpty()) return
        val mine = question
        resting = desk.scope.launch {
            // Scrolling rests for this long before rows that were not read yet are asked for.
            delay(90)
            for (n in wanted) {
                asking += n
                desk.scope.launch {
                    val page = attempt { read(n) }
                    if (mine != question) return@launch
                    asking -= n
                    if (page == null) return@launch
                    pages[n] = Read(page)
                    // Pages far from what is seen are read again when they are needed.
                    if (pages.size > 60) pages.keys.removeAll { it != 0 && abs(it - n) > 20 }
                    measure()
                    version += 1
                }
            }
        }
    }

    val words: String? get() {
        if (columns == null || count <= 0) return null
        val number = if (count < 100_000 || sure) Format.count(count) else Format.short(count.toDouble())
        return (if (sure) "" else if (unknown) "more than " else "about ") + number + if (count == 1) " row" else " rows"
    }

    // Rows

    private val edits: TableEdits? get() = desk.edits[table.id]
    val added: List<TableEdits.New> get() = edits?.added.orEmpty()
    /** The new ones above those of the table. */
    val all: Int get() = added.size + count

    class Stored(val cells: List<String?>, val cut: Set<Int>)
    /** The row as the database has it. */
    private fun stored(index: Int): Stored? {
        version
        val at = index - added.size
        if (at < 0) return null
        val page = pages[at / PAGE] ?: return null
        return page.rows.rows.getOrNull(at % PAGE)?.let { Stored(it, page.cuts[at % PAGE].orEmpty()) }
    }

    /**
     * One row, whatever stands in its place later: rows are read again while one is open, and what is typed
     * must not go into another that came there.
     */
    sealed interface Named {
        data class New(val id: Int) : Named
        class Known(val key: RowKey?, val stored: Stored, val place: Int) : Named {
            override fun equals(other: Any?) = other is Known && if (key != null) key == other.key else place == other.place && stored.cells == other.stored.cells
            override fun hashCode() = key?.hashCode() ?: place
        }
    }
    fun named(index: Int): Named? {
        added.getOrNull(index)?.let { return Named.New(it.id) }
        val stored = stored(index) ?: return null
        return Named.Known(columns?.let { RowKey.of(it, stored.cells) }, stored, index - added.size)
    }

    fun key(index: Int): RowKey? = (named(index) as? Named.Known)?.key

    /** The row as the grid shows it, with its held changes. */
    fun row(index: Int): DataRow? {
        val columns = columns ?: return null
        added.getOrNull(index)?.let { new ->
            return DataRow("new-${new.id}", columns.map { c -> if (c.name in new.values) GridValue.of(new.values[c.name]) else GridValue.None }, state = DataRow.State.New, blank = columns.map(::blank))
        }
        val stored = stored(index) ?: return null
        val key = RowKey.of(columns, stored.cells)
        return DataRow("${index - added.size}", stored.cells.map(GridValue::of), stored.cut).with(key?.let { edits?.rows?.get(it) }, look.map { it.name })
    }

    /** What the database puts where a new row says nothing. */
    private fun blank(c: DBColumn) = if (c.generated == true) "generated" else if (c.default != null) "default" else if (c.nullable == true) "NULL" else "required"

    /** One row with the values the page shortened, read whole; null when another one stands there by now. */
    suspend fun whole(row: Named.Known): List<String?>? = desk.calls.whole(table.id, row.stored.cells, row.key, row.place, sort, filters)

    // Changing

    val keyed: Boolean get() = columns?.any { it.pk == true } == true
    val takesRows: Boolean get() = table.takesRows

    /** The values there are to choose from in a column. */
    fun choices(col: Int): List<String>? {
        val c = columns?.getOrNull(col) ?: return null
        if (look[col].kind == ValueKind.Boolean) return listOf("true", "false")
        return ColumnType.choices(c.type) ?: c.type?.let { desk.catalog?.choices?.get(it) }
    }

    fun can(index: Int, col: Int, admin: Boolean): Boolean {
        val c = columns?.getOrNull(col)
        if (!admin || !takesRows || c == null || c.generated == true) return false
        val row = row(index) ?: return false
        if (row.state == DataRow.State.New) return true
        if (!keyed || row.state == DataRow.State.Removed) return false
        val value = row.cells[col].written
        return value == null || look[col].kind != ValueKind.Binary || BinaryValue.of(value, col in row.cut) == null
    }

    /** Changes one value: of a new row, or of a stored one, whose shortened values `read` holds whole. */
    fun set(row: Named, col: Int, typed: String?, read: List<String?>? = null) {
        val c = columns?.getOrNull(col) ?: return
        // Nothing typed into a number or a date is no value; into a text it is an empty one.
        val value = if (typed == "" && c.nullable == true && look[col].kind != ValueKind.Text) null else typed
        desk.edit(table.id) { put(row, col, c.name, value, read) }
    }

    private fun TableEdits.Draft.put(row: Named, col: Int, name: String, value: String?, read: List<String?>? = null) = when (row) {
        is Named.New -> set(row.id, name, Held(value))
        is Named.Known -> row.key?.let { set(it, name, value, held(col, row.stored.cells, row.stored.cut, read)) } ?: Unit
    }

    /** Puts back what the database holds, or leaves a new row's value to it. */
    fun reset(row: Named, col: Int) {
        val c = columns?.getOrNull(col) ?: return
        desk.edit(table.id) { when (row) { is Named.New -> set(row.id, c.name, null); is Named.Known -> row.key?.let { putBack(it, c.name) } } }
    }

    /** Takes a row out, or puts it back when it was to go. */
    fun remove(row: Named) {
        desk.edit(table.id) { remove(listOfNotNull((row as? Named.New)?.id), listOfNotNull((row as? Named.Known)?.key)) }
        if (row is Named.New) reading = null
    }

    fun add(values: RowValues = emptyMap()) = desk.edit(table.id) { add(values) }

    /** The new rows went to their places, wherever those are. */
    fun lost(new: Int) {
        handle.lost(new)
        reading = reading?.let { GridWidths.after(new, it) }
    }

    /** The values of a row, the ones a page shortens read whole. */
    suspend fun full(index: Int): List<GridValue>? {
        val row = row(index) ?: return null
        if (row.cut.isEmpty()) return row.cells
        val read = whole(named(index) as? Named.Known ?: return null) ?: throw APIError(409, "Another row stands there by now")
        return row.cells.mapIndexed { i, cell -> if (i in row.cut) GridValue.of(read[i]) else cell }
    }

    /** The row a value stands for in another table. */
    fun reference(col: Int): DataCatalog.Reference? = columns?.getOrNull(col)?.let { desk.catalog?.references?.get("${table.id}.${it.name}") }

    /** What holds for a column, besides the name and the type over it: "Not NULL · default now()". */
    fun facts(col: Int): String {
        val c = columns?.getOrNull(col) ?: return ""
        return listOfNotNull(if (c.pk == true) "primary key" else if (c.nullable == false) "not NULL" else null, if (c.generated == true) "generated" else c.default?.let { "default $it" }).joinToString(" · ").asSentence
    }

    private companion object { const val PAGE = DataCalls.PAGE }
}
