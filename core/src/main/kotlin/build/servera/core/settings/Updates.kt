package build.servera.core.settings

import build.servera.core.APIClient
import build.servera.core.Format
import build.servera.core.JSONValue
import build.servera.core.Time
import build.servera.core.Tone
import kotlinx.serialization.Serializable
import java.time.Instant
import java.time.OffsetDateTime
import java.time.ZoneId
import java.time.ZoneOffset

@Serializable data class Release(val version: String, val notes: String = "", val publishedAt: Time? = null, val url: String = "")

/** GET /system/version, all of it. */
@Serializable
data class RunningVersion(
    val current: String, val updateAvailable: Boolean = false, val checkEnabled: Boolean = false, val checkError: String? = null, val checkedAt: Time? = null, val command: String? = null,
    val installed: Release? = null, val latest: Release? = null, val behind: List<Release> = emptyList(), val mustUpdate: Boolean = false, val notice: Notice? = null, val upgradedAt: Time? = null,
) {
    @Serializable data class Notice(val dismissed: String? = null, val seen: String? = null)

    /** Whether there is an upgrade to greet: one that ended in the last half hour, on every server, and was not seen yet. */
    fun justUpgraded(u: UpgradeState, now: Instant = Instant.now()): Boolean {
        if (Version.same(notice?.seen, current)) return false
        fun recent(at: Instant?) = at != null && at.plusSeconds(30 * 60) > now
        if (u.plan != null && Version.same(u.plan.version, current)) return u.plan.phase == "done" && recent(u.plan.finishedAt)
        return recent(upgradedAt) && u.status?.state == "succeeded" && Version.same(u.status.version, current)
    }

    /** Why this one should not wait (ADR 0069). */
    val urgency: String
        get() = when (val fixes = ReleaseNews.of(behind).items.count { it.security }) {
            0 -> "You are ${Format.plural(behind.size, "release")} behind."
            1 -> "It fixes a security issue."
            else -> "It fixes $fixes security issues."
        }
}

