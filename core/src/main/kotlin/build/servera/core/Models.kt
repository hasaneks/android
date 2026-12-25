package build.servera.core

import kotlinx.serialization.KSerializer
import kotlinx.serialization.SerialName
import kotlinx.serialization.Serializable
import kotlinx.serialization.builtins.ListSerializer
import kotlinx.serialization.descriptors.PrimitiveKind
import kotlinx.serialization.descriptors.PrimitiveSerialDescriptor
import kotlinx.serialization.encoding.Decoder
import kotlinx.serialization.encoding.Encoder
import java.time.Instant

// The parts of Servera's API types the app shows, named as the OpenAPI document names them.

@Serializable data class PairRequest(val code: String, val name: String, val model: String)
@Serializable data class PairResponse(val token: String, val deviceId: Id, val installationId: Id, val version: String)

/** GET /me: who is signed in, and what they are part of. */
@Serializable
data class Me(
    val user: User, val workspaces: List<Workspace>? = null, val invitations: List<Invitation>? = null, val baseDomain: String? = null,
    /** How it is open to everyone; "none" while it is not. */
    val door: String? = null,
) {
    @Serializable
    data class User(
        val id: Id? = null, val email: String, val name: String, val twoStep: Boolean? = null,
        /** A passkey of theirs would work at the installation's address. */
        val confirmsWithPasskey: Boolean? = null,
        /** An administrator of the installation (servers, settings, upgrades). */
        val admin: Boolean? = null,
        /** Their picture's address (ADR 0084), or null: the initials show instead. */
        val avatar: String? = null,
    )
    @Serializable data class Workspace(val id: Id, val name: String, val slug: String? = null, val role: String? = null, val logo: String? = null)
    @Serializable data class Invitation(val id: Id, val workspace: String? = null, val role: String? = null, val invitedBy: String? = null)
}

@Serializable
data class EnvironmentSummary(
    val id: Id, val name: String, val services: Int, val running: Int, val failing: Int, val deploying: Int,
    /** A pull request's, which comes and goes with it. */
    val preview: Boolean? = null,
)

@Serializable
data class ProjectSummary(
    val id: Id, val workspaceId: Id? = null, val name: String, val description: String? = null,
    /** The address of the project's logo on its installation (/api/v1/projects/…/logo?v=…). */
    val logo: String? = null, val favorite: Boolean? = null, val updatedAt: Time? = null, val createdAt: Time? = null,
    val services: Int, val running: Int, val failing: Int, val deploying: Int,
    val environments: List<EnvironmentSummary>? = null, val preview: List<ServicePreview>? = null,
    /** Which service uses which, in the environment the project opens with. */
    val connections: List<Connection>? = null,
) {
    /** When something last happened in the project: its newest deployment, or its own last change. */
    val lastActivity: Instant get() = listOfNotNull(preview?.mapNotNull { it.at }?.maxOrNull(), updatedAt).maxOrNull() ?: Instant.EPOCH
}

/** A service as a project card shows it: what it is and its latest deployment's state. */
@Serializable
data class ServicePreview(
    val id: Id, val name: String, val kind: String, val template: String, val icon: String, val sourceType: String, val repo: String? = null,
    val image: String? = null, val status: String? = null, val at: Time? = null, val canvasX: Double? = null, val canvasY: Double? = null,
    /** It keeps a volume, which hangs under its card. */
    val volume: Boolean? = null, val state: ServiceState? = null,
    /** Its volumes in every environment. */
    val volumes: List<Volume>? = null,
) {
    @Serializable data class Volume(val id: Id, val name: String, val environmentId: Id? = null)
}

