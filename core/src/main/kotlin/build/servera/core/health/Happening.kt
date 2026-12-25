package build.servera.core.health

import build.servera.core.APIClient
import build.servera.core.CanvasService
import build.servera.core.Deployment
import build.servera.core.Id
import build.servera.core.JSONValue
import build.servera.core.Time
import build.servera.core.Words
import build.servera.core.attempt
import build.servera.core.logs.LogSpan
import build.servera.core.map.CardFace
import build.servera.core.project.ChangeWords
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.coroutineScope
import kotlinx.serialization.Serializable
import java.time.Instant
import java.util.UUID

/** Something that happened in an environment, in words: what was done, to which services, by whom, and how it went. */
data class Happening(
    val id: UUID, val at: Instant, val title: String,
    /** The title says all there is to say about what it changed. */
    val whole: Boolean = false,
    val services: List<String> = emptyList(),
    /** Who did it, when a person did. */
    val who: String? = null,
    /** How far it is, while it is under way: "Building". */
    val doing: String? = null,
    /** Why nothing came of it: "Cancelled", "Skipped". */
    val dropped: String? = null,
    /** What went wrong. */
    val problem: String? = null,
    /** Nothing broke: the new version was held back. */
    val held: Boolean = false,
    /** What it changed, service by service, and the deployment of each. */
    val changes: List<Change> = emptyList(),
    /** The deployment it is, when it is only one. */
    val only: Only? = null,
) {
    data class Change(val id: UUID, val name: String, val rows: List<Row>, val deployment: UUID?)
    data class Row(val name: String, val value: String)
    data class Only(val deployment: UUID, val service: UUID)
    /** One deployment's end, and the service's name where there are several. */
    data class Ended(val status: String, val detail: String? = null, val service: String? = null)

    /** How it went: what went wrong comes first, then what is still under way, then that nothing came of it. */
    fun ended(all: List<Ended>): Happening {
        val failures = all.filter { it.status == "failed" || it.status == "crashed" }
        val failed = failures.firstOrNull { Words.held(it.detail) == null } ?: failures.firstOrNull()
        val busy = all.firstOrNull { Words.deployment(it.status).busy }
        return when {
            failed != null -> {
                val held = Words.held(failed.detail)
                if (held != null) copy(problem = "${failed.service?.let { "$it was held back" } ?: "Held back"}: $held", held = true)
                else {
                    val why = CardFace.reason(failed.detail) ?: Words.deployment(failed.status).label
                    copy(problem = failed.service?.let { "$it: $why" } ?: why)
                }
            }
            busy != null -> copy(doing = Words.deployment(busy.status).label)
            all.isNotEmpty() && all.all { it.status == "cancelled" || it.status == "skipped" } -> copy(dropped = Words.deployment(all[0].status).label)
            else -> this
        }
    }

    /** What the server lists. */
    @Serializable
    data class Entry(val at: Time, val changeSet: ChangeSet? = null, val deployment: Single? = null)
    @Serializable
    data class Single(
        val id: Id, val serviceId: Id, val service: String, val status: String, val statusDetail: String? = null, val trigger: String? = null,
        val author: String? = null, val image: String? = null, val source: Deployment.Source? = null,
    )
    @Serializable
    data class ChangeSet(
        val id: Id, val message: String = "", val author: String? = null, val createdAt: Time,
        val summary: List<Changed> = emptyList(), val deployments: List<Deployed> = emptyList(),
    )
    @Serializable
    data class Changed(val serviceId: Id, val name: String, val settings: List<Setting> = emptyList(), val variables: List<Variable> = emptyList(), val shared: List<Variable> = emptyList())
    @Serializable data class Setting(val path: String, val from: JSONValue? = null, val to: JSONValue? = null)
    @Serializable data class Variable(val key: String, val change: String)
    @Serializable data class Deployed(val id: Id, val serviceId: Id, val status: String, val statusDetail: String? = null)

    companion object {
        fun of(e: Entry, names: Map<UUID, String>): Happening? {
            e.deployment?.let { d ->
                return Happening(d.id, e.at, deed(d), services = listOf(d.service), who = d.author?.ifEmpty { null }, only = Only(d.id, d.serviceId)).ended(listOf(Ended(d.status, d.statusDetail)))
            }
            val set = e.changeSet ?: return null
            fun name(id: UUID) = set.summary.firstOrNull { it.serviceId == id }?.name ?: names[id] ?: "A deleted service"
            val changes = (set.summary.map { it.serviceId } + set.deployments.map { it.serviceId }).distinct().map { id ->
                val s = set.summary.firstOrNull { it.serviceId == id }
                val rows = s?.settings.orEmpty().map { c ->
                    val (was, now) = ChangeWords.values(c.path, c.from, c.to)
                    val next = now ?: ChangeWords.unset(c.path)
                    Row(ChangeWords.label(c.path), was?.let { "$it → $next" } ?: next)
                } + s?.variables.orEmpty().map { Row(it.key, did[it.change] ?: it.change) } + s?.shared.orEmpty().map { Row(it.key, "${did[it.change] ?: it.change}, shared") }
                Change(id, name(id), rows, set.deployments.firstOrNull { it.serviceId == id }?.id)
            }
            val message = set.message.trim()
            val (words, whole) = changed(set.summary)
            // Changes the title tells whole are that deployment.
            val alone = changes.singleOrNull()?.takeIf { it.rows.isEmpty() || message.isEmpty() && whole }
            return Happening(
                set.id, e.at, message.ifEmpty { words }, whole = alone != null, services = changes.map { it.name }, who = set.author?.ifEmpty { null }, changes = changes,
                only = alone?.deployment?.let { Only(it, alone.id) },
            ).ended(set.deployments.map { Ended(it.status, it.statusDetail, if (set.deployments.size > 1) name(it.serviceId) else null) })
        }

        private val did = mapOf("added" to "Added", "edited" to "Changed", "removed" to "Deleted")

        /** A label inside a sentence: "Start command" is "start command", "CPU limit" stays. */
        private fun lower(s: String) = if (s.length > 1 && s[0] in 'A'..'Z' && s[1] in 'a'..'z') s.replaceFirstChar { it.lowercase() } else s

        /** Things in a row, the first ones by name: "PORT, HOST and 3 more". */
        fun listed(all: List<String>, most: Int = 3): String = when {
            all.size < 2 -> all.firstOrNull().orEmpty()
            all.size <= most -> "${all.dropLast(1).joinToString(", ")} and ${all.last()}"
            else -> "${all.take(most - 1).joinToString(", ")} and ${all.size - most + 1} more"
        }

        /** The longest value that is said in a title. */
        private const val SHORT = 32

        /** What was changed, for changes nobody left a note with, and whether that is all there is to tell. */
        private fun changed(summary: List<Changed>): Pair<String, Boolean> {
            val settings = summary.flatMap { it.settings }
            val variables = summary.flatMap { it.variables + it.shared }
            val only = settings.singleOrNull()
            if (only != null && variables.isEmpty()) {
                val name = lower(ChangeWords.label(only.path))
                val was = ChangeWords.value(only.path, only.from)
                val now = ChangeWords.value(only.path, only.to)
                return when {
                    now == "on" || now == "off" -> "Turned $name $now" to true
                    now == null -> "Removed the $name" to false
                    // A command or a list of paths is read in what opens under it.
                    only.to is JSONValue.Arr || now.length > SHORT -> "Changed the $name" to false
                    was == null -> "Set $name to $now" to true
                    was.length > SHORT -> "Set $name to $now" to false
                    else -> "Set $name from $was to $now" to true
                }
            }
            val names = (settings.map { lower(ChangeWords.label(it.path)) } + variables.map { it.key }).distinct()
            if (names.isEmpty()) return "Deployed" to false
            val same = settings.isEmpty() && variables.distinctBy { it.change }.size == 1
            return "${if (same) did[variables[0].change] ?: "Changed" else "Changed"} ${listed(names)}" to (same && names.size <= 3 && summary.all { it.shared.isEmpty() })
        }

        /** An image as people name it: "postgres:18", without its registry's address and its digest. */
        private fun image(ref: String): String {
            val parts = ref.substringBefore("@").split("/").filter { it.isNotEmpty() }
            val own = if (parts.size > 1 && (parts[0].any { it in ".:" } || parts[0] == "localhost")) parts.drop(1) else parts
            return own.joinToString("/").removePrefix("library/")
        }

        private val deeds = mapOf(
            "create" to "Created", "import" to "Imported", "redeploy" to "Redeployed", "restore" to "Put back after a failed deployment", "undelete" to "Put back after it was deleted",
            "rebuild" to "Database rebuilt", "recover" to "Started again", "config" to "Settings changed", "move" to "Moved to another server", "move-rollback" to "Moved back to its server",
            "failover" to "Took over after its server was lost", "standby-follow" to "Followed its database", "schedule" to "Deployed on schedule", "data-import" to "Data imported",
            "password-rotation" to "Password changed", "bucket-credentials" to "Bucket credentials changed", "bucket-recreated" to "Bucket recreated",
        )

        /** What a deployment did: the commit it brought, or what else it was for. */
        private fun deed(d: Single): String {
            val sha = d.source?.commit.orEmpty()
            val image = if (sha.isEmpty()) image(d.source?.image?.ifEmpty { null } ?: d.image.orEmpty()) else ""
            val commit = d.source?.message.orEmpty().lineSequence().firstOrNull { it.isNotEmpty() }?.trim().orEmpty().ifEmpty { if (sha.isEmpty()) "" else "Commit ${sha.take(7)}" }
            return when (val trigger = d.trigger.orEmpty()) {
                "manual", "cli", "push", "" -> commit.ifEmpty { if (image.isEmpty()) "Deployed" else "Deployed $image" }
                "rollback" -> if (commit.isEmpty()) "Put back ${image.ifEmpty { "an earlier deployment" }}" else "Put back “$commit”"
                "image-update", "image-auto-update" -> "Updated to ${image.ifEmpty { "a newer image" }}"
                else -> deeds[trigger] ?: trigger.replace("-", " ").replaceFirstChar { it.uppercase() }
            }
        }
    }
}