/** GET /system/upgrade: how it upgrades (ADR 0070). */
@Serializable
data class UpgradeState(
    val available: Boolean = false, val reason: String? = null, val stale: Boolean = false, val runningDeploys: Int = 0, val nodes: List<Node> = emptyList(), val nodesRunning: Boolean = false,
    val nodesCurrent: String? = null, val nodesDone: List<Outcome> = emptyList(), val plan: Plan? = null, val status: Status? = null, val auto: Auto? = null,
) {
    @Serializable
    data class Status(
        val state: String, val version: String = "", val from: String = "", val step: String = "", val detail: String = "", val log: String = "", val startedAt: String = "", val updatedAt: String = "",
    )
    /** `auto`: started by itself, in its window (ADR 0104). */
    @Serializable
    data class Plan(
        val phase: String, val version: String = "", val from: String? = null, val detail: String? = null, val startedAt: Time? = null, val finishedAt: Time? = null, val auto: Boolean? = null,
    )
    /** Updating by itself: when, the release it takes next, and one that waits for a person. The window is kept as it was read. */
    @Serializable
    data class Auto(val window: JSONValue = JSONValue.obj(), val next: String? = null, val asks: String? = null) { val hours: AutoHours get() = AutoHours.of(window) }
    @Serializable data class Node(val name: String, val version: String = "", val online: Boolean = false, val controlPlane: Boolean = false)
    @Serializable data class Outcome(val node: String, val ok: Boolean = false, val detail: String? = null)
    enum class Stage(val says: String) { Done("Done"), Now("Under way"), Later("Not started"), Failed("Failed") }
    data class ServerStep(val name: String, val stage: Stage)

    /** Whether an upgrade is under way: Servera's own, or the other servers' after it. */
    val underWay: Boolean get() = (status?.state == "running" && !stale) || nodesRunning || plan?.phase == "servera" || plan?.phase == "servers"

    /** What the upgrader last reported, unless it is about the try before this one. Its times are whole seconds. */
    val freshStatus: Status?
        get() {
            val started = plan?.startedAt ?: return status
            val told = Version.date(status?.updatedAt) ?: return status
            return if (told < started.minusSeconds(2)) null else status
        }

    val others: List<Node> get() = nodes.filter { !it.controlPlane }

    /** The servers whose agent is of another version than Servera. One that never connected has none. */
    fun lagging(v: RunningVersion): List<Node> = if (Version.isRelease(v.current)) others.filter { it.version.isNotEmpty() && !Version.same(it.version, v.current) } else emptyList()

    /** The servers that an upgrade of theirs alone is about: the ones it has been to, and the ones still to come. */
    fun ownServers(v: RunningVersion): List<String> = (nodesDone.map { it.node } + lagging(v).map { it.name }).distinct()

    /** Why a server stayed behind, when it was tried. */
    fun why(name: String): String? {
        val now = nodesDone.firstOrNull { it.node == name && !it.ok }?.detail
        val then = plan?.detail?.takeIf { plan.phase == "failed" && it.startsWith("$name: ") }?.removePrefix("$name: ")
        return (now ?: then)?.let(Version::reason)?.ifEmpty { null }
    }

    /** The servers that were tried and did not follow, while the upgrade goes on: one that was only offline is taken on later. */
    val leftBehind: Pair<String, Tone>?
        get() {
            val left = nodesDone.filter { !it.ok }.ifEmpty { return null }
            val says = left.joinToString(" ") { n -> (why(n.node) ?: "It failed.").let { if (it.startsWith("It ")) "${n.node}${it.drop(2)}" else "${n.node}: $it" } }
            return says to if (left.all { "is offline" in it.detail.orEmpty().lowercase() }) Tone.Warning else Tone.Danger
        }

    /** The other servers by themselves, in the order they are taken. One that is offline is passed over. */
    fun ownSteps(v: RunningVersion): List<ServerStep> {
        val steps = nodesDone.map { ServerStep(it.node, if (it.ok) Stage.Done else Stage.Failed) }.toMutableList()
        for (n in lagging(v)) {
            val at = steps.indexOfFirst { it.name == n.name }
            if (at < 0) steps += ServerStep(n.name, if (n.online && n.name == nodesCurrent) Stage.Now else Stage.Later)
            else if (!n.online) steps[at] = steps[at].copy(stage = Stage.Later)
        }
        return steps
    }

    /** The last upgrade in a sentence or two: from where to where, when, and how it ended. */
    fun last(now: Instant = Instant.now()): String {
        val s = status ?: return ""
        val told = Version.date(s.updatedAt)
        val auto = plan?.auto == true && Version.same(plan.version, s.version)
        val head = "${if (s.from.isEmpty()) "To" else "From ${Version.plain(s.from)} to"} ${Version.plain(s.version)}, ${Format.ago(told, now)}${if (auto) ", by itself" else ""}."
        if (s.state == "succeeded") {
            val started = Version.date(s.startedAt)
            return if (told == null || started == null) head else "$head It took ${Format.duration((told.toEpochMilli() - started.toEpochMilli()) / 1000.0)}."
        }
        val why = if (s.state == "rolled-back") "The new version did not start, so Servera went back to ${Version.plain(s.from)}." else Version.reason(s.detail.ifEmpty { s.step })
        return "$head It failed. $why"
    }

    /** What one upgrade moves, and what it interrupts. */
    val scope: String
        get() {
            val then = when (val n = others.size) { 0 -> ""; 1 -> " The other server follows."; else -> " The $n other servers follow." }
            val now = when (runningDeploys) {
                0 -> "Apps keep running."
                1 -> "Apps keep running, and the deploy under way now starts over."
                else -> "Apps keep running, and the $runningDeploys deploys under way now start over."
            }
            return "Servera backs up its database, then restarts on it.$then $now"
        }
}

/** Where an installation stands: the one thing Updates says. */
sealed interface UpgradeStanding {
    data class Upgrading(val to: String, val serversOnly: Boolean) : UpgradeStanding
    data class Failed(val to: String, val why: String, val log: String) : UpgradeStanding
    data class New(val release: Release) : UpgradeStanding
    /** Servera is current and these servers are not. */
    data class Behind(val servers: List<UpgradeState.Node>) : UpgradeStanding
    data object Source : UpgradeStanding
    data object Off : UpgradeStanding
    data object Unchecked : UpgradeStanding
    data object Current : UpgradeStanding
    data class Unreachable(val why: String) : UpgradeStanding

