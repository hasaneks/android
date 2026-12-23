package build.servera.core

import java.time.Duration
import java.time.Instant
import java.time.ZoneId
import java.time.format.DateTimeFormatter
import java.util.Locale
import kotlin.math.abs
import kotlin.math.floor

/**
 * Numbers, sizes and times, written as everywhere else in Servera (web/src/lib/format.ts): English words,
 * the day before the month, a 24-hour clock.
 */
object Format {
    private const val MINUTE = 60.0
    private const val HOUR = 3600.0
    private const val DAY = 86400.0
    private val zone: ZoneId get() = ZoneId.systemDefault()
    // en-GB writes "Sept" in newer locale data; Servera's words have three letters.
    private val months = listOf("Jan", "Feb", "Mar", "Apr", "May", "Jun", "Jul", "Aug", "Sep", "Oct", "Nov", "Dec")

    private fun round(v: Double) = if (v < 0) -floor(-v + 0.5) else floor(v + 0.5)
    private fun fixed(v: Double, digits: Int) = String.format(Locale.ROOT, "%.${digits}f", v)

    /** How long ago, rounded down ("48 min ago", "yesterday"), then the date; a time ahead reads "in 3 hr". */
    fun ago(date: Instant?, now: Instant = Instant.now()): String {
        if (date == null) return "—"
        val d = Duration.between(date, now).toMillis() / 1000.0
        return when {
            d < -30 -> ahead(-d, date)
            d < MINUTE -> "just now"
            d < HOUR -> "${(d / MINUTE).toInt()} min ago"
            d < DAY -> "${(d / HOUR).toInt()} hr ago"
            d < 2 * DAY -> "yesterday"
            d < 30 * DAY -> "${(d / DAY).toInt()} days ago"
            else -> date(date)
        }
    }

    private fun ahead(d: Double, date: Instant): String = when {
        d < HOUR -> "in ${maxOf(1, round(d / MINUTE).toInt())} min"
        d < DAY -> "in ${round(d / HOUR).toInt()} hr"
        d < 1.5 * DAY -> "tomorrow"
        d < 30 * DAY -> "in ${round(d / DAY).toInt()} days"
        else -> date(date)
    }

    /** How long something is so, in one unit: "48 min", "3 hr", "12 days". */
    fun age(seconds: Double): String = when {
        seconds < MINUTE -> "${maxOf(0, seconds.toInt())} s"
        seconds < HOUR -> "${(seconds / MINUTE).toInt()} min"
        seconds < DAY -> "${(seconds / HOUR).toInt()} hr"
        else -> plural((seconds / DAY).toInt(), "day")
    }

    /** How long something took, in at most two units: "0.4 s", "2 min 5 s", "1 hr 3 min", "85 days". */
    fun duration(seconds: Double): String = when {
        !seconds.isFinite() || seconds < 0 -> "—"
        seconds < 10 -> "${trim(floor(seconds * 10 + 0.000001) / 10)} s"
        seconds < MINUTE -> "${seconds.toInt()} s"
        seconds < HOUR -> two((seconds / MINUTE).toInt(), "min", (seconds % MINUTE).toInt(), "s")
        seconds < DAY -> two((seconds / HOUR).toInt(), "hr", (seconds % HOUR / MINUTE).toInt(), "min")
        else -> plural((seconds / DAY).toInt(), "day")
    }

    private fun two(a: Int, one: String, b: Int, other: String) = if (b > 0) "$a $one $b $other" else "$a $one"

    /** One decimal below ten, none from ten, never ".0". */
    fun trim(value: Double): String {
        val r = round(value * 10) / 10
        if (r >= 10) return round(value).toLong().toString()
        return if (r == floor(r)) r.toLong().toString() else fixed(r, 1)
    }

    /** A size, in steps of 1024: "512 B", "3.5 MB", "65 MB". */
    fun bytes(n: Double?): String {
        if (n == null || !n.isFinite()) return "—"
        val units = listOf("B", "KB", "MB", "GB", "TB", "PB")
        var v = n
        var i = 0
        while (v >= 1024 && i < units.size - 1) { v /= 1024; i++ }
        if (i == 0) return "${round(v).toLong()} B"
        if (trim(v) == "1024" && i < units.size - 1) return "1 ${units[i + 1]}"
        return "${trim(v)} ${units[i]}"
    }
    fun bytes(n: Long?): String = bytes(n?.toDouble())

