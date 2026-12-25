package build.servera.core.charts

import build.servera.core.Format
import java.time.Instant
import java.time.ZoneId
import java.util.Locale
import kotlin.math.abs
import kotlin.math.ceil
import kotlin.math.floor
import kotlin.math.log10
import kotlin.math.pow
import kotlin.math.round
import kotlin.math.roundToInt
import kotlin.math.roundToLong

/** What an axis counts, which decides how it steps and what it is called. `least` is the least it reaches, so that next to nothing never looks like a mountain. */
enum class ChartUnit(internal val least: Double) { Count(4.0), Percent(5.0), Bytes(1024.0), Milliseconds(10.0), Cores(0.05) }

/** Seconds from one moment to another, to the millisecond. */
fun Instant.secondsUntil(other: Instant): Double = (other.toEpochMilli() - toEpochMilli()) / 1000.0
fun Instant.after(seconds: Double): Instant = plusMillis((seconds * 1000).roundToLong())

/**
 * The y axis for values up to `max`: it begins at zero, steps by round numbers in the unit it is read in
 * (20, 40, 60 MB), and says that unit once, at its top.
 */
data class ChartAxis(val top: Double, val ticks: List<Tick>) {
    data class Tick(val at: Double, val label: String)

    companion object {
        /** No more spaces between the lines of a grid than this. */
        private const val MOST = 5.0

        fun upTo(max: Double, unit: ChartUnit): ChartAxis {
            val reach = maxOf(if (max.isFinite()) max else 0.0, unit.least)
            // What the values are called, and from a thousand on, and from a thousand of those.
            val names = when (unit) {
                ChartUnit.Count -> listOf("")
                ChartUnit.Percent -> listOf("%")
                ChartUnit.Bytes -> listOf(" B", " KB", " MB", " GB", " TB", " PB")
                ChartUnit.Milliseconds -> listOf(" ms", " s")
                ChartUnit.Cores -> listOf(" vCPU")
            }
            var size = 1.0
            var step = step(reach, whole = unit == ChartUnit.Count)
            fun steps() = maxOf(1, ceil(reach / size / step - 1e-9).toInt())
            var named = 0
            // An axis that would reach 1,000 MB is one of gigabytes, and one of 1,000 ms one of seconds.
            while (named < names.size - 1 && step * steps() >= 1000) {
                size *= if (unit == ChartUnit.Bytes) 1024 else 1000
                named++
                step = step(reach / size, whole = false)
            }
            val last = steps()
            val decimals = decimals(step)
            val short = unit == ChartUnit.Count && step * last >= 10_000
            return ChartAxis(last * step * size, (0..last).map { i ->
                val v = i * step
                val word = if (decimals > 0 && v > 0) String.format(Locale.ROOT, "%.${decimals}f", v) else if (short) Format.short(v) else Format.count(v.roundToLong())
                Tick(v * size, word + if (i == last) names[named] else "")
            })
        }

        /** The roundest step that reaches a height in a few of them. */
        private fun step(max: Double, whole: Boolean): Double {
            val raw = maxOf(max / MOST, if (whole) 1.0 else 0.0)
            val magnitude = 10.0.pow(floor(log10(raw)))
            // A hair of tolerance: 0.6 / 3 is a little more than 0.2. And 25 is round, 2.5 is not.
            return listOf(1.0, 2.0, 2.5, 5.0, 10.0).firstOrNull { n ->
                val step = n * magnitude
                step >= raw * (1 - 1e-9) && (step == round(step) || (!whole && n != 2.5))
            }?.let { it * magnitude } ?: raw
        }

        /** How many decimals tell the steps apart. */
        private fun decimals(step: Double): Int = (0 until 6).firstOrNull { val v = step * 10.0.pow(it); abs(v - round(v)) < 1e-6 } ?: 6
    }
}

/** The stretches, steps and names of values measured one after another. */
object ChartSteps {
    /** The stretches of a line that were measured without a break, by their first and last step. */
    fun runs(values: List<Double?>): List<IntRange> {
        val out = ArrayList<IntRange>()
        var from = -1
        for (i in 0..values.size) {
            val has = i < values.size && values[i] != null
            if (has && from < 0) from = i
            if (!has && from >= 0) { out += from until i; from = -1 }
        }
        return out
    }

    /** The step nearest to a moment among those where something was measured. */
    fun nearest(times: List<Instant>, to: Instant, measured: (Int) -> Boolean): Int? =
        times.indices.filter(measured).minByOrNull { abs(times[it].toEpochMilli() - to.toEpochMilli()) }

    /** The step a moment falls into, for a chart that is not the one pointed at. */
    fun holding(at: Instant, times: List<Instant>, step: Double): Int? =
        times.indexOfLast { it <= at }.takeIf { it >= 0 && at < times[it].after(step) }

    /** What a count of each step is counted over: "per minute", "per 5 min". */
    fun per(seconds: Double): String {
        val min = (seconds / 60).roundToInt()
        return if (min <= 1) "per minute" else if (min == 60) "per hour" else "per $min min"
    }