    /** Nothing more important than whether there is a newer release. */
    val isQuiet: Boolean get() = this == Current || this == Unchecked

    companion object {
        /** How long a started upgrade may be without any word of it: its first step can pull an image for minutes. */
        private const val SILENT = 30L * 60
        private const val QUIET = "It stopped without saying why."

        /**
         * What stands above everything else, first: an upgrade under way, one that failed, a newer release,
         * servers left behind, and why nobody can say whether there is a newer release.
         */
        fun of(v: RunningVersion, u: UpgradeState, now: Instant = Instant.now()): UpgradeStanding {
            val failed = failure(v, u, now)
            val behind = u.lagging(v)
            if (failed == null && u.underWay) {
                // The servers' own upgrade has no part of Servera's in it.
                val serversOnly = u.nodesRunning && u.plan?.phase != "servera" && u.plan?.phase != "servers"
                return Upgrading(if (serversOnly) v.current else u.plan?.version ?: u.status?.version ?: v.current, serversOnly)
            }
            // One that failed is said for as long as it is the newest there is to go to.
            if (failed != null && (!v.updateAvailable || v.latest == null || Version.same(v.latest.version, failed.to))) return failed
            return when {
                v.updateAvailable && v.latest != null -> New(v.latest)
                behind.isNotEmpty() -> Behind(behind)
                !Version.isRelease(v.current) -> Source
                !v.checkEnabled -> Off
                !v.checkError.isNullOrEmpty() -> Unreachable(v.checkError)
                else -> if (v.checkedAt == null) Unchecked else Current
            }
        }

        /** The last upgrade's failure, while the installation still runs what it ran before it. */
        private fun failure(v: RunningVersion, u: UpgradeState, now: Instant): Failed? {
            val status = u.freshStatus
            val to = status?.version ?: u.plan?.version ?: return null
            if (Version.same(to, v.current)) return null
            fun failed(why: String) = Failed(to, why.ifEmpty { QUIET }, status?.log.orEmpty())
            if (status != null && u.stale) return failed(QUIET)
            when (status?.state) {
                "rolled-back" -> return failed("It did not start, so Servera went back to ${Version.plain(v.current)} by itself. Nothing is lost.")
                "failed" -> return failed(Version.reason(status.detail.ifEmpty { status.step }))
                "running" -> return null
            }
            if (u.plan?.phase == "failed") return failed(Version.reason(u.plan.detail.orEmpty()))
            if (u.plan?.phase == "servera" && u.plan.startedAt?.plusSeconds(SILENT)?.let { it < now } == true) return failed(QUIET)
            return null
        }
    }
}

/** The steps of an upgrade, in order (ADR 0070). */
enum class UpgradeStep(val label: String) {
    Download("Download"), Backup("Back up"), Restart("Restart"), Servers("Other servers");

    companion object {
        private val restarting = listOf("switching", "starting servera", "waiting", "checking")

        /** Which step it is on, from the upgrader's own step line and the servers' progress. */
        fun of(u: UpgradeState, away: Boolean, to: String): UpgradeStep {
            if (u.nodesRunning || u.plan?.phase == "servers" || u.status?.state == "succeeded" && Version.same(u.status.version, to)) return Servers
            if (away) return Restart
            val step = u.freshStatus?.step.orEmpty().lowercase()
            return if (step.startsWith("backing up")) Backup else if ("healthy" in step || restarting.any(step::startsWith)) Restart else Download
        }
    }
}

/** Versions, and what their upgraders say, in words. */
object Version {
    private val release = Regex("""v?\d+\.\d+\.\d+(-[0-9A-Za-z.\-]+)?""")
    private val waits = Regex("""rate limit|\b(403|429)\b""", RegexOption.IGNORE_CASE)
    private val cut = Regex("""no such host|dial |timeout|deadline|refused|unreachable|reset by peer|certificate|tls:|EOF""", RegexOption.IGNORE_CASE)
    private val address = Regex("""https?://([^/\s":]+)""")

