package build.servera.core.health

import build.servera.core.APIClient
import build.servera.core.Format
import build.servera.core.Id
import build.servera.core.JSONValue
import build.servera.core.Time
import build.servera.core.attempt
import build.servera.core.logs.LogLayout
import build.servera.core.logs.LogLine
import build.servera.core.logs.LogPage
import build.servera.core.logs.LogRecord
import build.servera.core.uuidOrNull
import kotlinx.coroutines.async
import kotlinx.coroutines.coroutineScope
import kotlinx.serialization.Serializable
import java.time.Instant
import java.util.UUID
import kotlin.math.floor

/** Something Health asks the server for. */
sealed interface HealthAsk {
    data class Series(val metric: HealthMetric, val services: List<String>) : HealthAsk
    data object Usage : HealthAsk
    data class Lines(val search: String, val services: List<String>) : HealthAsk
    data class Requests(val status: String, val services: List<String>) : HealthAsk

    companion object {
        fun of(block: HealthBlock): HealthAsk {
            block.metric?.let { return Series(it, block.services) }
            return when (block.kind) {
                HealthBlock.LINES -> Lines(block.search, block.services)
                HealthBlock.ASKED -> Requests(block.status, block.services)
                else -> Usage
            }
        }
    }
}

sealed interface HealthAnswer {
    @Serializable
    data class Series(val times: List<Time>? = null, val step: String? = null, val series: List<Line>? = null, val warnings: List<String>? = null) : HealthAnswer {
        @Serializable data class Line(val id: String, val name: String, val values: List<Double?>? = null)
    }

    @Serializable
    data class Usage(
        val cpu: Double, val memoryBytes: Double, val diskBytes: Double, val egressBytes: Double, val requests: Double, val errors: Double,
        val running: Int, val services: Int,
    ) : HealthAnswer

    data class Lines(val records: List<LogRecord>) : HealthAnswer
    data class Requests(val entries: List<Request>) : HealthAnswer

    @Serializable
    data class Request(val ts: Time, val method: String, val host: String, val path: String, val status: Int, val durationMs: Double, val service: String, val serviceId: Id)
}

/** What went wrong in the range, and what could not be told of it. */
data class HealthTrouble(
    val failures: List<HealthFailure> = emptyList(),
    /** Servers that did not answer, by name. */
    val silent: List<String> = emptyList(),
    /** Some of what went wrong could not be read, so having nothing here says nothing. */
    val unread: Boolean = false,
) { val isWrong: Boolean get() = unread || failures.isNotEmpty() || silent.isNotEmpty() }

/** Health's questions to the server, for one environment of a project. */
class HealthReads(private val client: APIClient, project: UUID, private val environment: Map<String, String>) {
    private val path = "/projects/$project"

    companion object {
        /** As many lines as stand in the height of a chart. */
        const val LINES = 9
        private const val PAGE = 100
    }

    private fun query(hours: Int, services: List<String>, more: Map<String, String> = emptyMap()) =
        environment + more + ("since" to "${hours}h") + if (services.isEmpty()) emptyMap() else mapOf("services" to services.joinToString(","))

    suspend fun answer(ask: HealthAsk, hours: Int): HealthAnswer = when (ask) {
        is HealthAsk.Series -> series(ask.metric, hours, ask.services)
        HealthAsk.Usage -> client.get<HealthAnswer.Usage>("$path/observability/usage", query(hours, emptyList()))
        is HealthAsk.Lines -> HealthAnswer.Lines(written(ask.search, hours, ask.services, LINES))
        is HealthAsk.Requests -> {
            @Serializable class Page(val entries: List<HealthAnswer.Request>? = null)
            val status = if (ask.status.isEmpty()) emptyMap() else mapOf("status" to ask.status)
            HealthAnswer.Requests(client.get<Page>("$path/observability/http-logs", query(hours, ask.services, mapOf("limit" to "$LINES") + status)).entries.orEmpty().reversed())
        }
    }

