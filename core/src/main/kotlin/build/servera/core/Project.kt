package build.servera.core

import kotlinx.serialization.Serializable
import java.time.Duration
import java.time.Instant
import java.util.UUID
import kotlin.math.ceil

/** GET /projects/{id}: the project and its environments, previews included. */
@Serializable
data class ProjectDetail(
    val project: ProjectInfo, val environments: List<EnvironmentInfo> = emptyList(),
    /** An extension adds build servers for it when a build waits (ADR 0133 of the server). */
    val addsBuildServers: Boolean = false,
)

@Serializable
data class ProjectInfo(
    val id: Id, val workspaceId: Id, val name: String, val slug: String, val description: String = "", val githubBuildLogs: Boolean = false, val logo: String? = null,
)

@Serializable
data class EnvironmentInfo(val id: Id, val name: String, val slug: String, val createdAt: Time, val preview: Preview? = null) {
    @Serializable data class Preview(val repo: String, val number: Int, val title: String, val url: String, val headRef: String)

    /** How a picker names it: a pull request's preview by its number and title. */
    val label: String get() = preview?.let { "#${it.number} ${it.title}" } ?: name
    val short: String get() = preview?.let { "#${it.number}" } ?: name
}

/** GET /projects/{id}/change-sets: changes deployed together. */
@Serializable
data class ChangeSets(val changeSets: List<ChangeSet> = emptyList()) {
    @Serializable
    data class ChangeSet(
        val id: Id, val message: String = "", val author: String? = null, val createdAt: Time, val summary: List<Changed> = emptyList(), val deployments: List<Deploy> = emptyList(),
    )
    @Serializable data class Deploy(val id: Id, val serviceId: Id, val status: String, val statusDetail: String? = null)
    @Serializable
    data class Changed(
        val serviceId: Id, val name: String, val settings: List<Setting> = emptyList(), val variables: List<Variable> = emptyList(), val shared: List<Variable> = emptyList(),
    )
    @Serializable data class Setting(val path: String, val from: JSONValue? = null, val to: JSONValue? = null)
    @Serializable data class Variable(val key: String, val change: String)
}

val CanvasService.hasSource: Boolean get() = !config?.source?.type.isNullOrEmpty()
/** A function whose instances come and go with its requests. */
val CanvasService.serverless: Boolean get() = config?.source?.type == "code" && config.deploy?.scale.let { it != null && it != JSONValue.Null }

/** GET /system/version: the release it runs, and what is newer. */
@Serializable
data class VersionInfo(
    val current: String, val updateAvailable: Boolean = false, val mustUpdate: Boolean = false, val checkEnabled: Boolean? = null,
    val behind: List<Release>? = null, val latest: Release? = null, val notice: Notice? = null,
) {
    @Serializable data class Release(val version: String, val notes: String = "", val publishedAt: Time? = null)
    @Serializable data class Notice(val dismissed: String? = null, val seen: String? = null)
}

/** GET /deleted: what was deleted and is still kept. */
@Serializable
data class DeletedList(val keepHours: Int, val items: List<Item> = emptyList()) {
    @Serializable data class Mark(val kind: String = "", val template: String = "", val icon: String = "")
    @Serializable
    data class Item(
        val id: Id,
        /** project, environment, service or volume. */
        val kind: String,
        val name: String,
        /** Of a service: what its icon is chosen by. */
        val mark: Mark? = null,
        val project: String, val projectId: Id, val workspaceId: Id? = null,
        /** How many services come back with it. */
        val services: Int? = null,
        val deletedAt: Time, val keptUntil: Time, val deletedBy: String? = null,
        /** Done with one of that person's tokens, by a script or an agent. */
        val byToken: Boolean? = null,
        /** What its volumes hold. */
        val bytes: Long? = null,
    ) {
        /** " by Ada", or " with Ada's token" when a script or an agent did it in that person's name. */
        val by: String get() = deletedBy?.let { if (byToken == true) " with $it's token" else " by $it" }.orEmpty()

        /** Days until it is gone for good, the one that has begun among them: 7 right after a week began, and 1 on the last. */
        fun daysLeft(now: Instant = Instant.now()): Int = ceil(Duration.between(maxOf(now, deletedAt), keptUntil).toMillis() / 86_400_000.0).toInt()

        /** Another one of its kind and name in the same project, with as many days to go. */
        fun hasTwin(items: List<Item>, now: Instant = Instant.now()): Boolean = items.any {
            it.id != id && it.kind == kind && it.name == name && (kind == "project" || it.projectId == projectId) && it.daysLeft(now) == daysLeft(now)
        }
    }
}

/** Whether something deleted can be put back, and for how many hours. */
sealed interface WayBack {
    data class Kept(val hours: Int) : WayBack
    data object None : WayBack
    data object Unknown : WayBack

    /** What a question before a delete says of it. */
    val words: String get() = when (this) {
        is Kept -> "You can put it back for ${if (hours == 168) "a week" else if (hours % 24 == 0) Format.plural(hours / 24, "day") else Format.plural(hours, "hour")}."
        None -> "It cannot be put back."
        Unknown -> "You can put it back later."
    }
}

