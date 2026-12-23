package build.servera.core.logs

import build.servera.core.Format
import build.servera.core.instantOrNull
import java.time.Duration
import java.time.Instant
import java.time.LocalDate
import java.time.ZoneId
import java.time.temporal.ChronoUnit

/** What a log or its histogram covers: a span back from now ("6h"), or from one time to another. */
data class LogSpan(val from: String, val until: String? = null) : java.io.Serializable {
    constructor(from: Instant, until: Instant) : this(text(from), text(until))

    /** What a menu of spans lists: the usual ones, and the one shown when it reaches back otherwise. */
    val offered: List<Pair<LogSpan, String>> get() {
        val back = back ?: return presets
        if (presets.any { it.first.back == back }) return presets
        return (presets + (this to name())).sortedBy { it.first.back }
    }

    /** How long a span back from now is, in seconds. */
    val back: Long? get() = backward.matchEntire(from)?.let { m ->
        m.groupValues[1].toLongOrNull()?.times(when (m.groupValues[2]) { "s" -> 1; "m" -> 60; else -> 3600 })
    }

    val end: Instant? get() = instantOrNull(until)
    fun start(now: Instant = Instant.now()): Instant = back?.let { now.minusSeconds(it) } ?: instantOrNull(from) ?: now

    fun covers(at: Instant, now: Instant = Instant.now()): Boolean = at >= start(now) && (end?.let { at < it } ?: true)

    /** What a span is called on its control: "Last hour", "14:02 – 14:31", "20 Dec, 23:50 – 21 Dec, 00:10". */
    fun name(now: Instant = Instant.now()): String {
        back?.let { back ->
            presets.firstOrNull { it.first.back == back }?.let { return it.second }
            // 720h is 30 days.
            if (back >= 86400 && back % 86400 == 0L) return "Last ${back / 86400} days"
            val (n, word) = if (back >= 3600 && back % 3600 == 0L) back / 3600 to "hour" else if (back >= 60 && back % 60 == 0L) back / 60 to "minute" else back to "second"
            return if (n == 1L) "Last $word" else "Last $n ${word}s"
        }
        val zone = ZoneId.systemDefault()
        fun day(d: Instant) = d.atZone(zone).toLocalDate()
        val start = start(now)
        val end = end
        val seconds = listOfNotNull(start, end).any { it.epochSecond % 60 != 0L }
        fun clock(d: Instant) = Format.time(d, seconds)
        fun dated(d: Instant) = "${Format.shortDate(d)}, ${clock(d)}"
        fun midnight(d: Instant) = Duration.between(day(d).atStartOfDay(zone).toInstant(), d).toMillis() < 1000
        val begins = if (day(start) == day(now)) clock(start) else dated(start)
        if (end == null) return "Since $begins"
        // What ends at midnight ends with the day before; whole days are their dates.
        val closes = midnight(end)
        val last = if (closes) end.minusSeconds(1) else end
        val ends = if (closes) "24:00" + if (seconds) ":00" else "" else clock(end)
        val same = day(start) == day(last)
        if (midnight(start) && closes) return if (same) Format.shortDate(start) else "${Format.shortDate(start)} – ${Format.shortDate(last)}"
        return if (same) "$begins – $ends" else "${dated(start)} – ${Format.shortDate(last)}, $ends"
    }

    companion object {
        private val backward = Regex("""(\d+)([smh])""")
        private val typed = Regex("""(\d{1,2})(?:[:.\s]?(\d{2}))?""")

        /** To the thousandth of a second, as the dashboard writes it. */
        fun text(date: Instant): String = date.truncatedTo(ChronoUnit.MILLIS).toString().let { if ('.' in it) it else it.dropLast(1) + ".000Z" }

        /** The spans the range control offers. */
        val presets: List<Pair<LogSpan, String>> = listOf(LogSpan("1h") to "Last hour", LogSpan("6h") to "Last 6 hours", LogSpan("24h") to "Last 24 hours", LogSpan("168h") to "Last 7 days")

        /** The time a person typed, "9:05", "0905" or "9", as minutes of the day; nothing when it is none. */
        fun clock(text: String): Int? {
            val m = typed.matchEntire(text.trim()) ?: return null
            val h = m.groupValues[1].toInt()
            val min = m.groupValues[2].toIntOrNull() ?: 0
            return if (min > 59 || h > 24 || h == 24 && min > 0) null else h * 60 + min
        }

        /** A minute of a day. 24:00 is the next day's first. */
        fun at(minute: Int, of: LocalDate): Instant {
            val zone = ZoneId.systemDefault()
            return if (minute == 1440) of.plusDays(1).atStartOfDay(zone).toInstant() else of.atTime(minute / 60, minute % 60).atZone(zone).toInstant()
        }
    }
}