/** A service as the server says it is (ADR 0101): no screen works this out for itself. */
@Serializable
data class ServiceState(
    /** none, online, scheduled, idle, asleep, down, stopped or unknown. */
    @SerialName("is") val now: String,
    /** What a newer deployment is doing, if one is on its way. */
    val doing: String? = null,
    val lastFailed: Boolean? = null,
    /** Beside `lastFailed`: it did not fail by itself, it was held back (ADR 0105). */
    val lastHeld: Boolean? = null,
) {
    /** In one word: what a newer deployment is doing, else what the service is. */
    val word: Word get() = doing?.let(Words::deployment) ?: Words.service(now)
    /** Beside the word, when the newest deployment failed and an older one still serves. */
    val note: Word? get() = if (lastFailed == true && doing == null) (if (lastHeld == true) Words.lastHeld else Words.lastFailed) else null
    /** Visitors, or whoever uses it, get an answer. */
    val serves: Boolean get() = now in setOf("online", "scheduled", "idle", "asleep")
}

@Serializable data class Canvas(val services: List<CanvasService>, val connections: List<Connection>? = null)

/** A service's use of another, from the canvas answer: `from` reads a variable `to` provides. */
@Serializable
data class Connection(
    val from: Id, val to: Id,
    /** The variables that lead there. An older installation does not name them. */
    val keys: List<String>? = null,
)

/** The first account of an app made from a template, while its variables still hold it. */
@Serializable data class FirstSignIn(val passwordVariable: String, val path: String? = null, val user: String? = null, val userVariable: String? = null)

/** Something in a service that works but needs a person. */
@Serializable
data class Attention(
    val kind: String, val title: String, val detail: String? = null, val tab: String = "", val section: String? = null,
    /** The row of that section it is about. */
    val target: String? = null,
    /** Only worth doing: it is in the list of the whole installation, not among what the service needs. */
    val idea: Boolean? = null,
    /** Something is lost, although the service runs: red, and before what else its card could say. */
    val broken: Boolean? = null,
    /** A deleted service whose return mends it. */
    val deleted: Gone? = null,
    /** The ports it listens on, where nothing answers on the one it is asked at. */
    val ports: List<Int>? = null,
) {
    @Serializable data class Gone(val id: Id, val name: String)

    /** Where it is fixed, in words: the button that takes you there. */
    val place: String get() = when {
        tab == "variables" -> "Variables"
        kind == "port" -> "Port"
        kind == "secret" -> "Deployment"
        section == "networking" -> "Domains"
        section == "source" -> "Source"
        else -> "Settings"
    }
}

@Serializable
data class CanvasService(
    val service: Service, val config: ServiceConfig? = null, val deployment: Deployment? = null,
    /** A newer deployment on its way, while one runs. */
    val next: Deployment? = null,
    val domains: List<DomainSummary>? = null, val volumes: List<VolumeSummary>? = null, val replicas: List<Replica>? = null,
    val cpuPercent: Double? = null, val memoryMB: Double? = null, val idle: Boolean? = null, val asleep: Boolean? = null,
    /** What waits for a deploy: settings or variables edited since the live deployment. */
    val settingsChanged: Boolean? = null, val variablesChanged: Boolean? = null, val changes: Int? = null,
    /** The newest deployment failed with just what waits: as it is, it would fail again. */
    val justFailed: Boolean? = null,
    val attention: List<Attention>? = null,
    /** Who to sign in as the first time, where the template made an account. */
    val signIn: FirstSignIn? = null,
    /** The deployment that failed while an older one still serves. */
    val failed: Deployment? = null,
    private val state: ServiceState? = null,
) {
    val id get() = service.id

    /** How it is. An installation from before the server said so (1.12) leaves it to its deployments. */
    val condition: ServiceState get() {
        state?.let { return it }
        next?.let { return ServiceState(if (deployment?.status == DeploymentStatus.Active) "online" else "none", it.phase) }
        val d = deployment ?: return ServiceState("none")
        if (d.inProgress) return ServiceState("none", d.phase)
        return ServiceState(when (d.status) {
            DeploymentStatus.Active -> if (asleep == true) "asleep" else if (idle == true) "idle" else if (config?.deploy?.cronSchedule.isNullOrEmpty()) "online" else "scheduled"
            DeploymentStatus.Failed, DeploymentStatus.Crashed -> "down"
            DeploymentStatus.Removed -> "stopped"
            else -> "none"
        })
    }

    /** What changed since its deployment and waits for the next one (lib/pending.ts). */
    val pending: Int get() {
        if (deployment == null || deployment.status == DeploymentStatus.Removed || service.kind == "bucket") return 0
        val settings = settingsChanged == true
        val variables = variablesChanged == true
        return if (settings || variables) maxOf(changes ?: 0, (if (settings) 1 else 0) + (if (variables) 1 else 0)) else 0
    }

    /**
     * With a deployment that just started, as the server will tell of it: at work, and what was changed goes
     * along. The one that runs stays its deployment until the new one is live.
     */
    fun started(d: Deployment): CanvasService {
        val item = if (deployment != null && deployment.status != DeploymentStatus.Removed) copy(next = d) else copy(deployment = d)
        val told = item.copy(state = state?.copy(doing = d.phase))
        // An older one deployed again takes only some of the changes; which, the server says.
        return if (d.trigger == "redeploy") told else told.copy(settingsChanged = false, variablesChanged = false, changes = 0, justFailed = false)
    }
}

