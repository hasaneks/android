package build.servera.core.add

import build.servera.core.APIClient
import build.servera.core.APIError
import build.servera.core.CanvasService
import build.servera.core.DomainSummary
import build.servera.core.Format
import build.servera.core.Id
import build.servera.core.Installation
import build.servera.core.Time
import build.servera.core.Tone
import kotlinx.serialization.Serializable
import java.time.Duration
import java.time.Instant
import java.util.UUID
import kotlin.math.roundToInt

// A move from Railway as a person follows it: each step is read from how things are, none is ticked by hand
// (features/project/migration.ts).

@Serializable
data class Migration(
    val environments: List<MoveEnvironment> = emptyList(), val finishedAt: Time? = null, val hasToken: Boolean = false, val railwayProjectId: String = "", val railwayProjectName: String = "",
    /** Where it comes from, as "dokploy". An installation from before the second place says nothing: it is Railway. */
    val source: String? = null,
) {
    /** The steps, the links and the token here are Railway's: for another place they lead nowhere. */
    val fromRailway: Boolean get() = source == null || source == "railway"
}

@Serializable
data class MoveEnvironment(val environmentId: Id, val services: List<Service> = emptyList(), val copies: List<Copy> = emptyList(), val cutover: Cutover? = null) {
    /** `engine`: set for a database whose data the move copies. */
    @Serializable data class Service(val serviceId: Id, val name: String, val engine: String? = null)
    @Serializable
    data class Copy(
        val serviceId: Id,
        /** running, done or failed. */
        val state: String,
        val startedAt: Time? = null, val finishedAt: Time? = null, val error: String? = null, val counts: List<Count>? = null,
    )
    @Serializable data class Count(val name: String, val source: Long, val target: Long)

    @Serializable
    data class Cutover(
        /** running, switched, failed, moving-back or moved-back. */
        val state: String,
        val startedAt: Time? = null, val finishedAt: Time? = null, val error: String? = null, val steps: List<Step> = emptyList(), val domains: List<Domain> = emptyList(), val stopped: List<String>? = null,
    ) {
        @Serializable data class Step(val id: String, val title: String = "", val state: String, val detail: String? = null)
        /** `mode`: cloudflare or manual. */
        @Serializable data class Domain(val domainId: Id, val hostname: String? = null, val mode: String, val proxy: Boolean? = null, val switched: Boolean = false)

        val acts: Boolean get() = state == "running" || state == "moving-back"
        /** Something it did still stands: domains it pointed here, apps it paused. */
        val canMoveBack: Boolean get() = (state == "switched" || state == "failed") && (domains.any { it.switched } || !stopped.isNullOrEmpty())
    }

    val databases: List<Service> get() = services.filter { it.engine != null }
    val isBusy: Boolean get() = cutover?.acts == true || copies.any { it.state == "running" }

    /** How long the databases took last time: they are copied side by side, so as long as the slowest. */
    val lastCopyTook: Duration? get() = copies.filter { it.state == "done" && it.startedAt != null && it.finishedAt != null }.maxOfOrNull { Duration.between(it.startedAt, it.finishedAt) }
}

/** The move of one environment, read with the services it is about. */
class Move private constructor(val env: MoveEnvironment, ours: List<CanvasService>, now: Instant) {
    enum class Kind { Bring, Data, Services, Switch, Finish }
    enum class State { Done, Now, Later }

    /** `detail`: the numbers behind it, for whoever wants them. */
    data class Result(val text: String? = null, val at: Instant? = null, val warns: Boolean = false, val detail: List<String> = emptyList())
    data class Step(val id: Kind, val title: String, val state: State, val result: Result? = null)
    /** `state`: none, running, done or failed. */
    data class Database(val id: UUID, val name: String, val state: String, val since: Instant?, val error: String?)
    data class OwnDomain(val id: String, val domain: DomainSummary, val service: UUID) {
        /** Its visitors come here. */
        val here: Boolean get() = domain.dns?.state in setOf("live", "ready", "local")
    }
    data class Address(val id: UUID, val name: String, val url: String)

