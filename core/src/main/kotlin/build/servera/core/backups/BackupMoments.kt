package build.servera.core.backups

import build.servera.core.Format
import build.servera.core.JSONValue
import build.servera.core.Time
import build.servera.core.service.has
import build.servera.core.service.parts
import kotlinx.serialization.Serializable
import java.time.Duration
import java.time.Instant
import java.time.LocalDate
import java.time.LocalTime
import java.time.ZoneId
import kotlin.math.roundToLong

// Moments a database can go back to: reading a typed time, and what happened around it. The same as the
// dashboard's (web/src/features/backups/moments.ts).

private val zone: ZoneId get() = ZoneId.systemDefault()
private fun Instant.day(): LocalDate = atZone(zone).toLocalDate()
private fun Instant.whole(): Instant = Instant.ofEpochSecond(epochSecond)

/** The first and the last moment there is, in whole seconds: a database goes back to seconds. */
class MomentSpan(from: Instant, to: Instant) {
    val from: Instant = from.roundedUp()
    val to: Instant = to.whole()

    fun clamp(date: Instant): Instant = minOf(to, maxOf(from, date))

    /** The local days it touches, newest first. */
    val days: List<LocalDate> get() = generateSequence(to.day()) { it.minusDays(1) }.takeWhile { it >= from.day() }.toList()
}

object Clocks {
    /** What a database restored to a moment is called: first what tells it from the one it is of, which a phone cuts last. */
    fun restoredName(name: String, at: Instant, now: Instant = Instant.now()): String {
        // One restored from a restored one is of the same database.
        val of = name.replace(Regex("""^(\d{1,2} [A-Z][a-z]{2,3} )?\d{2}:\d{2} (UTC )?"""), "")
        return "${if (at.day() == now.day()) "" else "${Format.shortDate(at)} "}${Format.time(at, false)} $of"
    }

    /** A time as people type it: "14:02", "14:02:11", "1402", "9.05", "2:02 pm". Null when it is none. */
    fun parse(text: String): LocalTime? {
        var rest = text.trim().lowercase()
        val half = parts("""\s*([ap])\.?m\.?$""", rest)?.let { rest = rest.dropLast(it[0]!!.length); it[1] }
        val numbers = when {
            // Digits alone: the last two are minutes, or seconds when there are more than four.
            has("""^\d{3,6}$""", rest) -> {
                val tail = if (rest.length > 4) 4 else 2
                (listOf(rest.dropLast(tail)) + rest.takeLast(tail).chunked(2)).map(String::toInt)
            }
            has("""^\d{1,2}([:. ]\d{2}){0,2}$""", rest) -> rest.split(':', '.', ' ').map(String::toInt)
            else -> return null
        }
        if (numbers.size == 1 && half == null) return null
        var (h, m, s) = numbers + listOf(0, 0)
        if (half != null) {
            if (h !in 1..12) return null
            h = h % 12 + if (half == "p") 12 else 0
        }
        return if (h < 24 && m < 60 && s < 60) LocalTime.of(h, m, s) else null
    }

    /** A day and a typed time as a moment; null when the time cannot be read. */
    fun moment(on: LocalDate, text: String): Instant? = parse(text)?.let { on.atTime(it).atZone(zone).toInstant() }
}

/** Something that may have changed the data, or a backup of it. */
data class MomentEvent(
    val id: String,
    /** Data written up to here is untouched by it. */
    val at: Instant,
    val kind: Kind,
    val service: String? = null,
    /** What was deployed: a commit's first line, or the note it was deployed with. */
    val detail: String? = null,
    val failed: Boolean = false,
) {
    enum class Kind { Deploy, Restore, Import, Backup }

    val words: String
        get() = when (kind) {
            Kind.Deploy -> "${service ?: "A service"} ${if (failed) "failed to deploy" else "deployed"}"
            // Known from the backup made before it, not how it ended.
            Kind.Restore -> "Restore started"
            Kind.Import -> "Import started"
            Kind.Backup -> "Backup"
        }

    /** The moment its line stands for: just before what changed the data, or with a backup in it. */
    val moment: Instant get() = if (kind == Kind.Backup) at.roundedUp() else at.whole().minusSeconds(1)
}

/** The second it is of. */
val KeptBackup.moment: Instant get() = createdAt.roundedUp()

/** The backup of a moment, which can be put back in place. */
fun List<KeptBackup>.at(moment: Instant): KeptBackup? = find { it.good && it.own && it.moment == moment }

/** A deployment as the timeline reads it. */
@Serializable
data class PastDeployment(
    val id: String,
    val status: String = "",
    val statusDetail: String? = null,
    val source: Source? = null,
    val changeMessage: String? = null,
    val config: JSONValue? = null,
    val createdAt: Time,
    val buildStartedAt: Time? = null,
    val startedAt: Time? = null,
) {
    @Serializable data class Source(val message: String? = null)

    /**
     * When its own code first ran, the earliest it can have changed any data: its pre-deploy command runs at
     * the end of the build, its containers after it. Null when none of it ran.
     */
    val ranAt: Instant?
        get() {
            val prepares = !config?.get("deploy.preDeployCommand")?.string.isNullOrEmpty() || statusDetail.orEmpty().contains("pre-deploy command", ignoreCase = true)
            return if (prepares) buildStartedAt else startedAt
        }
}