/** For an installation that has no list of what needs someone: a row for each project that is down. */
fun needsOf(projects: List<ProjectSummary>): NeedsList {
    val rows = projects.filter { it.failing > 0 }.map { p ->
        NeedsList.Need("project-${p.id}", "broken", ProjectNote.of(p).whole, place = p.name, since = p.updatedAt, projectId = Lossy(p.id), action = NeedsList.Need.Action("Open", "/projects/${p.id}"))
    }
    val services = projects.sumOf { it.services }
    val facts = if (rows.isEmpty()) listOf(NeedsList.Fact("services", "${Format.plural(services, "service")} in ${Format.plural(projects.size, "project")}", at = Instant.now())) else emptyList()
    return NeedsList(if (rows.isEmpty()) "fine" else "needs", rows.size, rows, facts, Instant.now())
}

/**
 * How a project is, the same as on the dashboard: nothing when it is well, else what is wrong or under way, in
 * a word. The environment is named when it is not the one that is drawn on its card.
 */
data class ProjectNote(
    val tone: Tone,
    /** How it is, in one word. */
    val label: String,
    /** What stands beside the dot, only when there is something to say. */
    val text: String? = null,
    /** All of it, where there is room: "api is down in staging". */
    val whole: String,
    val busy: Boolean = false,
) {
    companion object {
        fun of(project: ProjectSummary): ProjectNote {
            // A pull request's preview is listed, never counted for its project.
            val environments = project.environments.orEmpty().filter { it.preview != true }
            val first = environments.firstOrNull()
            val worst = environments.reduceOrNull { a, b -> if (a.failing < b.failing || a.failing == b.failing && a.deploying < b.deploying) b else a }
            val at = worst?.takeIf { it.failing + it.deploying > 0 } ?: first
            val drawn = at?.id == first?.id
            val services = at?.services ?: project.services
            val running = at?.running ?: project.running
            val failing = at?.failing ?: project.failing
            val deploying = at?.deploying ?: project.deploying
            val preview = project.preview.orEmpty()
            val place = if (drawn) "" else " in ${at?.name.orEmpty()}"
            /** "api is down", or how many are, when it is not one that the card shows. */
            fun which(n: Int, states: Set<String>, does: String): String {
                val hit = if (drawn) preview.filter { it.status.orEmpty() in states } else emptyList()
                return (if (n > 1) "$n are" else "${if (hit.size == 1) hit[0].name else "1 service"} is") + " $does$place"
            }
            return when {
                services == 0 -> ProjectNote(Tone.Neutral, "Empty", whole = "Empty")
                failing > 0 -> ProjectNote(Tone.Danger, "Down", "Down$place", which(failing, setOf("failed", "crashed"), "down"))
                deploying > 0 -> ProjectNote(Tone.Warning, "Deploying", "Deploying$place", which(deploying, setOf("queued", "building", "deploying", "waiting", "moving"), "deploying"), busy = true)
                running < services -> {
                    val some = "$running of $services online"
                    val away = Words.service("unknown").label
                    if (preview.any { it.state?.now == "unknown" }) ProjectNote(Tone.Neutral, away, away, "$away, $some")
                    else if (running == 0) {
                        val word = Words.service(if (drawn && preview.all { it.word == Words.service("none") }) "none" else "stopped").label
                        ProjectNote(Tone.Neutral, word, whole = word)
                    } else ProjectNote(Tone.Neutral, some, some, some)
                }
                else -> ProjectNote(Tone.Success, "Online", whole = "Online")
            }
        }
    }
}

/** How it is. An installation from before the server said so (1.12) leaves it to its newest deployment. */
val ServicePreview.word: Word get() = state?.word ?: when (status.orEmpty()) {
    "" -> Words.service("none")
    "active" -> Words.service("online")
    "removed" -> Words.service("stopped")
    "failed", "crashed" -> Words.service("down")
    else -> Words.deployment(status!!)
}

/** Favorites first, then what was worked on last. */
val List<ProjectSummary>.byUse: List<ProjectSummary>
    get() = sortedWith(compareByDescending<ProjectSummary> { it.favorite == true }.thenByDescending { it.lastActivity })

/**
 * The order they stood in while someone looks, so that a deployment moves none from under a finger: what was
 * not there yet comes last, and a star still moves its project at once.
 */
fun List<ProjectSummary>.held(ids: List<UUID>): List<ProjectSummary> {
    val at = ids.withIndex().associate { it.value to it.index }
    return byUse.sortedWith(compareBy({ if (it.favorite == true) 0 else 1 }, { at[it.id] ?: ids.size }))
}

/** What was asked and got no answer, in one line. */
data class Unanswered(
    val text: String,
    /** The device itself has no network: asking again would not help. */
    val offline: Boolean,
    /** Nobody spoke, as against Servera saying that it cannot. */
    val silence: Boolean,
) {
    companion object {
        fun of(error: Throwable): Unanswered {
            val silence = Unread.isAway(error)
            val offline = silence && error !is APIError && Unread.isOffline()
            return Unanswered(if (silence) Unread.why(error) else error.words, offline, silence)
        }
    }
}
