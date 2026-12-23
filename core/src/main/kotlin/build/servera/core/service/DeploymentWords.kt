package build.servera.core.service

import build.servera.core.CanvasService
import build.servera.core.Deployment
import build.servera.core.DeploymentChanges
import build.servera.core.DeploymentStatus
import build.servera.core.Format
import build.servera.core.JSONValue
import build.servera.core.Word
import build.servera.core.Words
import build.servera.core.triggerName
import java.net.URI
import java.time.Duration
import java.time.Instant
import java.util.UUID

// What a deployment says about itself: what was deployed and by whom, and how far it is. The list and the
// page say it with these words, the dashboard with the same (web/src/features/service/deployment.ts).

/** An image as people name it: "postgres:16", "acme/api:2.14.0", without the registry and the digest. */
fun imageName(reference: String): String {
    val halves = reference.split("@", limit = 2).filter { it.isNotEmpty() }
    var path = (halves.firstOrNull() ?: reference).split("/").filter { it.isNotEmpty() }
    if (path.size > 1 && has("[.:]|^localhost$", path[0])) path = path.drop(1)
    val short = path.joinToString("/")
    return if (halves.size < 2 || has(":[^/]*$", short)) short else "$short@${halves[1].replace("sha256:", "").take(12)}"
}

/** Where an image comes from: "ghcr.io", or Docker Hub when it names no registry. */
fun registry(reference: String): String =
    parts("^([^/]*[.:][^/]*|localhost)/", reference)?.get(1)?.takeIf { it !in setOf("docker.io", "index.docker.io") } ?: "Docker Hub"

// What and who

private val Deployment.commit: String? get() = source?.commit?.ifEmpty { null }
internal fun Deployment.set(path: String): String? = config?.get(path)?.string?.ifEmpty { null }
val Deployment.sourceType: String get() = config?.get("source.type")?.string ?: if (commit != null) "repo" else ""

/** What a deployment of the same code changed: "Port 9999", "GREETING added, Replicas 3", "Port 9999 and 3 more". */
private fun words(changes: DeploymentChanges): String {
    val all = changes.settings.map { setting ->
        val name = ChangeWords.label(setting.path)
        val value = ChangeWords.value(setting.path, setting.to)
        when {
            // "Replicas 1", where what it falls back to is a figure.
            value == null -> ChangeWords.unset(setting.path).let { if (it.first().isDigit()) "$name $it" else "$name removed" }
            // A longer one is not read in a title.
            value.length > 32 -> "$name changed"
            setting.to is JSONValue.Num -> "$name $value"
            else -> "$name: $value"
        }
    } + changes.variables.orEmpty().map { "${it.key} ${if (it.change == "removed") "deleted" else it.change}" }
    return if (all.size > 2) "${all[0]} and ${all.size - 1} more" else all.joinToString(", ")
}

/**
 * What tells it from the one before it: the note of the changes it brought, else its commit or its image
 * where that is another one, else what else it changed. One that changed nothing, or of which nobody knows,
 * is told by how it came about. One that puts an older one back is called after that one, which is looked for
 * among `known`, or after its time when it was sent without words of its own. `person` is who asked for it,
 * where that is somebody else.
 */
fun Deployment.title(person: String?, known: List<Deployment> = emptyList()): String {
    if (source?.putBack == null) return ownTitle(person)
    val of = putBack(known)
    // "Put back: server.js changed" would say the opposite of what it did.
    return if (of != null && of.namedByServera) "Put back: ${Format.dayTime(of.createdAt)}" else "Put back: ${(of ?: this).ownTitle(null)}"
}

/** Files sent without a word are called after what they changed: "server.js changed", "3 files changed", "Uploaded". */
private val Deployment.namedByServera: Boolean
    get() = !source?.upload.isNullOrEmpty() && has("""^Uploaded\b|^\d+ files changed$|^(\S+|.+\.\w+) (changed|added|deleted)$""", source?.message.orEmpty())

private fun Deployment.ownTitle(person: String?): String {
    changeMessage?.ifEmpty { null }?.let { return it }
    val changes = changes
    if (changes != null && !changes.code && trigger != "push" && changes.settings.none { it.path == "source.image" }) return words(changes).ifEmpty { act(person) }
    // Every version of a function was called "Function code" once.
    source?.message?.lineSequence()?.firstOrNull { it.isNotEmpty() }?.trim()?.takeIf { it.isNotEmpty() && it != "Function code" }?.let { return it }
    commit?.let { return "Commit ${it.take(7)}" }
    pulled?.let { return imageName(it) }
    return if (sourceType == "code" && changes?.code == true) "Code changed" else act(person)
}

