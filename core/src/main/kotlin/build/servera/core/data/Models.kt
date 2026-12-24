package build.servera.core.data

import build.servera.core.Json
import build.servera.core.instantOrNull
import build.servera.core.servers.natural
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.decodeFromJsonElement
import kotlinx.serialization.json.jsonObject
import java.time.Instant

// The database browser's answers (ADR 0026, 0027, 0032), named as the OpenAPI document names them.

/** What a service can do as a database: GET /services/{id}, its `database`. */
@Serializable
data class DBSupport(
    /** What it speaks: postgres, mysql (MariaDB too), redis (Valkey too) or mongo. */
    val engine: String,
)

/** GET /services/{id}: only what the data pages need from it. */
@Serializable data class DBServiceInfo(val database: DBSupport? = null)

/** A table or view, or for MongoDB a collection: its schema is the database then. */
@Serializable
data class DBTable(val schema: String, val name: String, val kind: String = "table", val estimate: Long = 0, val bytes: Long = 0, val hasPk: Boolean = false) {
    val id: String get() = "$schema.$name"
    /** Rows can be added to any table; one without a primary key has no way to name the row to change. */
    val takesRows: Boolean get() = kind == "table" || kind == "partitioned"
}

@Serializable
data class DBColumn(
    val name: String, val type: String? = null, val nullable: Boolean? = null, val default: String? = null, val pk: Boolean? = null, val generated: Boolean? = null,
)

/** A page of a table: values as text, long ones cut. */
@Serializable
data class DBRowsPage(val columns: List<DBColumn>, val rows: List<List<String?>> = emptyList(), val cut: List<List<Int>>? = null, val total: Long = -1, val exact: Boolean = true) {
    /** PostgreSQL writes a boolean as t and f; true and false is what it reads, too. */
    val plain: DBRowsPage get() {
        val at = columns.indices.filter { columns[it].type?.startsWith("bool") == true }
        if (at.isEmpty()) return this
        return copy(rows = rows.map { row -> row.mapIndexed { i, value -> if (i !in at) value else when (value) { "t" -> "true"; "f" -> "false"; else -> value } } })
    }

    /** The columns of each row whose value was shortened. */
    val cuts: Map<Int, Set<Int>> get() = cuts(cut)
}

internal fun cuts(cut: List<List<Int>>?): Map<Int, Set<Int>> = cut.orEmpty().filter { it.size == 2 }.groupBy({ it[0] }, { it[1] }).mapValues { it.value.toSet() }

/** Of a refused write (409 row_changed), a row that somebody changed since it was read. */
@Serializable
data class DBChangedRow(
    /** Which of the changes that were sent. */
    val change: Int, val gone: Boolean? = null, val values: Map<String, String?>? = null,
)
@Serializable internal data class DBChangedRows(val rows: List<DBChangedRow> = emptyList())
@Serializable internal data class DBApplied(val applied: Int)

/** What a statement answered with. */
@Serializable
data class DBResultSet(
    val columns: List<String> = emptyList(), val rows: List<List<String?>> = emptyList(), val cut: List<List<Int>>? = null, val truncated: Boolean? = null, val status: String? = null,
)

// Redis

/** A key or value: its text, or what kind of bytes it holds. */
@Serializable data class DBRedisValue(val kind: String, val bytes: Long = 0, val text: String? = null, val mime: String? = null, /** A picture whole, to be shown. */ val base64: String? = null)

@Serializable
data class DBRedisKey(val key: DBRedisValue, val hex: String, val type: String, val ttl: Long = -1, val size: Long = 0, val preview: DBRedisValue? = null)

@Serializable data class DBRedisKeys(val cursor: String, val total: Long = 0, val keys: List<DBRedisKey> = emptyList())

@Serializable
data class DBRedisKeyDetail(
    val type: String, val ttl: Long = -1, val size: Long = 0, val memory: Long = -1, val partial: Boolean = false, val value: DBRedisValue? = null,
    val fields: List<List<DBRedisValue>>? = null, val items: List<DBRedisValue>? = null, val entries: List<Entry>? = null,
) {
    @Serializable data class Entry(val id: String, val fields: List<List<DBRedisValue>>? = null)
}

// Health

@Serializable
data class DBFinding(
    val level: String, val title: String, val detail: String? = null, val action: String? = null,
    /** Where it is mended or looked at: indexes, slow-log, or a pane of the service's settings. */
    val place: String? = null,
)

/** GET /services/{id}/database/health: one of three shapes, told apart by their fields. */
sealed interface DBHealth {
    val findings: List<DBFinding>?

