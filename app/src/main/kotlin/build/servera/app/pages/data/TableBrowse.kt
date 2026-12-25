package build.servera.app.pages.data

import android.content.Context
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.RowScope
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import build.servera.app.frame.NotHere
import build.servera.app.model.LocalRoute
import build.servera.app.model.Route
import build.servera.core.Format
import build.servera.core.attempt
import build.servera.core.data.DBFilter
import build.servera.core.data.DBTable
import build.servera.core.data.DataPlace
import build.servera.core.data.DataRow
import build.servera.core.data.GridSpot
import build.servera.core.data.GridValue
import build.servera.core.data.RowText
import build.servera.core.data.RowValues
import build.servera.core.data.copied
import build.servera.core.data.firstTable
import build.servera.core.data.with
import build.servera.design.Button
import build.servera.design.Clipboard
import build.servera.design.EmptyState
import build.servera.design.Inks
import build.servera.design.Kind
import build.servera.design.LocalPageInsets
import build.servera.design.LocalToasts
import build.servera.design.LocalWide
import build.servera.design.PageError
import build.servera.design.Scale
import build.servera.design.Step
import build.servera.design.Text
import build.servera.design.Toasts
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.launch

// Browse, for PostgreSQL, MySQL and MariaDB: the tables, and the rows of the one that is open.

/** The table that shows: the one asked for, or on a wide window the last one, or the first. */
fun DataScene.table(wide: Boolean): DBTable? {
    fun named(id: String?) = desk.tables?.firstOrNull { it.id == id }
    return named(open) ?: if (wide) named(desk.last) ?: firstTable(desk.tables) else null
}

/** Opens a table, a collection or a key: beside its list on a wide window, on a phone a page after it. */
fun Route.browse(name: String?, wide: Boolean) = if (wide) settle { it.copy(section = DataPlace.Browse.raw, open = name) } else go { it.copy(section = DataPlace.Browse.raw, open = name) }

@Composable
fun RowScope.TableControls(scene: DataScene) {
    val wide = LocalWide.current
    val table = scene.table(wide)
    if (table == null || !wide && !scene.pushed) return
    val rows = scene.desk.rows(table)
    val work = rowWork(scene, rows)
    if (wide && rows.filters.isNotEmpty()) FilterTokens(rows, Modifier.weight(1f, fill = false))
    Spacer(Modifier.weight(0.001f))
    rows.words?.takeIf { !rows.waiting }?.let { Counted(it) }
    ReloadButton(rows.busy) { scene.desk.scope.launch { scene.desk.changed() } }
    if (scene.admin && rows.takesRows && rows.columns != null) Button("Add Row") { work.begin() }
}

/** How many there are, beside the controls. */
@Composable
fun Counted(words: String, modifier: Modifier = Modifier) = Text(words, Step.Caption, ink = Inks.FgMuted, tabular = true, lines = 1, modifier = modifier.padding(horizontal = 8.dp))

@Composable
fun TableBrowse(scene: DataScene) {
    val desk = scene.desk
    val wide = LocalWide.current
    val route = LocalRoute.current
    val failure = desk.tablesFailure
    if (desk.tables == null && failure != null) return PageError(failure, "The tables could not be read") { desk.loadTables() }
    if (desk.tables?.isEmpty() == true) return EmptyState("No tables yet") {
        if (scene.admin) Button("Create Table", Kind.Primary, Scale.Tall) {
            val identity = if (desk.engine == "mysql") "bigint auto_increment primary key" else "bigint generated always as identity primary key"
            val time = if (desk.engine == "mysql") "timestamp not null default current_timestamp" else "timestamptz not null default now()"
            scene.ask("create table notes (\n  id $identity,\n  text text not null,\n  created_at $time\n)", route)
        }
    }
    val table = scene.table(wide)
    DataSplit(scene.pushed, names = {
        NamesList("Tables", "Search tables", desk.tables, if (wide) table?.id else null, desk.edits.keys, desk::loadTables) { route.browse(it.id, wide) }
    }) {
        if (table != null) key(table.id) { Rows(scene, desk.rows(table)) }
        else if (desk.tables != null) NotHere({ it.copy(open = null) }) { EmptyState("This table is gone") }
        else WaitingRows()
    }
}

