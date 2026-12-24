package build.servera.core.backups

import build.servera.core.Format
import build.servera.core.Id
import build.servera.core.JSONValue
import build.servera.core.ServiceConfig
import build.servera.core.Time
import build.servera.core.service.Schedule
import build.servera.core.service.upper
import kotlinx.serialization.Serializable
import java.time.Instant
import java.time.ZoneId
import java.time.format.DateTimeFormatter
import java.util.Locale

// What is kept of a database or a volume, as the server lists it, and the words for its times. The same words
// as the dashboard's (web/src/features/backups/words.ts).

/**
 * One backup: `logical` of a database, `volume` of an app's files, or `base`, the full copy that
 * point-in-time recovery starts from.
 */
@Serializable
data class KeptBackup(
    val id: String,
    val kind: String = "",
    val status: String = "",
    val statusDetail: String? = null,
    val trigger: String? = null,
    val sizeBytes: Double? = null,
    val createdAt: Time,
    val finishedAt: Time? = null,
    val offsiteStatus: String? = null,
    val offsiteAt: Time? = null,
    val offsiteDetail: String? = null,
    /** Of an app, the volume it is of. An older installation backs up only the first, and does not say. */
    val volumeId: Id? = null,
) {
    /** One people restore. A base backup is not one to choose. */
    val own: Boolean get() = kind != "base"
    val running: Boolean get() = status == "running" || status == "pending"
    val good: Boolean get() = status == "succeeded"
    val failed: Boolean get() = status == "failed"

    /** Why it was made, when not by the schedule. */
    val triggerWord: String?
        get() = when (trigger) {
            "manual" -> "Manual"
            "pre-restore" -> "Before a restore"
            "pre-import" -> "Before an import"
            "pre-delete" -> "Before a delete"
            "pre-move" -> "Before a move"
            "pre-upgrade" -> "Before an upgrade"
            else -> null
        }
}

/** GET /services/{id}/recovery. */
@Serializable
data class RecoveryState(
    val pitr: Boolean = false,
    val pitrSetting: Boolean? = null,
    val pitrDays: Int? = null,
    /** Postgres: whether what runs keeps its log. */
    val archiving: Boolean? = null,
    val earliest: Time? = null,
    /** Where the log is whole again after a gap, when it reaches back less far than it is set to for that. */
    val wholeSince: Time? = null,
    val binlog: Log? = null,
    val offsite: Boolean = true,
    val walShipping: Shipping? = null,
    val restore: Restore? = null,
) {
    /** Data being brought back now, or how the last time ended. An older installation does not say. */
    @Serializable
    data class Restore(
        /** backup, moment or import. */
        val kind: String,
        val to: Time? = null,
        val startedAt: Time,
        val finishedAt: Time? = null,
        val error: String? = null,
        /** The new database ends before the moment that was chosen, and where. */
        val short: Boolean? = null,
        val reached: Time? = null,
        /** The new database, once a restore to a moment has made it. */
        val serviceId: Id? = null,
        /** What an import has copied, once it is done. */
        val imported: ImportResult? = null,
    )

    @Serializable data class Log(val enabled: Boolean? = null, val latest: Time? = null, val shippedAt: Time? = null, val error: String? = null)
    @Serializable data class Shipping(val archiveBytes: Double? = null, val lastShippedAt: Time? = null, val lastError: String? = null)
}

/** One test restore. */
@Serializable
data class RestoreTest(
    val id: String,
    val status: String = "",
    val detail: String? = null,
    val tables: Int? = null,
    val rows: Int? = null,
    val durationMs: Double? = null,
    val startedAt: Time,
    val finishedAt: Time? = null,
) {
    val running: Boolean get() = status == "running"
    val failed: Boolean get() = status == "failed"

    /** What was counted: "28 tables, 1,330 rows", "5 keys"; null where nothing was. */
    fun counted(engine: String?): String? {
        val (thing, item) = holds(engine)
        return listOfNotNull(
            tables?.takeIf { engine != "redis" && it > 0 }?.let { Format.plural(it, thing) },
            rows?.takeIf { it > 0 }?.let { Format.plural(it, item) },
        ).joinToString(", ").ifEmpty { null }
    }
}

/** What each engine keeps, and what that is made of. */
private fun holds(engine: String?): Pair<String, String> = when (engine) {
    "mongo" -> "collection" to "document"
    "redis" -> "database" to "key"
    else -> "table" to "row"
}

/** The answer of an import: what was counted on both sides. */
@Serializable
data class ImportResult(val counts: List<Count>? = null, val warnings: List<String>? = null) {
    @Serializable data class Count(val name: String = "", val source: Int = 0, val target: Int = 0)

    /** What arrived, and what did not arrive as it was. */
    data class Words(val held: String?, val doubt: String?)