/** What was deployed around a database. */
data class DeployedAround(
    val services: List<Pair<String, List<PastDeployment>>> = emptyList(),
    /** Where the lists end, when a service was deployed more often than is listed. */
    val since: Instant? = null,
) {
    /** What happened to a database in a span, newest first. */
    fun happenings(backups: List<KeptBackup>, span: MomentSpan): List<MomentEvent> {
        val deployed = services.flatMap { (name, deployments) ->
            deployments.mapNotNull { d ->
                val note = listOfNotNull(d.changeMessage, d.source?.message?.lineSequence()?.firstOrNull { it.isNotEmpty() }).find { it.isNotEmpty() }
                d.ranAt?.let { MomentEvent(d.id, it, MomentEvent.Kind.Deploy, name, note, d.status == "failed" || d.status == "crashed") }
            }
        }
        val kept = backups.filter { it.good && it.own }.map { b ->
            // A backup taken before a restore or an import ends where that begins.
            val kind = when (b.trigger) { "pre-restore" -> MomentEvent.Kind.Restore; "pre-import" -> MomentEvent.Kind.Import; else -> MomentEvent.Kind.Backup }
            MomentEvent(b.id, if (kind == MomentEvent.Kind.Backup) b.createdAt else b.finishedAt ?: b.createdAt, kind)
        }
        val within = (deployed + kept).filter { it.at.whole().minusSeconds(1) >= span.from && it.at <= span.to }.sortedByDescending { it.at }
        // Backups with nothing between them say the same: the newest of a day stands for them.
        return within.filterIndexed { i, h ->
            val above = within.getOrNull(i - 1)
            !(h.kind == MomentEvent.Kind.Backup && above?.kind == MomentEvent.Kind.Backup && h.at.day() == above.at.day())
        }
    }
}

/** The lines of the list, newest first, from the last moment of a span down to its first. */
class MomentTimeline(list: List<MomentEvent>, span: MomentSpan, since: Instant?, now: Instant, ends: Boolean) {
    sealed interface Kind {
        /** The last moment there is, and whether that is now. */
        data class End(val now: Boolean) : Kind
        /** A day's name, above what happened on it. */
        data class Day(val name: String) : Kind
        data class Happening(val event: MomentEvent) : Kind
        /** Deployments before this are more than the server lists. */
        data object Gap : Kind
        /** The first moment there is to go back to. */
        data object Start : Kind
    }

    data class Line(
        val id: String,
        val kind: Kind,
        /** Where it stands in time: what is later than the chosen moment stands above it. */
        val at: Instant,
        /** The moment it leads to when it is chosen. */
        val moment: Instant? = null,
    ) {
        /** A row of its own, on the rail; a day's name and the gap are not. */
        val told: Boolean get() = kind !is Kind.Day && kind != Kind.Gap
    }

    /** The span reaches to now, unless it `ends`. */
    val lines: List<Line> = buildList {
        var day: LocalDate? = null
        // A day's name stands at its end, midnight: a moment later that day is still under it.
        fun under(date: Instant) {
            val its = date.day()
            if (its == day) return
            day = its
            add(Line("day-$its", Kind.Day(Format.dayLabel(date, now)), its.plusDays(1).atStartOfDay(zone).toInstant()))
        }
        under(span.to)
        add(Line("end", Kind.End(!ends), span.to, span.to))
        var gap = since?.takeIf { it > span.from }
        for (h in list) {
            gap?.takeIf { h.at < it }?.let { add(Line("gap", Kind.Gap, it)); gap = null }
            under(h.at)
            add(Line(h.id, Kind.Happening(h), h.at, h.moment))
        }
        gap?.let { add(Line("gap", Kind.Gap, it)) }
        under(span.from)
        add(Line("start", Kind.Start, span.from, span.from))
    }

    /**
     * How many lines come after `moment`: what a database brought back to then does not hold. The end stays
     * above it, though it is the moment itself: nothing comes after it.
     */
    fun after(moment: Instant): Int = lines.indexOfLast { it.at > moment || it.id == "end" } + 1

    /**
     * The moment at a place between the lines, for a hand that moves through them: a line stands at half past
     * its number, and time runs evenly from one to the next.
     */
    fun moment(place: Double, span: MomentSpan): Instant {
        val x = (place - 0.5).coerceIn(0.0, (lines.size - 1).toDouble())
        val i = x.toInt().coerceAtMost(lines.size - 1)
        val a = span.clamp(lines[i].at)
        val b = span.clamp(lines[(i + 1).coerceAtMost(lines.size - 1)].at)
        val way = Duration.between(a, b).toMillis() / 1000.0
        // Whole minutes where a point of the way is more than a few seconds.
        val step = if (-way > 600) 60L else 1L
        return span.clamp(Instant.ofEpochSecond(((a.toEpochMilli() / 1000.0 + way * (x - i)) / step).roundToLong() * step))
    }
}

/** Where the picker opens: just before the newest thing of the last day that changed something, else an hour ago. */
fun List<MomentEvent>.firstMoment(span: MomentSpan): Instant {
    val changed = find { it.kind != MomentEvent.Kind.Backup && Duration.between(it.at, span.to) < Duration.ofDays(1) }
    return span.clamp(changed?.moment ?: span.to.minusSeconds(3600))
}
