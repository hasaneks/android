package build.servera.core.logs

import build.servera.core.APIClient
import build.servera.core.APIError
import build.servera.core.Time
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import kotlinx.serialization.Serializable
import java.time.Instant
import java.util.UUID

/** Where lines come from: a project's environment, or one of its services. */
data class LogSource(val client: APIClient, val project: UUID, val environment: Map<String, String>, val service: UUID? = null) {
    private val path get() = "/projects/$project/logs"

    private fun query(q: String, span: LogSpan, more: Map<String, String>) = buildMap {
        putAll(environment)
        putAll(more)
        if (q.isNotEmpty()) put("q", q)
        put("from", span.from)
        span.until?.let { put("until", it) }
        service?.let { put("services", it.toString()) }
    }

    private suspend fun read(path: String, query: Map<String, String>): LogPage {
        val answer = client.raw(path, query)
        return withContext(Dispatchers.Default) {
            // Its lines are read here too: a page of them is work the screen would feel.
            try { LogPage.read(answer.text).also { page -> page.lines.forEach { it.line } } } catch (_: WrittenJSON.Unreadable) { throw tooFarApart(answer.status) }
        }
    }

    suspend fun page(q: String, span: LogSpan, before: String? = null, after: String? = null, limit: Int = 300): LogPage =
        read(path, query(q, span, buildMap { put("limit", limit.toString()); before?.let { put("before", it) }; after?.let { put("after", it) } }))

    /** A line and the `n` its service wrote before and after it; nothing once it is no longer kept. */
    suspend fun around(line: Long, n: Int): List<LogRecord>? =
        try { read("$path/$line/context", environment + ("n" to n.toString())).lines } catch (e: APIError) { if (e.status == 404) null else throw e }

    data class Bar(val at: Instant, val total: Int, val errors: Int)

    suspend fun bars(q: String, span: LogSpan, steps: Int): List<Bar> {
        @Serializable class Bucket(val ts: Time, val error: Int? = null, val warn: Int? = null, val info: Int? = null, val debug: Int? = null)
        @Serializable class Buckets(val buckets: List<Bucket>? = null)
        return client.get<Buckets>("$path/histogram", query(q, span, mapOf("steps" to steps.toString()))).buckets.orEmpty()
            .map { Bar(it.ts, listOf(it.error, it.warn, it.info, it.debug).sumOf { n -> n ?: 0 }, it.error ?: 0) }
    }

    suspend fun fields(): List<String> {
        @Serializable class Attributes(val attributes: List<String>? = null)
        return client.get<Attributes>("$path/attributes", environment).attributes.orEmpty()
    }
}

internal fun tooFarApart(status: Int) = APIError(status, "This app and the installation are too far apart in version. Update the older one.")

/** What is pointed at in the map of a log's lines. */
object LogBars {
    /** How long one bar covers, in seconds. */
    fun step(bars: List<LogSource.Bar>): Double = if (bars.size > 1) (bars[1].at.toEpochMilli() - bars[0].at.toEpochMilli()) / 1000.0 else 60.0

    /** The bar at a part of the width, from 0 to 1. */
    fun index(part: Float, count: Int): Int? = if (count == 0) null else (part * count).toInt().coerceIn(0, count - 1)

    /** The time some bars cover. */
    fun span(bars: List<LogSource.Bar>, range: IntRange): LogSpan = LogSpan(bars[range.first].at, bars[range.last].at.plusMillis((step(bars) * 1000).toLong()))

    /** What a press or a drag over some bars leads to: not into one that is empty. */
    fun picked(bars: List<LogSource.Bar>, range: IntRange): LogSpan? = if (range.first != range.last || bars[range.first].total > 0) span(bars, range) else null
}
