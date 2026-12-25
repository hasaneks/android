package build.servera.core.servers

import build.servera.core.Format
import build.servera.core.Id
import build.servera.core.NeedsList
import build.servera.core.Time
import build.servera.core.Tone
import build.servera.core.service.listed
import kotlinx.serialization.SerialName
import kotlinx.serialization.Serializable
import java.text.Collator
import java.time.Duration
import java.time.Instant

// The servers as their administrator is told about them (GET /nodes and a node's own calls), and how they are
// said (web/src/features/nodes/node.ts).

/** What a server is asked about: each a meter, and each its last day. */
enum class ServerMeasure(val label: String) {
    CPU("CPU"), Memory("Memory"), Disk("Disk");

    companion object { fun share(value: Double?): String = value?.let(Format::percent) ?: "—" }
}

/** A server: what it is made of, how full it is, and how it is reached. */
@Serializable
data class ServerNode(
    val id: Id, val name: String, val status: String = "", val address: String? = null, val version: String? = null, val capacity: Capacity? = null,
    val lastSeenAt: Time? = null, val createdAt: Time? = null, val meshIndex: Int? = null, val meshEndpoint: String? = null,
    /** The servers it has had no word from for minutes (ADR 0085). */
    val meshUnreachable: List<String>? = null,
    val schedulable: Boolean = true, val online: Boolean = false, val services: Int? = null, val volumes: Int? = null, val controlPlane: Boolean? = null,
    /** False for a server behind a router (ADR 0085). */
    @SerialName("public") val isPublic: Boolean? = null,
    /** The installation is reached through a Cloudflare Tunnel (ADR 0086). */
    val tunnel: Boolean? = null,
    /** It builds for the others and takes no new services (ADR 0120). An older installation says neither of these. */
    val buildServer: Boolean? = null,
    /** It can be made one; where it is one, another server runs what it builds. */
    val canBuild: Boolean? = null,
) {
    @Serializable
    data class Capacity(
        val os: String? = null, val arch: String? = null, val cpus: Double? = null, val cpuPercent: Double? = null, val memoryBytes: Double? = null, val memoryUsed: Double? = null,
        val diskBytes: Double? = null, val diskFree: Double? = null, val docker: String? = null, val load1: Double? = null, val storage: ServerStorage? = null,
    )

    val joining: Boolean get() = status == "pending"
    /** It runs Servera itself. */
    val leads: Boolean get() = controlPlane == true
    val builds: Boolean get() = buildServer == true
    /** Nothing on the internet reaches it (ADR 0085). */
    val behindRouter: Boolean get() = isPublic == false
    /** Services can be put on it now: what the server asks before it picks one (nodes.go, takesWork). */
    val takesWork: Boolean get() = online && schedulable && !behindRouter

    /** The address it is reached at from outside: its own, else its private network's outer one. */
    val publicAddress: String? get() =
        if (behindRouter || tunnel == true) null else address?.ifEmpty { null } ?: meshEndpoint?.replace(Regex(""":\d+$"""), "")?.ifEmpty { null }
    val meshAddress: String? get() = meshIndex?.let { "10.127.0.$it" }
    /** Where a server without a public address is, in words. */
    val whereabouts: String? get() = if (tunnel == true) "Cloudflare Tunnel" else if (behindRouter) "Behind a router" else null
    val diskUsed: Double? get() = capacity?.run { if (diskBytes == null || diskFree == null) null else diskBytes - diskFree }

    /** The most there is of a measure. */
    fun whole(measure: ServerMeasure): Double? = when (measure) {
        ServerMeasure.CPU -> capacity?.cpus
        ServerMeasure.Memory -> capacity?.memoryBytes
        ServerMeasure.Disk -> capacity?.diskBytes
    }

    /** How much of it is taken: cores of the processor, bytes of the others. */
    internal fun used(measure: ServerMeasure): Double? = when (measure) {
        ServerMeasure.CPU -> capacity?.let { c -> c.cpuPercent?.let { share -> c.cpus?.let { share / 100 * it } } }
        ServerMeasure.Memory -> capacity?.memoryUsed
        ServerMeasure.Disk -> diskUsed
    }

    /** How full it is, in percent; null where it has not said. */
    fun usage(measure: ServerMeasure): Double? {
        if (measure == ServerMeasure.CPU) return capacity?.cpuPercent
        val used = used(measure)
        val whole = whole(measure)
        return if (used == null || whole == null || whole <= 0) null else used / whole * 100
    }

    /**
     * What is wrong with a server that answers, worst first. The limits and the words are those of the one list
     * (internal/server/needsources.go), so that the bar, the list and the page agree.
     */
    fun troubles(told: ServersTold): List<ServerTrouble> {
        val found = ArrayList<ServerTrouble>()
        val away = meshUnreachable.orEmpty()
        if (away.isNotEmpty()) found += ServerTrouble(ServerTrouble.Kind.Mesh, Tone.Danger, "Cannot reach ${away.joinToString(", ")}", "Services here do not reach those there. Check that UDP can leave this server.")
        val free = capacity?.diskFree
        val total = capacity?.diskBytes
        DiskRoom.tight(free, total)?.let { tone ->
            found += ServerTrouble(ServerTrouble.Kind.Disk, tone, "The disk is almost full", "${Format.bytes(free)} left. Backups, builds and databases fail when it is full.", metered = true)
        }
        for (disk in capacity?.storage?.disks.orEmpty().filter { it.failing })
            found += ServerTrouble(ServerTrouble.Kind.FailingDisk, Tone.Warning, "A disk shows signs of failing", "${disk.device}: ${disk.said ?: "its own check failed"}.")
        for (array in capacity?.storage?.arrays.orEmpty().filter { it.degraded }) {
            val rest = if (array.sync.isNullOrEmpty()) ": the next one that fails takes the data with it." else ", ${array.sync}."
            found += ServerTrouble(ServerTrouble.Kind.Raid, Tone.Warning, "A mirrored disk is missing", "${array.name} runs on ${array.active} of ${array.devices} disks$rest")
        }
        val used = capacity?.memoryUsed
        val memory = capacity?.memoryBytes
        if (used != null && memory != null && memory > 0 && used > memory * 0.95)
            found += ServerTrouble(ServerTrouble.Kind.Memory, Tone.Warning, "Short of memory", "Apps are stopped when it runs out.", metered = true)
        fun need(kind: String) = told.needs.firstOrNull { it.id.lowercase() == "server-$kind:$id" }
        if (builds && canBuild == false) found += ServerTrouble(ServerTrouble.Kind.Builds, Tone.Warning, "No other server runs what it builds", capacity?.arch?.ifEmpty { null }?.let { "It is $it." })
        need("disk-soon")?.let { found += ServerTrouble(ServerTrouble.Kind.DiskSoon, Tone.Warning, it.title.replace("The disk of $name", "The disk"), it.detail) }
        need("version")?.let { found += ServerTrouble(ServerTrouble.Kind.Version, Tone.Warning, "Runs an older Servera", it.detail?.replace("-", "\u2011")) }
        return found.sortedBy { it.tone != Tone.Danger }
    }

    /** No other place works this out for itself. */
    fun standing(told: ServersTold, now: Instant = Instant.now()): ServerStanding {
        if (joining) return ServerStanding(Tone.Warning, "Waiting to join", busy = true)
        if (told.updating == name) return ServerStanding(Tone.Warning, "Updating", busy = true, answers = online)
        if (!online) {
            // One that lost its connection is taken for restarting this long, as the alerts do.
            if (lastSeenAt != null && Duration.between(lastSeenAt, now) < Duration.ofMinutes(2)) return ServerStanding(Tone.Warning, "Reconnecting", busy = true)
            return ServerStanding(Tone.Danger, offlineSince(now))
        }
        val wrong = troubles(told)
        if (wrong.isNotEmpty()) return ServerStanding(wrong[0].tone, wrong.firstOrNull { !it.metered }?.title, answers = true)
        return ServerStanding(Tone.Success, if (builds) "Build server" else if (schedulable) null else "Takes no new services", answers = true)
    }

    /**
     * What becomes of what runs on a server that is away (docs/guides/servers.md, "When a server is lost"): what
     * keeps no data starts on the others, except off a server behind a router.
     */
    fun meanwhile(contents: ServerContents?, canMove: Boolean, servers: List<ServerNode> = emptyList()): String? {
        // Known also when Servera restarted since: no other build server is there to build instead.
        val stuck = builds && !contents?.buildsFor.isNullOrEmpty() && servers.none { it.id != id && it.builds && it.online }
        return listOfNotNull(runsMeanwhile(contents, canMove, stuck), if (stuck) "What is built on it cannot be deployed until it is back." else null).ifEmpty { null }?.joinToString(" ")
    }

    private fun runsMeanwhile(contents: ServerContents?, canMove: Boolean, stuck: Boolean): String? {
        if (contents == null || !contents.reported) return null
        if (contents.services.isEmpty()) return if (contents.volumes.isEmpty() && !stuck) "Nothing waits for it." else null
        if (behindRouter || !canMove) return "Its services start again when it is back."
        return when (contents.services.count { s -> contents.volumes.any { it.serviceId == s.serviceId && it.environmentId == s.environmentId } }) {
            0 -> "Its services start on your other servers."
            contents.services.size -> "Its services wait for it: their data is there."
            else -> "Its services with a volume wait for it. The others start on your other servers."
        }
    }

    /** What its menu offers of what it is there for. `several`: there are servers besides this one. `lost`: what ends with it as a build server. */
    fun uses(several: Boolean, lost: String?): List<ServerUse> = when {
        builds -> listOf(ServerUse.EndBuilds(asks = lost != null))
        !several && schedulable -> emptyList()
        else -> listOfNotNull(if (schedulable) ServerUse.Close else ServerUse.Open, ServerUse.Build.takeIf { several && canBuild == true })
    }

    /**
     * What stops deploying when this build server is one no longer, as it is the last: the services that are set to
     * use one, without their names while they are not known.
     */
    fun buildsLost(servers: List<ServerNode>, contents: ServerContents?): String? {
        if (!builds || servers.any { it.builds && it.id != id }) return null
        if (contents == null) return "What is built on it cannot be deployed until there is another build server."
        val names = contents.buildsFor.orEmpty().ifEmpty { return null }
        val who = listed(if (names.size > 4) names.take(3) + "${names.size - 3} others" else names)
        return if (names.size == 1) "$who is built on it. It cannot be deployed until there is another build server." else "$who are built on it. They cannot be deployed until there is another build server."
    }

    private fun offlineSince(now: Instant): String {
        val ago = Format.ago(lastSeenAt ?: return "Offline", now)
        return if (ago.endsWith(" ago")) "Offline for ${ago.removeSuffix(" ago")}" else "Offline since $ago"
    }

    companion object {
        /** A free name for one more server. */
        fun nextName(taken: List<String>): String {
            var n = taken.size + 1
            while ("server-$n" in taken) n++
            return "server-$n"
        }
    }
}