    @Serializable
    data class Postgres(
        val databaseBytes: Long = 0, val tables: List<Table> = emptyList(), val unusedIndexes: List<Index>? = null, val statements: List<Statement>? = null,
        override val findings: List<DBFinding>? = null,
    ) : DBHealth

    @Serializable data class Redis(val info: Map<String, Map<String, String>> = emptyMap(), override val findings: List<DBFinding>? = null) : DBHealth

    /** MySQL, MariaDB and MongoDB: the server's numbers and its largest tables or collections. */
    @Serializable
    data class Engine(
        val engine: String, val sizeBytes: Long = 0, val numbers: List<Number> = emptyList(), val objects: List<Object> = emptyList(), override val findings: List<DBFinding>? = null,
    ) : DBHealth

    @Serializable data class Statement(val query: String, val calls: Long = 0, val totalMs: Double = 0.0, val meanMs: Double = 0.0)
    @Serializable
    data class Table(val schema: String, val name: String, val rows: Long = 0, val dead: Long = 0, val dataBytes: Long = 0, val indexBytes: Long = 0, val lastVacuum: String? = null)
    @Serializable
    data class Index(val schema: String, val name: String, val table: String, val bytes: Long = 0) {
        val tableName: String get() = "$schema.$table".withoutPublic
        /** The statement that takes it away without holding up whoever reads or writes the table. */
        val drop: String get() = "drop index concurrently ${quoted(schema)}.${quoted(name)}"
        private fun quoted(name: String) = "\"${name.replace("\"", "\"\"")}\""
    }
    @Serializable data class Number(val label: String, val value: String, val hint: String? = null)
    @Serializable data class Object(val schema: String, val name: String, val rows: Long = 0, val bytes: Long = 0, val indexBytes: Long = 0, val hasPk: Boolean = false)

    companion object {
        fun read(text: String): DBHealth {
            val json: JsonObject = Json.api.parseToJsonElement(text).jsonObject
            return when {
                "cache" in json -> Json.api.decodeFromJsonElement<Postgres>(json)
                "info" in json -> Json.api.decodeFromJsonElement<Redis>(json)
                else -> Json.api.decodeFromJsonElement<Engine>(json)
            }
        }
    }
}

/** What an action did, and whether it waits for a deploy. */
@Serializable data class DBActionResult(val pendingDeploy: Boolean = false, val message: String = "")

/** A time a database wrote as text, with a space or a T between the day and the hour. */
internal fun databaseTime(text: String?): Instant? = text?.takeIf { it.isNotEmpty() }?.let { instantOrNull(it.replaceFirst(' ', 'T')) }

/** A table's name as people say it: "orders" for "public.orders". */
val String.withoutPublic: String get() = removePrefix("public.")

/** As people order names; a MongoDB lists its collections in no order. */
fun List<DBTable>.byName(): List<DBTable> = sortedWith { a, b -> natural(a.name, b.name) }

/** The table a first visit opens: not a tool's own, which begin with an underscore and come first. */
fun firstTable(tables: List<DBTable>?): DBTable? = tables?.firstOrNull { !it.name.startsWith("_") } ?: tables?.firstOrNull()

/** What a template's database speaks, so that its page need not wait to be told. */
fun engineOf(template: String?): String? {
    val name = template?.lowercase() ?: return null
    return when {
        name.startsWith("postgres") -> "postgres"
        name.startsWith("mysql") || name.startsWith("mariadb") -> "mysql"
        name.startsWith("redis") || name.startsWith("valkey") -> "redis"
        name.startsWith("mongo") -> "mongo"
        else -> null
    }
}

/** The three views of a database's data, and what an address calls them. */
enum class DataPlace(val raw: String, val label: String) {
    Browse("browse", "Browse"), Query("query", "Query"), Health("health", "Health");

    /** The lists that open out of Health. */
    enum class Listing(val raw: String, val label: String) {
        Tables("tables", "Tables"), Queries("queries", "Slowest Queries"), Commands("commands", "Commands"), Indexes("indexes", "Unused Indexes");
        companion object { fun of(raw: String?): Listing? = entries.firstOrNull { it.raw == raw } }
    }

    companion object {
        const val NEW_DOCUMENT = "new:"
        fun of(raw: String?): DataPlace? = entries.firstOrNull { it.raw == raw }

        /** What a phone's bar calls the thing that is open. */
        fun title(open: String, section: String?, template: String?): String = when {
            section == Health.raw -> Listing.of(open)?.label ?: open
            open.startsWith(NEW_DOCUMENT) -> "New Document"
            engineOf(template) != "redis" && '.' in open -> open.substringAfter('.')
            else -> open
        }
    }
}