/** The one list of what needs a person (GET /needs, ADR 0101). */
@Serializable
data class NeedsList(
    /** fine, needs or unknown. */
    val state: String, val count: Int,
    /** One that a newer installation writes in another way is left out: the trouble in the others is still said. */
    @Serializable(with = EachSerializer::class) val rows: List<Need> = emptyList(),
    @Serializable(with = EachSerializer::class) val facts: List<Fact> = emptyList(), val checkedAt: Time? = null,
) {
    @Serializable
    data class Need(
        val id: String,
        /** broken, waiting or idea. */
        val rank: String,
        val title: String, val detail: String? = null, @SerialName("where") val place: String? = null, val since: Time? = null,
        /** What happened at one moment, when; `atAbout`: not known to the second. */
        val at: Lossy<Time>? = null, val atAbout: Boolean? = null,
        /** One it cannot read only leaves the row without it: a list of trouble is never lost for it. */
        val projectId: Lossy<Id>? = null, val action: Action, val snoozable: Boolean = false,
    ) {
        /** `url` is the same place in the dashboard. */
        @Serializable data class Action(val label: String, val url: String)

        /** The sentence, and for one event its time: "14 tables disappeared from postgres at 14:02". */
        val says: String get() = at?.value?.let { "$title ${Format.at(it, about = atAbout == true)}" } ?: title
    }
    @Serializable data class Fact(val id: String, val text: String, val fresh: Boolean = true, val at: Time? = null)

    /** What the bar says of it. */
    val word: Word get() = Words.needs(state, count, rows.any { it.rank == "broken" })
    /** Tables that disappeared. */
    val lost: List<Need> get() = rows.filter { it.id.startsWith("tables:") }
}

/** A value that is null where it cannot be read, instead of failing what it stands in. */
@Serializable(with = LossySerializer::class)
data class Lossy<T>(val value: T?)

/** A list that is read one by one: what this version cannot read is left out, and the rest is there. */
class EachSerializer<T : Any>(inner: KSerializer<T>) : KSerializer<List<T>> {
    private val items = ListSerializer(LossySerializer(inner))
    override val descriptor = items.descriptor
    override fun deserialize(decoder: Decoder): List<T> = items.deserialize(decoder).mapNotNull { it.value }
    override fun serialize(encoder: Encoder, value: List<T>) = items.serialize(encoder, value.map { Lossy(it) })
}

class LossySerializer<T>(private val inner: KSerializer<T>) : KSerializer<Lossy<T>> {
    private val element = kotlinx.serialization.json.JsonElement.serializer()
    override val descriptor = element.descriptor
    override fun deserialize(decoder: Decoder): Lossy<T> {
        val json = decoder as kotlinx.serialization.json.JsonDecoder
        val e = json.decodeJsonElement()
        return Lossy(try { json.json.decodeFromJsonElement(inner, e) } catch (_: IllegalArgumentException) { null })
    }
    override fun serialize(encoder: Encoder, value: Lossy<T>) {
        if (value.value == null) encoder.encodeSerializableValue(element, kotlinx.serialization.json.JsonNull) else inner.serialize(encoder, value.value)
    }
}