    fun words(engine: String?): Words {
        val (thing, item) = holds(engine)
        val counted = counts.orEmpty().filter { it.target >= 0 }
        val less = counted.filter { it.source >= 0 && it.source != it.target }
        val more = if (less.size > 2) ", and ${less.size - 1} other ${thing}s differ" else if (less.size > 1) ", and 1 other $thing differs" else ""
        val doubts = less.take(1).map { "${it.name} has ${Format.plural(it.target, item)} here and ${Format.count(it.source)} there$more." } + warnings.orEmpty()
        val held = if (counted.isEmpty()) null else "${Format.plural(counted.size, thing)}, ${Format.plural(counted.sumOf { it.target }, item)}"
        return Words(held, doubts.joinToString(" ").ifEmpty { null })
    }
}

/** A schedule is a cron expression in UTC; the presets cover what most people want. */
enum class BackupSchedule(val cron: String) {
    Daily("17 3 * * *"), SixHours("17 */6 * * *"), Hourly("17 * * * *"), Off("");

    companion object {
        fun of(cron: String?): BackupSchedule? = entries.find { it.cron == cron.orEmpty().trim() }

        fun next(cron: String?, after: Instant): Instant? = Schedule.next(cron.orEmpty(), after)

        /** "Every day at 06:17" in the time of whoever reads it, "Mondays at 03:00 UTC". */
        fun words(cron: String?, now: Instant = Instant.now()): String = when (of(cron)) {
            Daily -> "Every day" + next(cron, now)?.let { " at ${Format.time(it, false)}" }.orEmpty()
            SixHours -> "Every 6 hours"
            Hourly -> "Every hour"
            Off -> "Never"
            null -> upper(Schedule.words(cron.orEmpty()))
        }
    }
}

object BackupTime {
    private val zone: ZoneId get() = ZoneId.systemDefault()
    private val longDay = DateTimeFormatter.ofPattern("d MMMM", Locale.UK)
    private val longDate = DateTimeFormatter.ofPattern("d MMMM yyyy", Locale.UK)

    private fun local(date: Instant) = date.atZone(zone).toLocalDate()

    /** "Today, 03:17" */
    fun moment(date: Instant, now: Instant = Instant.now()): String = "${Format.dayLabel(date, now)}, ${Format.time(date, false)}"

    /** "today", "yesterday", "12 December", with its year when that is another one. */
    fun day(date: Instant, now: Instant = Instant.now()): String {
        val day = local(date)
        val today = local(now)
        return when (day) {
            today -> "today"
            today.minusDays(1) -> "yesterday"
            else -> (if (day.year == today.year) longDay else longDate).format(day)
        }
    }

    /** The same inside a sentence: "today, 03:17". A line never breaks within it. */
    fun inSentence(date: Instant, now: Instant = Instant.now(), seconds: Boolean = false): String =
        "${day(date, now)}, ${Format.time(date, seconds)}".replace(' ', '\u00a0')

    /** When something began, after "since" or "from": today it is the time alone. */
    fun sinceThen(date: Instant, now: Instant = Instant.now()): String = if (local(date) == local(now)) Format.time(date, false) else inSentence(date, now)

    /** A start, to the minute, never earlier than it is: 14:02:11 is "14:03". */
    fun start(date: Instant): Instant = Instant.ofEpochSecond(-Math.floorDiv(-date.roundedUp().epochSecond, 60L) * 60)

    /** "5 hr ago", "yesterday", "on 4 Mar 2026" */
    fun ago(date: Instant, now: Instant = Instant.now()): String = Format.ago(date, now).let { if (startsWithDate.containsMatchIn(it)) "on $it" else it }
    private val startsWithDate = Regex("^\\d+ [A-Z]")

    /** "at 06:17", "tomorrow at 06:17", "on 4 January at 06:17" */
    fun ahead(date: Instant, now: Instant = Instant.now()): String {
        val clock = Format.time(date, false)
        return when (local(date)) {
            local(now) -> "at $clock"
            local(now).plusDays(1) -> "tomorrow at $clock"
            else -> "on ${day(date, now)} at $clock"
        }
    }
}

/** The whole second it is in or before. */
internal fun Instant.roundedUp(): Instant = if (nano == 0) this else Instant.ofEpochSecond(epochSecond + 1)

val ServiceConfig.Backup.scheduled: Boolean get() = !schedule.isNullOrEmpty()

/** Reads how something is backed up out of its settings, and writes it back into them: what is as Servera does it by itself is left out. */
fun backupRules(config: JSONValue): ServiceConfig.Backup = config["backup"].let {
    ServiceConfig.Backup(it["schedule"].string, it["retentionDays"].int, it["pause"].bool, it["pitr"].bool, it["pitrDays"].int, it["drillIntervalDays"].int)
}

fun ServiceConfig.Backup.write(config: JSONValue): JSONValue =
    config.with("backup.schedule", JSONValue.text(schedule.orEmpty()))
        .with("backup.retentionDays", JSONValue.number(retentionDays))
        .with("backup.pause", if (pause == true) JSONValue.Bool(true) else JSONValue.Null)
        .with("backup.pitr", if (pitr == false) JSONValue.Bool(false) else JSONValue.Null)
        .with("backup.pitrDays", JSONValue.number(pitrDays))
        .with("backup.drillIntervalDays", JSONValue.number(drillIntervalDays))