    /** Said without the "v" of the tag: "0.2.0". */
    fun plain(version: String?): String = version.orEmpty().removePrefix("v")
    fun same(a: String?, b: String?): Boolean = plain(a) == plain(b)

    /** A build that has releases to compare itself with; one from source is named by its commit. */
    fun isRelease(version: String): Boolean = release.matches(version)

    fun date(text: String?): Instant? = runCatching { OffsetDateTime.parse(text.orEmpty()).toInstant() }.getOrNull()

    /** What stopped an upgrade, in words: the upgrader's own line names images and files. */
    fun reason(detail: String): String {
        val said = detail.lowercase()
        fun says(vararg any: String) = any.any { it in said }
        if (says("cannot pull", "pull the upgrader")) return "The new version could not be downloaded. Check that the server reaches the registry and has room on its disk."
        if (says("backup failed", "backup is empty", "backup is not readable")) return "The backup before it failed, so nothing was changed."
        if (says("rolled back", "went back")) return "The new version did not start, so it went back."
        if (says("is offline")) return "It was offline."
        if (says("cannot run the upgrader", "cannot update itself")) return "Its agent is too old to update itself."
        if (says("did not come back")) return "It did not come back within 15 minutes."
        val text = detail.trim().take(240).asSaid
        return if (text.isEmpty() || text.last() in ".!?…") text else "$text."
    }

    /** Why nobody can say whether there is a newer release, from what the check ran into. */
    fun unreachable(error: String): String {
        val host = address.find(error)?.groupValues?.get(1) ?: "GitHub"
        if (waits.containsMatchIn(error)) return "$host asks to wait before the next check. Servera looks again by itself."
        return if (cut.containsMatchIn(error)) "The server cannot reach $host." else reason(error)
    }
}

/** When Servera may update itself (ADR 0104): hours in UTC, and the days, 0 for Sunday; none for every day. */
data class AutoHours(val days: List<Int>? = null, val startHour: Int = 2, val endHour: Int = 5) {
    data class Day(val day: Int, val name: String) { val letter: String get() = name.take(1) }

    fun has(day: Int): Boolean = days.isNullOrEmpty() || day in days

    /** One day more or less. The last one cannot go: none would mean all of them again. */
    fun toggled(day: Int): AutoHours {
        if (days == listOf(day)) return this
        // No day chosen means every day, so the first press leaves all but that one.
        val now = days?.ifEmpty { null } ?: week.map { it.day }
        val next = if (day in now) now - day else (now + day).sorted()
        return copy(days = next.takeIf { it.size < 7 })
    }

    /** The days in as few words as they take: "Weekdays", "Mon–Sat", "Mon, Wed, Fri". */
    private val dayWords: String
        get() {
            val at = week.indices.filter { days?.contains(week[it].day) == true }
            fun name(i: Int) = week[i].name.take(3)
            return when {
                at.isEmpty() || at.size == 7 -> "Every day"
                at == (0..4).toList() -> "Weekdays"
                at == listOf(5, 6) -> "Weekends"
                at.size > 2 && at.last() - at[0] == at.size - 1 -> "${name(at[0])}–${name(at.last())}"
                else -> at.joinToString(", ", transform = ::name)
            }
        }

    /** "Every day, 02:00–05:00 UTC"; without the hours when it is open all day. */
    val words: String get() = if (startHour == endHour) dayWords else "$dayWords, ${clock(startHour)}–${clock(endHour)} UTC"

    /** What the hours mean, where that is not plain. */
    fun note(now: Instant = Instant.now(), zone: ZoneId = ZoneId.systemDefault()): String? {
        if (startHour == endHour) return "Any time of the day."
        val offset = zone.rules.getOffset(now).totalSeconds / 60
        fun here(hour: Int) = Math.floorMod(hour * 60 + offset, 1440).let { "%02d:%02d".format(it / 60, it % 60) }
        return listOfNotNull(if (startHour > endHour) "Past midnight, into the next day." else null, if (offset == 0) null else "${here(startHour)}–${here(endHour)} your time.")
            .joinToString(" ").ifEmpty { null }
    }

