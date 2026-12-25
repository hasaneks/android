package build.servera.core.servers

import build.servera.core.Format
import build.servera.core.HomePlace
import build.servera.core.Id
import build.servera.core.Place
import build.servera.core.ProjectPlace
import build.servera.core.ServicePlace
import build.servera.core.Time
import build.servera.core.Tone
import kotlinx.serialization.Serializable
import java.util.UUID

/** GET /nodes/{id}/services: what runs on a server and what it keeps. */
@Serializable
data class ServerContents(
    val reported: Boolean = false, val services: List<Service> = emptyList(), val volumes: List<Volume> = emptyList(), val others: List<Other> = emptyList(),
    /** Every container that is no service, by name. An older installation has only `others`. */
    val containers: List<Other>? = null,
    /** Missing until the server has measured it, and from an older one. */
    val disk: Disk? = null,
    /** What can no longer be put back once the server is gone. */
    val deleted: List<String>? = null,
    /** Backups that have no copy elsewhere. */
    val onlyBackups: Int? = null,
    /** Everything on its way to another server, or as far as that came. */
    val emptying: ServerEmptying? = null,
    /**
     * What a build server builds now, the oldest first, and the names of the services that are set to use one. An
     * older installation has neither.
     */
    val building: List<Build>? = null, val buildsFor: List<String>? = null,
) {
    /** A build for a service that runs on another server. */
    @Serializable
    data class Build(
        val deploymentId: Id, val startedAt: Time, val projectId: Id, val projectName: String = "", val environmentId: Id, val environmentName: String = "",
        val serviceId: Id, val serviceName: String, val serviceKind: String = "", val serviceTemplate: String? = null, val serviceIcon: String? = null,
        val sourceType: String? = null, val repo: String? = null, val image: String? = null,
    ) {
        val of: String get() = ServerTaker.belongs(projectName, environmentName)
        /** Where it leads: its deployment. */
        fun open(place: Place): Place = place.entering(projectId, environmentId).copy(service = serviceId, servicePlace = ServicePlace.Deployments, deployment = deploymentId)
    }

    /** What stands under Building while nothing is. */
    val buildsNothing: String get() = if (buildsFor.isNullOrEmpty()) "Turn on “Build on a build server” in a service’s Source settings" else "Nothing is building"

    @Serializable
    data class Service(
        val serviceId: Id, val serviceName: String, val serviceKind: String = "", val serviceTemplate: String? = null, val serviceIcon: String? = null,
        val sourceType: String? = null, val repo: String? = null, val image: String? = null,
        val projectId: Id, val projectName: String = "", val environmentId: Id, val environmentName: String = "",
        val containers: Int = 0, val healthy: Int = 0, val state: String = "", val cpuPercent: Double = 0.0, val memoryBytes: Double = 0.0, val restarts: Int = 0,
        /** What it wrote outside its volumes. */
        val diskBytes: Double? = null,
    )

    @Serializable
    data class Volume(
        val id: Id, val name: String, val mountPath: String = "", val usedBytes: Double = 0.0, val projectId: Id, val projectName: String = "",
        val serviceId: Id? = null, val serviceName: String? = null, val environmentId: Id, val environmentName: String = "",
        /** What its service's icon is made of; an older installation says it only of what runs. */
        val serviceKind: String? = null, val serviceTemplate: String? = null, val serviceIcon: String? = null,
        val sourceType: String? = null, val repo: String? = null, val image: String? = null,
    )

    /** A container that is no service: Servera itself, a build, a job. */
    @Serializable
    data class Other(val name: String = "", val cpuPercent: Double? = null, val memoryBytes: Double? = null, val diskBytes: Double? = null)

    /** What takes the disk beside the volumes. `system`: Servera's own data. */
    @Serializable
    data class Disk(val images: Double = 0.0, val buildCache: Double = 0.0, val system: Double = 0.0, val otherVolumes: Double = 0.0)

    /** What goes for good when a server that nothing uses any more is removed. */
    val lost: String? get() {
        val backups = onlyBackups ?: 0
        val deleted = deleted.orEmpty()
        val names = if (deleted.size > 3) "${deleted.size} deleted things" else if (deleted.size > 1) "${deleted.dropLast(1).joinToString(", ")} and ${deleted.last()}" else deleted.firstOrNull()
        val parts = listOfNotNull(
            if (backups > 0) "${Format.plural(backups, "backup")} without a copy elsewhere ${if (backups == 1) "goes" else "go"} with it" else null,
            names?.let { "$it can no longer be put back" },
        )
        return if (parts.isEmpty()) null else parts.joinToString(", and ") + "."
    }
}