    private val parts = Regex("""(\d+(?:\.\d+)?)(h|ms|m|s)""")
    private val lengths = mapOf("h" to 3600.0, "m" to 60.0, "s" to 1.0, "ms" to 0.001)

    /** How long one value covers, from the server's words for it: "1m0s", "1h0m0s". */
    fun seconds(text: String): Double = parts.findAll(text).sumOf { it.groupValues[1].toDouble() * lengths.getValue(it.groupValues[2]) }

    /** What is counted over a step is only known once the step is over: the one that is still running would always look like a fall. */
    fun finished(values: List<Double?>): List<Double?> = if (values.isEmpty()) values else values.dropLast(1) + null

    /** What a step is called where its values are said: "14:05", "14:05 – 14:10", "20 Dec, 23:00 – 00:00". */
    fun name(at: Instant, step: Double, now: Instant = Instant.now()): String {
        val zone = ZoneId.systemDefault()
        val day = if (at.atZone(zone).toLocalDate() == now.atZone(zone).toLocalDate()) "" else Format.shortDate(at) + ", "
        return day + Format.time(at, false) + if (step > 60) " – " + Format.time(at.after(step), false) else ""
    }
}

/**
 * Round times between two others, at most `most` of them: on the minute, the quarter, the hour of the reader's
 * own clock, and at midnight once they are days apart.
 */
class TimeTicks(from: Instant, until: Instant, most: Int) {
    val at: List<Instant>
    /** How far apart they are, in seconds. */
    val step: Long

    init {
        val length = from.secondsUntil(until)
        // Over many days a noon between each two of them says nothing.
        val found = steps.asSequence().filter { length / it <= most + 1 && (it >= DAY || length <= 4 * DAY) }.map { it to times(from, until, it) }.firstOrNull { it.second.size <= most }
            ?: (steps.last() to times(from, until, steps.last()))
        step = found.first
        at = found.second
    }

    /** What a round time is called on an axis: the clock, or the day where one begins. */
    fun name(date: Instant): String =
        if (step >= DAY || (step >= 3600 && date == midnight(date).toInstant())) Format.shortDate(date) else Format.time(date, step < 60)

    class Mark(val name: String, val x: Float)

    companion object {
        private const val DAY = 86400L
        private val steps = longArrayOf(1, 5, 10, 15, 30, 60, 120, 300, 600, 900, 1800, 3600, 7200, 10800, 21600, 43200, DAY, 2 * DAY, 4 * DAY, 7 * DAY)

        private fun midnight(date: Instant) = date.atZone(ZoneId.systemDefault()).let { it.toLocalDate().atStartOfDay(it.zone) }

        private fun times(from: Instant, until: Instant, step: Long): List<Instant> {
            val out = ArrayList<Instant>()
            // Counted from the reader's midnight, so six hours apart means 00, 06, 12 and 18 wherever they are.
            var day = midnight(from)
            while (day.toInstant() <= until) {
                val next = day.plusDays(maxOf(1, step / DAY))
                var t = day.toInstant()
                while (t < next.toInstant() && t <= until) {
                    if (t >= from) out += t
                    t = if (step >= DAY) next.toInstant() else t.plusSeconds(step)
                }
                day = next
            }
            return out
        }

        /**
         * The times an axis of a width names and where the middle of each stands: under its moment, but never
         * over the end, nor further before the start than there is room. One that had to move and would now
         * touch the next one is left out, and over many weeks each that has no room. Widths are in dp, `scale` is how much larger than usual the words are.
         */
        fun marks(from: Instant, until: Instant, width: Float, room: Float = 0f, scale: Float = 1f, measure: (String) -> Float): List<Mark> {
            if (until <= from || width <= 0) return emptyList()
            // However wide it is, eight are enough to read any moment off.
            val ticks = TimeTicks(from, until, (width / (84 * scale)).toInt().coerceIn(2, 8))
            class Placed(val name: String, val half: Float, val own: Float, val x: Float)
            val all = ticks.at.map { date ->
                val name = ticks.name(date)
                val half = measure(name) / 2
                val own = (from.secondsUntil(date) / from.secondsUntil(until)).toFloat() * width
                Placed(name, half, own, maxOf(half - room, minOf(own, width - half)))
            }
            val apart = (ticks.step / from.secondsUntil(until)).toFloat() * width
            val every = ceil(((all.maxOfOrNull { it.half } ?: 0f) * 2 + 8) / apart).toInt().coerceAtLeast(1)
            val kept = all.filterIndexed { i, _ -> i % every == 0 }
            return kept.filterIndexed { i, it ->
                it.x == it.own || listOf(i - 1, i + 1).mapNotNull(kept::getOrNull).all { n -> abs(it.x - n.x) > it.half + n.half + 8 }
            }.map { Mark(it.name, it.x) }
        }
    }
}