@Serializable
data class Service(
    val id: Id, val name: String, val slug: String? = null, val kind: String, val template: String? = null, val icon: String? = null,
    /** The database this one follows as a standby, when it is one. */
    val standbyOf: Id? = null,
    /** The database a backup of which this one was made from, beside it. */
    val restoredFrom: Id? = null,
    /** The moment its data is still being brought back to: until that is over it holds nothing yet. */
    val restoringTo: Time? = null,
    /** What it can do as a database; only databases have it. */
    val database: DatabaseAbilities? = null,
    val canvasX: Double? = null, val canvasY: Double? = null,
) {
    /** Servera notices when tables of this database disappear (MariaDB's engine is mysql too). */
    val losesTables: Boolean get() = database?.engine == "postgres" || database?.engine == "mysql"
}

@Serializable
data class DatabaseAbilities(
    /** What it speaks: postgres, mysql (MariaDB too), redis (Valkey too) or mongo. */
    val engine: String, val importFromUrl: Boolean? = null, val pointInTimeRecovery: Boolean? = null,
    /** Whether a backup can be put back in place. An installation from before it said so can, but for Redis. */
    val restore: Boolean? = null,
)

@Serializable
data class ServiceConfig(
    val source: Source? = null, val deploy: Deploy? = null, val networking: Networking? = null, val bucket: Bucket? = null,
    val backup: Backup? = null, val database: Database? = null, val build: Build? = null,
) {
    /** `buildServer`: a build server builds it, not the one it runs on. */
    @Serializable data class Build(val buildServer: Boolean? = null)
    @Serializable
    data class Source(
        val type: String? = null, val repo: String? = null, val image: String? = null, val branch: String? = null, val runtime: String? = null,
        /** "worker" for a function that keeps running, asked or not. */
        val mode: String? = null,
        /** A push deploys it. */
        val autoDeploy: Boolean? = null,
    )
    @Serializable
    data class Deploy(
        val cronSchedule: String? = null, val resources: Resources? = null, val startCommand: String? = null,
        /** Set when a function scales with its requests (serverless): its instances come and go. */
        val scale: JSONValue? = null,
    ) {
        @Serializable data class Resources(val memoryMB: Double? = null, val cpus: Double? = null)
    }
    /** `cors`: whether pages in a browser may use it. */
    @Serializable data class Bucket(val cors: Boolean? = null)
    @Serializable data class Networking(val port: Int? = null, val aliases: List<String>? = null)
    /** How it is backed up: everything left out is as Servera does it by itself. */
    @Serializable
    data class Backup(
        /** Cron, in UTC; without one it is not backed up by itself. */
        val schedule: String? = null, val retentionDays: Int? = null,
        /** A volume: its service pauses while it is copied. */
        val pause: Boolean? = null,
        /** Postgres: false turns point-in-time recovery off. */
        val pitr: Boolean? = null, val pitrDays: Int? = null,
        /** How often a restore is tested; below zero, never. */
        val drillIntervalDays: Int? = null,
    )
    /** Extensions that need more than the database itself to load. */
    @Serializable data class Database(val extensions: List<String>? = null)
}

@Serializable
data class DomainSummary(
    val id: Id? = null, val hostname: String,
    /** generated or custom. */
    val kind: String? = null, val dns: DNS? = null, val localHostname: String? = null,
    /** The port its requests go to, where it has one of its own. */
    val targetPort: Int? = null,
) {
    /** `provider`: where the name points when it is not here ("elsewhere"). */
    @Serializable data class DNS(val state: String? = null, val provider: String? = null)

    val openable: Boolean get() = !hostname.startsWith("*.")
    /** The name it opens under now. */
    val shown: String get() = localHostname ?: hostname
    /** Whether requests to it reach the service: its DNS points here, or it is a local address. */
    val serves: Boolean get() = dns?.state in setOf("live", "local", "proxied")
}