/** What a server's menu offers of what it is there for: whether it takes new services, or builds for the others. */
sealed class ServerUse(val label: String) {
    data object Open : ServerUse("Take New Services")
    data object Close : ServerUse("Stop Taking New Services")
    data object Build : ServerUse("Use as Build Server")
    /** `asks`: something could not be deployed without it. */
    data class EndBuilds(val asks: Boolean) : ServerUse("Stop Using as Build Server${if (asks) "…" else ""}")
}

object DiskRoom {
    private const val GIGABYTE = 1_073_741_824.0
    /** How near a disk is to full, at the limits of the alert: red once writes are about to fail. */
    fun tight(free: Double?, of: Double?): Tone? = when {
        free == null || of == null || of <= 0 || free >= of * 0.1 && free >= 5 * GIGABYTE -> null
        free < GIGABYTE -> Tone.Danger
        else -> Tone.Warning
    }
}

/** Its RAID arrays and each disk's own check, as they were last read. */
@Serializable
data class ServerStorage(val arrays: List<Array>? = null, val disks: List<Disk>? = null, val smartCheckedAt: Time? = null) {
    @Serializable
    data class Array(val name: String, val level: String = "", val devices: Int = 0, val active: Int = 0, val sync: String? = null) { val degraded: Boolean get() = active < devices }
    @Serializable
    data class Disk(val device: String, val model: String? = null, val passed: Boolean = true, val problem: String? = null, val wearPercent: Int? = null) {
        val said: String? get() = problem?.ifEmpty { null }
        val failing: Boolean get() = !passed || said != null
    }
    data class Fact(val name: String, val says: String, val wrong: Boolean = false)