/** The deployment this one puts back, however often it was put back already, as far as it is known. */
private fun Deployment.putBack(known: List<Deployment>): Deployment? {
    var of: Deployment? = null
    var next = source?.putBack
    val seen = mutableSetOf(id)
    while (next != null && seen.add(next)) {
        of = known.firstOrNull { it.id == next } ?: break
        next = of.source?.putBack
    }
    return of
}

/** What tells one that brought nothing new: "Redeploy by Ada Lovelace". It is the same from the start to the end. */
private fun Deployment.act(person: String?): String {
    val act = when (trigger) { "redeploy" -> "Redeploy"; "manual", "cli" -> "Deployment"; else -> return who(person) }
    return if (person == null) act else "$act by $person"
}

/** These say more without a person than their verb alone does. */
private val Deployment.ofItself: Boolean get() = trigger in setOf("config", "move", "move-rollback", "image-update")

/** Who it was, where that says more than its title and its time: somebody else, or Servera itself. */
fun Deployment.byWhom(person: String?): String? = who(person).takeIf { " by " in it || ofItself }

private val verbs = mapOf(
    "manual" to "Deployed", "cli" to "Deployed", "push" to "Pushed", "create" to "Created", "import" to "Imported", "redeploy" to "Redeployed",
    "rollback" to "Put back", "undelete" to "Put back", "config" to "Changed", "move" to "Moved", "move-rollback" to "Moved back", "image-update" to "Updated",
)

/** "Pushed by Ada Lovelace", or what started it when nobody did. `person` is who asked for it, where that is somebody else. */
fun Deployment.who(person: String?): String {
    val verb = verbs[trigger.orEmpty()]
    val name = if (trigger == "push") source?.authorName else person
    if (verb != null && !name.isNullOrEmpty()) return "$verb by $name"
    return if (ofItself || verb == null) upper(triggerName(trigger)) else verb
}

// Where it came from

private val Deployment.repo: String? get() = source?.repo?.ifEmpty { null } ?: set("source.repo")
val Deployment.branch: String? get() = source?.branch?.ifEmpty { null } ?: set("source.branch")

/** "acme/storefront" where the repository is GitHub's. */
private val Deployment.github: String?
    get() = repo?.takeIf { has("""github\.com|^[\w.-]+/[\w.-]+$""", it) }?.replace("https://github.com/", "")?.without("""\.git$""")

/** Which kind of server the repository is on, where its address says so. */
private val Deployment.provider: String? get() {
    if (github != null) return "github"
    val host = repo?.let { try { URI(it).host } catch (_: Exception) { null } }?.lowercase() ?: return null
    if (host == "codeberg.org") return "forgejo"
    val names = host.split('.', '-')
    return listOf("gitlab", "forgejo", "gitea").firstOrNull { it in names }
}

val Deployment.commitURL: String? get() {
    val commit = commit ?: return null
    val base = (repo ?: return null).without("""\.git$""")
    return when (provider) {
        "github" -> "https://github.com/$github/commit/$commit"
        "gitlab" -> "$base/-/commit/$commit"
        "gitea", "forgejo" -> "$base/commit/$commit"
        else -> null
    }
}

/** Whose commit it is and where, where the line says who deployed it. */
val Deployment.commitHint: String get() {
    val place = (github ?: repo.orEmpty()).without("^https?://")
    val author = source?.authorName
    return if (trigger == "push" || author.isNullOrEmpty()) place else "$place, by $author"
}

/** Where a commit's checks are, on servers whose address says which kind they are. */
val Deployment.checksURL: String?
    get() = commitURL?.let { if (provider == "github") "$it/checks" else if (provider == "gitlab") "$it/pipelines" else it }

// How it is

internal val Deployment.detail: String get() = statusDetail.orEmpty()

