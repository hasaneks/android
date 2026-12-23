package build.servera.core.data

import build.servera.core.servers.natural
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive

/** The values of a row by their columns; null is NULL, and a column that is not there says nothing. */
typealias RowValues = Map<String, String?>

/** A value that is known, NULL too. Where one of these is null, it is not known. */
data class Held(val value: String?)

private fun RowValues.held(column: String): Held? = if (containsKey(column)) Held(this[column]) else null

/** A table's primary key in one row, in the key's order. */
data class RowKey(val columns: List<String>, val values: List<String>) {
    val fields: Map<String, String> get() = columns.zip(values).toMap()

    companion object {
        /** Null when the table has none, or the row came without a part of it. */
        fun of(all: List<DBColumn>, cells: List<String?>): RowKey? {
            val key = all.zip(cells).filter { it.first.pk == true }
            if (key.isEmpty() || key.any { it.second == null } || key.size != all.count { it.pk == true }) return null
            return RowKey(key.map { it.first.name }, key.mapNotNull { it.second })
        }
    }
}

/** A staged change to a row: an update or delete by its key, or a new row. */
data class RowChange(
    val op: String, val key: Map<String, String>? = null, val values: RowValues? = null,
    /**
     * What the columns of an update held when they were read: where one holds something else by now, nothing
     * is saved. An older installation does not look at it.
     */
    val was: RowValues? = null,
) {
    /** Written by hand: a value that is NULL is sent as null, and only what a change does not have is left out. */
    val json: JsonObject get() {
        fun written(all: RowValues) = JsonObject(all.mapValues { it.value?.let(::JsonPrimitive) ?: JsonNull })
        return JsonObject(mapOf("op" to JsonPrimitive(op)) + listOfNotNull(key?.let { "key" to written(it) }, values?.let { "values" to written(it) }, was?.let { "was" to written(it) }))
    }

    companion object {
        fun body(table: String, changes: List<RowChange>) = JsonObject(mapOf("table" to JsonPrimitive(table), "changes" to JsonArray(changes.map { it.json })))
    }
}

/** Changes to one table's rows, held until they are applied together. */
data class TableEdits(/** Newest first, as they stand in the grid. */ val added: List<New> = emptyList(), val rows: Map<RowKey, Row> = emptyMap()) {
    data class Row(
        val values: RowValues = emptyMap(),
        /**
         * What the changed columns held: a change to that is none, and is not saved over anything else. One
         * that is missing is not known, for only a part of it was read.
         */
        val was: RowValues = emptyMap(),
        val removed: Boolean = false,
    ) {
        val isNone: Boolean get() = values.isEmpty() && !removed
        fun without(column: String) = copy(values = values - column, was = was - column)
    }

    /** `values`: only what was typed; the database fills in the rest. */
    data class New(val id: Int, val values: RowValues)

    val count: Int get() = added.size + rows.size

    /** Makes several changes in one step. */
    fun edit(change: Draft.() -> Unit): TableEdits = Draft(this).also(change).let { TableEdits(it.added.toList(), it.rows.toMap()) }

    class Draft internal constructor(from: TableEdits) {
        internal val added = ArrayList(from.added)
        internal val rows = LinkedHashMap(from.rows)

        private fun put(key: RowKey, row: Row) { if (row.isNone) rows.remove(key) else rows[key] = row }

        /** `was` is null where it is not known. */
        fun set(key: RowKey, column: String, value: String?, was: Held?) {
            val row = rows[key] ?: Row()
            val before = row.was.held(column) ?: was
            val rest = row.without(column)
            put(key, if (before == Held(value)) rest else rest.copy(values = rest.values + (column to value), was = if (before == null) rest.was else rest.was + (column to before.value)))
        }

        /** Takes the change of one value back. */
        fun putBack(key: RowKey, column: String) { rows[key]?.let { put(key, it.without(column)) } }

        /** Takes rows out, the new ones at once; asked for ones that are all taken out already, puts them back. */
        fun remove(new: List<Int>, keys: List<RowKey>, out: Boolean? = null) {
            val gone = out ?: !keys.all { rows[it]?.removed == true }
            added.removeAll { it.id in new }
            for (key in keys) remove(key, gone)
        }
        fun remove(key: RowKey, removed: Boolean) = put(key, (rows[key] ?: Row()).copy(removed = removed))

