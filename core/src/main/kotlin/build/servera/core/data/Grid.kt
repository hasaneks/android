package build.servera.core.data

import kotlin.math.floor
import kotlin.math.min

// What the grid shows, for every database (web/src/features/database/grid.ts).

/** A cell: a value, NULL, or none at all (a field a document leaves out, a value the database fills in). */
sealed interface GridValue {
    data object None : GridValue
    data object Null : GridValue
    data class Text(val value: String) : GridValue

    /** The value as it is written into a row; null is NULL. */
    val written: String? get() = (this as? Text)?.value

    companion object { fun of(value: String?): GridValue = value?.let(::Text) ?: Null }
}

data class GridColumn(
    val name: String, val type: String? = null, val kind: ValueKind = ValueKind.Other,
    /** The characters of its longest value in the first rows, for the width it opens with. */
    val longest: Int = 4,
) {
    /** Numbers stand at the end of their column. */
    val end: Boolean get() = kind == ValueKind.Number
}

data class DataRow(
    val id: String, val cells: List<GridValue>,
    /** Columns whose value the server shortened. */
    val cut: Set<Int> = emptySet(),
    /** Columns that hold a change which is not applied yet. */
    val changed: Set<Int> = emptySet(),
    val state: State? = null,
    /** What stands where there is no value: "default", "required". */
    val blank: List<String> = emptyList(),
) {
    enum class State { New, Removed }

    /** With the changes that wait over it. */
    fun with(edit: TableEdits.Row?, names: List<String>): DataRow {
        if (edit == null) return this
        val now = names.withIndex().filter { it.value in edit.values }.associate { it.index to GridValue.of(edit.values[it.value]) }
        return copy(cells = cells.mapIndexed { i, cell -> now[i] ?: cell }, cut = cut - now.keys, changed = now.keys, state = if (edit.removed) State.Removed else state)
    }
}

data class GridSpot(val row: Int, val col: Int)

object GridWidths {
    const val NARROWEST = 72f
    /** Where a column stops by itself; a longer value is cut there, and read whole in its row. */
    const val WIDEST = 320f

    /**
     * The widths a table opens with: every column as wide as it needs up to a limit, and what is left of the
     * window goes to the columns that were cut.
     */
    fun fit(natural: List<Float>, room: Float): List<Float> {
        val widths = natural.map { min(it, WIDEST) }.toMutableList()
        var left = room - widths.sum()
        var cut = natural.indices.filter { natural[it] > widths[it] }
        while (cut.isNotEmpty() && left >= cut.size) {
            val share = floor(left / cut.size)
            for (i in cut) {
                val more = min(share, natural[i] - widths[i])
                widths[i] += more
                left -= more
            }
            cut = cut.filter { natural[it] > widths[it] }
        }
        return widths
    }

    /** Where a row stands once so many above it are gone; null when it is one of them. */
    fun after(gone: Int, row: Int): Int? = if (row < gone) null else row - gone
}

/** The values a copy of a row starts with: all but its key and what the database works out. */
fun copied(columns: List<DBColumn>, cells: List<GridValue>): RowValues =
    columns.zip(cells).filter { (c, cell) -> c.generated != true && cell != GridValue.None && !(c.pk == true && c.default != null) }.associate { (c, cell) -> c.name to cell.written }

/** What a stored value is known to be, null where only a part of it was read. `read`: the row read whole. */
fun held(col: Int, cells: List<String?>, cut: Set<Int>, read: List<String?>?): Held? = if (read != null) Held(read[col]) else if (col in cut) null else Held(cells[col])
