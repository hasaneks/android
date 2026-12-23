package build.servera.core.logs

import build.servera.core.Format
import build.servera.core.instantOrNull
import build.servera.core.uuidOrNull
import java.time.Instant
import java.util.UUID
import kotlin.math.abs

/** A line as the installation keeps it. */
class LogRecord private constructor(
    val id: Long,
    /** The moment as it was given: the place of the line in the log is told by all of its digits. */
    val ts: String,
    val at: Instant, val service: UUID?, val serviceName: String, val deployment: String, val replica: String, val stream: String, val level: String, val message: String,
    val attributes: List<Pair<String, WrittenJSON>>,
) {
    override fun equals(other: Any?) = other is LogRecord && id == other.id
    override fun hashCode() = id.hashCode()

    /** The line's place in the log, for what comes before or after it. */
    fun cursor(step: Int = 0): String = "${ts}_${id + step}"

    /** Everything that is known about it, as JSON. `message`: all of what it says, when it goes on over other lines. */
    fun json(message: String = this.message, project: UUID? = null, environment: UUID? = null): WrittenJSON {
        val tags = listOfNotNull(
            project?.let { "project" to it.toString() }, environment?.let { "environment" to it.toString() }, service?.let { "service" to it.toString() },
            "serviceName" to serviceName, "deployment" to deployment, "replica" to replica, "stream" to stream,
        )
        return WrittenJSON.Object(
            WrittenJSON.of("timestamp" to ts, "message" to message, "severity" to level).fields +
                listOf("attributes" to WrittenJSON.Object(attributes), "tags" to WrittenJSON.of(*tags.toTypedArray())),
        )
    }

    /** As every log of the app shows it: without colour codes, and without what it only repeats. */
    val line: LogLine by lazy(LazyThreadSafetyMode.PUBLICATION) {
        val shown = attributes.filter { !(it.first in routine || toldByTime(it)) }.map { LogField(it.first, brief(it.second)) }
        var text = LogText.plain(message)
        // One space before a line is a habit of some programs, not a place in what came before it.
        text = if (text.startsWith("\n")) text.trimStart('\n') else if (text.startsWith(" ") && !text.startsWith("  ")) text.drop(1) else text
        text = LogText.withoutStamp(text.trimEnd(), at)
        // A JSON line without a message is its fields, which follow anyway.
        if (shown.isNotEmpty() && text.startsWith("{") && text.endsWith("}")) text = ""
        LogLine(
            id, at, text.replace("\t", "    "), level, fields = shown, cells = mapOf("service" to serviceName, "replica" to replicaName(replica)),
            // What a program prints and what it warns of arrive mixed: neither goes on from the other.
            place = replica.ifEmpty { service?.toString() }?.let { if (stream == "stderr") "$it stderr" else it },
        )
    }

    private fun toldByTime(field: Pair<String, WrittenJSON>): Boolean {
        if (field.first.lowercase().removePrefix("@") !in setOf("time", "timestamp", "ts", "datetime")) return false
        val n = field.second.double
        val written = if (n != null) Instant.ofEpochMilli((if (n < 1e11) n * 1000 else n).toLong()) else instantOrNull(field.second.string)
        return written != null && LogText.sameMoment(written, at)
    }

    /** One thing a line says, by name. `asked`: the search can ask for it, a field of the line itself, not one inside another. */
    data class Fact(val name: String, val value: String, val asked: Boolean)

    /** The fields, the ones inside others by their whole name ("err.message"), the ones nobody reads last. */
    val facts: List<Fact> get() {
        val out = ArrayList<Fact>()
        fun add(name: String, value: WrittenJSON, inside: Boolean) {
            if (value.fields.isNotEmpty()) return value.fields.forEach { add("$name.${it.first}", it.second, true) }
            val plain = when (value) { is WrittenJSON.Text -> value.value.isNotEmpty(); is WrittenJSON.Number, is WrittenJSON.Bool -> true; else -> false }
            out += Fact(name, value.plain, !inside && plain)
        }
        val (rarely, often) = attributes.partition { it.first in routine || toldByTime(it) }
        for ((name, value) in often + rarely) add(name, value, false)
        return out
    }

    companion object {
        /** Fields every line of a logger has and nobody reads: its process, its container, its format. */
        private val routine = setOf("pid", "hostname", "v")

        fun of(json: WrittenJSON): LogRecord? {
            val ts = json["ts"]?.string ?: return null
            fun text(name: String, without: String = "") = json[name]?.string ?: without
            return LogRecord(
                json["id"]?.long ?: return null, ts, instantOrNull(ts) ?: return null, uuidOrNull(json["serviceId"]?.string), text("service"), text("deploymentId"),
                text("replica"), text("stream", "stdout"), text("level", "info"), text("message"), json["attributes"]?.fields.orEmpty(),
            )
        }

        /** A replica as people count them: the first is #1. */
        fun replicaName(replica: String): String = replica.substringAfterLast("-").toIntOrNull()?.let { "#${it + 1}" } ?: replica

        /** A field's value beside a message: one short line; of a failure, what it says of itself. */
        private fun brief(value: WrittenJSON): String {
            var text = value.plain
            value["message"]?.string?.let { message ->
                val kind = listOfNotNull(value["type"]?.string, value["name"]?.string).firstOrNull { it.isNotEmpty() }
                text = if (kind != null) "$kind: $message" else message
            }
            text = text.take(400).split(spaces).filter { it.isNotEmpty() }.joinToString(" ")
            return if (text.length > 160) text.take(159) + "…" else text
        }
        private val spaces = Regex("""\s+""")
    }
}