    private suspend fun series(metric: HealthMetric, hours: Int, services: List<String> = emptyList()): HealthAnswer.Series =
        client.get("$path/observability", query(hours, services, mapOf("metric" to metric.raw)))

    private suspend fun written(search: String, hours: Int, services: List<String>, limit: Int): List<LogRecord> {
        val of = if (services.isEmpty()) emptyMap() else mapOf("services" to services.joinToString(","))
        return LogPage.read(client.raw("$path/logs", environment + mapOf("q" to search, "from" to "${hours}h", "limit" to "$limit") + of).text).lines
    }

    // What trouble is told from, each with the range it is of: it stays when a later answer is missing.
    private var written: Pair<Int, List<HealthFailure>>? = null
    private var counted: Triple<Int, HealthAnswer.Series, HealthAnswer.Series>? = null

    suspend fun trouble(hours: Int, services: List<UUID>, domains: Boolean): HealthTrouble = coroutineScope {
        val lines = async { failedLines(hours, services) }
        if (domains) {
            val asked = async { attempt { series(HealthMetric.Requests, hours) } }
            val failed = async { attempt { series(HealthMetric.Errors, hours) } }
            val requests = asked.await()
            val errors = failed.await()
            if (requests != null && errors != null) counted = Triple(hours, requests, errors)
        }
        lines.await()?.let { written = hours to it }
        // What was read for another range says nothing about this one.
        if (written?.first != hours) written = null
        if (!domains || counted?.first != hours) counted = null
        val known = counted
        HealthTrouble(
            HealthFailure.together(known?.let { HealthFailure.requests(it.second, it.third) }.orEmpty() + written?.second.orEmpty()),
            (known?.second?.warnings.orEmpty() + known?.third?.warnings.orEmpty()).map { it.substringBefore(":").trim() }.filter { it.isNotEmpty() }.distinct().sorted(),
            written == null || domains && known == null,
        )
    }

    /**
     * The newest errors of every service. One that writes a page of them would hide the others, so they are asked
     * again without it; how many there are in all is then counted by the server.
     */
    private suspend fun failedLines(hours: Int, services: List<UUID>): List<HealthFailure>? {
        val search = "@level:error"
        val lines = ArrayList<LogRecord>()
        val crowded = LinkedHashSet<UUID>()
        var rest = emptyList<UUID>()
        repeat(5) {
            val page = attempt { written(search, hours, rest.map { "$it" }, PAGE) } ?: return if (lines.isEmpty()) null else HealthFailure.lines(lines, emptyMap())
            lines += page
            if (page.size < PAGE) return HealthFailure.lines(lines, totals(crowded, search, hours))
            crowded += page.mapNotNull { it.service }
            rest = services.filter { it !in crowded }
            if (rest.isEmpty()) return HealthFailure.lines(lines, totals(crowded, search, hours))
        }
        return HealthFailure.lines(lines, totals(crowded, search, hours))
    }

    private suspend fun totals(services: Set<UUID>, search: String, hours: Int): Map<UUID, Int> {
        @Serializable class Bucket(val error: Int? = null)
        @Serializable class Counted(val buckets: List<Bucket>? = null)
        return services.mapNotNull { id ->
            attempt { client.get<Counted>("$path/logs/histogram", environment + mapOf("q" to search, "from" to "${hours}h", "steps" to "10", "services" to "$id")) }
                ?.let { id to it.buckets.orEmpty().sumOf { b -> b.error ?: 0 } }
        }.toMap()
    }

    // What someone arranged, saved for the environment.

    @Serializable private class Document(val blocks: List<Map<String, JSONValue>>? = null)

    suspend fun board(): List<HealthBlock> = client.get<Document>("$path/dashboard", environment).blocks.orEmpty().map(::HealthBlock)
    suspend fun save(blocks: List<HealthBlock>) = client.send("PUT", "$path/dashboard", Document(blocks.map { it.raw }), environment)
}