/** The rows of a table, and what is done with them. */
@Composable
private fun Rows(scene: DataScene, rows: TableRows) {
    val wide = LocalWide.current
    val work = rowWork(scene, rows)
    LaunchedEffect(rows) {
        scene.desk.last = rows.table.id
        if (rows.columns == null) rows.reload()
    }
    Column(Modifier.fillMaxSize()) {
        if (!wide && rows.filters.isNotEmpty()) FilterTokens(rows, Modifier.padding(start = 20.dp, bottom = 10.dp))
        val failure = rows.failure
        if (rows.columns != null) Box(Modifier.weight(1f)) {
            DataGrid(work.content(), rows.handle, foot = LocalPageInsets.current.calculateBottomPadding() + 88.dp) { col, close ->
                val column = rows.look[col]
                ColumnMenu(column.name, rows.facts(col), column.kind, rows.choices(col), rows.sort, { close(); rows.order(it) }) { close(); rows.filter(rows.filters.with(it)) }
            }
            if (rows.all == 0) {
                if (rows.filters.isEmpty()) EmptyState("No rows yet", modifier = Modifier.padding(top = 40.dp))
                else EmptyState("No row matches", modifier = Modifier.padding(top = 40.dp)) { Button("Clear Filters") { rows.filter(emptyList()) } }
            }
        } else if (failure != null) PageError(failure, "${rows.table.name} could not be read") { rows.reload() }
        else WaitingRows()
    }
    if (!wide && rows.reading != null) TallSheet({ rows.reading = null }, scene.desk) { OpenRow(scene, rows) }
}

/** The row that is open over the grid on a wide window. */
@Composable
fun RowOver(scene: DataScene) {
    val rows = scene.table(wide = true)?.let(scene.desk::rows) ?: return
    if (rows.reading != null) Covers({ rows.close() }) { OpenRow(scene, rows) }
}

private fun TableRows.close() {
    reading?.let { handle.select(GridSpot(it, 0)) }
    reading = null
}

@Composable
private fun rowWork(scene: DataScene, rows: TableRows) = RowWork(scene, rows, LocalWide.current, LocalRoute.current, LocalToasts.current, LocalContext.current)

/** Everything that can be done with the rows of a table, said once for the grid, its menus and the page of one row. */
class RowWork(private val scene: DataScene, private val rows: TableRows, private val wide: Boolean, private val route: Route, private val toasts: Toasts?, private val context: Context) {
    private val admin = scene.admin
    private val canChange: Boolean get() = admin && rows.takesRows && rows.keyed

    fun content(): GridContent {
        // A grid of its own for every change of what it draws.
        rows.version
        val added = rows.added.size
        val sort = rows.sort
        return GridContent(
            rows.table.name, rows.look, rows.all, rows::row, sort?.let { by -> rows.look.indexOfFirst { it.name == by.column } } ?: -1, sort?.desc == true, rows.waiting, top = sort to rows.filters, menu = ::menu,
            onRange = { rows.show(maxOf(0, it.first - added)..maxOf(0, it.last - added)) }, onOpen = { rows.reading = it },
        )
    }

    fun begin(values: RowValues = emptyMap()) {
        rows.add(values)
        if (wide) rows.handle.select(GridSpot(0, 0))
        rows.reading = 0
    }

    private fun copy(text: String, what: String) {
        Clipboard.copy(context, text)
        toasts?.show("$what copied")
    }

    /** What is made of a row's values; the ones a page shortens are read whole first. */
    private fun whole(index: Int, needed: Boolean, failure: String, use: (List<GridValue>) -> Unit) {
        val row = rows.row(index) ?: return
        if (!needed) return use(row.cells)
        scene.desk.scope.launch { try { rows.full(index)?.let(use) } catch (e: CancellationException) { throw e } catch (_: Exception) { toasts?.fail(failure) } }
    }

    fun reference(col: Int, value: String): Refers? {
        val to = rows.reference(col) ?: return null
        val table = scene.desk.tables?.firstOrNull { it.id == to.table } ?: return null
        return Refers("Open ${to.table.removePrefix("${rows.table.schema}.")}") {
            rows.reading = null
            scene.desk.rows(table).filter(listOf(DBFilter(to.column, "eq", value)))
            route.go { it.copy(section = DataPlace.Browse.raw, open = table.id) }
        }
    }

