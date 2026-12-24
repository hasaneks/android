package build.servera.core.backups

import build.servera.core.Format
import build.servera.core.ServiceConfig
import build.servera.core.Tone
import java.time.Duration
import java.time.Instant

// What a page of backups says first: from when the data can be brought back, or what stands in the way.

data class BackupTrouble(
    val id: Kind,
    val words: String,
    /** When it happened, or since when it has. */
    val since: Instant? = null,
    /** Empty where the one before it gave the same. */
    val reason: String,
    /** What still holds, where that is known better than from the backups. */
    val still: String? = null,
) {
    enum class Kind { Restore, Gap, Backup, Changes, Base, Test, Copy, Log }

    /** It goes on failing, rather than having failed once. */
    val lasts: Boolean get() = id == Kind.Changes || id == Kind.Copy || id == Kind.Log

    /** "3 hr ago"; of what goes on failing, "since yesterday, 04:17": the last time it worked. */
    fun time(now: Instant = Instant.now()): String? = since?.let { if (lasts) "since ${BackupTime.sinceThen(it, now)}" else BackupTime.ago(it, now) }
}

/** A server that does not answer: whether what is on it runs, nobody can say. */
data class ServerAway(
    val server: String = "Its server",
    /** When it was last heard; only the installation's admins are told. */
    val since: Instant? = null,
)

/** From when the data can be brought back. */
data class BackupReach(
    /** The first moment of point-in-time recovery, when there is one to choose. */
    val from: Instant? = null,
    /** The last one, when it does not reach to now: the log is not copied, or the database is stopped. */
    val to: Instant? = null,
    /** The newest backup that can be put back. */
    val good: KeptBackup? = null,
) {
    /** "any second since 12 December, 14:03", "any second from … to today, 09:12", after "go back to". */
    fun anySecond(now: Instant = Instant.now()): String? {
        val start = BackupTime.sinceThen(BackupTime.start(from ?: return null), now)
        return if (to == null) "any second since $start" else "any second from $start to ${BackupTime.inSentence(to, now)}"
    }
}

data class BackupFact(val id: Kind, val text: String) {
    enum class Kind { Why, Still, Gap, Test, Start, Next, Where }
}

data class BackupHeadline(
    val tone: Tone,
    val title: String,
    val busy: Boolean = false,
    /** When it happened, beside the title. */
    val aside: String? = null,
    val trouble: BackupTrouble? = null,
    val facts: List<BackupFact> = emptyList(),
    /** Everything else that is wrong. */
    val more: List<BackupTrouble> = emptyList(),
)

/** The one thing to do first. */
enum class BackupStep { Daily, Backup, Base, Test, Copy, Restore }

