package build.servera.core.logs

import java.time.Instant
import java.time.ZoneId
import kotlin.math.abs

/** One line of a log, as a list shows it. */
class LogLine(
    val id: Long,
    val at: Instant,
    val text: String,
    /** `error` marks the line; everything else is plain. */
    val level: String? = null,
    /** The service or the replica that wrote it, where lines of several stand together. */
    val source: String? = null,
    /** The fields of a structured line, after its message. */
    val fields: List<LogField> = emptyList(),
    /** What stands between the time and the message, by the column it belongs to. */
    val cells: Map<String, String> = emptyMap(),
    /** Where it was written. Lines of one place can belong together; one without a place stands alone. */
    val place: String? = null,
    /** Said by Servera, not by the program. */
    val aside: Boolean = false,
    /** Printed under a line that says more: in a build, what each command wrote. */
    val under: Boolean = false,
) {
    val fails: Boolean get() = level == "error"

    // Told apart by their number: what a line says never changes, and there are thousands of them.
    override fun equals(other: Any?) = other is LogLine && id == other.id && at == other.at
    override fun hashCode() = id.hashCode()

    fun with(cells: Map<String, String>) = LogLine(id, at, text, level, source, fields, cells, place, aside, under)

    /**
     * Whether it goes on from the line its place wrote before it: a program wrote both in one breath, a stack
     * trace or something printed, and they are read as one message.
     */
    fun goesOn(from: LogLine): Boolean = place != null && place == from.place && isNear(from) && (continues || continues(from.text))

    internal fun isNear(other: LogLine) = abs(at.toEpochMilli() - other.at.toEpochMilli()) < 1000

    /**
     * Whether it begins as a line does that goes on from any before it: blank, set in, closing what was opened,
     * or a step of a stack trace. Thousands of lines are asked, so most are told by a letter.
     */
    private val continues: Boolean
        get() = when (text.firstOrNull() ?: return true) {
            '\t' -> true
            ' ' -> text.startsWith("  ") || text.all { it == ' ' }
            '}', ']', ')' -> closing.matches(text)
            'a' -> text.startsWith("at ")
            'C' -> cause.matchesAt(text, 0)
            '.' -> more.matchesAt(text, 0)
            'g' -> goroutine.matchesAt(text, 0)
            'c' -> text.startsWith("created by ")
            'S' -> text == "Stack trace:"
            '#' -> step.matchesAt(text, 0)
            'D' -> text.startsWith("During handling of the above ")
            'T' -> text.startsWith("The above exception ")
            else -> false
        }

    /** The same for one that goes on only from a certain other: a call in Go after the place of the one before it, what Python raised after where. */
    private fun continues(last: String): Boolean {
        if (text.endsWith(')') && (last.startsWith("goroutine ") || (last.startsWith("    ") && goPlace.containsMatchIn(last))) && goCall.matches(text)) return true
        return last.startsWith("  ") && setIn.matchesAt(last, 0) && raised.matchesAt(text, 0)
    }

    private companion object {
        val closing = Regex("""[}\])]+[;,]?""")
        val cause = Regex("""Caused by\b""")
        val more = Regex("""\.{3} \d+ more""")
        val goroutine = Regex("""goroutine \d+ \[""")
        val step = Regex("""#\d+ (?:\S+\(\d+\)|\{main\})""")
        val goPlace = Regex("""\.(?:go|s):\d""")
        val goCall = Regex("""[\w./-]+\.\S+\(.*\)""")
        val setIn = Regex("""[ ]{2,}(?! |at )""")
        val raised = Regex("""(?:[a-z_]\w*(?:\.\w+)+|\w*(?:Error|Exception|Exit|Interrupt|Timeout|Warning))(?:: |:?$)""")
    }
}

data class LogField(val name: String, val value: String)

/** A short word that stands at the same place in every line. With `end` its words end at the same place, as numbers do. */
data class LogColumn(val id: String, val letters: Int, val end: Boolean = false)

/** Lines in the order they were written, and the messages they make: others may have written between two lines of one. */
class LogMessages(private val count: Int, private val line: (Int) -> LogLine) {
    constructor(lines: List<LogLine>) : this(lines.size, lines::get)

    /** The nearest line of the same place, a step at a time back or on, and no further than what is said in one breath. */
    private fun neighbour(at: Int, step: Int): Int? {
        val own = line(at)
        if (own.place == null) return null
        var i = at + step
        while (i in 0 until count) {
            val other = line(i)
            if (!other.isNear(own)) return null
            if (other.place == own.place) return i
            i += step
        }
        return null
    }

    /** Whether a message begins with a line, rather than goes on with it. */
    fun begins(at: Int): Boolean = neighbour(at, -1)?.let { !line(at).goesOn(line(it)) } ?: true

    /** Every line of the message that a line is part of, in order. */
    fun message(at: Int): List<Int> {
        val all = ArrayDeque(listOf(at))
        while (!begins(all.first())) all.addFirst(neighbour(all.first(), -1) ?: break)
        while (true) { val next = neighbour(all.last(), 1) ?: break; if (begins(next)) break; all.addLast(next) }
        return all
    }

    /** The lines that messages begin with: one stands for all of its message. */
    val firsts: List<LogLine> get() = (0 until count).filter(::begins).map(line)
}

/** The clock of a line, "17:21:54": thousands of them are written while a list scrolls. */
object LogClock {
    fun text(date: Instant): String {
        val day = Math.floorMod(date.epochSecond + ZoneId.systemDefault().rules.getOffset(date).totalSeconds, 86400L).toInt()
        val out = CharArray(8) { ':' }
        fun two(at: Int, n: Int) { out[at] = '0' + n / 10; out[at + 1] = '0' + n % 10 }
        two(0, day / 3600); two(3, day % 3600 / 60); two(6, day % 60)
        return String(out)
    }
}
