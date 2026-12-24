package build.servera.core.service

import java.time.Instant
import java.time.LocalTime
import java.time.ZoneOffset

/** A cron schedule, read as the server reads it (robfig/cron), in UTC. */
object Schedule {
    /** The schedules offered wherever one is set. */
    val presets = listOf("Every 15 minutes" to "*/15 * * * *", "Hourly" to "0 * * * *", "Daily at 03:00" to "0 3 * * *", "Weekly" to "0 3 * * 1")

    /** The numbers a field names, and whether it says nothing: * or ?. */
    private class Allowed(val at: Set<Int>, val any: Boolean) {
        val only: Int? get() = at.singleOrNull()

        /** "every 15", when that many go evenly into the whole and it begins at 0. */
        fun every(whole: Int): Int? {
            if (at.size < 2 || whole % at.size != 0) return null
            return (whole / at.size).takeIf { step -> at.all { it % step == 0 } }
        }
    }

    private val fields = listOf(
        0..59 to emptyList(), 0..23 to emptyList(), 1..31 to emptyList(),
        1..12 to listOf("jan", "feb", "mar", "apr", "may", "jun", "jul", "aug", "sep", "oct", "nov", "dec"),
        0..6 to listOf("sun", "mon", "tue", "wed", "thu", "fri", "sat"),
    )

    /** The words the server takes for one, written as it takes them. */
    private val named = mapOf(
        "@hourly" to "0 * * * *", "@daily" to "0 0 * * *", "@midnight" to "0 0 * * *", "@weekly" to "0 0 * * 0",
        "@monthly" to "0 0 1 * *", "@yearly" to "0 0 1 1 *", "@annually" to "0 0 1 1 *",
    )
    private val weekdayNames = listOf("Sundays", "Mondays", "Tuesdays", "Wednesdays", "Thursdays", "Fridays", "Saturdays")
    private val spaces = Regex("\\s+")

    private fun digits(text: String): Int? = if (text.isNotEmpty() && text.all { it in '0'..'9' }) text.toIntOrNull() else null

    private fun allowed(field: String, range: IntRange, names: List<String>): Allowed? {
        fun number(text: String): Int? = names.indexOf(text).takeIf { it >= 0 }?.plus(range.first) ?: digits(text)
        val at = mutableSetOf<Int>()
        var any = false
        for (part in field.split(",")) {
            val step = part.split("/")
            if (step.size > 2) return null
            val star = step[0] == "*" || step[0] == "?"
            val ends = step[0].split("-")
            if (ends.size > 2) return null
            val from = (if (star) range.first else number(ends[0])) ?: return null
            val to = (if (star || ends.size == 1 && step.size == 2) range.last else number(ends.last())) ?: return null
            val every = (if (step.size == 2) digits(step[1]) else 1) ?: return null
            if (from < range.first || to > range.last || from > to || every < 1) return null
            at += from..to step every
            if (star && every == 1) any = true
        }
        return Allowed(at, any)
    }

    private fun read(schedule: String): List<Allowed>? {
        val text = schedule.trim()
        val parts = (named[text] ?: text).lowercase().split(spaces)
        if (parts.size != fields.size) return null
        return parts.zip(fields).map { (part, field) -> allowed(part, field.first, field.second) ?: return null }
    }

    private fun two(n: Int) = n.toString().padStart(2, '0')

    /** As people say it: "every 15 minutes", "Mondays at 03:00 UTC". One that has no short words is itself. */
    fun words(schedule: String): String {
        val text = schedule.trim()
        val itself = "$text UTC"
        val (minutes, hours, days, months, weekdays) = read(text) ?: return text
        if (!months.any) return itself
        val minute = minutes.only
        val hour = hours.only
        if (days.any && weekdays.any && hour == null) {
            if (hours.any) minutes.every(60)?.let { return if (it == 1) "every minute" else "every $it minutes" }
            val step = hours.every(24)
            if (minute == null || step == null) return itself
            if (step == 1) return if (minute == 0) "hourly" else "hourly at :${two(minute)}"
            return if (minute == 0) "every $step hours" else itself
        }
        if (minute == null || hour == null) return itself
        val at = "at ${two(hour)}:${two(minute)} UTC"
        val weekday = weekdays.only
        val day = days.only
        return when {
            days.any && weekdays.any -> "daily $at"
            days.any && weekday != null -> "${weekdayNames[weekday]} $at"
            days.any && weekdays.at == setOf(1, 2, 3, 4, 5) -> "weekdays $at"
            weekdays.any && day != null -> "on day $day of the month $at"
            else -> itself
        }
    }

    /** Whether it can be a schedule. Those only the server reads ("@every 90m") are left to it. */
    fun isValid(schedule: String): Boolean =
        schedule.trim().let { text -> listOf("@", "TZ=", "CRON_TZ=").any(text::startsWith) || read(text) != null }

    /** When it runs next; null when that is never, or not known here. */
    fun next(schedule: String, after: Instant): Instant? {
        val (minutes, hours, days, months, weekdays) = read(schedule) ?: return null
        val times = hours.at.sorted().flatMap { h -> minutes.at.sorted().map { m -> LocalTime.of(h, m) } }
        var day = after.atZone(ZoneOffset.UTC).toLocalDate()
        // The rarest day there is, a 29 February on a weekday, comes back within 28 years.
        repeat(366 * 28) {
            val onDay = day.dayOfMonth in days.at
            val onWeekday = day.dayOfWeek.value % 7 in weekdays.at
            // A day and a weekday both named: either will do.
            if (day.monthValue in months.at && if (days.any || weekdays.any) onDay && onWeekday else onDay || onWeekday) {
                for (time in times) day.atTime(time).toInstant(ZoneOffset.UTC).let { if (it > after) return it }
            }
            day = day.plusDays(1)
        }
        return null
    }
}