    private fun menu(spot: GridSpot): List<MenuEntry> {
        val row = rows.row(spot.row) ?: return emptyList()
        val named = rows.named(spot.row) ?: return emptyList()
        val column = rows.columns?.getOrNull(spot.col) ?: return emptyList()
        val value = row.cells[spot.col]
        val written = value.written
        val cut = spot.col in row.cut
        val new = row.state == DataRow.State.New
        val entries = buildList {
            if (!written.isNullOrEmpty()) reference(spot.col, written)?.let { add(MenuEntry.Item(it.label, run = it.open)) }
            if (wide && !cut && rows.can(spot.row, spot.col, admin)) add(MenuEntry.Item("Edit") { rows.handle.select(spot); rows.reading = spot.row })
            if (spot.col in row.changed) add(MenuEntry.Item("Put Back") { rows.reset(named, spot.col) })
            if (written != null) add(MenuEntry.Item("Copy Value") { whole(spot.row, cut, "Could not copy") { all -> all[spot.col].written?.let { copy(it, "Value") } } })
            if (value != GridValue.None && !new && !cut) add(MenuEntry.Item("Filter by This Value") { rows.filter(rows.filters.with(DBFilter.same(column.name, written))) })
            if (value != GridValue.Null && column.nullable == true && column.generated != true && if (new) admin else canChange && row.state != DataRow.State.Removed) add(MenuEntry.Item("Set to NULL") { rows.set(named, spot.col, null) })
            if (isNotEmpty()) add(MenuEntry.Line)
            add(MenuEntry.Item("Open Row") { rows.reading = spot.row })
        }
        return entries + rowMenu(spot.row)
    }

    /** What can be done with a whole row. */
    fun rowMenu(index: Int): List<MenuEntry> {
        val row = rows.row(index) ?: return emptyList()
        val named = rows.named(index) ?: return emptyList()
        val cut = row.cut.isNotEmpty()
        return buildList {
            add(MenuEntry.Item("Copy as JSON") { whole(index, cut, "Could not copy") { copy(RowText.json(rows.look, it), "Row") } })
            if (admin && rows.takesRows) add(MenuEntry.Item("Duplicate") { whole(index, cut, "The row could not be read") { all -> rows.columns?.let { begin(copied(it, all)) } } })
            if (row.state == DataRow.State.New || canChange) {
                add(MenuEntry.Line)
                add(if (row.state == DataRow.State.Removed) MenuEntry.Item("Put Back") { rows.remove(named) } else MenuEntry.Item("Delete Row", danger = true) { rows.remove(named) })
            }
        }
    }
}

/** The row that is open, with the values the page shortened read whole first. */
@Composable
private fun OpenRow(scene: DataScene, rows: TableRows) {
    // It is still there while its sheet leaves.
    var last by remember { mutableStateOf(rows.reading ?: 0) }
    rows.reading?.let { last = it }
    val index = last
    val work = rowWork(scene, rows)
    rows.version
    val row = rows.row(index)
    val named = rows.named(index)
    val known = named as? TableRows.Named.Known
    val cut = row?.cut?.isNotEmpty() == true
    // Read again when the row holds something else by now.
    var whole by remember(known?.stored?.cells) { mutableStateOf<Whole>(Whole.Reading) }
    LaunchedEffect(known?.stored?.cells, cut) {
        if (cut && known != null && whole !is Whole.Cells) whole = attempt { rows.whole(known) }?.let(Whole::Cells) ?: Whole.Failed
    }
    val added = rows.added.size
    val edit = if (named == null || !scene.admin || !rows.takesRows) null else RowEditing(
        scene.desk, { rows.can(index, it, admin = true) }, { col, value -> rows.set(named, col, value, (whole as? Whole.Cells)?.all) }, { rows.reset(named, it) },
        { rows.columns?.getOrNull(it)?.nullable == true }, rows::choices,
    )
    RowPage(
        rows.table.name, if (row?.state == DataRow.State.New) "New Row" else rows.key(index)?.values?.joinToString(", ") ?: Format.count(maxOf(1, index - added + 1)),
        rows.look, row, named ?: index, if (cut) whole else Whole.None,
        { by -> (index + by).takeIf { it in 0 until rows.all }?.let { to -> { rows.reading = to; rows.show(maxOf(0, to - added)..maxOf(0, to - added)) } } },
        work.rowMenu(index), edit, work::reference,
    ) { rows.close() }
}