/**
 * In the order to show them, as the dashboard does: custom domains that work, then generated ones that work,
 * then custom domains still waiting for their DNS, then the rest; the order they were added otherwise.
 */
val List<DomainSummary>.ordered: List<DomainSummary> get() = sortedBy { (if (it.kind == "custom") 0 else 1) + (if (it.serves) 0 else 2) }
/** The service's address on its card and in its panel: the first in show order that is not a wildcard. */
val List<DomainSummary>.primary: DomainSummary? get() = ordered.firstOrNull { it.openable }

/** A service's volume as the canvas has it. */
@Serializable
data class VolumeSummary(val id: Id? = null, val name: String? = null, val mountPath: String? = null, val nodeId: Id? = null, val usedBytes: Long? = null, val createdAt: Time? = null)

@Serializable
data class Replica(
    val name: String? = null, val state: String? = null, val restarts: Int? = null, val oomKilled: Boolean? = null, val node: String? = null,
    val detail: String? = null, val cpuPercent: Double? = null, val memoryBytes: Double? = null,
    /** Stays text, so a format the date parser does not know cannot fail the canvas. */
    val startedAt: String? = null,
)

@Serializable
data class Deployment(
    val id: Id, val status: DeploymentStatus, val statusDetail: String? = null, val trigger: String? = null,
    /** Who asked for it; nobody did when a push or Servera itself began it. */
    val triggeredBy: Id? = null,
    val source: Source? = null, val image: String? = null, val nodeId: Id? = null,
    /** The server of each replica, by index, when they are spread (ADR 0031); else `nodeId`. */
    val replicaNodes: List<Id>? = null,
    val changeMessage: String? = null,
    /** What it changed against the one before it; not for the first one, and not from older installations. */
    val changes: DeploymentChanges? = null,
    /** What was seen when its pages were opened beside those of the version before. */
    val check: DeploymentCheck? = null,
    /** The configuration it was deployed with. */
    val config: JSONValue? = null,
    val createdAt: Time, val updatedAt: Time? = null, val buildStartedAt: Time? = null, val buildFinishedAt: Time? = null,
    val startedAt: Time? = null, val finishedAt: Time? = null, val liveAt: Time? = null,
) {
    @Serializable
    data class Source(
        val repo: String? = null, val branch: String? = null, val commit: String? = null, val message: String? = null,
        val authorName: String? = null, val authorLogin: String? = null, val image: String? = null,
        /** The exact image it runs, and the files it was made of when they came from a computer. */
        val digest: String? = null, val upload: String? = null,
        /** The older deployment this one puts back. */
        val putBack: Id? = null,
    )

    val inProgress: Boolean get() = status in working
    /** The image it runs, in full, when it was not built. */
    val pulled: String? get() {
        if (!source?.commit.isNullOrEmpty()) return null
        val type = config?.get("source.type")?.string.orEmpty()
        if (type.isNotEmpty() && type != "image") return null
        return listOf(source?.image, config?.get("source.image")?.string, image).firstOrNull { !it.isNullOrEmpty() }
    }

    /** An image is not built, and neither is a request; what was sent from a computer is, whatever the service has as its source. */
    val isFetched: Boolean get() = source?.upload.isNullOrEmpty() && (pulled != null || config?.get("source.type")?.string == "http")
    val phase: String get() = when {
        status != DeploymentStatus.Building -> status.raw
        // It has no place on a build server yet, so nothing is built.
        statusDetail?.startsWith("Waiting for ") == true -> "queued"
        else -> if (isFetched) "deploying" else status.raw
    }

    /** What it deployed, as its title: the commit's first line, the commit, or the image. */
    val title: String get() = source?.message?.lineSequence()?.firstOrNull { it.isNotEmpty() }
        ?: shortSHA?.let { "Commit $it" } ?: source?.image ?: image ?: source?.repo ?: "Deployment"
    val shortSHA: String? get() = source?.commit?.take(7)

    // Not private: whoever reads a deployment by itself needs its serializer, which lives here.
    companion object {
        private val working = setOf(DeploymentStatus.Waiting, DeploymentStatus.Moving, DeploymentStatus.Queued, DeploymentStatus.Building, DeploymentStatus.Deploying)
    }
}

