package build.servera.core.data

import build.servera.core.Format
import build.servera.core.servers.natural
import build.servera.core.service.upper
import java.time.Instant

/** One line of the numbers. */
data class HealthFact(val name: String, val value: String? = null, /** What the number means. */ val hint: String? = null, val opens: DataPlace.Listing? = null)

/** Tables, queries or commands with all their numbers. */
class HealthTable private constructor(val columns: List<GridColumn>, /** The order it opens in. */ val sort: DataSort, val rows: List<Line>) {
    /** `by`: what the column is ordered by, a number or a text. */
    data class Cell(val text: String, val by: Any)
    class Line(val id: String, val cells: List<Cell>) { val row = DataRow(id, cells.map { GridValue.Text(it.text) }) }

    /** The rows by one of their columns; equal ones keep their order. */
    fun ordered(sort: DataSort): List<Line> {
        val i = columns.indexOfFirst { it.name == sort.column }
        if (i < 0) return rows
        return rows.sortedWith { a, b ->
            val one = a.cells[i].by
            val other = b.cells[i].by
            val order = if (one is Double && other is Double) one.compareTo(other) else if (one is String && other is String) natural(one, other) else 0
            if (sort.desc) -order else order
        }
    }

    companion object {
        fun of(columns: List<Pair<String, Boolean>>, sort: String, rows: List<Pair<String, List<Cell>>>): HealthTable {
            val lines = rows.map { Line(it.first, it.second) }
            return HealthTable(columns.mapIndexed { i, (name, number) ->
                GridColumn(name, kind = if (number) ValueKind.Number else ValueKind.Text, longest = maxOf(4, lines.maxOfOrNull { it.cells[i].text.length } ?: 4))
            }, DataSort(sort, desc = true), lines)
        }
    }
}

/** What a person should see to, the worst first. What is well needs no word. */
val DBHealth.toSee: List<DBFinding> get() = findings.orEmpty().filter { it.level != "good" }.sortedBy { when (it.level) { "critical" -> 0; "warning" -> 1; else -> 2 } }

private fun total(ms: Double) = if (ms < 1000) Format.latency(ms) else Format.duration(ms / 1000)
private fun text(text: String) = HealthTable.Cell(text, text)
private fun count(n: Long, before: String = "") = HealthTable.Cell(before + Format.count(n), n.toDouble())
private fun bytes(n: Long) = HealthTable.Cell(Format.bytes(n), n.toDouble())

/** Numbers of the server's that a finding says when there is something to say. */
private val said = setOf("Most connections", "Read from disk", "Cache")

val DBHealth.facts: List<HealthFact> get() = when (this) {
    is DBHealth.Postgres -> listOfNotNull(
        if (statements.isNullOrEmpty()) null else HealthFact("Slowest queries", opens = DataPlace.Listing.Queries),
        HealthFact("Tables", "${Format.count(tables.size)} · ${Format.bytes(databaseBytes)}", opens = if (tables.isEmpty()) null else DataPlace.Listing.Tables),
    )
    is DBHealth.Engine -> listOf(HealthFact(if (engine == "mongo") "Collections" else "Tables", "${Format.count(objects.size)} · ${Format.bytes(sizeBytes)}", opens = if (objects.isEmpty()) null else DataPlace.Listing.Tables)) +
        numbers.filter { it.label !in said }.map { HealthFact(it.label, it.value, it.hint?.let(::upper)) }
    is DBHealth.Redis -> redis(info)
}

/** A line of INFO that holds several numbers: "keys=954,expires=804". */
private fun numbers(line: String): Map<String, Double> = line.split(',').mapNotNull { part ->
    val at = part.indexOf('=')
    if (at < 0) null else part.substring(at + 1).toDoubleOrNull()?.let { part.substring(0, at) to it }
}.toMap()

