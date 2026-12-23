package build.servera.core.charts

import build.servera.core.Format
import java.time.Instant
import java.time.ZoneId
import kotlin.math.abs
import kotlin.math.round

/** How full a volume was over a stretch of time, and how it grew. */
class VolumeHistory(
    val times: List<Instant>, values: List<Double?>, step: Double,
    /** "last 7 days": what was asked for. */
    val range: String,
) {
    data class Point(val at: Instant, val value: Double)

    val values: List<Double?> = times.indices.map { values.getOrNull(it) }
    /** How long one value covers. */
    val step: Double = if (step > 0) step else if (times.size > 1) times[0].secondsUntil(times[1]) else 60.0
    val points: List<Point> = times.zip(this.values).mapNotNull { (at, value) -> value?.let { Point(at, it) } }

    /** The values are averages over a step; `newest` is the last measurement itself, which the line ends with. */
    fun ending(newest: Double?): VolumeHistory {
        val last = values.indexOfLast { it != null }
        if (newest == null || last < 0) return this
        return VolumeHistory(times, values.toMutableList().also { it[last] = newest }, step, range)
    }

    /** When it was measured first, where that is not the start of the range. A step may begin before the volume was made. */
    fun first(made: Instant?): Instant? {
        val from = times.firstOrNull() ?: return null
        val first = points.firstOrNull()?.at ?: return null
        if (from.secondsUntil(first) <= from.secondsUntil(times.last()) * 0.05) return null
        return if (made == null) first else maxOf(first, made)
    }

    /** "+1.2 GB in the last 7 days". It says since when, where it was not measured from the start. */
    fun grew(made: Instant?, now: Instant = Instant.now()): String? {
        if (points.size < 2) return null
        val growth = round(points.last().value - points.first().value)
        val since = first(made)?.let { "since ${inSentence(it, now)}" } ?: "in the $range"
        return if (growth == 0.0) "No change $since" else "${if (growth > 0) "+" else "−"}${Format.bytes(abs(growth))} $since"
    }

    /** A time on it: with its day, where it spans several. */
    fun clock(at: Instant): String =
        if (times.isEmpty() || times.first().secondsUntil(times.last()) <= 80_000) Format.time(at, false) else Format.dayTime(at)

    companion object {
        private val months = listOf("January", "February", "March", "April", "May", "June", "July", "August", "September", "October", "November", "December")

        /** "today, 03:17", "12 December, 03:17", with its year when that is another one. A line never breaks within it. */
        fun inSentence(at: Instant, now: Instant = Instant.now()): String {
            val zone = ZoneId.systemDefault()
            val day = at.atZone(zone).toLocalDate()
            val today = now.atZone(zone).toLocalDate()
            val said = when (day) {
                today -> "today"
                today.minusDays(1) -> "yesterday"
                else -> "${day.dayOfMonth} ${months[day.monthValue - 1]}" + if (day.year == today.year) "" else " ${day.year}"
            }
            return "$said, ${Format.time(at, false)}".replace(" ", "\u00a0")
        }
    }
}