/** One thing on a server and how much of a measure it takes. */
data class ServerTaker(
    val id: String, val what: What, val name: String,
    /** What it belongs to: its project, and its environment where that is not production. */
    val of: String? = null,
    /** Where it is a service or belongs to one. */
    val look: Look? = null,
    val amount: Double = 0.0, val figure: String? = null,
    /** Said only when it is not simply online. */
    val trouble: Pair<String, Tone>? = null,
    /** Where it leads. */
    val open: ((Place) -> Place)? = null,
) {
    enum class What { Service, Volume, Work, Container, Kept, Rest }
    /** What a service's icon is made of. */
    data class Look(val kind: String, val template: String?, val icon: String?, val sourceType: String?, val repo: String?, val image: String?)

    companion object {
        /** The images: what can be freed is among them. */
        const val IMAGES = "images"
        /** What a container wrote is listed from here on: nearly every one writes a few kilobytes. */
        private const val WORTH_A_ROW = 1_048_576.0
        private val larger = compareByDescending<ServerTaker> { it.amount }.thenBy { it.name }

        /** What takes a measure, the largest first. */
        fun of(node: ServerNode, contents: ServerContents, measure: ServerMeasure): List<ServerTaker> =
            if (measure == ServerMeasure.Disk) volumes(node, contents) else services(node, contents, measure)

        private fun look(s: ServerContents.Service) = Look(s.serviceKind, s.serviceTemplate, s.serviceIcon, s.sourceType, s.repo, s.image)
        private fun look(v: ServerContents.Volume) = v.serviceKind?.ifEmpty { null }?.let { Look(it, v.serviceTemplate, v.serviceIcon, v.sourceType, v.repo, v.image) }
        internal fun belongs(project: String, environment: String) = if (environment == "production") project else "$project · $environment"

        private fun wellness(s: ServerContents.Service): Pair<String, Tone>? {
            val again = if (s.restarts > 0) ", restarted ${if (s.restarts == 1) "once" else "${s.restarts} times"}" else ""
            return when (s.state) {
                "failed" -> "Down$again" to Tone.Danger
                "exited" -> "Stopped" to Tone.Neutral
                "starting" -> "Starting$again" to Tone.Warning
                else -> if (s.healthy < s.containers) "${s.healthy} of ${s.containers} online$again" to Tone.Warning else null
            }
        }

        private fun services(node: ServerNode, contents: ServerContents, measure: ServerMeasure): List<ServerTaker> {
            fun amount(cpu: Double?, memory: Double?) = if (measure == ServerMeasure.CPU) (cpu ?: 0.0) / 100 else memory ?: 0.0
            fun figure(value: Double) = if (!node.online) null else if (measure == ServerMeasure.CPU) Format.cores(value) else Format.bytes(value)
            val list = contents.services.mapTo(ArrayList()) { s ->
                val value = amount(s.cpuPercent, s.memoryBytes)
                ServerTaker(
                    "${s.serviceId}${s.environmentId}", What.Service, s.serviceName, belongs(s.projectName, s.environmentName), look(s), value,
                    if (s.state == "exited") null else figure(value), if (node.online) wellness(s) else null,
                ) { it.entering(s.projectId, s.environmentId).copy(service = s.serviceId) }
            }
            if (!node.online) return list.sortedBy { it.name }
            if (contents.containers != null) for (c in contents.containers) {
                val value = amount(c.cpuPercent, c.memoryBytes)
                list += ServerTaker("container ${c.name}", What.Container, c.name, amount = value, figure = figure(value))
            } else if (contents.others.isNotEmpty()) {
                val all = contents.others.sumOf { amount(it.cpuPercent, it.memoryBytes) }
                list += ServerTaker("work", What.Work, "Builds and jobs", amount = all, figure = figure(all))
            }
            list.sortWith(larger)
            // Without the containers that are no service the rest would be theirs.
            val used = node.used(measure)
            if (!contents.containers.isNullOrEmpty() && used != null) {
                val rest = maxOf(0.0, used - list.sumOf { it.amount })
                list += ServerTaker("rest", What.Rest, "Outside containers", amount = rest, figure = figure(rest))
            }
            return list
        }

        private fun volumes(node: ServerNode, contents: ServerContents): List<ServerTaker> {
            val list = contents.volumes.mapTo(ArrayList()) { v ->
                val several = v.serviceId != null && contents.volumes.count { it.serviceId == v.serviceId && it.environmentId == v.environmentId } > 1
                ServerTaker(
                    "${v.id}", What.Volume, v.serviceName?.ifEmpty { null } ?: v.name, belongs(v.projectName, v.environmentName) + if (several) " · ${v.mountPath}" else "",
                    look(v) ?: contents.services.firstOrNull { it.serviceId == v.serviceId }?.let(::look), v.usedBytes, Format.bytes(v.usedBytes),
                    if (v.serviceId == null) "No service uses it" to Tone.Neutral else null,
                    if (v.serviceId == null) null else { place -> place.entering(v.projectId, v.environmentId).copy(volume = v.id) },
                )
            }
            for (s in contents.services) if ((s.diskBytes ?: 0.0) >= WORTH_A_ROW) list += ServerTaker(
                "wrote ${s.serviceId}${s.environmentId}", What.Service, s.serviceName, "${belongs(s.projectName, s.environmentName)} · outside volumes", look(s), s.diskBytes!!, Format.bytes(s.diskBytes),
            ) { it.entering(s.projectId, s.environmentId).copy(service = s.serviceId) }
            for (c in contents.containers.orEmpty()) if ((c.diskBytes ?: 0.0) >= WORTH_A_ROW)
                list += ServerTaker("wrote ${c.name}", What.Container, c.name, "outside volumes", amount = c.diskBytes!!, figure = Format.bytes(c.diskBytes))
            contents.disk?.let {
                val kept = listOf(Triple(IMAGES, "Images", it.images), Triple("cache", "Build cache", it.buildCache), Triple("system", "Servera’s own data", it.system), Triple("volumes", "Volumes of other software", it.otherVolumes))
                for ((id, name, size) in kept) if (size > 0) list += ServerTaker(id, What.Kept, name, amount = size, figure = Format.bytes(size))
            }
            list.sortWith(larger)
            val rest = maxOf(0.0, (node.diskUsed ?: return list) - list.sumOf { it.amount })
            return list + ServerTaker("rest", What.Rest, "Everything else", amount = rest, figure = Format.bytes(rest))
        }
    }
}

/** Into a project from somewhere outside it, at its services. */
fun Place.entering(project: UUID, environment: UUID): Place = leavingProject().copy(
    page = null, home = HomePlace.Projects, project = project, environment = environment,
    projectPlace = ProjectPlace.Services, servicePlace = ServicePlace.Overview,
)