/**
 * What the environment's activity is read from, page by page: the server's own list, or on an older installation
 * the changes that were deployed together and each service's deployments.
 */
class ActivityReads(private val client: APIClient, project: UUID, private val environment: Map<String, String>) {
    class Page(val all: List<Happening>, val oldest: Instant?, val more: Boolean)
    @Serializable private class Listed(val entries: List<Happening.Entry> = emptyList())
    @Serializable private class ChangeSets(val changeSets: List<Happening.ChangeSet> = emptyList())

    private val path = "/projects/$project"

    companion object { private const val PAGE = 30 }

    private fun names(services: List<CanvasService>) = services.associate { it.id to it.service.name }

    suspend fun page(before: Instant?, services: List<CanvasService>): Page {
        val entries = client.get<Listed>("$path/activity", environment + if (before == null) emptyMap() else mapOf("before" to LogSpan.text(before))).entries
        val names = names(services)
        return Page(entries.mapNotNull { Happening.of(it, names) }, entries.lastOrNull()?.at, entries.size >= PAGE)
    }

    suspend fun old(services: List<CanvasService>): Page = coroutineScope {
        val sets = client.get<ChangeSets>("$path/change-sets", environment).changeSets
        val together = sets.flatMapTo(HashSet()) { set -> set.deployments.map { it.id } }
        val alone = services.filter { it.service.kind != "bucket" }.map { item ->
            async {
                attempt { client.get<List<Deployment>>("/services/${item.id}/deployments", environment) }.orEmpty().filter { it.id !in together }.map { d ->
                    Happening.Entry(d.createdAt, deployment = Happening.Single(d.id, item.id, item.service.name, d.status.raw, d.statusDetail, d.trigger, d.source?.authorName, d.image, d.source))
                }
            }
        }.awaitAll().flatten()
        val names = names(services)
        Page((sets.map { Happening.Entry(it.createdAt, it) } + alone).sortedByDescending { it.at }.take(50).mapNotNull { Happening.of(it, names) }, null, false)
    }
}
