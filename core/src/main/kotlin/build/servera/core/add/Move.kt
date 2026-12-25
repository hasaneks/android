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
import java.io.IOException
import java.net.URLEncoder
import java.time.Duration
import java.time.Instant
import java.util.UUID
import kotlin.math.roundToInt

// A move from Railway or Dokploy as a person follows it: each step is read from how things are, none is ticked by
// hand (features/project/migration.ts).

/** A place a project comes from whose steps are known here. */
enum class MoveSource(val key: String, val title: String) {
    Railway("railway", "Railway"), Dokploy("dokploy", "Dokploy");

    /** What a token is asked for once the project is here: Dokploy's key stops and starts the apps. */
    val tokenNote: String get() = "${if (this == Dokploy) "It needs the right to deploy. " else ""}Used for this, and not kept"
}

@Serializable
data class Migration(
    val environments: List<MoveEnvironment> = emptyList(), val finishedAt: Time? = null, val hasToken: Boolean = false, val railwayProjectId: String = "", val railwayProjectName: String = "",
    /** Where it comes from, as "dokploy". An installation from before the second place says nothing: it is Railway. */
    val source: String? = null, val sourceUrl: String? = null, val sourceProjectId: String? = null, val sourceProjectName: String? = null,
) {
    /** Null for a place this app was not told about: the steps, the links and the token of another lead nowhere. */
    val from: MoveSource? get() = if (source == null) MoveSource.Railway else MoveSource.entries.firstOrNull { it.key == source }
    /** The project there. */
    val name: String get() = sourceProjectName ?: railwayProjectName
    /** Where it is. */
    val address: String? get() = when (from) {
        MoveSource.Railway -> "https://railway.com/project/${URLEncoder.encode(sourceProjectId ?: railwayProjectId, "UTF-8")}/settings"
        else -> sourceUrl?.takeIf { it.startsWith("https://") || it.startsWith("http://") }
    }
}

@Serializable
data class MoveEnvironment(val environmentId: Id, val services: List<Service> = emptyList(), val copies: List<Copy> = emptyList(), val cutover: Cutover? = null, val command: Command? = null) {
    @Serializable
    data class Service(
        val serviceId: Id, val name: String,
        /** Set for a database whose data the move copies. */
        val engine: String? = null,
        /** app or database. */
        val kind: String? = null,
        /** Where the volumes are mounted whose files can be copied. */
        val volumes: List<String>? = null,
        /** What the source calls what it runs. Not from an installation, or an import, from before Dokploy's data could be copied. */
        val container: String? = null,
    )
    @Serializable
    data class Copy(
        val serviceId: Id,
        /** running, done or failed. */
        val state: String,
        val startedAt: Time? = null, val finishedAt: Time? = null, val error: String? = null, val counts: List<Count>? = null,
        /** Where the volume is mounted whose files these are; null for a database. */
        val path: String? = null,
        /** What the copy left out, or may not have whole. */
        val warnings: List<String>? = null,
    ) { val id: String get() = "$serviceId${path.orEmpty()}" }
    @Serializable data class Count(val name: String, val source: Long, val target: Long)
    /** A command that was made for Dokploy's server (the server's ADR 0123) and has not sent all it is to send. It expires an hour after it was made, and later once something of it has come. */
    @Serializable data class Command(val madeAt: Time, val expiresAt: Time)

    @Serializable
    data class Cutover(
        /** running, switched, failed, moving-back or moved-back. */
        val state: String,
        val startedAt: Time? = null, val finishedAt: Time? = null, val error: String? = null, val steps: List<Step> = emptyList(), val domains: List<Domain> = emptyList(), val stopped: List<String>? = null,
        /** All the data from Dokploy was here before the switch began. */
        val copied: Boolean? = null,
        /** A person cancelled it: it is no failure. */
        val cancelled: Boolean? = null,
        /** What was not imported, and goes on running on Dokploy. */
        val others: List<String>? = null,
        /** The apps it comes from stop meanwhile. */
        val pause: Boolean? = null,
    ) {
        @Serializable data class Step(val id: String, val title: String = "", val state: String, val detail: String? = null)
        /** `mode`: cloudflare or manual. */
        @Serializable data class Domain(val domainId: Id, val hostname: String? = null, val mode: String, val proxy: Boolean? = null, val switched: Boolean = false)

        val acts: Boolean get() = state == "running" || state == "moving-back"
        val isCancelled: Boolean get() = cancelled == true
        /** It runs, has failed or was cancelled, and undoes what it did. */
        val puttingBack: Boolean get() = state == "running" && (isCancelled || steps.any { it.state == "failed" && it.id != "proxy" })
        /** It waits for its command to run on Dokploy's server. */
        val waitsForCommand: Boolean get() = state == "running" && steps.any { it.id == "command" && it.state in setOf("pending", "running") }
        /** Something it did still stands: domains it pointed here, apps it paused. */
        val canMoveBack: Boolean get() = (state == "switched" || state == "failed") && (domains.any { it.switched } || !stopped.isNullOrEmpty())
    }

