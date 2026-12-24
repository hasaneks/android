package build.servera.core.add

import java.time.Instant
import java.time.ZoneId
import kotlin.math.floor

/** When something runs, read from how people say it (web/src/features/add/schedule.ts). */
data class AddSchedule(
    val cron: String,
    /** As people say it: "Daily at 09:30". An expression of their own is its own name. */
    val name: String,
    /** Its hour is UTC's, and not the person's own. */
    val utc: Boolean = false,
) {
    /** A schedule that names an hour, said in the time of the person's own clock; none when that is UTC's. */
    fun local(ahead: Int = AddSchedule.ahead): String? {
        val fields = cron.split(" ")
        val minute = fields[0].toIntOrNull(); val hour = fields[1].toIntOrNull()
        return if (ahead == 0 || minute == null || hour == null) null else clock((hour * 60 + minute + ahead + 1440) % 1440)
    }

    /** Whose hour it names, where that is not the person's own: "UTC, 11:00 here". */
    fun hint(ahead: Int = AddSchedule.ahead): String? = if (utc) "UTC" + local(ahead)?.let { ", $it here" }.orEmpty() else null

    /** The days a schedule runs on. */
    private sealed interface Days {
        data object All : Days
        data class Week(val days: List<Int>) : Days
        data class Month(val day: Int) : Days

        /** Cron's last three fields for the days that are `n` later; none when they are not the same days of every month. */
        fun later(n: Int): String? = when (this) {
            All -> "* * *"
            is Month -> if (n == 0 || day + n in 1..28) "${day + n} * *" else null
            is Week -> days.map { (it + n + 7) % 7 }.let { "* * " + if (it.size > 2) "${it.first()}-${it.last()}" else it.joinToString(",") }
        }
    }

    private data class Clock(val hour: Int, val minute: Int, val rest: String, val said: Boolean)

    companion object {
        /** How many minutes the person's clock is ahead of UTC. */
        val ahead: Int get() = ZoneId.systemDefault().rules.getOffset(Instant.now()).totalSeconds / 60

        /** The schedules offered before anything is typed: those of a service's Settings, at that hour of the person's own clock. */
        fun presets(ahead: Int = this.ahead): List<AddSchedule> = listOf("every 15 minutes", "hourly", "daily", "weekly").mapNotNull { read(it, ahead) }

        private val days = listOf("sun", "mon", "tue", "wed", "thu", "fri", "sat")
        private val dayNames = listOf("Sundays", "Mondays", "Tuesdays", "Wednesdays", "Thursdays", "Fridays", "Saturdays")
        private val nicknames = mapOf("@hourly" to "0 * * * *", "@daily" to "0 0 * * *", "@midnight" to "0 0 * * *", "@weekly" to "0 0 * * 0", "@monthly" to "0 0 1 * *", "@yearly" to "0 0 1 1 *")
        private val hourly = AddSchedule("0 * * * *", "Hourly")
        private val minutely = AddSchedule("* * * * *", "Every minute")

        private val every = Regex("""^(?:every |each )?(\d+) ?(m|mins?|minutes?|h|hrs?|hours?)$""")
        private val everyMinute = Regex("""^(?:every )?minute(?:ly)?$""")
        private val everyHour = Regex("""^(?:hourly|every hour|each hour)$""")
        private val halfHour = Regex("""^(?:every )?(?:half(?: an)? hour|30 minutes)$""")
        private val filler = Regex("""\b(?:every|each|on|the|at|utc)\b""")
        private val daily = Regex("""^(?:day|daily|night|nightly|morning|evening)$""")
        private val weekdays = Regex("""^(?:weekdays?|work ?days?|monday (?:to|-) friday)$""")
        private val weekends = Regex("""^weekends?$""")
        private val monthly = Regex("""^(?:month|monthly|first(?: day)?(?: of)?(?: month)?)$""")
        private val dayOfMonth = Regex("""^(\d{1,2})(?:st|nd|rd|th)?(?: of)?(?: month)?$""")
        private val saysUTC = Regex("""\butc\b""")
        private infix fun Regex.fits(text: String) = containsMatchIn(text)

        /** What is written for cron; whose hour it is matters only when it names one. */
        private fun written(cron: String, name: String) = AddSchedule(cron, name, cron.split(" ")[1] != "*")

        /**
         * A schedule in words or in cron's own five fields: "every 5 minutes", "weekdays at 9", "30 2 * * *".
         * The server runs schedules in UTC; an hour in words is the person's own, unless they say UTC.
         */
        fun read(text: String, ahead: Int = this.ahead): AddSchedule? {
            val t = squeezed(text.lowercase())
            nicknames[t]?.let { return written(it, t) }
            if (isCron(t)) return written(t, t)

            every.find(t)?.destructured?.let { (number, unit) ->
                val minutes = unit.startsWith("m")
                // A step that does not divide the hour or the day would start again uneven.
                val n = number.toIntOrNull()?.takeIf { it >= 1 && (if (minutes) 60 else 24) % it == 0 } ?: return null
                return when {
                    n == 1 -> if (minutes) minutely else hourly
                    minutes && n == 60 -> hourly
                    minutes -> AddSchedule("*/$n * * * *", "Every $n minutes")
                    else -> AddSchedule("0 ${if (n == 24) "0" else "*/$n"} * * *", "Every $n hours")
                }
            }
            if (everyMinute fits t) return minutely
            if (everyHour fits t) return hourly
            if (halfHour fits t) return AddSchedule("*/30 * * * *", "Every 30 minutes")

            val time = readTime(t) ?: return null
            fun on(days: Days, name: String): AddSchedule {
                /** The same moment by a clock that is this many minutes ahead. */
                fun by(minutes: Int): String? {
                    val all = time.hour * 60 + time.minute + minutes
                    val over = floor(all / 1440.0).toInt()
                    val left = all - over * 1440
                    return days.later(over)?.let { "${left % 60} ${left / 60} $it" }
                }
                // The 1st may begin on the last day of UTC's month, which cron cannot say: then it is UTC's 1st.
                val own = if (saysUTC fits t) null else by(-ahead)
                return AddSchedule(own ?: by(0)!!, "$name at ${clock(time.hour * 60 + time.minute)}", own == null)
            }
            val at = squeezed(filler.replace(time.rest, " "))
            if (if (at.isEmpty()) time.said else daily fits at) return on(Days.All, "Daily")
            if (weekdays fits at) return on(Days.Week(listOf(1, 2, 3, 4, 5)), "Weekdays")
            if (weekends fits at) return on(Days.Week(listOf(6, 0)), "Weekends")
            if (at == "week" || at == "weekly") return on(Days.Week(listOf(1)), "Mondays")
            if (monthly fits at) return on(Days.Month(1), "Monthly on the 1st")
            dayOfMonth.find(at)?.groupValues?.get(1)?.toIntOrNull()?.takeIf { it in 1..28 }?.let { return on(Days.Month(it), "Monthly on the ${ordinal(it)}") }
            // "mon", "tues", "fridays"; but "mongo" is no day.
            val start = at.removeSuffix("s")
            val day = dayNames.indexOfFirst { it.lowercase().startsWith(start) }
            return if (at.length > 2 && day >= 0) on(Days.Week(listOf(day)), dayNames[day]) else null
        }

        private val space = Regex("""\s+""")
        private fun squeezed(text: String) = text.trim().replace(space, " ")
        private fun clock(minutes: Int) = "%02d:%02d".format(java.util.Locale.ROOT, minutes / 60, minutes % 60)

        private val word = Regex("""\b(?:at )?(noon|midnight)\b""")
        private val leading = Regex("""(?:\bat |^)(\d{1,2})(?:[:.](\d{2}))? ?(am|pm)?(?= |$)""")
        private val later = Regex(""" (\d{1,2})(?:[:.](\d{2}) ?(am|pm)?| ?(am|pm))(?= |$)""")

        /** The time in a text, and the text without it. Nothing said is the night, when little else runs. */
        private fun readTime(t: String): Clock? {
            fun without(found: MatchResult) = t.replaceRange(found.range, " ")
            word.find(t)?.let { return Clock(if (it.groupValues[1] == "noon") 12 else 0, 0, without(it), true) }
            val m = leading.find(t) ?: later.find(t) ?: return Clock(3, 0, t, false)
            val half = m.groups[3]?.value ?: if (m.groups.size > 4) m.groups[4]?.value else null
            var hour = m.groupValues[1].toInt()
            val minute = m.groups[2]?.value?.toInt() ?: 0
            if (half != null) {
                if (hour !in 1..12) return null
                hour = hour % 12 + if (half == "pm") 12 else 0
            }
            return if (hour > 23 || minute > 59) null else Clock(hour, minute, without(m), true)
        }

        private fun ordinal(n: Int) = "$n" + when {
            n % 10 == 1 && n != 11 -> "st"
            n % 10 == 2 && n != 12 -> "nd"
            n % 10 == 3 && n != 13 -> "rd"
            else -> "th"
        }

        private val ranges = listOf(0..59, 0..23, 1..31, 1..12, 0..6)
        /** What may stand for a number, by field. */
        private val names = listOf(emptyList(), emptyList(), emptyList(), listOf("jan", "feb", "mar", "apr", "may", "jun", "jul", "aug", "sep", "oct", "nov", "dec"), days)
        private val part = Regex("""^(\*|\w+)(?:-(\w+))?(?:/(\d+))?$""")

        /** Five fields as cron reads them: *, 5, 1-5, 1,15, and steps of these. */
        fun isCron(text: String): Boolean {
            val fields = text.split(" ")
            return fields.size == 5 && fields.withIndex().all { (i, field) ->
                field.split(",").all { piece ->
                    val m = part.find(piece)?.groups ?: return@all false
                    m[3]?.value != "0" && listOf(m[1], m[2]).all { group ->
                        val value = group?.value
                        value == null || value == "*" || value in names[i] || value.toIntOrNull()?.let { it in ranges[i] } == true
                    }
                }
            }
        }
    }
}
