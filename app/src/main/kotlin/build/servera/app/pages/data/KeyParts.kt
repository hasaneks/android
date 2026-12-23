package build.servera.app.pages.data

import android.content.Context
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.platform.LocalContext
import build.servera.core.Format
import build.servera.core.data.DataRow
import build.servera.core.data.GridSpot
import build.servera.core.data.GridValue
import build.servera.core.data.Held
import build.servera.core.data.KeyShape
import build.servera.core.data.RowKey
import build.servera.core.data.RowText
import build.servera.core.data.TableEdits
import build.servera.design.Clipboard
import build.servera.design.LocalToasts
import build.servera.design.LocalWide
import build.servera.design.Toasts

// What a hash, a list, a set or a sorted set holds is changed like a table's rows, and held with the same
// edits until it is applied (web/src/features/database/redisEdits.ts).

val KeyDesk.shape: KeyShape? get() = KeyShape.of(detail?.type)
/** The key's name among the held edits. */
private val KeyDesk.id: String get() = "${detail?.type.orEmpty()} $hex"
private val KeyDesk.edits: TableEdits? get() = desk.edits[id]
val KeyDesk.added: List<TableEdits.New> get() = edits?.added.orEmpty()
/** What is new comes first. */
val KeyDesk.count: Int get() = added.size + rows.size

/** One part, whatever stands in its place later: what a key holds is read again while a part of it is open. */
sealed interface Part {
    data class New(val id: Int) : Part
    /** `key` is null when what names it is bytes, which nobody can type. */
    data class Known(val key: RowKey?, val row: DataRow) : Part
}

fun KeyDesk.part(index: Int): Part? {
    added.getOrNull(index)?.let { return Part.New(it.id) }
    val row = rows.getOrNull(index - added.size) ?: return null
    val names = shape?.names ?: return Part.Known(null, row)
    val values = names.mapNotNull { name -> row.cells.getOrNull(look.indexOfFirst { it.name == name })?.written }
    return Part.Known(if (values.size == names.size) RowKey(names, values) else null, row)
}

/** A part as the grid shows it, with the changes that wait. */
fun KeyDesk.row(index: Int): DataRow? {
    added.getOrNull(index)?.let { new ->
        // An item goes to the end of its list; a value may be empty, a name and a score may not.
        return DataRow("new-${new.id}", look.map { if (it.name in new.values) GridValue.of(new.values[it.name]) else GridValue.None }, state = DataRow.State.New,
            blank = look.map { if (it.name == "index") "end" else if (it.name == "value") "empty" else "required" })
    }
    val part = part(index) as? Part.Known ?: return null
    return part.row.with(part.key?.let { edits?.rows?.get(it) }, look.map { it.name })
}

fun KeyDesk.can(index: Int, col: Int): Boolean {
    val shape = shape ?: return false
    val row = row(index) ?: return false
    if (row.state == DataRow.State.Removed || look[col].name == "index") return false
    return row.state == DataRow.State.New || look[col].name == shape.value && (part(index) as? Part.Known)?.key != null && row.cells[col] != GridValue.None
}

fun KeyDesk.set(part: Part, col: Int, value: String?) = desk.edit(id) {
    when (part) {
        is Part.New -> set(part.id, look[col].name, Held(value.orEmpty()))
        is Part.Known -> part.key?.let { set(it, look[col].name, value.orEmpty(), part.row.cells[col].written?.let(::Held)) }
    }
}

fun KeyDesk.reset(part: Part, col: Int) = desk.edit(id) {
    when (part) { is Part.New -> set(part.id, look[col].name, null); is Part.Known -> part.key?.let { putBack(it, look[col].name) } }
}

/** Takes a part out, or puts it back when it was to go. */
fun KeyDesk.remove(part: Part) {
    desk.edit(id) { remove(listOfNotNull((part as? Part.New)?.id), listOfNotNull((part as? Part.Known)?.key)) }
    if (part is Part.New) reading = null
}