    val steps: List<Step>
    val done: Int
    val current: Step get() = steps[done]
    /** Work is under way, or something went wrong. */
    val tone: Tone?
    val databases = env.databases.map { d ->
        val c = env.copies.firstOrNull { it.serviceId == d.serviceId }
        Database(d.serviceId, d.name, c?.state ?: "none", c?.startedAt, c?.error)
    }
    /** The services that came over, as they are on the map now. */
    val services = ours
    val domains = ours.flatMap { s -> s.domains.orEmpty().filter { it.kind == "custom" }.map { OwnDomain(it.id?.toString() ?: it.hostname, it, s.id) } }
    /** Services a person has to look at. */
    val problems: List<CanvasService>
    /** How many should run, and how many do. */
    val all: Int
    val well: Int

    init {
        val rest = ours.filter { !it.condition.serves && it.condition.now != "stopped" }
        problems = rest.filter { !it.condition.word.busy }
        all = ours.count { it.condition.now != "stopped" }
        well = all - rest.size

        val co = env.cutover
        val switched = co?.state == "switched"
        // While a switch acts, failed or is done, what comes before it is behind the person.
        val past = switched || co?.acts == true || co?.state == "failed"
        // The map is read a little after the move: right after a Move Back it still has the domains here.
        val justBack = co?.state == "moved-back" && co.finishedAt?.let { Duration.between(it, now).seconds < 60 } == true
        val busy = rest.size > problems.size

        val list = buildList {
            add(Triple(Kind.Bring, "Import the project", null as Result?) to true)
            if (databases.isNotEmpty()) add(Triple(Kind.Data, "Copy the data", compared(env)) to (past || databases.all { it.state == "done" }))
            add(Triple(Kind.Services, "Check the services", null) to (past || problems.isEmpty() && !busy))
            if (co != null || domains.isNotEmpty() || databases.isNotEmpty()) {
                val title = if (co?.state == "moving-back") "Move back to Railway" else if (domains.isEmpty()) "Copy the data a last time" else "Switch to Servera"
                val there = if (switched) leftByHand.isEmpty() else !past && !justBack && domains.isNotEmpty() && domains.all { it.here }
                add(Triple(Kind.Switch, title, if (switched) Result(at = co?.finishedAt) else null) to there)
            }
            add(Triple(Kind.Finish, "Finish the move", null) to false)
        }
        done = list.indexOfFirst { !it.second }
        steps = list.mapIndexed { i, (step, _) -> Step(step.first, step.second, if (i < done) State.Done else if (i == done) State.Now else State.Later, step.third.takeIf { i < done }) }
        val broken = problems.any { it.condition.word.tone == Tone.Danger || it.condition.lastFailed == true }
        tone = when (steps[done].id) {
            Kind.Data -> if (databases.any { it.state == "failed" }) Tone.Danger else if (databases.any { it.state == "running" }) Tone.Warning else null
            Kind.Services -> if (broken) Tone.Danger else if (busy) Tone.Warning else null
            Kind.Switch -> if (co?.state == "failed") Tone.Danger else if (co?.acts == true) Tone.Warning else null
            Kind.Bring, Kind.Finish -> null
        }
    }

    /** After a switch, the domains whose record only the person can change and has not yet. */
    val leftByHand: List<OwnDomain> get() {
        val co = env.cutover?.takeIf { it.state == "switched" } ?: return emptyList()
        val hand = co.domains.filter { it.mode == "manual" }.map { it.domainId.toString() }
        return domains.filter { it.id in hand && !it.here }
    }

    /** After a switch, the domains Cloudflare's proxy was on for and could not be turned back on. */
    val withoutProxy: List<OwnDomain> get() {
        val co = env.cutover?.takeIf { co -> co.state == "switched" && co.steps.any { it.id == "proxy" && it.state == "failed" } } ?: return emptyList()
        val had = co.domains.filter { it.proxy == true && it.switched }.map { it.domainId.toString() }
        // The records say it no more once somebody turned it on: then the name is behind the proxy again.
        return domains.filter { it.id in had && it.domain.dns?.state != "proxied" }
    }