private val Deployment.endedByHand: Boolean get() = status == DeploymentStatus.Removed && detail == "stopped by user"
/** Stopped by a person, and nothing took its place since: it is still the service's own. */
fun Deployment.isStopped(item: CanvasService): Boolean = endedByHand && item.deployment?.id == id
/** Whether it served once: only such a one can be put back. */
val Deployment.wasLive: Boolean get() = liveAt != null || status == DeploymentStatus.Removed && startedAt != null

/** "Live", "Building", "Failed"; "Stopped" while the service is stopped with it. */
fun Deployment.word(item: CanvasService): Word = if (isStopped(item)) Words.service("stopped") else Words.deployment(phase)

/** What its clock counts from: the build's start, or the wait before it. */
val Deployment.runningSince: Instant get() = buildStartedAt ?: createdAt

internal fun seconds(from: Instant, to: Instant): Double = Duration.between(from, to).toMillis() / 1000.0

/** What else its word leaves open: "for a newer one", "live for 20 hr", or when it crashed. */
val Deployment.aside: String? get() = when (status) {
    DeploymentStatus.Crashed -> Format.ago(updatedAt ?: finishedAt)
    DeploymentStatus.Cancelled -> if ("superseded" in detail.lowercase()) "for a newer one" else null
    DeploymentStatus.Skipped -> if ("newer commit" in detail.lowercase()) "for a newer commit" else null
    DeploymentStatus.Removed -> {
        val live = liveAt
        val end = updatedAt ?: finishedAt
        when {
            detail.startsWith("moving to ") -> "to move to ${detail.drop(10)}"
            detail.isNotEmpty() && !endedByHand && !detail.startsWith("replaced by a newer") -> detail
            live == null || end == null -> null
            else -> "live for ${Format.duration(seconds(live, end))}"
        }
    }
    else -> null
}

/** The port nothing listens on, while it waits for one. */
val Deployment.silentPort: String?
    get() = parts("""^(?:port (\d+) is not accepting|health check .*:(\d+): connect: connection refused)""", detail)?.drop(1)?.firstNotNullOfOrNull { it }

/**
 * What it waits for or has found so far: the names of its checks alone, since its word says that it waits;
 * "Waiting for Postgres"; "Port 9999 does not answer"; "Copying the data to hel1-b: 72 MB of 118 MB".
 */
val Deployment.waitsFor: String? get() {
    if (!inProgress || detail.isEmpty()) return null
    if (status == DeploymentStatus.Waiting && detail.startsWith("Waiting for ")) {
        val names = detail.drop(12)
        return if (names == "CI" || names == "Checks") null else upper(listed(names.split(", ")))
    }
    silentPort?.let { return "Port $it does not answer" }
    parts("""^health check (\S+?):? (?:returned (\d+)|.*)""", detail)?.let { check -> return check[2]?.let { "${check[1]} answers $it" } ?: "${check[1]} does not answer" }
    // Its steps say so already, and when it is checked that is over.
    return if (detail == "starting containers") null else upper(detail)
}

private val sizes = mapOf("bytes" to 1.0, "B" to 1.0, "KB" to 1024.0, "MB" to 1_048_576.0, "GB" to 1_073_741_824.0, "TB" to 1_099_511_627_776.0)

/** How much of the data has been copied, 0 to 1, read from "1.2 GB of 3.4 GB". */
fun copied(detail: String?): Double? {
    val m = parts("""([\d.]+) (bytes|[KMGT]?B) of ([\d.]+) (bytes|[KMGT]?B)""", detail.orEmpty()) ?: return null
    val done = m[1]?.toDoubleOrNull() ?: return null
    val total = m[3]?.toDoubleOrNull()?.takeIf { it > 0 } ?: return null
    return minOf(1.0, done * sizes.getValue(m[2]!!) / (total * sizes.getValue(m[4]!!)))
}

/** Served once and does not any more: it can be put back. The one the service is stopped with is started again. */
fun Deployment.isPast(item: CanvasService): Boolean =
    status != DeploymentStatus.Active && status != DeploymentStatus.Crashed && !inProgress && wasLive && !isStopped(item)
fun Deployment.againLabel(item: CanvasService): String = if (isStopped(item)) "Start" else "Redeploy"

/** Who asked for a deployment, as the workspace names them; `me` needs not be told what they did themselves. */
fun Deployment.person(names: Map<UUID, String>, me: UUID?): String? = triggeredBy?.takeIf { it != me }?.let(names::get)