    /** Each database, and each volume that can be copied, with how its copy stands. */
    val data: List<Move.Copying> get() = services.flatMap { s ->
        (listOfNotNull("".takeIf { s.engine != null }) + s.volumes.orEmpty()).map { path ->
            val id = "${s.serviceId}$path"
            val c = copies.firstOrNull { it.id == id }
            Move.Copying(id, s.serviceId, if (path.isEmpty()) s.name else "${s.name} $path", s.engine.takeIf { path.isEmpty() }, c?.state ?: "none", c?.startedAt, c?.error)
        }
    }
    /** The databases and folders that a switch copies right now. */
    val copyingNow: List<String> get() = data.filter { it.state == "running" }.map { it.name }
    val isBusy: Boolean get() = cutover?.acts == true || copies.any { it.state == "running" } || commandOut()
    /**
     * A command was made since the one that was to expire then, on another device or by somebody else: only the last one
     * works. They are told apart by when they were made, as the same one lasts longer once it runs.
     */
    fun replaces(expiresAt: Instant): Boolean = command != null && command.madeAt > expiresAt.minusSeconds(3599)
    /** It is waited for only so long. */
    fun commandOut(now: Instant = Instant.now()): Boolean = command != null && now < command.expiresAt

    /** How long the data took last time: side by side, so as long as the slowest; from Dokploy one after the other. */
    fun lastCopyTook(from: MoveSource): Duration? {
        val took = copies.filter { it.state == "done" && it.startedAt != null && it.finishedAt != null }.map { Duration.between(it.startedAt, it.finishedAt) }
        return if (from == MoveSource.Dokploy) took.reduceOrNull(Duration::plus) else took.maxOrNull()
    }
}

/** The move of one environment, read with the services it is about. */
class Move private constructor(val env: MoveEnvironment, ours: List<CanvasService>, val from: MoveSource, switches: Boolean, now: Instant) {
    enum class Kind { Bring, Data, Services, Switch, Finish }
    enum class State { Done, Now, Later }

    /** `detail`: the numbers behind it, for whoever wants them. */
    data class Result(val text: String? = null, val at: Instant? = null, val warns: Boolean = false, val detail: List<String> = emptyList())
    data class Step(val id: Kind, val title: String, val state: State, val result: Result? = null)
    /** A database, or a volume of a service: that has no `engine`. `state`: none, running, done or failed. */
    data class Copying(val id: String, val service: UUID, val name: String, val engine: String?, val state: String, val since: Instant?, val error: String?)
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
    /** What the data step is made of. */
    val data: List<Copying> = if (from == MoveSource.Dokploy) sent(env, ours, now) else env.data
    /** A command for Dokploy's server is out, and more is to come of it. */
    val waiting: Boolean = from == MoveSource.Dokploy && env.commandOut(now)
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
        val acting = co?.acts == true
        val failed = co?.state == "failed"
        // While a switch acts, failed or is done, what comes before it is behind the person.
        val past = switched || acting || failed
        // The map is read a little after the move: right after a Move Back it still has the domains here.
        val justBack = co?.state == "moved-back" && co.finishedAt?.let { Duration.between(it, now).seconds < 60 } == true
        // Somebody pointed the domains here, without a switch.
        val here = !past && !justBack && domains.isNotEmpty() && domains.all { it.here }
        val busy = rest.size > problems.size