@Serializable
data class DeploymentChanges(
    /** Another commit, upload, function code or build of the image. */
    val code: Boolean = false, val settings: List<Setting> = emptyList(),
    /** Only for those who may read variables. */
    val variables: List<Variable>? = null,
) {
    @Serializable data class Setting(val path: String, val to: JSONValue? = null)
    /** `change`: added, changed or removed. */
    @Serializable data class Variable(val key: String, val change: String)
}

/** The first visit to a version, before it goes live (ADR 0105). */
@Serializable
data class DeploymentCheck(val pages: List<Page>? = null, val leaks: List<Leak>? = null) {
    /** `lines`: what the app printed while the page was opened. */
    @Serializable data class Page(val path: String, val broken: Boolean? = null, val lines: List<String>? = null)
    /** A secret that everybody can read; the source code is ".git". `before`: the version before shows it too. */
    @Serializable data class Leak(val name: String, val path: String, val before: Boolean? = null)
}

@Serializable(with = DeploymentStatusSerializer::class)
enum class DeploymentStatus(val raw: String) {
    Waiting("waiting"), Moving("moving"), Queued("queued"), Building("building"), Deploying("deploying"), Active("active"), Failed("failed"),
    Crashed("crashed"), Removed("removed"), Cancelled("cancelled"), Skipped("skipped"), Unknown("unknown");

    companion object { fun of(raw: String) = entries.firstOrNull { it.raw == raw } ?: Unknown }
}

object DeploymentStatusSerializer : KSerializer<DeploymentStatus> {
    override val descriptor = PrimitiveSerialDescriptor("build.servera.DeploymentStatus", PrimitiveKind.STRING)
    override fun deserialize(decoder: Decoder) = DeploymentStatus.of(decoder.decodeString())
    override fun serialize(encoder: Encoder, value: DeploymentStatus) = encoder.encodeString(value.raw)
}

// What a service's page reads besides its canvas node: metrics and log lines.

/** GET /services/{id}/metrics: CPU and memory over a range. */
@Serializable
data class ResourceMetrics(val points: List<Point> = emptyList()) {
    @Serializable data class Point(val ts: Time, val cpuPercent: Double, val memoryBytes: Double)
}

/** GET /services/{id}/http-metrics: requests and response times over a range. */
@Serializable
data class HTTPMetrics(val summary: Point? = null, val points: List<Point> = emptyList()) {
    @Serializable data class Point(val ts: Time, val requests: Double, val errorRate: Double? = null, val p95Ms: Double? = null)
}

/** A line of a deployment's build or start, from GET /deployments/{id}/logs. */
@Serializable data class DeploymentLogLine(val seq: Int, val ts: Time, val stream: String, val level: String? = null, val line: String)

@Serializable data class NodeSummary(val id: Id, val name: String)

/** One change the installation announces (GET /changes): which project and resource changed, as ids, never content. */
@Serializable data class LiveChange(val project: Id? = null, val kind: String, val action: String, val target: Id? = null)

private val triggers = mapOf(
    "manual" to "deployed by hand", "push" to "from a push", "create" to "when created", "import" to "imported",
    "redeploy" to "redeployed", "rollback" to "rolled back", "restore" to "restored after a failed deployment",
    "rebuild" to "by a database rebuild", "config" to "after a settings change", "move" to "moved to another server",
    "move-rollback" to "moved back to its server", "failover" to "took over after its server was lost",
    "standby-follow" to "to follow its database", "image-update" to "to a newer image",
    "image-auto-update" to "to a newer image, in its update window", "schedule" to "on schedule",
    "data-import" to "after its data was imported", "password-rotation" to "after a password change",
    "bucket-credentials" to "after new bucket credentials", "bucket-recreated" to "after its bucket was recreated",
)
/** What started a deployment, in the dashboard's words (lib/triggers.ts). */
fun triggerName(trigger: String?): String = trigger?.let { triggers[it] ?: it }.orEmpty()