        fun add(values: RowValues) { added.add(0, New((added.maxOfOrNull { it.id } ?: 0) + 1, values)) }

        /** Without a value it is left to the database again. */
        fun set(new: Int, column: String, value: Held?) {
            val at = added.indexOfFirst { it.id == new }
            if (at >= 0) added[at] = added[at].let { it.copy(values = if (value == null) it.values - column else it.values + (column to value.value)) }
        }

        /** Leaves what others wrote; a change to a row that is gone goes with it. */
        fun keepTheirs(met: List<Met>) {
            for (m in met) if (m.gone) rows.remove(m.key) else for (v in m.values) putBack(m.key, v.column)
        }

        /** Changes what others wrote: the next try is made over that. */
        fun overwrite(met: List<Met>) {
            for (m in met) {
                if (m.gone) { rows.remove(m.key); continue }
                for (v in m.values) {
                    putBack(m.key, v.column)
                    set(m.key, v.column, v.mine, Held(v.theirs))
                }
            }
        }
    }

    /** What is left once `done` is in the database: only what was changed while it was being written. */
    fun without(done: TableEdits): TableEdits {
        val written = done.added.map { it.id }.toSet()
        val left = LinkedHashMap<RowKey, Row>()
        for ((key, held) in rows) {
            val last = done.rows[key]
            if (last == null) { left[key] = held; continue }
            if (last.removed) continue
            var row = held
            for ((column, value) in last.values) {
                val now = row.values.held(column) ?: continue
                row = if (now.value == value) row.without(column) else row.copy(was = row.was + (column to value))
            }
            if (!row.isNone) left[key] = row
        }
        return TableEdits(added.filter { it.id !in written }, left)
    }

    /** As the server applies them, in one transaction: what is freed comes before what takes its place. */
    val changes: List<RowChange> get() =
        rows.filter { it.value.removed }.map { RowChange("delete", it.key.fields) } +
            rows.filter { !it.value.removed }.map { RowChange("update", it.key.fields, it.value.values, it.value.was) } +
            added.asReversed().map { RowChange("insert", values = it.values) }

    /** A row whose change was refused, for somebody changed it since: what it holds now, or that it is gone. */
    data class Met(val key: RowKey, val gone: Boolean = false, /** One for each changed value that is another by now. */ val values: List<Value> = emptyList()) {
        data class Value(val column: String, val theirs: String?, val mine: String?)
    }

    /** Reads the server's answer to `sent`, the changes these were sent as. */
    fun met(answer: List<DBChangedRow>, sent: List<RowChange>): List<Met> = answer.mapNotNull { a ->
        val (key, row) = sent.getOrNull(a.change)?.key?.let { of -> rows.entries.firstOrNull { it.key.fields == of } } ?: return@mapNotNull null
        Met(key, a.gone == true, a.values.orEmpty().toSortedMap().map { (column, theirs) ->
            // A boolean is read as true and false, and answered as t and f.
            val boolean = row.was[column] == "true" || row.was[column] == "false"
            Met.Value(column, if (boolean && theirs == "t") "true" else if (boolean && theirs == "f") "false" else theirs, row.values[column])
        })
    }.sortedWith { a, b -> a.key.values.zip(b.key.values).firstNotNullOfOrNull { (one, other) -> natural(one, other).takeIf { it != 0 } } ?: 0 }
}

data class DataSort(val column: String, val desc: Boolean)

/** A condition on a column, as the rows endpoint reads it. */
@Serializable
data class DBFilter(val c: String, val op: String, val v: String? = null) {
    companion object {
        /** What can be asked of a column, the likeliest first. */
        fun conditions(kind: ValueKind): List<String> = when (kind) {
            ValueKind.Binary -> emptyList()
            ValueKind.Number -> listOf("eq", "gt", "lt", "neq", "contains")
            ValueKind.Time -> listOf("gt", "lt", "contains", "eq", "neq")
            ValueKind.Boolean, ValueKind.Choice -> listOf("eq", "neq")
            ValueKind.Other -> listOf("eq", "contains", "neq", "gt", "lt")
            else -> listOf("contains", "eq", "neq", "gt", "lt")
        } + listOf("null", "notnull")

        fun word(op: String, kind: ValueKind): String = when (op) {
            "eq" -> "is"
            "neq" -> "is not"
            "contains" -> "contains"
            "gt" -> if (kind == ValueKind.Time) "is after" else "is more than"
            "lt" -> if (kind == ValueKind.Time) "is before" else "is less than"
            "null" -> "is NULL"
            else -> "is not NULL"
        }

        fun needsValue(op: String): Boolean = op != "null" && op != "notnull"
        fun same(column: String, value: String?) = DBFilter(column, if (value == null) "null" else "eq", value)
    }
}