        val whole = data.all { it.state == "done" }
        // Somebody copies, or did, apart from a switch: what is newer than one that ended is not its own.
        val ended = if (co == null) Instant.MIN else co.finishedAt ?: Instant.MAX
        val copied = !acting && (waiting || data.any { (it.since ?: Instant.MIN) > ended })
        // From Dokploy the switch copies too, with the one command it needs anyway: copying first is a choice.
        val first = from == MoveSource.Railway || !switches || domains.isEmpty() || here || copied || if (co?.state == "running") co.copied == true else whole

        val list = buildList {
            add(Triple(Kind.Bring, "Import the project", null as Result?) to true)
            if (data.isNotEmpty() && first) add(Triple(Kind.Data, "Copy the data", compared(env, from, data)) to (acting || switched || failed && !copied || whole && !waiting))
            add(Triple(Kind.Services, "Check the services", null) to (past || problems.isEmpty() && !busy))
            if ((from == MoveSource.Railway || switches) && (co != null || domains.isNotEmpty() || from == MoveSource.Railway && data.isNotEmpty())) {
                val title = if (co?.state == "moving-back") "Move back to ${from.title}" else if (domains.isEmpty()) "Copy the data a last time" else "Switch to Servera"
                add(Triple(Kind.Switch, title, if (switched) Result(at = co?.finishedAt) else null) to if (switched) leftByHand.isEmpty() else here)
            }
            add(Triple(Kind.Finish, "Finish the move", null) to false)
        }
        done = list.indexOfFirst { !it.second }
        steps = list.mapIndexed { i, (step, _) -> Step(step.first, step.second, if (i < done) State.Done else if (i == done) State.Now else State.Later, step.third.takeIf { i < done }) }
        val broken = problems.any { it.condition.word.tone == Tone.Danger || it.condition.lastFailed == true }
        tone = when (steps[done].id) {
            Kind.Data -> if (data.any { it.state == "failed" }) Tone.Danger else if (waiting || data.any { it.state == "running" }) Tone.Warning else null
            Kind.Services -> if (broken) Tone.Danger else if (busy) Tone.Warning else null
            Kind.Switch -> if (failed && co?.isCancelled != true) Tone.Danger else if (acting) Tone.Warning else null
            Kind.Bring, Kind.Finish -> null
        }
    }

    /** What a new command is for: each service that something is missing of, or all when nothing is. */
    val missing: List<Copying> get() {
        val of = data.filter { it.state != "done" }.map { it.service }
        return if (of.isEmpty()) data else data.filter { it.service in of }
    }

    /** Imported from Dokploy before its data could be copied (v0.1.0-rc.51): nothing says what it was there. */
    val startedEmpty: List<CanvasService> get() = if (from != MoveSource.Dokploy) emptyList() else services.filter { s ->
        val was = env.services.firstOrNull { it.serviceId == s.id }
        was != null && was.container == null && (was.kind == "database" || !s.volumes.isNullOrEmpty())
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

    /** The addresses the services have here: their own domains still lead to where they come from. */
    fun triable(installation: Installation): List<Address> = services.mapNotNull { s -> s.domains?.firstOrNull { it.kind == "generated" }?.let { Address(s.id, s.service.name, installation.url(it.shown)) } }

    companion object {
        /** Null while its services are not known yet. `switches`: the installation can switch from Dokploy; one from before leaves the domains to the person. */
        fun read(env: MoveEnvironment, canvas: List<CanvasService>, from: MoveSource = MoveSource.Railway, switches: Boolean = true, now: Instant = Instant.now()): Move? =
            canvas.filter { s -> env.services.any { it.serviceId == s.id } }.takeIf { it.isNotEmpty() }?.let { Move(env, it, from, switches, now) }

        /** From Dokploy: without what was deleted here since, and what failed before is waited for again once a new command is out. */
        private fun sent(env: MoveEnvironment, services: List<CanvasService>, now: Instant): List<Copying> {
            // The server keeps a path without a slash at its end.
            val here = services.flatMapTo(HashSet()) { s -> listOf("${s.id}") + s.volumes.orEmpty().mapNotNull { it.mountPath }.map { "${s.id}${it.trimEnd('/').ifEmpty { "/" }}" } }
            // A new command ends the copy it takes the place of, a moment after it was made.
            val since = env.command?.takeIf { env.commandOut(now) }?.madeAt?.plusSeconds(10)
            return env.data.filter { it.id in here }.map { d ->
                val at = env.copies.firstOrNull { it.id == d.id }?.finishedAt
                if (d.state == "failed" && since != null && at != null && at < since) d.copy(state = "none", error = null) else d
            }
        }

        private val items = mapOf("postgres" to ("row" to "table"), "mysql" to ("row" to "table"), "mongo" to ("document" to "collection"), "redis" to ("key" to ""))
        private fun plural(n: Long, one: String) = "${Format.count(n)} ${if (n == 1L) one else "${one}s"}"

        /**
         * What counting on both sides found after the last copy. Railway's apps write on meanwhile, so a
         * difference is worth a look only once they were switched: until then it says when the copy was. Of a copy
         * from Dokploy, which can be the only one, it is always told, with what was left out.
         */
        private fun compared(env: MoveEnvironment, from: MoveSource, data: List<Copying>): Result? {
            val copies = data.mapNotNull { d -> env.copies.firstOrNull { it.id == d.id && it.state == "done" }?.let { d to it } }
            if (copies.isEmpty()) return null
            val warnings = copies.flatMap { (d, c) -> c.warnings.orEmpty().map { w -> "${env.services.firstOrNull { it.serviceId == d.service }?.name ?: d.name}: $w" } }
            val databases = copies.filter { it.first.engine != null }
            fun short(name: String) = name.removePrefix("public.")
            fun known(c: MoveEnvironment.Count) = c.source >= 0 && c.target >= 0
            val differ = databases.flatMap { it.second.counts.orEmpty() }.filter { known(it) && it.source != it.target }
            if (differ.isNotEmpty() && (from == MoveSource.Dokploy || env.cutover?.state == "switched")) return Result(
                "${ImportWords.names(differ.map { short(it.name) }, 2)} ${if (differ.size > 1) "differ" else "differs"}", warns = true,
                detail = differ.map { "${short(it.name)}: ${Format.count(it.source)} on ${from.title}, ${Format.count(it.target)} here" } + warnings,
            )
            if (warnings.isNotEmpty()) return Result(Format.plural(warnings.size, "warning"), warns = true, detail = warnings)
            val detail = databases.mapNotNull { (d, c) ->
                val counts = c.counts?.ifEmpty { null } ?: return@mapNotNull null
                val (item, unit) = items[d.engine] ?: return@mapNotNull null
                "${d.name}: ${plural(counts.sumOf { maxOf(it.target, 0) }, item)}${if (unit.isEmpty()) "" else " in ${Format.plural(counts.size, unit)}"}"
            }
            val counted = databases.isNotEmpty() && databases.size == data.count { it.engine != null } && databases.all { (_, c) -> !c.counts.isNullOrEmpty() && c.counts.all(::known) }
            return if (counted && differ.isEmpty()) Result("Same as on ${from.title}", detail = detail) else Result(at = copies.mapNotNull { it.second.finishedAt }.maxOrNull(), detail = detail)
        }
    }
}