fun KeyDesk.add() = desk.edit(id) { add(emptyMap()) }

/** After the key itself is gone. */
fun KeyDesk.forget() = desk.forget(id)

/** Everything that can be done with what a key holds, said once for the grid, its menus and the page of one part. */
class KeyWork(private val key: KeyDesk, admin: Boolean, private val wide: Boolean, private val toasts: Toasts?, private val context: Context) {
    val part: String? = if (admin) key.shape?.part else null

    fun content() = GridContent(key.address, key.look, key.count, key::row, top = key.address, menu = ::menu, onOpen = { key.reading = it })

    fun editing(index: Int): RowEditing? {
        val open = key.part(index)
        return if (part == null || open == null) null else RowEditing(key.desk, { key.can(index, it) }, { col, value -> key.set(open, col, value) }, { key.reset(open, it) })
    }

    fun add() {
        key.add()
        if (wide) key.handle.select(GridSpot(0, key.look.indexOfFirst { it.name != "index" }.coerceAtLeast(0)))
        key.reading = 0
    }

    private fun copy(text: String, what: String) {
        Clipboard.copy(context, text)
        toasts?.show("$what copied")
    }

    private fun menu(spot: GridSpot): List<MenuEntry> {
        val row = key.row(spot.row) ?: return emptyList()
        val open = key.part(spot.row) ?: return emptyList()
        val entries = buildList {
            if (wide && part != null && key.can(spot.row, spot.col)) add(MenuEntry.Item("Edit") { key.handle.select(spot); key.reading = spot.row })
            if (spot.col in row.changed) add(MenuEntry.Item("Put Back") { key.reset(open, spot.col) })
            row.cells[spot.col].written?.let { add(MenuEntry.Item("Copy Value") { copy(it, "Value") }) }
            if (isNotEmpty()) add(MenuEntry.Line)
            add(MenuEntry.Item("Open Row") { key.reading = spot.row })
        }
        return entries + rowMenu(spot.row)
    }

    /** What can be done with a whole part. */
    fun rowMenu(index: Int): List<MenuEntry> {
        val row = key.row(index) ?: return emptyList()
        val open = key.part(index) ?: return emptyList()
        return buildList {
            add(MenuEntry.Item("Copy as JSON") { copy(RowText.json(key.look, row.cells), "Row") })
            if (part != null && (open as? Part.Known)?.let { it.key == null } != true) {
                add(MenuEntry.Line)
                add(if (row.state == DataRow.State.Removed) MenuEntry.Item("Put Back") { key.remove(open) } else MenuEntry.Item("Delete $part", danger = true) { key.remove(open) })
            }
        }
    }
}

@Composable
fun keyWork(key: KeyDesk, admin: Boolean) = KeyWork(key, admin, LocalWide.current, LocalToasts.current, LocalContext.current)

/** A field, an item or an entry, read whole. */
@Composable
fun KeyDetail(key: KeyDesk, admin: Boolean) {
    val wide = LocalWide.current
    // It is still there while its sheet leaves.
    var index by remember { mutableIntStateOf(key.reading ?: 0) }
    key.reading?.let { index = it }
    val at = index
    val row = key.row(at) ?: return
    val part = key.part(at) ?: return
    val work = keyWork(key, admin)
    val named = key.look.indexOfFirst { it.name == key.shape?.names?.get(0) }.coerceAtLeast(0)
    RowPage(
        key.address, if (row.state == DataRow.State.New) "New ${key.shape?.part ?: "Row"}" else row.cells[named].written ?: Format.count(at + 1), key.look, row,
        when (part) { is Part.New -> part; is Part.Known -> part.key ?: part.row.id },
        step = { by -> key.row(at + by)?.let { { key.reading = at + by } } }, menu = work.rowMenu(at), edit = work.editing(at),
    ) {
        key.reading = null
        if (wide) key.handle.select(GridSpot(at, 0))
    }
}