    /** The addresses the services have here: their own domains still lead to Railway. */
    fun triable(installation: Installation): List<Address> = services.mapNotNull { s -> s.domains?.firstOrNull { it.kind == "generated" }?.let { Address(s.id, s.service.name, installation.url(it.shown)) } }

    companion object {
        /** Null while its services are not known yet. */
        fun read(env: MoveEnvironment, canvas: List<CanvasService>, now: Instant = Instant.now()): Move? =
            canvas.filter { s -> env.services.any { it.serviceId == s.id } }.takeIf { it.isNotEmpty() }?.let { Move(env, it, now) }

        private val items = mapOf("postgres" to ("row" to "table"), "mysql" to ("row" to "table"), "mongo" to ("document" to "collection"), "redis" to ("key" to ""))
        private fun plural(n: Long, one: String) = "${Format.count(n)} ${if (n == 1L) one else "${one}s"}"

        /**
         * What counting on both sides found after the last copy. Railway's apps write on meanwhile, so a
         * difference is worth a look only once they were switched: until then it says when the copy was.
         */
        private fun compared(env: MoveEnvironment): Result? {
            val copies = env.databases.mapNotNull { d -> env.copies.firstOrNull { it.serviceId == d.serviceId && it.state == "done" }?.let { d to it } }
            if (copies.isEmpty()) return null
            fun short(name: String) = name.removePrefix("public.")
            fun known(c: MoveEnvironment.Count) = c.source >= 0 && c.target >= 0
            val differ = copies.flatMap { it.second.counts.orEmpty() }.filter { known(it) && it.source != it.target }
            if (differ.isNotEmpty() && env.cutover?.state == "switched") return Result(
                "${ImportWords.names(differ.map { short(it.name) }, 2)} ${if (differ.size > 1) "differ" else "differs"}", warns = true,
                detail = differ.map { "${short(it.name)}: ${Format.count(it.source)} on Railway, ${Format.count(it.target)} here" },
            )
            val detail = copies.mapNotNull { (d, c) ->
                val counts = c.counts?.ifEmpty { null } ?: return@mapNotNull null
                val (item, unit) = items[d.engine] ?: return@mapNotNull null
                "${d.name}: ${plural(counts.sumOf { maxOf(it.target, 0) }, item)}${if (unit.isEmpty()) "" else " in ${Format.plural(counts.size, unit)}"}"
            }
            val counted = copies.size == env.databases.size && copies.all { (_, c) -> !c.counts.isNullOrEmpty() && c.counts.all(::known) }
            return if (counted && differ.isEmpty()) Result("Same as on Railway", detail = detail) else Result(at = copies.mapNotNull { it.second.finishedAt }.maxOrNull(), detail = detail)
        }
    }
}