/** GET /projects/{id}/migration/cutover: what a switch would do. */
@Serializable
data class SwitchPlan(
    val apps: List<String> = emptyList(), val databases: List<String> = emptyList(), val domains: List<Domain> = emptyList(),
    /** What stands in the way. */
    val blocker: String? = null, val hasToken: Boolean = false,
    /** Nothing from an installation that switches from Railway alone. */
    val source: String? = null,
    /** All the data from Dokploy is here already. */
    val copied: Boolean? = null,
    /** Apps that ran in the Swarm mode Global, which Dokploy cannot stop: until that is changed there, a switch that pauses the apps is refused. */
    val global: List<String>? = null,
) {
    @Serializable data class Record(val type: String, val name: String, val value: String)
    @Serializable data class Entry(val type: String, val content: String)
    @Serializable data class Change(val action: String, val before: Entry? = null, val after: Entry? = null)
    @Serializable data class Changes(val changes: List<Change>? = null, val hash: String)
    /** `mode`: cloudflare, manual or here. */
    @Serializable
    data class Domain(val domainId: Id, val hostname: String, val mode: String, val proxy: Boolean? = null, val note: String? = null, val plan: Changes? = null, val records: List<Record>? = null)

    /** Pausing keeps what is written during the copy; without a copy, or while a person changes records, it only costs. */
    fun pausesAtFirst(copy: Boolean = true): Boolean = copy && databases.isNotEmpty() && domains.none { it.mode == "manual" }
    val from: MoveSource get() = MoveSource.entries.firstOrNull { it.key == source } ?: MoveSource.Railway
    /** Whether the switch needs the token, or Dokploy's key, typed again. `owes`: an earlier try could not start all of the apps there again. */
    fun needsToken(pause: Boolean, owes: Boolean): Boolean = !hasToken && (pause || if (from == MoveSource.Dokploy) owes else databases.isNotEmpty())
    /** The records that were reviewed: the server refuses when Cloudflare has others by now. */
    val reviewed: Map<String, String> get() = domains.filter { it.mode == "cloudflare" && it.plan != null }.associate { it.domainId.toString() to it.plan!!.hash }

    enum class Kind { Command, Pause, Copy, Dns, Certificate, Proxy, Hand }
    /** `domains`: those the step changes, each with its records. */
    data class Step(val id: Kind, val title: String, val note: String? = null, val domains: List<Domain> = emptyList())

    /** What it does, in order, under the same names as while it runs. Without `copy` what was written on Dokploy since the last one stays there. */
    fun steps(pause: Boolean, copyTook: Duration?, copy: Boolean = true): List<Step> = buildList {
        val ours = domains.filter { it.mode == "cloudflare" }
        val hand = domains.filter { it.mode == "manual" }
        val proxied = ours.filter { it.proxy == true }
        val data = databases.isNotEmpty() && copy
        // From Dokploy nothing may have been copied before, or only some of it: that tells no time.
        val unknown = data && from == MoveSource.Dokploy && (copied != true || copyTook == null)
        if (data && from == MoveSource.Dokploy) add(Step(Kind.Command, "Run one command on Dokploy’s server", "You get it next. Nothing stops before it runs"))
        if (apps.isNotEmpty()) {
            // As long as the copy takes, and a minute for the records and their certificates.
            val takes = (if (data) copyTook ?: Duration.ofMinutes(1) else Duration.ZERO) + Duration.ofMinutes(if (ours.isEmpty()) 0 else 1)
            val down = if (hand.isNotEmpty()) "Down until you have changed the records below" else if (unknown) "Down for as long as the copy takes" else "Down for ${about(takes)}"
            val swarm = global.orEmpty()
            val more = swarm.size > 1
            add(Step(Kind.Pause, "Pause the apps on ${from.title}", when {
                pause && swarm.isNotEmpty() -> "${ImportWords.names(swarm)} ran in the Swarm mode Global, which ${from.title} cannot stop. Set ${if (more) "them" else "it"} to Replicated there, " +
                    "remove ${if (more) "their services" else "its service"} with docker service rm and deploy again first"
                pause -> if (hand.isNotEmpty() || !data) down else "$down, so that nothing written there is lost"
                data -> "No downtime, but what is written there meanwhile is left behind"
                else -> "No downtime"
            }))
        }
        if (databases.isNotEmpty() && !copy) add(Step(Kind.Copy, "Copy the data a last time", "What was written on ${from.title} since the last copy stays there"))
        if (data) add(Step(Kind.Copy, if (copied == true || from == MoveSource.Railway) "Copy the data a last time" else "Copy the data", "${ImportWords.names(databases, 4)}, with a backup of what is here first"))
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

/** A command for Dokploy's server, as the installation gives it, once. It holds a token that works once: it is kept in memory alone, and never written down. */
@Serializable
class MoveCommand(val command: String, val expiresAt: Time) {
    override fun toString() = "MoveCommand"
}

/**
 * The command of each environment whose switch waits, for as long as it does. It holds a token that works once, which the
 * installation does not keep: what was not made here can only be made anew.
 */
class SwitchCommands private constructor(private val of: Map<UUID, One>) {
    constructor() : this(emptyMap())
    /** `again`: one was out already when this was asked for. Neither of the other two while it is made. */
    data class One(val again: Boolean, val made: MoveCommand? = null, val failure: String? = null)

    operator fun get(environment: UUID): One? = of[environment]
    /** The command that was made here is not the last one. */
    fun hasNewer(env: MoveEnvironment): Boolean = of[env.environmentId]?.made?.let { env.replaces(it.expiresAt) } == true
    /** The one that is out was made elsewhere, so it can only be made anew. */
    fun makesNew(env: MoveEnvironment): Boolean = env.command != null && (of[env.environmentId]?.made == null || hasNewer(env))
    /** Whether there is none to show, nor one on its way. */
    fun wants(env: MoveEnvironment): Boolean = of[env.environmentId].let { it == null || it.failure != null } || hasNewer(env)

    fun asked(env: MoveEnvironment) = SwitchCommands(of + (env.environmentId to One(again = env.command != null)))
    fun made(environment: UUID, command: MoveCommand) = SwitchCommands(of.mapValues { (id, one) -> if (id == environment) one.copy(made = command) else one })
    fun failed(environment: UUID, words: String) = SwitchCommands(of.mapValues { (id, one) -> if (id == environment) one.copy(failure = words) else one })
    fun without(environment: UUID) = SwitchCommands(of - environment)
    /** Those of the switches that still wait. */
    fun after(migration: Migration?) = SwitchCommands(of.filterKeys { id -> migration?.environments.orEmpty().any { it.environmentId == id && it.cutover?.waitsForCommand == true } })
}

/** What a move is asked for and told. Every change answers with the whole move; `query` names the environment in view. */
class MoveCalls(private val client: APIClient, project: UUID, private val query: Map<String, String>) {
    private val path = "/projects/$project/migration"

    @Serializable private data class Token(val serviceId: Id? = null, val token: String? = null)
    @Serializable private data class Services(val serviceIds: List<Id>?)
    @Serializable private data class Begin(val pause: Boolean, val skipCopy: Boolean?, val hashes: Map<String, String>, val token: String?)

    /** What an installation can do with a move from Dokploy; null until it has said so. */
    data class Dokploy(val copies: Boolean? = null, val switches: Boolean? = null)

    /** What was imported since says so itself, and a switch says that there is one; else the installation is asked for the addresses this goes to. */
    suspend fun dokploy(read: Migration, known: Dokploy): Dokploy {
        if (read.from != MoveSource.Dokploy || read.finishedAt != null) return known
        val copies = if (known.copies == true || read.environments.any { e -> e.services.any { it.container != null } }) true else client.knows("$path/command") ?: known.copies
        // One that copies nothing switches nothing either.
        val switches = if (known.switches == true || read.environments.any { it.cutover != null }) true else if (copies == false) false else knowsSwitch() ?: known.switches
        return Dokploy(copies, switches)
    }

    /**
     * The command of a switch asks there whether it may read: without its token the answer is that the switch is gone,
     * and an installation from before it knows no such address. It says so to everyone, where the plan of a switch is
     * for an administrator only.
     */
    private suspend fun knowsSwitch(): Boolean? = try { client.data("/api/move/switch"); null } catch (e: APIError) { when (e.status) { 410 -> true; 404 -> false; else -> null } } catch (_: IOException) { null }

    /** Null where nothing was moved. */
    suspend fun read(): Migration? = try { client.get(path) } catch (e: APIError) { if (e.status == 404) null else throw e }
    /** One database, or all of them. */
    suspend fun copy(service: UUID?, token: String?): Migration = client.call("POST", "$path/copy", Token(service, token), query)
    /** The command that sends the data of these services here, run on Dokploy's server. It takes the place of the one before it. That of a switch sends everything, so it names no services. */
    suspend fun command(services: List<UUID>?): MoveCommand = client.call("POST", "$path/command", Services(services), query)
    suspend fun moveBack(token: String?): Migration = client.call("POST", "$path/move-back", Token(token = token), query)
    suspend fun finish(): Migration = client.call("POST", "$path/finish", Token(), query)
    suspend fun plan(): SwitchPlan = client.get("$path/cutover", query)
    suspend fun begin(plan: SwitchPlan, pause: Boolean, token: String?, copy: Boolean = true): Migration = client.call("POST", "$path/cutover", Begin(pause, if (copy) null else true, plan.reviewed, token), query)
}
