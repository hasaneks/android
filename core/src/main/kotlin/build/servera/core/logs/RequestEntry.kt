package build.servera.core.logs

import build.servera.core.Format
import build.servera.core.instantOrNull
import java.time.Instant

/** One request a service was asked, as the edge remembers it. */
class RequestEntry private constructor(/** As the edge told it. */ val json: WrittenJSON, val at: Instant, val status: Int) {
    private fun text(name: String) = json[name]?.string
    val method = text("method").orEmpty()
    val host = text("host").orEmpty()
    val path = text("path").orEmpty()
    val durationMs = json["durationMs"]?.double ?: 0.0
    val bytes = json["bytes"]?.double
    private val clientIp = text("clientIp")
    private val userAgent = text("userAgent")
    private val requestId = text("requestId")
    private val node = text("node")

    /**
     * The edge gives a request no number of its own: one is told from another by all that is known about it, in
     * the dashboard's order, so that an address means the same one there.
     */
    private val print get() = listOf("ts", "node", "method", "host", "path", "status", "durationMs", "clientIp")
        .joinToString(" ") { name -> json[name]?.takeIf { it != WrittenJSON.Null }?.plain.orEmpty() }

    /** One thing known about it, and the word that finds others like it where there is one. */
    data class Fact(val name: String, val value: String, val like: String?)

    val facts: List<Fact> get() {
        fun quoted(v: String) = if (v.any { it.isWhitespace() }) "\"$v\"" else v
        fun given(name: String, value: String?, like: ((String) -> String)? = null) = value?.takeIf { it.isNotEmpty() }?.let { Fact(name, it, like?.invoke(it)) }
        return listOfNotNull(
            Fact("Status", status.toString(), status.toString()), Fact("Duration", Format.latency(durationMs), null), Fact("Size", Format.bytes(bytes), null), Fact("Domain", host, host),
            given("IP", clientIp) { it }, given("User agent", userAgent, ::quoted), given("Protocol", text("proto")), given("Request ID", requestId) { it }, given("Server", node, ::quoted),
        )
    }

    /** Entries with their keys, newest first, and how many servers did not answer. */
    class Page(val entries: List<Pair<String, RequestEntry>>, val silent: Int)

    companion object {
        fun of(json: WrittenJSON): RequestEntry? = RequestEntry(json, instantOrNull(json["ts"]?.string) ?: return null, json["status"]?.long?.toInt() ?: return null)

        fun read(text: String, status: Int = 200): Page {
            val json = try { WrittenJSON.read(text) } catch (_: WrittenJSON.Unreadable) { throw tooFarApart(status) }
            val times = HashMap<String, Int>()
            val entries = json["entries"]?.array.orEmpty().mapNotNull(::of).map { entry ->
                val print = entry.print
                val n = times[print] ?: 0
                times[print] = n + 1
                short(if (n > 0) "$print $n" else print) to entry
            }
            return Page(entries, json["warnings"]?.array?.size ?: 0)
        }

        /** A text as a few letters (cyrb53), as the dashboard makes them. */
        fun short(text: String): String {
            var a = 0xDEADBEEFu
            var b = 0x41C6CE57u
            for (c in text) {
                a = (a xor c.code.toUInt()) * 2_654_435_761u
                b = (b xor c.code.toUInt()) * 1_597_334_677u
            }
            a = ((a xor (a shr 16)) * 2_246_822_507u) xor ((b xor (b shr 13)) * 3_266_489_909u)
            b = ((b xor (b shr 16)) * 2_246_822_507u) xor ((a xor (a shr 13)) * 3_266_489_909u)
            return (((b and 0x1FFFFFu).toULong() shl 32) + a.toULong()).toString(36)
        }

        private val kinds = Regex("[1-5]xx")
        private val codes = Regex("""[1-5]\d\d""")
        /**
         * Whether a request fits a search: every word of it stands in the method, address, status, person or
         * program. 5xx is a class of statuses, and a word after - must not be there.
         */
        fun matcher(q: String): (RequestEntry) -> Boolean {
            val tests = LogQuery.tokens(q).map { t ->
                val not = t.length > 1 && t.startsWith("-")
                val word = (if (not) t.drop(1) else t).replace("\"", "").lowercase()
                val kind = if (kinds.matches(word)) word[0].digitToInt() else null
                val status = if (codes.matches(word)) word.toInt() else null
                fun(r: RequestEntry): Boolean {
                    val fits = if (kind != null) r.status / 100 == kind
                    else r.status == status || listOf(r.method, r.host + r.path, r.clientIp, r.userAgent, r.requestId, r.node).any { it?.lowercase()?.contains(word) == true }
                    return fits != not
                }
            }
            return { r -> tests.all { it(r) } }
        }

        /** What a search marks in the lines; a class of statuses stands in none of them. */
        fun words(q: String): List<String> = LogQuery.words(q).filter { !kinds.matches(it.lowercase()) }
    }
}