/** Another condition on the same column and of the same kind takes the first one's place. */
fun List<DBFilter>.with(next: DBFilter): List<DBFilter> {
    val at = indexOfFirst { it.c == next.c && it.op == next.op }
    return if (at < 0) this + next else mapIndexed { i, filter -> if (i == at) next else filter }
}

/**
 * What a database's tables are made of, read once from its own catalog: the values an enum takes,
 * and which column holds another table's key.
 */
class DataCatalog(rows: List<List<String?>>) {
    data class Reference(val table: String, val column: String)

    private val enums = HashMap<String, MutableList<String>>()
    private val leads = HashMap<String, Reference>()

    init {
        for (row in rows) {
            if (row.size != 5) continue
            val a = row[1] ?: continue
            val b = row[2] ?: continue
            when (row[0]) {
                "choice" -> enums.getOrPut(a) { ArrayList() } += b
                "ref" -> { val to = row[3]; val column = row[4]; if (!to.isNullOrEmpty() && column != null) leads["$a.$b"] = Reference(to, column) }
            }
        }
    }

    /** An enum's values by its type's name. */
    val choices: Map<String, List<String>> get() = enums
    /** Where a column leads, by "public.orders.customer_id". */
    val references: Map<String, Reference> get() = leads

    companion object {
        fun query(engine: String?): String? = when (engine) { "postgres" -> postgres; "mysql" -> mysql; else -> null }

        private val postgres = """
        select kind, a, b, c, d from (
          select 'column' kind, n.nspname || '.' || t.relname a, x.attname::text b, '' c, '' d, x.attnum::float8 pos
          from pg_attribute x join pg_class t on t.oid = x.attrelid join pg_namespace n on n.oid = t.relnamespace
          where x.attnum > 0 and not x.attisdropped and t.relkind in ('r', 'p', 'v', 'm', 'f')
            and n.nspname <> 'information_schema' and n.nspname !~ '^pg_'
          union all
          select 'choice', format_type(e.enumtypid, null), e.enumlabel::text, '', '', e.enumsortorder from pg_enum e
          union all
          select 'ref', n.nspname || '.' || t.relname, x.attname::text, rn.nspname || '.' || rt.relname, rx.attname::text, 0
          from pg_constraint k
          join pg_class t on t.oid = k.conrelid join pg_namespace n on n.oid = t.relnamespace
          join pg_attribute x on x.attrelid = k.conrelid and x.attnum = k.conkey[1]
          join pg_class rt on rt.oid = k.confrelid join pg_namespace rn on rn.oid = rt.relnamespace
          join pg_attribute rx on rx.attrelid = k.confrelid and rx.attnum = k.confkey[1]
          where k.contype = 'f' and cardinality(k.conkey) = 1
        ) found order by kind, a, pos
        """.trimIndent()

        private val mysql = """
        select kind, a, b, c, d from (
          select 'column' kind, concat(table_schema, '.', table_name) a, column_name b, '' c, '' d, ordinal_position pos
          from information_schema.columns
          where table_schema not in ('mysql', 'sys', 'performance_schema', 'information_schema')
          union all
          select 'ref', concat(k.table_schema, '.', k.table_name), k.column_name, concat(k.referenced_table_schema, '.', k.referenced_table_name), k.referenced_column_name, 0
          from information_schema.key_column_usage k
          where k.referenced_table_name is not null and not exists (
            select 1 from information_schema.key_column_usage o
            where o.constraint_schema = k.constraint_schema and o.constraint_name = k.constraint_name and o.table_name = k.table_name and o.ordinal_position > 1)
        ) found order by kind, a, pos
        """.trimIndent()
    }
}
