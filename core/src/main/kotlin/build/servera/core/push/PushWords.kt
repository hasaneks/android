package build.servera.core.push

import build.servera.core.Format
import java.time.Instant
import java.time.ZoneOffset

/**
 * A notification in the words everything else uses: what happened to which thing as the title ("api is down"),
 * why and where under it. The installation sends a label with a name and a whole sentence ("Crashed · api",
 * "api (shop/production) crashed: out of memory"); what does not read like that is shown as it came.
 */
data class PushWords(val title: String, val body: String) {
    companion object {
        private val all = setOf(RegexOption.DOT_MATCHES_ALL)
        private val monitor = Regex("""^(?:Resolved: )?(.+?) \(([^()]+)/([^()/]+)\)(?:: (.+))?$""", all)
        private val gone = Regex("""^(.+?) (at|around) (\d\d):(\d\d) UTC\.\s*(.*)$""", all)
        private val inside = Regex(""" \(([^()]+)/([^()/]+)\)""")
        private val where = Regex("""\(([^()]+)/([^()/]+)\)[^:]*(?::\s*(.+))?""", all)
        private val after = Regex("""^[^:.]*:\s+(.+)$""", all)
        private val span = Regex("""\b(?:(\d+)h)?(\d+)m(\d+)s\b""")

        /** `sent`: when it was, which gives a time of day in it its day. */
        fun of(type: String, title: String, body: String, sent: Instant? = null): PushWords {
            val sentence = durations(body.dropWhile { !it.isLetter() && !it.isDigit() && it != '"' })
            // "High CPU on api (shop/production): cpu is 0.9 (above 0.8)", "Resolved: High CPU on api (shop/production)"
            if (type.startsWith("monitor.")) monitor.find(sentence)?.let {
                val (what, project, environment, why) = it.destructured
                return PushWords(if (type == "monitor.resolved") "$what is over" else what, listOf(place(project, environment), why).filter(String::isNotEmpty).joinToString(" · "))
            }
            // "14 tables disappeared from postgres (shop/production) at 12:02 UTC. users, orders and 12 more. Servera can open them again."
            if (type == "database.tables_gone") gone.find(sentence)?.let {
                val (what, about, hour, minute, more) = it.destructured
                // The place stands behind the database's name, also in the middle: "The table users in postgres (shop/production) lost its rows".
                val at = inside.find(what)
                val rest = "$about ${clock(hour.toInt(), minute.toInt(), sent ?: Instant.now())}. $more".trim()
                return PushWords(at?.let { a -> what.removeRange(a.range) } ?: what, at?.let { a -> "${place(a.groupValues[1], a.groupValues[2])} · $rest" } ?: capital(rest))
            }
            val name = title.substringAfter(" · ", "").ifEmpty { null }
            val say = titles[type]
            if (name == null || say == null) return PushWords(title, sentence)
            // "api (shop/production) failed to deploy: the build failed"
            val found = where.find(sentence)
            // Nothing failed: the new version was not put live (ADR 0105).
            val held = ") was held back" in sentence
            return PushWords(
                if (held) "$name was held back" else say.replace("{name}", name),
                if (found != null) listOf(found.groupValues[3].let { if (it.isEmpty()) "" else capital(it.removeSuffix(".")) }, place(found.groupValues[1], found.groupValues[2])).filter(String::isNotEmpty).joinToString(" · ")
                else after.find(sentence)?.let { capital(it.groupValues[1]) } ?: sentence,
            )
        }

        private val titles = mapOf(
            "deployment.started" to "{name} is deploying",
            "deployment.succeeded" to "{name} is live",
            "deployment.failed" to "{name} failed",
            "deployment.restored" to "{name} failed",
            "deployment.crashed" to "{name} is down",
            "deployment.oom_killed" to "{name} ran out of memory",
            "deployment.recovered" to "{name} is online again",
            "deployment.removed" to "{name} is stopped",
            "cron.failed" to "A run of {name} failed",
            "backup.failed" to "The last backup of {name} failed",
            "backup.drill_failed" to "The last backup of {name} cannot be restored",
            "database.rebuilt" to "{name} is rebuilt",
            "database.rebuild_failed" to "The rebuild of {name} failed",
            "database.taken_over" to "The standby of {name} took over",
            "node.offline" to "{name} is offline",
            "node.online" to "{name} is online again",
            "node.disk_low" to "{name} is almost full",
            "node.disk_ok" to "{name} has room again",
            "node.memory_high" to "{name} is almost out of memory",
            "node.memory_ok" to "{name} has memory again",
            "node.raid_degraded" to "A disk of {name} is gone",
            "node.raid_ok" to "{name} has all its disks again",
            "node.disk_failing" to "A disk of {name} is failing",
            "node.disk_healthy" to "The disks of {name} are healthy again",
        )

        /** The environment is named where it is not the usual one. */
        private fun place(project: String, environment: String) = if (environment == "production") project else "$project, $environment"

        /** "2m0s", as the installation writes a duration, is 2 min. */
        private fun durations(text: String) = span.replace(text) { m ->
            listOf(m.groupValues[1].ifEmpty { "0" } to "hr", m.groupValues[2] to "min", m.groupValues[3] to "s").filter { it.first != "0" }.joinToString(" ") { "${it.first} ${it.second}" }.ifEmpty { "0 s" }
        }

        /** A time of day of the last 24 hours in UTC, as the clock here showed it. */
        private fun clock(hour: Int, minute: Int, before: Instant): String {
            if (hour > 23 || minute > 59) return "%02d:%02d".format(hour, minute)
            val at = before.atOffset(ZoneOffset.UTC).withHour(hour).withMinute(minute).withSecond(0).withNano(0)
            return Format.time((if (at.toInstant() > before) at.minusDays(1) else at).toInstant(), seconds = false)
        }

        private fun capital(text: String) = text.replaceFirstChar { it.uppercase() }
    }
}