/** Some lines, oldest first, and whether there are more. */
class LogPage(val lines: List<LogRecord> = emptyList(), val more: Boolean = false, /** The cursor of its first line. */ val oldest: String? = null) {
    companion object {
        fun read(text: String): LogPage {
            val json = WrittenJSON.read(text)
            val lines = json["entries"]?.array.orEmpty().mapNotNull(LogRecord::of)
            return LogPage(lines, json["hasMore"]?.bool ?: false, json["oldest"]?.string ?: lines.firstOrNull()?.cursor())
        }
    }
}

/** The fields of some lines. */
val List<LogRecord>.fieldNames: List<String> get() = flatMapTo(HashSet()) { l -> l.attributes.map { it.first } }.sorted()

/** The values a field, or a tag, has in some lines, the ones used last first. */
fun List<LogRecord>.valuesOf(name: String): List<String> {
    val seen = LinkedHashSet<String>()
    for (l in asReversed()) {
        if (seen.size >= 50) break
        val value = when (name) {
            "deployment" -> l.deployment
            "replica" -> l.replica
            "stream" -> l.stream
            else -> when (val v = l.attributes.firstOrNull { it.first == name }?.second) {
                is WrittenJSON.Text -> v.value.takeIf { it.length <= 200 }
                is WrittenJSON.Number, is WrittenJSON.Bool -> v.json
                else -> null
            }
        }
        if (!value.isNullOrEmpty()) seen += value
    }
    return seen.toList()
}

/** What every line of a log needs before it is shown. */
object LogText {
    private val codes = Regex("\u001B\\[[0-9;?]*[ -/]*[@-~]|\u001B\\][^\u0007\u001B]*(?:\u0007|\u001B\\\\)|\u001B[@-Z\\\\-_]")

    /** Without the colours a terminal would show, and without what moves its cursor. */
    fun plain(text: String): String = if (text.none { it == '\u001B' || it == '\r' }) text else text.replace(codes, "").replace("\r", "")

    /**
     * Whether a time a program wrote is the one the line has already: to the second or two it takes to arrive,
     * in any time zone, since most programs do not say which one they mean.
     */
    fun sameMoment(written: Instant, at: Instant): Boolean {
        val apart = abs(written.toEpochMilli() - at.toEpochMilli())
        if (apart > (14 * 3600 + 2) * 1000L) return false
        val off = apart % 900_000
        return off <= 2000 || 900_000 - off <= 2000
    }

    private val stamp = Regex("""\[?(\d{4})[-/](\d\d)[-/](\d\d)[T ](\d\d):(\d\d):(\d\d)(?:[.,](\d{1,9}))?\s*(?:Z|UTC|GMT|[+-]\d\d:?\d\d)?]?\s+""")

    /** The message without the time it begins with, when that says what the line's own time says. */
    fun withoutStamp(text: String, at: Instant): String {
        val first = text.firstOrNull() ?: return text
        if (first != '[' && first !in '0'..'9') return text
        val m = stamp.matchAt(text, 0) ?: return text
        val (y, mo, d, h, mi, s, part) = m.destructured
        val written = instantOrNull("$y-$mo-${d}T$h:$mi:$s${if (part.isEmpty()) "" else ".$part"}Z") ?: return text
        return if (sameMoment(written, at)) text.substring(m.range.last + 1).ifEmpty { text } else text
    }

    /** A moment to the thousandth of a second, as its line says it once open. */
    fun exact(at: Instant): String = "${Format.date(at)}, ${LogClock.text(at)}.${"%03d".format(at.nano / 1_000_000)}"
}