private fun redis(info: Map<String, Map<String, String>>): List<HealthFact> {
    fun n(section: String, name: String) = info[section]?.get(name)?.toDoubleOrNull() ?: 0.0
    fun keys(name: String, of: Map<String, Double>): HealthFact {
        val all = Format.count((of["keys"] ?: 0.0).toLong())
        val expire = (of["expires"] ?: 0.0).toLong()
        return HealthFact(name, if (expire > 0) "$all · ${Format.count(expire)} expire" else all)
    }
    val used = n("memory", "used_memory")
    val most = n("memory", "maxmemory")
    val saved = n("persistence", "rdb_last_save_time")
    val policy = info["memory"]?.get("maxmemory_policy").orEmpty()
    val appends = info["persistence"]?.get("aof_enabled") == "1"
    val databases = info["keyspace"].orEmpty().toSortedMap()
    return buildList {
        add(if (most > 0) HealthFact("Memory", "${Format.bytes(used)} of ${Format.bytes(most)}", if (policy == "noeviction") "At the limit new writes fail (noeviction)" else "At the limit keys are evicted ($policy)") else HealthFact("Memory", Format.bytes(used)))
        if (databases.size > 1) databases.forEach { (name, line) -> add(keys("Keys in $name", numbers(line))) } else add(keys("Keys", numbers(databases.values.firstOrNull().orEmpty())))
        add(HealthFact("Commands", "${Format.count(n("stats", "instantaneous_ops_per_sec").toLong())}/s", opens = if (info["commandstats"] == null) null else DataPlace.Listing.Commands))
        add(HealthFact("Last snapshot", if (saved > 0) Format.ago(Instant.ofEpochSecond(saved.toLong())) else "Never"))
        add(HealthFact("Append-only file", if (appends) "On" else "Off", if (appends) "Every write is kept" else "After a crash it goes back to the last snapshot"))
    }
}

fun DBHealth.table(list: DataPlace.Listing): HealthTable? = when {
    this is DBHealth.Postgres && list == DataPlace.Listing.Tables ->
        HealthTable.of(listOf("Table" to false, "Rows" to true, "Data" to true, "Indexes" to true, "Dead rows" to true, "Vacuumed" to false), "Data", tables.map { t ->
            val id = "${t.schema}.${t.name}"
            val vacuumed = databaseTime(t.lastVacuum)
            id to listOf(text(id.withoutPublic), count(t.rows), bytes(t.dataBytes), bytes(t.indexBytes), count(t.dead), HealthTable.Cell(vacuumed?.let { Format.ago(it) } ?: "never", vacuumed?.epochSecond?.toDouble() ?: 0.0))
        })
    this is DBHealth.Postgres && list == DataPlace.Listing.Queries ->
        HealthTable.of(listOf("Query" to false, "Average" to true, "Calls" to true, "Total" to true), "Total", statements.orEmpty().map { s ->
            s.query to listOf(text(s.query), HealthTable.Cell(Format.latency(s.meanMs), s.meanMs), count(s.calls), HealthTable.Cell(total(s.totalMs), s.totalMs))
        })
    this is DBHealth.Engine && list == DataPlace.Listing.Tables -> {
        val mongo = engine == "mongo"
        // Only where a table has none is it worth a column.
        val keys = !mongo && objects.any { !it.hasPk }
        HealthTable.of(listOfNotNull((if (mongo) "Collection" else "Table") to false, (if (mongo) "Documents" else "Rows") to true, "Size" to true, "Indexes" to true, if (keys) "Primary key" to false else null), "Size", objects.map { o ->
            val id = "${o.schema}.${o.name}"
            // InnoDB only estimates how many there are.
            id to listOfNotNull(text(id), count(o.rows, if (mongo) "" else "~"), bytes(o.bytes), bytes(o.indexBytes), if (keys) HealthTable.Cell(if (o.hasPk) "yes" else "none", if (o.hasPk) 1.0 else 0.0) else null)
        })
    }
    this is DBHealth.Redis && list == DataPlace.Listing.Commands ->
        HealthTable.of(listOf("Command" to false, "Calls" to true, "Average" to true, "Total" to true), "Calls", info["commandstats"].orEmpty().toSortedMap().map { (key, line) ->
            val n = numbers(line)
            val each = n["usec_per_call"] ?: 0.0
            // INFO writes a command and its part as "config|get".
            val name = key.replace("cmdstat_", "").replace("|", " ").uppercase()
            val average = if (each < 1000) "${Format.short(maxOf(each, 0.1))} µs" else Format.latency(each / 1000)
            name to listOf(text(name), count((n["calls"] ?: 0.0).toLong()), HealthTable.Cell(average, each), HealthTable.Cell(total((n["usec"] ?: 0.0) / 1000), n["usec"] ?: 0.0))
        })
    else -> null
}