    fun megabytes(mb: Double): String = bytes(mb * 1_048_576)

    fun percent(n: Double): String = if (!n.isFinite()) "—" else if (n > 0 && n < 0.1) "<0.1%" else "${trim(n)}%"

    /** How many a minute: "12/min", "0.4/min", "<0.1/min". */
    fun perMinute(n: Double): String =
        if (!n.isFinite()) "—" else if (n > 0 && n < 0.1) "<0.1/min" else "${if (n < 10) trim(n) else count(round(n).toLong())}/min"

    /** A response time, from milliseconds: "240 ms", "1.3 s". */
    fun latency(ms: Double): String =
        if (!ms.isFinite()) "—" else if (ms > 0 && ms < 1) "<1 ms" else if (round(ms) < 1000) "${round(ms).toInt()} ms" else "${trim(ms / 1000)} s"

    /** CPU in cores, two decimals while that says anything: "0.04 vCPU", "1.5 vCPU". */
    fun cores(v: Double): String {
        if (!v.isFinite()) return "—"
        if (v > 0 && v < 0.01) return "<0.01 vCPU"
        if (v >= 1) return "${trim(v)} vCPU"
        val r = round(v * 100) / 100
        val text = if (r == floor(r)) r.toInt().toString() else if (abs(r * 10 - round(r * 10)) < 1e-9) fixed(r, 1) else fixed(r, 2)
        return "$text vCPU"
    }

    /** A number in full: "14,310". */
    fun count(n: Long): String = String.format(Locale.UK, "%,d", n)
    fun count(n: Int): String = count(n.toLong())

    /** A number where there is little room: "6.3k". */
    fun short(n: Double): String = when {
        !n.isFinite() -> "—"
        abs(n) < 1000 -> trim(n)
        abs(n) < 999_500 -> "${trim(n / 1000)}k"
        abs(n) < 999_500_000 -> "${trim(n / 1_000_000)}M"
        else -> "${trim(n / 1_000_000_000)}B"
    }

    fun plural(n: Int, one: String, many: String? = null): String = "${count(n)} ${if (n == 1) one else many ?: "${one}s"}"

    /** "4 Mar 2026" */
    fun date(date: Instant): String = "${shortDate(date)} ${date.atZone(zone).year}"
    /** "29 Dec": a day close enough that its year goes without saying. */
    fun shortDate(date: Instant): String = date.atZone(zone).let { "${it.dayOfMonth} ${months[it.monthValue - 1]}" }
    /** "16 Dec 2026, 11:40:25" */
    fun dateTime(date: Instant, seconds: Boolean = true): String = "${date(date)}, ${time(date, seconds)}"

    private val clock = DateTimeFormatter.ofPattern("HH:mm", Locale.UK)
    private val clockSeconds = DateTimeFormatter.ofPattern("HH:mm:ss", Locale.UK)
    /** "17:21:54" */
    fun time(date: Instant, seconds: Boolean = true): String = (if (seconds) clockSeconds else clock).format(date.atZone(zone))
    /** A day and a time without the year: "4 Mar, 17:05". */
    fun dayTime(date: Instant): String = "${shortDate(date)}, ${time(date, false)}"

    /**
     * When something happened, after what happened: "at 14:02", "yesterday around 14:02", "on 12 December at
     * 14:02". A line never breaks before the time.
     */
    fun at(date: Instant, now: Instant = Instant.now(), about: Boolean = false): String {
        val clock = "${if (about) "around" else "at"}\u00a0${time(date, false)}"
        return when (dayLabel(date, now)) {
            "Today" -> clock
            "Yesterday" -> "yesterday $clock"
            else -> {
                val pattern = if (date.atZone(zone).year == now.atZone(zone).year) "d MMMM" else "d MMMM yyyy"
                "on ${DateTimeFormatter.ofPattern(pattern, Locale.UK).format(date.atZone(zone))} $clock"
            }
        }
    }

    /** "Today", "Yesterday", or the date: the heading of a day in a list of events. */
    fun dayLabel(date: Instant, now: Instant = Instant.now()): String {
        val day = date.atZone(zone).toLocalDate()
        val today = now.atZone(zone).toLocalDate()
        return if (day == today) "Today" else if (day == today.minusDays(1)) "Yesterday" else if (day.year == today.year) shortDate(date) else date(date)
    }
}