    /** The disks in as few lines as they need: what is well together, the rest one by one. */
    fun facts(now: Instant = Instant.now()): List<Fact> {
        val arrays = arrays.orEmpty()
        val disks = disks.orEmpty()
        fun line(vararg parts: String?) = parts.filter { !it.isNullOrEmpty() }.joinToString(" · ")
        fun level(array: Array) = array.level.uppercase().replace("RAID", "RAID ")
        fun worn(percent: Int) = "$percent%\u00a0worn"
        val (busy, whole) = arrays.partition { it.degraded || !it.sync.isNullOrEmpty() }
        val facts = busy.mapTo(ArrayList()) { Fact(it.name, line(if (it.degraded) "${it.active} of ${it.devices} disks" else "Healthy", level(it), it.sync), it.degraded) }
        if (whole.isNotEmpty()) facts += Fact(whole.map(::level).distinct().sorted().joinToString(", "), "Healthy")
        val (failing, well) = disks.partition { it.failing }
        for (disk in failing) facts += Fact(disk.device, line(disk.said ?: "Failing", disk.wearPercent?.let(::worn)), true)
        if (well.isNotEmpty()) {
            val wear = well.mapNotNull { it.wearPercent }
            val most = wear.maxOrNull()
            facts += Fact(if (failing.isEmpty()) "Disks" else "Other disks", line("${well.size} healthy", most?.let { (if (wear.any { w -> w < most }) "up to " else "") + worn(it) }))
        }
        // They are checked every hour (docs/guides/disks.md): said only once that stopped.
        if (disks.isNotEmpty() && smartCheckedAt != null && Duration.between(smartCheckedAt, now) > Duration.ofDays(1)) facts += Fact("Disks last checked", Format.ago(smartCheckedAt, now))
        return facts
    }
}