/** GET /projects/{id}/migration/cutover: what a switch would do. */
@Serializable
data class SwitchPlan(
    val apps: List<String> = emptyList(), val databases: List<String> = emptyList(), val domains: List<Domain> = emptyList(),
    /** What stands in the way; it ends by itself. */
    val blocker: String? = null, val hasToken: Boolean = false,
) {
    @Serializable data class Record(val type: String, val name: String, val value: String)
    @Serializable data class Entry(val type: String, val content: String)
    @Serializable data class Change(val action: String, val before: Entry? = null, val after: Entry? = null)
    @Serializable data class Changes(val changes: List<Change>? = null, val hash: String)
    /** `mode`: cloudflare, manual or here. */
    @Serializable
    data class Domain(val domainId: Id, val hostname: String, val mode: String, val proxy: Boolean? = null, val note: String? = null, val plan: Changes? = null, val records: List<Record>? = null)

    /** Pausing keeps what is written during the copy; without a copy, or while a person changes records, it only costs. */
    val pausesAtFirst: Boolean get() = databases.isNotEmpty() && domains.none { it.mode == "manual" }
    /** The records that were reviewed: the server refuses when Cloudflare has others by now. */
    val reviewed: Map<String, String> get() = domains.filter { it.mode == "cloudflare" && it.plan != null }.associate { it.domainId.toString() to it.plan!!.hash }

    enum class Kind { Pause, Copy, Dns, Certificate, Proxy, Hand }
    /** `domains`: those the step changes, each with its records. */
    data class Step(val id: Kind, val title: String, val note: String? = null, val domains: List<Domain> = emptyList())

    /** What it does, in order, under the same names as while it runs. */
    fun steps(pause: Boolean, copyTook: Duration?): List<Step> = buildList {
        val ours = domains.filter { it.mode == "cloudflare" }
        val hand = domains.filter { it.mode == "manual" }
        val proxied = ours.filter { it.proxy == true }
        val data = databases.isNotEmpty()
        if (apps.isNotEmpty()) {
            // As long as the copy takes, and a minute for the records and their certificates.
            val takes = (if (data) copyTook ?: Duration.ofMinutes(1) else Duration.ZERO) + Duration.ofMinutes(if (ours.isEmpty()) 0 else 1)
            val down = if (hand.isEmpty()) "Down for ${about(takes)}" else "Down until you have changed the records below"
            add(Step(Kind.Pause, "Pause the apps on Railway", when {
                pause -> if (hand.isNotEmpty() || !data) down else "$down, so that nothing written there is lost"
                data -> "No downtime, but what is written there meanwhile is left behind"
                else -> "No downtime"
            }))
        }
        if (data) add(Step(Kind.Copy, "Copy the data a last time", "${ImportWords.names(databases, 4)}, with a backup of what is here first"))
        if (ours.isNotEmpty()) {
            add(Step(Kind.Dns, "Point the domains here", domains = ours))
            add(Step(Kind.Certificate, "Wait for the certificates"))
        }
        if (proxied.isNotEmpty()) add(Step(Kind.Proxy, "Turn Cloudflare’s proxy back on", if (proxied.size < ours.size) ImportWords.names(proxied.map { it.hostname }) else null))
        if (hand.isNotEmpty()) add(Step(Kind.Hand, if (isEmpty()) "Change these records yourself" else "Then change these records yourself", domains = hand))
    }

    companion object {
        /** "about a minute", "about 12 minutes", "about 3 hours": as far as anyone can know. */
        fun about(time: Duration): String {
            val minutes = (time.toMillis() / 60_000.0).roundToInt()
            return if (minutes <= 1) "about a minute" else if (minutes < 90) "about $minutes minutes" else "about ${(minutes / 60.0).roundToInt()} hours"
        }
    }
}

/** What a move is asked for and told. Every change answers with the whole move; `query` names the environment in view. */
class MoveCalls(private val client: APIClient, project: UUID, private val query: Map<String, String>) {
    private val path = "/projects/$project/migration"

    @Serializable private data class Token(val serviceId: Id? = null, val token: String? = null)
    @Serializable private data class Begin(val pause: Boolean, val hashes: Map<String, String>, val token: String?)

    /** Null where nothing was moved. */
    suspend fun read(): Migration? = try { client.get(path) } catch (e: APIError) { if (e.status == 404) null else throw e }
    /** One database, or all of them. */
    suspend fun copy(service: UUID?, token: String?): Migration = client.call("POST", "$path/copy", Token(service, token), query)
    suspend fun moveBack(token: String?): Migration = client.call("POST", "$path/move-back", Token(token = token), query)
    suspend fun finish(): Migration = client.call("POST", "$path/finish", Token(), query)
    suspend fun plan(): SwitchPlan = client.get("$path/cutover", query)
    suspend fun begin(plan: SwitchPlan, pause: Boolean, token: String?): Migration = client.call("POST", "$path/cutover", Begin(pause, plan.reviewed, token), query)
}
