package build.servera.core.data

import build.servera.core.APIClient
import build.servera.core.APIError
import build.servera.core.Answer
import build.servera.core.Json
import kotlinx.serialization.SerializationException
import kotlinx.serialization.Serializable
import kotlinx.serialization.builtins.ListSerializer
import java.util.UUID

/** Everything one database is asked, and told to change. */
class DataCalls(private val client: APIClient, service: UUID, private val environment: Map<String, String>) {
    private val path = "/services/$service"

    private suspend fun ask(what: String, query: Map<String, String> = emptyMap()): Answer = client.ask("GET", "$path/$what", environment + query)
    private suspend inline fun <reified T> get(what: String, query: Map<String, String> = emptyMap()): T = client.get("$path/$what", environment + query)
    private suspend fun post(what: String, body: String): Answer = client.ask("POST", "$path/$what", environment, body)

    /** What the service can do as a database; null when it is none that can be browsed. */
    suspend fun support(): DBSupport? = client.get<DBServiceInfo>(path).database

    // Tables

    suspend fun tables(): List<DBTable> = get("database/tables")

    /** A page of a table's rows. Only the first one counts them all. */
    suspend fun rows(table: String, page: Int, sort: DataSort?, filters: List<DBFilter>): DBRowsPage =
        get<DBRowsPage>("database/rows", ordered(table, "${page * PAGE}", "$PAGE", sort, filters) + if (page > 0) mapOf("count" to "false") else emptyMap()).plain

    private fun ordered(table: String, offset: String, limit: String, sort: DataSort?, filters: List<DBFilter>): Map<String, String> = buildMap {
        put("table", table)
        put("offset", offset)
        put("limit", limit)
        if (sort != null) { put("sort", sort.column); if (sort.desc) put("desc", "true") }
        if (filters.isNotEmpty()) put("filters", written(filters))
    }
    private fun written(filters: List<DBFilter>) = Json.api.encodeToString(ListSerializer(DBFilter.serializer()), filters)

    /**
     * One row with the values the page shortened, read whole. Without a key it is read again by its place,
     * where another one may stand by now: then nothing is returned.
     */
    suspend fun whole(table: String, stored: List<String?>, key: RowKey?, place: Int, sort: DataSort?, filters: List<DBFilter>): List<String?>? {
        val which = if (key != null) mapOf("table" to table, "limit" to "1", "filters" to written(key.columns.zip(key.values) { c, v -> DBFilter(c, "eq", v) })) else ordered(table, "$place", "1", sort, filters)
        val cells = get<DBRowsPage>("database/rows", which + mapOf("full" to "true", "count" to "false")).plain.rows.firstOrNull() ?: return null
        return cells.takeIf { it.size == stored.size && stored.zip(it).all { (short, long) -> short == long || short != null && long?.startsWith(short) == true } }
    }

    /** Refused because somebody changed the same rows since they were read. */
    class Meanwhile(val table: String, val met: List<TableEdits.Met>, val error: APIError) : Exception(error)

    /** Writes the changes to one table: all of them, or none. Answers how many there were. */
    suspend fun apply(table: String, held: TableEdits): Int {
        val sent = held.changes
        try {
            return client.decode(DBApplied.serializer(), post("database/rows", RowChange.body(table, sent).toString())).applied
        } catch (e: APIError) {
            if (e.code != "row_changed") throw e
            val rows = try { e.body?.let { Json.api.decodeFromString(DBChangedRows.serializer(), it).rows } } catch (_: SerializationException) { null }
            throw Meanwhile(table, held.met(rows.orEmpty(), sent), e)
        }
    }

    // Query

    @Serializable private data class Ask(val query: String, val write: Boolean, val database: String? = null)

    /** Runs a statement, and gives the answer as it came. `write`: it may change something. */
    suspend fun query(text: String, write: Boolean, database: String? = null): String = post("database/query", Json.api.encodeToString(Ask.serializer(), Ask(text, write, database))).text

    suspend fun catalog(engine: String?): DataCatalog? = DataCatalog.query(engine)?.let { DataCatalog(Json.api.decodeFromString(DBResultSet.serializer(), query(it, write = false)).rows) }
    suspend fun databases(): List<String> = get("database/databases")

    // Documents

    class Documents(val docs: List<DBJSON>, val total: Long, val exact: Boolean)
    suspend fun documents(collection: String, skip: Int, filter: String, sort: String): Documents {
        val page = DBJSON.parse(ask("database/documents", buildMap {
            put("table", collection)
            put("skip", "$skip")
            put("limit", "$DOCUMENTS")
            if (filter.isNotEmpty()) put("filter", filter)
            if (sort.isNotEmpty()) put("sort", sort)
        }).text)
        return Documents(page["documents"]?.array.orEmpty(), page["total"]?.number?.toLong() ?: -1, page["exact"]?.bool ?: true)
    }

    /** A document over the limit, whole. */
    suspend fun document(collection: String, id: String): DBJSON = DBJSON.parse(ask("database/document", mapOf("table" to collection, "id" to id)).text).let { it["document"] ?: it }

    @Serializable private data class DocumentWrite(val table: String, val op: String, val id: String? = null, val document: String? = null)
    private suspend fun write(write: DocumentWrite) { post("database/documents", Json.api.encodeToString(DocumentWrite.serializer(), write)) }
    /** `id` and `document` are JSON, as text. */
    suspend fun replace(collection: String, id: String, document: String) = write(DocumentWrite(collection, "replace", id, document))
    suspend fun insert(collection: String, document: String) = write(DocumentWrite(collection, "insert", document = document))
    suspend fun delete(collection: String, id: String) = write(DocumentWrite(collection, "delete", id))

    // Keys

    suspend fun keys(pattern: String, cursor: String): DBRedisKeys = get("database/keys", mapOf("pattern" to pattern, "cursor" to cursor, "limit" to "$KEYS"))
    suspend fun key(hex: String): DBRedisKeyDetail = get("database/key", mapOf("key" to hex))

    suspend fun write(write: KeyWrite) {
        try { post("database/key", Json.api.encodeToString(KeyWrite.serializer(), write)) } catch (e: APIError) {
            // An older installation changes strings only.
            if (write.type == null || e.said?.contains("unknown field") != true) throw e
            throw APIError(e.status, "Update Servera to change what a ${keyWord(write.type)} holds.")
        }
    }

    // Health

    suspend fun health(): DBHealth = DBHealth.read(ask("database/health").text)
    @Serializable private data class Act(val action: String, val table: String? = null)
    suspend fun act(action: String, table: String? = null): DBActionResult =
        client.decode(DBActionResult.serializer(), post("database/actions", Json.api.encodeToString(Act.serializer(), Act(action, table))))
    @Serializable private data class BackUp(val kind: String)
    suspend fun backUp() { post("backups", Json.api.encodeToString(BackUp.serializer(), BackUp("logical"))) }

    companion object {
        /** The rows, documents and keys that are read at once. */
        const val PAGE = 100
        const val DOCUMENTS = 30
        const val KEYS = 300
        /** The server takes this many changes in one transaction. */
        const val MOST = 500
    }
}
