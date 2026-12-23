package build.servera.core.settings

import build.servera.core.Format
import build.servera.core.Time
import build.servera.core.Tone
import build.servera.core.backups.BackupReason
import build.servera.core.backups.BackupSchedule
import build.servera.core.backups.BackupTime
import build.servera.core.backups.StorageProblem
import build.servera.core.service.listed
import build.servera.core.service.upper
import kotlinx.serialization.Serializable
import java.time.Instant

/** GET /settings/backups/overview. */
@Serializable
data class BackupsOverview(
    val lastOffsite: Time? = null, val waiting: Int? = null, val failed: Int? = null,
    /** Databases whose latest changes did not arrive; an older installation does not say. */
    val logsFailed: Int? = null,
    /** Why the newest of those failed; an older installation does not say. */
    val failedReason: String? = null,
    val kitSavedAt: Time? = null,
    /** Since when a backup of Servera itself is being made; an older installation does not say. */
    val ownBackupSince: Time? = null,
) {
    /** `bad`: something did not arrive. */
    data class Note(val text: String?, val bad: Boolean = false)

    /** Whether the backups arrive at the storage, when there is something to say. */
    val note: Note
        get() {
            val missing = listOfNotNull(failed?.takeIf { it > 0 }?.let { Format.plural(it, "backup") }, logsFailed?.takeIf { it > 0 }?.let { "the latest changes of ${Format.plural(it, "database")}" })
            if (missing.isNotEmpty()) {
                val why = StorageProblem.of(failedReason.orEmpty())?.let { "${it.summary}: " }.orEmpty()
                return Note(upper("$why${missing.joinToString(" and ")} did not arrive"), true)
            }
            val waiting = waiting ?: 0
            if (waiting > 0) return Note("${Format.plural(waiting, "backup")} ${if (waiting == 1) "is" else "are"} on the way")
            return Note(if (lastOffsite == null) "Nothing was copied yet" else null)
        }
}

/** GET /settings/backups/coverage: something that holds data, and what is kept of it. */
@Serializable
data class BackedUp(
    /** database, volume or bucket. */
    val kind: String,
    val projectId: String, val project: String = "", val environmentId: String = "", val environment: String = "", val serviceId: String = "", val volumeId: String? = null, val name: String = "",
    val schedule: String? = null, val running: Boolean? = null, val lastAt: Time? = null,
    /** Why its newest backup failed. */
    val error: String? = null,
    /** A copy of it is at the storage elsewhere. */
    val elsewhere: Boolean? = null,
)

data class Covered(
    val item: BackedUp,
    /** When its newest backup is from, or that there is none. */
    val value: String,
    /** Why it is not what one would expect. */
    val note: String? = null, val tone: Tone? = null,
) {
    val id: String get() = "${item.projectId} ${item.environmentId} ${item.volumeId ?: item.serviceId} ${item.name}"
    private val rank: Int get() = if (tone == Tone.Danger) 0 else if (tone == Tone.Warning) 1 else if (item.lastAt == null) 2 else 3

    companion object {
        /** `elsewhere` is whether copies go to another storage at all. */
        fun of(item: BackedUp, elsewhere: Boolean, now: Instant = Instant.now()): Covered {
            val last = item.lastAt
            val value = last?.let { BackupTime.moment(it, now) } ?: "None"
            if (!item.error.isNullOrEmpty()) return Covered(item, value, plain(item.error), Tone.Danger)
            val due = if (last == null) null else BackupSchedule.next(item.schedule, last)
            val note = when {
                // A bucket's only backup is its copy elsewhere, made every hour.
                item.kind == "bucket" -> if (last != null) null else if (elsewhere) "Its first copy is made within the hour" else "Backed up once copies go elsewhere"
                item.schedule.isNullOrEmpty() -> if (last == null) null else "No backups are scheduled"
                item.running != true -> "It does not run, so none are made"
                last == null -> "The first one is made with its schedule"
                due != null && now > due.plusSeconds(2 * 3600) -> return Covered(item, value, "One was due ${BackupTime.inSentence(due, now)}", Tone.Warning)
                else -> if (elsewhere && item.elsewhere != true) "On its own server only" else null
            }
            return Covered(item, value, note)
        }

        private val tool = Regex("""^\S+: (error|fatal): """, RegexOption.IGNORE_CASE)
        /** What went wrong, without the tool that says it: "pg_dump: error: … FATAL:  the disk is full". */
        fun plain(error: String): String {
            val words = (if ("FATAL:" in error) error.substringAfterLast("FATAL:") else error.replace(tool, "")).trim()
            return if (words.isEmpty()) error else BackupReason.sentence(words)
        }

        /** The whole list, what needs a look first; the rest stays in its projects' order. */
        fun all(list: List<BackedUp>, elsewhere: Boolean, now: Instant = Instant.now()): List<Covered> = list.map { of(it, elsewhere, now) }.sortedBy { it.rank }
    }
}