/** What went wrong in a service in the span Health shows. */
data class HealthFailure(
    val service: UUID, val name: String,
    /** How many of its requests failed: "38 of 1,240 requests failed". */
    val requests: String? = null,
    /** What the newest error it wrote says. */
    val words: String? = null,
    /** How many errors it wrote, when it was more than one. */
    val errors: String? = null,
    /** The last time something went wrong. */
    val at: Instant,
) {
    companion object {
        /** Each service once, with all that went wrong in it, the newest first. */
        fun together(all: List<HealthFailure>): List<HealthFailure> = all.groupBy { it.service }.values.map { own ->
            own.reduce { one, f -> one.copy(requests = one.requests ?: f.requests, words = one.words ?: f.words, errors = one.errors ?: f.errors, at = maxOf(one.at, f.at)) }
        }.sortedByDescending { it.at }

        /** What each service failed to answer, out of its requests and the share of them that failed. */
        fun requests(requests: HealthAnswer.Series, errors: HealthAnswer.Series): List<HealthFailure> = errors.series.orEmpty().mapNotNull { s ->
            val id = uuidOrNull(s.id) ?: return@mapNotNull null
            val asked = requests.series?.firstOrNull { it.id == s.id }?.values.orEmpty()
            // The two were asked for at once but not as one, so a step can be missing in one of them.
            val by = requests.times.orEmpty().zip(asked) { at, n -> at to (n ?: 0.0) }.toMap()
            var failed = 0.0
            var last: Instant? = null
            for ((at, share) in errors.times.orEmpty().zip(s.values.orEmpty())) {
                if (share == null || share <= 0) continue
                failed += maxOf(1.0, floor((by[at] ?: 0.0) * share / 100 + 0.5))
                last = at
            }
            if (last == null) return@mapNotNull null
            val all = maxOf(failed, by.values.sum())
            val words = if (failed == all) (if (all == 1.0) "The only request failed" else "All ${Format.count(all.toLong())} requests failed")
            else "${Format.count(failed.toLong())} of ${Format.count(all.toLong())} requests failed"
            HealthFailure(id, s.name, requests = words, at = last)
        }

        /** The errors services wrote, one entry each with the newest one's words. `total` knows better than the lines where there are more. */
        fun lines(lines: List<LogRecord>, total: Map<UUID, Int>): List<HealthFailure> = lines.filter { it.service != null }.groupBy { it.service!! }.map { (id, own) ->
            val newest = own.maxBy { it.at }
            val n = maxOf(own.size, total[id] ?: 0)
            // Without the sign some frameworks put before an error.
            val first = newest.line.text.lineSequence().map { line -> line.dropWhile { !it.isLetterOrDigit() && !isPunctuation(it) }.trim() }.firstOrNull { it.isNotEmpty() }
            val words = first ?: newest.line.fields.joinToString("  ") { "${it.name}=${it.value}" }
            HealthFailure(id, newest.serviceName, words = words.ifEmpty { "An error without words" }, errors = if (n > 1) Format.plural(n, "error") else null, at = newest.at)
        }

        private fun isPunctuation(c: Char) = c.category in setOf(
            CharCategory.CONNECTOR_PUNCTUATION, CharCategory.DASH_PUNCTUATION, CharCategory.START_PUNCTUATION, CharCategory.END_PUNCTUATION,
            CharCategory.INITIAL_QUOTE_PUNCTUATION, CharCategory.FINAL_QUOTE_PUNCTUATION, CharCategory.OTHER_PUNCTUATION,
        )
    }
}

/** Which rows of a log's end are errors: a frame of a stack trace shares the red of what it goes on from. */
fun failing(lines: List<LogLine>): List<Boolean> {
    var mark: LogLayout.Mark? = null
    var last: LogLine? = null
    val own = HashMap<String, Pair<LogLine, LogLayout.Mark>>()
    return lines.map { line ->
        val now = LogLayout.mark(line, last, mark, line.place?.let(own::get))
        mark = now
        last = line
        line.place?.let { own[it] = line to now }
        now.fails
    }
}