data class ServerTrouble(
    val kind: Kind, val tone: Tone, val title: String, val detail: String? = null,
    /** A meter shows it already. */
    val metered: Boolean = false,
) {
    enum class Kind { Mesh, Disk, DiskSoon, Memory, FailingDisk, Raid, Builds, Version }
    val ofDisk: Boolean get() = kind == Kind.Disk || kind == Kind.DiskSoon
}

/** The colour of a meter and its figure: that of the trouble it is about, and none while there is none. */
fun List<ServerTrouble>.tone(of: ServerMeasure): Tone? =
    firstOrNull { if (of == ServerMeasure.Disk) it.ofDisk else of == ServerMeasure.Memory && it.kind == ServerTrouble.Kind.Memory }?.tone

/** What Servera tells about its servers beside their own figures. */
data class ServersTold(
    /** The rows of the one list: only it knows how fast a disk fills up, or that an update left a server behind. */
    val needs: List<NeedsList.Need> = emptyList(),
    /** The server that is being updated now: it restarts, which is not trouble. */
    val updating: String? = null,
)

/** How a server is, in one word. */
data class ServerStanding(
    val tone: Tone,
    /** Said beside the name; nothing when it is simply online. */
    val word: String? = null,
    val busy: Boolean = false,
    /** It answers, so its figures are of now. */
    val answers: Boolean = false,
)

/** Trouble first, then what is on its way, then what is held back, then by name. */
fun List<ServerNode>.inOrder(told: ServersTold, now: Instant = Instant.now()): List<ServerNode> {
    val ranks = associate { node ->
        val s = node.standing(told, now)
        val tone = when (s.tone) { Tone.Danger -> 0; Tone.Warning, Tone.Change -> 1; Tone.Neutral -> 2; Tone.Success -> 3 }
        node.id to tone * 2 + if (s.busy || s.tone == Tone.Success && (s.word == null || node.builds)) 1 else 0
    }
    return sortedWith(compareBy<ServerNode> { ranks[it.id] }.then { a, b -> natural(a.name, b.name) })
}

private val pieces = Regex("""\d+|\D+""")
/** As people order names: "server-2" before "server-10". */
fun natural(a: String, b: String): Int {
    val words = Collator.getInstance()
    for ((one, other) in pieces.findAll(a).map { it.value }.toList().zip(pieces.findAll(b).map { it.value }.toList())) {
        val order = if (one[0].isDigit() && other[0].isDigit()) one.toBigInteger().compareTo(other.toBigInteger()) else words.compare(one, other)
        if (order != 0) return order
    }
    return a.length.compareTo(b.length)
}