/** The list in one line. */
data class CoverageSummary(
    /** "Databases, volumes and buckets": what there is, so that nothing is named that is not there. */
    val title: String,
    /** "All 18", "16 of 18", "Nothing yet". */
    val value: String,
    /** Whose last backup failed, or else whose next one is late. */
    val note: String? = null, val tone: Tone? = null,
) {
    /** How many, where "backed up" can follow. */
    val counts: Boolean get() = value != "Nothing yet" && value != "Backed up"

    companion object {
        fun of(rows: List<Covered>): CoverageSummary {
            val nouns = listOf("database", "volume", "bucket").filter { kind -> rows.any { it.item.kind == kind } }.map { "${it}s" }
            val total = rows.size
            val kept = rows.count { it.item.lastAt != null }
            val value = if (total == 0) "Nothing yet" else if (kept < total) "$kept of $total" else if (total == 1) "Backed up" else if (total == 2) "Both" else "All $total"
            val failed = rows.filter { it.tone == Tone.Danger }
            val late = rows.filter { it.tone == Tone.Warning }
            val (note, tone) = when {
                failed.isNotEmpty() -> "The last backup${if (failed.size == 1) "" else "s"} of ${few(failed)} failed" to Tone.Danger
                late.isNotEmpty() -> "The next backup${if (late.size == 1) "" else "s"} of ${few(late)} ${if (late.size == 1) "is" else "are"} late" to Tone.Warning
                else -> null to null
            }
            return CoverageSummary(upper(if (nouns.isEmpty()) "databases and volumes" else listed(nouns)), value, note, tone)
        }

        /** "postgres in storefront and 2 others": most projects have a postgres. */
        private fun few(rows: List<Covered>): String = "${rows[0].item.name} in ${rows[0].item.project}" + when (val more = rows.size - 1) { 0 -> ""; 1 -> " and 1 other"; else -> " and $more others" }
    }
}

/** GET /settings/control-plane-backups: a backup of Servera's own database, newest first. */
@Serializable
data class OwnBackup(
    val location: String, val sizeBytes: Double? = null, val createdAt: Time,
    /** uploaded, pending, failed or none. */
    val offsite: String? = null,
    val error: String? = null,
) {
    private val failed: Boolean get() = !error.isNullOrEmpty()
    /** One that only did not reach the storage elsewhere can still be restored here. */
    val good: Boolean get() = !failed || offsite == "failed"

    /** Why it failed, or did not reach the storage elsewhere, or was never copied there. */
    fun note(elsewhere: Boolean): String? = when {
        offsite == "failed" -> StorageProblem.fault(error.orEmpty())
        failed -> error
        else -> if (elsewhere && offsite == "none") "On this server only" else null
    }

    sealed interface Turn { data object None : Turn; data class Runs(val since: Instant) : Turn; data object Ended : Turn }

    companion object {
        /**
         * What becomes of the one that is said to be made, once the installation was asked: `running` is since
         * when it makes one, `asking` that it has not answered yet whether it does.
         */
        fun next(making: Instant?, asking: Boolean, running: Instant?): Turn = if (running != null) Turn.Runs(running) else if (making == null || asking) Turn.None else Turn.Ended

        /** What was wrong with the last one. */
        fun note(list: List<OwnBackup>): String? = list.firstOrNull()?.let { if (it.offsite == "failed") "The last one was not copied elsewhere" else if (it.failed) "The last one failed" else null }
    }
}

/** The key that opens the copies elsewhere. It is fetched when asked for, and never kept. */
@Serializable
data class RecoveryKey(val identity: String, val recipient: String) {
    override fun toString() = "RecoveryKey"

    /** The recovery kit: one text file. */
    fun kit(target: StorageTarget?, host: String, now: Instant = Instant.now()): String {
        val place = target?.let { t -> listOf(t.name, t.detail).filter { it.isNotEmpty() }.joinToString(", ") } ?: "Nowhere yet. Settings → Backups says where, once they go somewhere."
        return """
            SERVERA RECOVERY KIT
            $host · made ${now.toString().take(10)}

            Keep this file somewhere that is not this server: a password manager, or printed.
            Whoever has it can read the copies of this installation's backups.

            1. The recovery key
               It opens the copies elsewhere (age).

            $identity

               Public key: $recipient

            2. Where the copies are
               $place

            3. Servera's secret key
               SERVERA_SECRET_KEY in /opt/servera/.env on the server. Copy it next to this
               file: restoring Servera's own backup on a new server needs it too.

            4. Getting everything back
               https://github.com/servera-build/servera/blob/main/docs/guides/disaster-recovery.md

        """.trimIndent()
    }
}
@Serializable data class KitSaved(val kitSavedAt: Time)