    /** The day the window opens next, or null when it is open now. */
    fun next(after: Instant = Instant.now()): String? {
        for (i in 0L until 8 * 24) {
            val at = after.plusSeconds(i * 3600).atOffset(ZoneOffset.UTC)
            val weekday = at.dayOfWeek.value % 7
            val hour = at.hour
            // The hours past midnight belong to the evening they began in.
            val day = if (startHour > endHour && hour < endHour) (weekday + 6) % 7 else weekday
            val open = startHour == endHour || if (startHour < endHour) hour in startHour until endHour else hour >= startHour || hour < endHour
            if (open && has(day)) return if (i == 0L) null else week.first { it.day == weekday }.name
        }
        return null
    }

    companion object {
        /** The week as the calendar reads it here, Monday first. */
        val week = listOf(Day(1, "Monday"), Day(2, "Tuesday"), Day(3, "Wednesday"), Day(4, "Thursday"), Day(5, "Friday"), Day(6, "Saturday"), Day(0, "Sunday"))
        fun clock(hour: Int): String = "%02d:00".format(hour)
        fun of(json: JSONValue): AutoHours = AutoHours(json["days"].array?.mapNotNull { it.int }, json["startHour"].int ?: 2, json["endHour"].int ?: 5)
    }
}

/** The row of updating by itself (ADR 0104): what it takes next and when, and what it leaves to a person. */
data class AutoLine(
    /** The release it takes next and its day, beside the switch. */
    val next: String? = null, val note: String? = null, val tone: Tone? = null,
) {
    companion object {
        fun of(v: RunningVersion, u: UpgradeState, now: Instant = Instant.now()): AutoLine {
            val auto = u.auto ?: return AutoLine()
            if (!v.checkEnabled) return AutoLine(note = "It cannot, because checks for updates are off.", tone = Tone.Warning)
            if (!auto.next.isNullOrEmpty()) return AutoLine("${Version.plain(auto.next)}, ${auto.hours.next(now) ?: "in a few minutes"}")
            // One that failed is the head's to say, for as long as it says it.
            if (UpgradeStanding.of(v, u, now) is UpgradeStanding.Failed) return AutoLine()
            if (!auto.asks.isNullOrEmpty()) return AutoLine(note = "${Version.plain(auto.asks)} waits for you: read “Before you update” first.", tone = Tone.Warning)
            val plan = u.plan
            if (plan?.auto == true && plan.phase == "failed" && !Version.same(plan.version, v.current)) {
                return AutoLine(note = "${Version.plain(plan.version)} failed ${Format.ago(plan.finishedAt ?: plan.startedAt, now)}.", tone = Tone.Danger)
            }
            return AutoLine()
        }
    }
}

@Serializable private data class StartUpgrade(val version: String, val password: String, val code: String)

suspend fun APIClient.startUpgrade(version: String, proof: Identity) = send("POST", "/system/upgrade", proof.trimmed.let { StartUpgrade(version, it.password, it.code) })
suspend fun APIClient.upgradeServers(proof: Identity) = send("POST", "/system/upgrade/nodes", proof.trimmed)

/** Turning it on, or moving the window, takes the password. */
suspend fun APIClient.updateByItself(hours: AutoHours, before: UpgradeState.Auto?, proof: Identity) {
    val window = JSONValue.obj(
        "days" to (hours.days?.let { days -> JSONValue.Arr(days.map { JSONValue.number(it) }) } ?: JSONValue.Null),
        "startHour" to JSONValue.number(hours.startHour), "endHour" to JSONValue.number(hours.endHour),
    )
    val who = proof.trimmed
    saveWhole(
        "PUT", "/system/upgrade/auto", mapOf("window" to window, "password" to JSONValue.Str(who.password), "code" to JSONValue.Str(who.code)),
        before?.let { mapOf("window" to it.window) }.orEmpty(),
    )
}
/** Without a window it is turned off, which is no risk: it asks for nothing. */
suspend fun APIClient.stopUpdatingByItself() = send("PUT", "/system/upgrade/auto", JSONValue.obj())