/** Everything known of how something is backed up. */
data class Protection(
    /** Newest first, as the server lists them. */
    val list: List<KeptBackup> = emptyList(),
    val recovery: RecoveryState? = null,
    /** Newest first; null where restores are not tested (a volume), or not known yet. */
    val tests: List<RestoreTest>? = null,
    val rules: ServiceConfig.Backup = ServiceConfig.Backup(),
    /** Whether what is backed up runs: only then are backups made. */
    val running: Boolean = true,
    val away: ServerAway? = null,
    /** One was asked for that the server does not list yet. */
    val asked: Boolean = false,
) {
    // What is wrong

    /**
     * The worst first: what keeps the data from being brought back at all, then from being brought back when
     * the server is lost.
     */
    fun troubles(now: Instant = Instant.now()): List<BackupTrouble> = buildList {
        restoreTrouble(now)?.let(::add)
        val own = list.filter { it.own }
        own.find { !it.running }?.takeIf { it.failed }?.let {
            add(BackupTrouble(BackupTrouble.Kind.Backup, "The last backup failed", it.createdAt, BackupReason.of(it.statusDetail)))
        }
        recovery?.binlog?.takeIf { it.enabled == true && !it.error.isNullOrEmpty() }?.let {
            add(BackupTrouble(BackupTrouble.Kind.Changes, "Changes are not being copied", it.shippedAt, BackupReason.of(it.error)))
        }
        if (recovery?.pitr == true) list.find { !it.own && !it.running }?.takeIf { it.failed }?.let {
            add(BackupTrouble(BackupTrouble.Kind.Base, "The last full copy failed", it.createdAt, BackupReason.of(it.statusDetail)))
        }
        tests?.find { !it.running }?.takeIf { it.failed }?.let {
            add(BackupTrouble(BackupTrouble.Kind.Test, "The last test restore failed", it.finishedAt ?: it.startedAt, BackupReason.of(it.detail)))
        }
        if (recovery?.offsite == true) {
            val good = own.find { it.good }
            val wal = recovery.walShipping
            if (good?.offsiteStatus == "failed") {
                val copied = own.find { it.offsiteStatus == "uploaded" }
                add(BackupTrouble(BackupTrouble.Kind.Copy, "Copies elsewhere are failing", copied?.offsiteAt ?: copied?.createdAt, BackupReason.elsewhere(good.offsiteDetail.orEmpty())))
            } else if (!wal?.lastError.isNullOrEmpty()) {
                add(BackupTrouble(BackupTrouble.Kind.Log, "Copies elsewhere are failing", wal?.lastShippedAt, BackupReason.elsewhere(wal?.lastError.orEmpty())))
            }
        }
    }

    /** A restore somebody asked for: news for a day, not a state that lasts; for an hour where all is as it was. */
    private fun restoreTrouble(now: Instant): BackupTrouble? {
        val last = recovery?.restore ?: return null
        val end = last.finishedAt ?: return null
        val age = Duration.between(end, now)
        if (age >= Duration.ofHours(24)) return null
        if (!last.error.isNullOrEmpty()) {
            val (reason, unchanged) = BackupReason.restore(last.kind, last.error)
            val still = if (last.kind == "moment") "The database itself was not changed." else if (unchanged) "Nothing was changed." else null
            if (still != null && age >= Duration.ofHours(1)) return null
            return BackupTrouble(BackupTrouble.Kind.Restore, if (last.kind == "import") "The last import failed" else "The last restore failed", end, reason, still)
        }
        if (last.short != true) return null
        val goes = last.reached?.let { "The new database goes only up to ${BackupTime.inSentence(it, now, seconds = true)}" } ?: "The new database ends before the moment you chose"
        return BackupTrouble(BackupTrouble.Kind.Gap, "The last restore ended early", end, "$goes: a part of the log is missing.")
    }

    // From when

    val reach: BackupReach
        get() {
            val good = list.find { it.own && it.good }
            val earliest = recovery?.takeIf { it.pitr }?.earliest ?: return BackupReach(good = good)
            val log = recovery.binlog
            // A stopped database's log is only what was copied of it; without a copy it cannot be read at all.
            // One on a server that does not answer has its whole log there, up to when it was last heard.
            val to = when {
                away != null -> away.since
                running -> if (log?.error.isNullOrEmpty()) return BackupReach(earliest, null, good) else log?.shippedAt
                log != null -> log.latest
                else -> recovery.walShipping?.lastShippedAt?.takeIf { recovery.offsite }
            }
            return if (to != null && to > earliest) BackupReach(earliest, to, good) else BackupReach(good = good)
        }

    // What the page says first

    /** Never better than it is: only what was made, tested or copied counts. */
    fun headline(now: Instant = Instant.now()): BackupHeadline {
        val all = troubles(now)
        val can = reach
        val span = can.anySecond(now)
        val doing = recovery?.restore
        if (doing != null && doing.finishedAt == null) {
            val what = doing.to?.let {
                when (doing.kind) {
                    "moment" -> "A new database, as it was ${BackupTime.inSentence(it, now, seconds = true)}"
                    "backup" -> "The backup from ${BackupTime.inSentence(it, now)}"
                    else -> null
                }
            }
            val facts = listOfNotNull(what?.let { BackupFact(BackupFact.Kind.Why, it) }, BackupFact(BackupFact.Kind.Next, "Started ${Format.ago(doing.startedAt, now)}"))
            return BackupHeadline(Tone.Warning, if (doing.kind == "import") "Importing…" else "Restoring…", busy = true, facts = facts, more = all)
        }
        all.firstOrNull()?.let { trouble ->
            // A reason that was just given is not given again.
            val more = all.zipWithNext { before, t -> if (t.reason == before.reason) t.copy(reason = "") else t }
            // What goes on failing says below since when.
            return BackupHeadline(Tone.Danger, trouble.words, aside = if (trouble.lasts) null else trouble.time(now), trouble = trouble, facts = listOf(stillFact(trouble, can, now)), more = more)
        }
        val facts = listOfNotNull(awayFact, startFact, gapFact(can), nextFact(can, now), testFact(now), whereFact(all))
        return when {
            span != null -> BackupHeadline(if (can.to == null) Tone.Success else Tone.Neutral, "Can go back to $span", facts = facts)
            can.good != null -> BackupHeadline(tone(can.good, now), "Backed up ${BackupTime.ago(can.good.createdAt, now)}", facts = facts)
            asked || list.any { it.own && it.running } ->
                BackupHeadline(Tone.Warning, "Making the first backup…", busy = true, facts = facts.filter { it.id == BackupFact.Kind.Where })
            else -> BackupHeadline(Tone.Neutral, if (rules.scheduled || !running) "No backup yet" else "Not backed up", facts = facts.filter { it.id != BackupFact.Kind.Test })
        }
    }

    /** Green while the schedule keeps up; a backup older than that waits for the next one. */
    private fun tone(good: KeptBackup, now: Instant): Tone {
        if (!rules.scheduled || !running) return Tone.Neutral
        val due = BackupSchedule.next(rules.schedule, good.createdAt) ?: return Tone.Success
        return if (now < due.plus(Duration.ofHours(2))) Tone.Success else Tone.Warning
    }

    /** Why nothing can be done here now. */
    private val awayFact get() = away?.let { BackupFact(BackupFact.Kind.Why, "${it.server} does not answer") }

    /** What the last test restore showed; a failed one is a trouble. */
    private fun testFact(now: Instant): BackupFact? {
        val last = (tests ?: return null).firstOrNull()
        val text = when {
            last == null -> if (!rules.scheduled) null else if ((rules.drillIntervalDays ?: 0) < 0) "Restores are not tested" else "No test restore yet"
            last.failed -> null
            last.running -> "Testing a restore…"
            else -> "Test restore passed ${BackupTime.ago(last.finishedAt ?: last.startedAt, now)}"
        }
        return text?.let { BackupFact(BackupFact.Kind.Test, it) }
    }

    /** Point-in-time recovery that is on but has nothing to start from yet: that is made at once. */
    private val startFact: BackupFact?
        get() {
            if (!running || recovery == null || !recovery.pitr || recovery.earliest != null || recovery.archiving == false) return null
            // MySQL starts from a backup, and none is made.
            if (recovery.binlog != null && !rules.scheduled) return null
            return BackupFact(BackupFact.Kind.Start, if (recovery.wholeSince == null) "Point-in-time recovery is starting" else "Point-in-time recovery is starting again")
        }

    /** Why it reaches back less far than it is set to. */
    private fun gapFact(can: BackupReach) =
        if (can.from != null && recovery?.wholeSince != null) BackupFact(BackupFact.Kind.Gap, "Before that, a part of the log is missing") else null

    /** When the next backup is made, where the last one does not say enough. */
    private fun nextFact(can: BackupReach, now: Instant): BackupFact? {
        fun next(text: String) = BackupFact(BackupFact.Kind.Next, text)
        val good = can.good
        if (can.from != null || good != null && tone(good, now) == Tone.Success) return null
        if (!rules.scheduled) return if (good != null) next("No backups are scheduled") else null
        if (away != null) return null
        if (!running) return next(if (good != null) "The next one is made when it runs again" else "The first one is made when it runs")
        // A new database has its first within minutes, where point-in-time recovery needs one to start from.
        // Whether MySQL keeps the log for it is known once it was asked.
        if (good == null) {
            if (startFact != null) return null
            val log = recovery?.binlog
            if (log != null && log.shippedAt == null && log.error.isNullOrEmpty()) return null
        }
        return BackupSchedule.next(rules.schedule, now)?.let { next("The ${if (good != null) "next" else "first"} one is made ${BackupTime.ahead(it, now)}") }
    }

    private fun whereFact(all: List<BackupTrouble>): BackupFact? {
        // That nothing is copied elsewhere at all is said by the row that leads to where it is set up.
        if (recovery?.offsite != true || all.isNotEmpty() || list.none { it.good } || list.any { it.offsiteStatus == "uploaded" }) return null
        return BackupFact(BackupFact.Kind.Where, "Not copied elsewhere yet")
    }

    /** What still holds while something is wrong. */
    private fun stillFact(t: BackupTrouble, can: BackupReach, now: Instant): BackupFact = BackupFact(BackupFact.Kind.Still, when {
        away != null -> "${away.server} does not answer: nothing can be restored until it does."
        t.id == BackupTrouble.Kind.Test ->
            if (tests?.firstOrNull()?.running == true) "Testing again…"
            else tests?.find { it.status == "succeeded" }?.let { "One passed ${BackupTime.ago(it.finishedAt ?: it.startedAt, now)}." } ?: "None has passed yet."
        t.still != null -> t.still
        t.id == BackupTrouble.Kind.Copy || t.id == BackupTrouble.Kind.Log ->
            "No ${if (t.id == BackupTrouble.Kind.Copy) "backup has" else "changes have"} reached it ${t.since?.let { "since ${BackupTime.sinceThen(it, now)}" } ?: "yet"}."
        t.id == BackupTrouble.Kind.Gap -> {
            // The restore had a new full copy made: replay does not pass the gap from an older one.
            val begun = recovery?.restore?.startedAt ?: Instant.MIN
            list.find { !it.own && it.good && it.finishedAt != null && it.createdAt >= begun }?.finishedAt
                ?.let { "Any second since ${BackupTime.sinceThen(BackupTime.start(it), now)} can be reached." }
                ?: "From the next full copy on, any second can be reached again."
        }
        else -> can.anySecond(now)?.let { "You can still go back to $it." }
            ?: can.good?.let { "The newest good backup is from ${BackupTime.inSentence(it.createdAt, now)}." }
            ?: "There is no good backup yet."
    })

    companion object {
        /** What mends the page, and where all is well, bringing something back. */
        fun firstStep(trouble: BackupTrouble.Kind?, can: BackupReach, scheduled: Boolean, storage: Boolean, restore: Boolean): BackupStep? = when {
            trouble == BackupTrouble.Kind.Base -> BackupStep.Base
            can.from == null && can.good == null -> if (scheduled) BackupStep.Backup else BackupStep.Daily
            trouble == BackupTrouble.Kind.Backup -> BackupStep.Backup
            trouble == BackupTrouble.Kind.Test -> BackupStep.Test
            (trouble == BackupTrouble.Kind.Copy || trouble == BackupTrouble.Kind.Log) && storage -> BackupStep.Copy
            else -> if (restore) BackupStep.Restore else null
        }
    }
}
