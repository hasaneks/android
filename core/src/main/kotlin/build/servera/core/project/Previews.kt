package build.servera.core.project

import build.servera.core.Format
import build.servera.core.Id
import build.servera.core.Time
import kotlinx.serialization.Serializable
import java.net.URI

/**
 * GET /projects/{id}/previews: an environment for each open pull request (ADR 0041), on GitHub, GitLab,
 * Gitea and Forgejo (ADR 0045).
 */
@Serializable
data class Previews(
    val settings: Settings, val previews: List<Request> = emptyList(), val repos: List<String> = emptyList(), val apps: List<App> = emptyList(),
    val github: Reach = Reach(), val unread: List<String>? = null, val base: Base? = null, val databases: List<Database>? = null,
) {
    /** Which backup a database starts from (ADR 0087). */
    @Serializable data class Seed(val serviceId: Id, val backupId: Id)
    @Serializable
    data class Settings(val enabled: Boolean = false, val baseEnvironmentId: Id? = null, val limit: Int? = null, val sleepMinutes: Int? = null, val seeds: List<Seed>? = null)
    @Serializable
    data class Database(val id: Id, val name: String, val seed: Chosen? = null) {
        @Serializable data class Chosen(val backupId: Id, val createdAt: Time? = null, val sizeBytes: Long? = null, val missing: Boolean? = null)
    }
    /** `state`: pending, restoring, done or failed. */
    @Serializable data class Started(val serviceName: String, val state: String, val detail: String? = null, val backupCreatedAt: Time? = null)
    @Serializable
    data class Request(
        val id: Id, val number: Int, val repo: String? = null, val title: String = "", val url: String = "", val author: String = "", val headSha: String = "",
        val headRef: String? = null, val baseRef: String? = null, val updatedAt: Time? = null,
        /** fork, approval, active, waiting or dismissed. */
        val state: String = "",
        val environmentId: Id? = null, val seeds: List<Started>? = null,
    ) {
        /** What it says beside its name; nothing when it is simply there. */
        val word: String? get() = when (state) {
            "waiting" -> "Waiting for a slot"
            "dismissed" -> "Preview deleted"
            else -> if (seeds.orEmpty().any { it.state == "pending" || it.state == "restoring" }) "Restoring data…" else null
        }
        private val fork get() = if (author.isEmpty()) "a fork" else "$author's fork"
        /** Why it waits for somebody's word (ADR 0059). */
        val asks: String? get() = when (state) { "fork" -> "From $fork"; "approval" -> "New commit from $fork"; else -> null }
        val question: String get() = if (state == "approval") "Run the New Commit of #$number?" else "Run #$number from ${if (author.isEmpty()) "a" else "$author's"} Fork?"

        /** The databases that did not start from the backup chosen for them, and why. */
        val problem: String? get() {
            val failed = seeds.orEmpty().filter { it.state == "failed" }.ifEmpty { return null }
            val why = failed.firstNotNullOfOrNull { it.detail?.takeIf(String::isNotEmpty) }
            return "${listed(failed.map { it.serviceName })} started without ${if (failed.size > 1) "their backups" else "its backup"}.${why?.let { " ${plainError(it)}" }.orEmpty()}"
        }

        /**
         * What one looks up about it: its branches, whose it is and when it last changed, and the data it
         * started with.
         */
        val facts: List<String> get() {
            val branches = if (headRef != null && baseRef != null) "$headRef → $baseRef" else null
            val last = listOfNotNull(author.ifEmpty { null }, updatedAt?.let { Format.ago(it) }).joinToString(" · ").ifEmpty { null }
            return listOfNotNull(branches, last) + seeds.orEmpty().filter { it.state == "done" }.mapNotNull { s -> s.backupCreatedAt?.let { "Data in ${s.serviceName}: ${Format.dayTime(it)}" } }
        }
    }
    @Serializable data class App(val id: Id, val name: String, val source: String = "")
    @Serializable data class Reach(val token: Boolean = false)
    @Serializable data class Base(val id: Id, val name: String)

    /** Whether there is an account that reads repositories. */
    private fun connected(reach: GitHubReach?) = reach?.configured == true || reach?.staticToken == true || github.token
    /** Whether GitHub is told of the project's builds. */
    fun tellsGitHub(reach: GitHubReach?) = connected(reach) && repos.any(Repository::onGitHub)

    fun need(reach: GitHubReach?): PreviewsNeed? {
        val unread = unread.orEmpty()
        if (!connected(reach) || (repos.isNotEmpty() && unread.size >= repos.size)) return PreviewsNeed.Source(unread)
        return if (repos.isEmpty()) PreviewsNeed.Repository(apps.filter { it.source != "repo" }) else null
    }

    /**
     * The accounts of the project's repositories that Servera's GitHub App is not installed on: their pull
     * requests are looked at every five minutes, and private ones cannot be built.
     */
    fun withoutApp(reach: GitHubReach?): List<String> {
        if (reach?.configured != true) return emptyList()
        val installed = reach.installations.orEmpty().mapTo(HashSet()) { it.account.lowercase() }
        return repos.filter(Repository::onGitHub).map { it.substringBefore("/") }.filter { it.isNotEmpty() && it.lowercase() !in installed }.distinct()
    }

    /** Those that wait for a person first, then what runs, then what does not; the newest first in each. */
    val inOrder: List<Request> get() {
        fun place(state: String) = when (state) { "fork", "approval" -> 0; "active" -> 1; "waiting" -> 2; "dismissed" -> 3; else -> 4 }
        return previews.sortedWith(compareBy({ place(it.state) }, { -it.number }, { it.repo.orEmpty() }))
    }

    companion object {
        /** "a", "a and b", "a, b and c". */
        fun listed(names: List<String>): String = if (names.size < 2) names.firstOrNull().orEmpty() else "${names.dropLast(1).joinToString(", ")} and ${names.last()}"

        /** How many minutes its apps stay awake without a visit (ADR 0066): 0 is the server's own, 30; -1 is for ever. */
        private val naps = listOf(15, 0, 60, 240)
        private val limits = listOf(1, 2, 3, 5, 10, 20)

        /** The choices, with one of its own for a value that was set elsewhere. */
        fun naps(chosen: Int): List<Pair<Int, String>> = (if (chosen > 0 && chosen !in naps) naps + chosen else naps).sortedBy { if (it == 0) 30 else it }.map { m ->
            val minutes = if (m == 0) 30 else m
            m to if (minutes % 60 == 0) Format.plural(minutes / 60, "hour") else Format.plural(minutes, "minute")
        } + (-1 to "Never")

        fun limits(chosen: Int): List<Pair<Int, String>> = (limits + chosen).distinct().sorted().map { it to "$it at once" }
    }
}

/** GET /github: whether a GitHub App is set up, and where it is installed. */
@Serializable
data class GitHubReach(val configured: Boolean = false, val staticToken: Boolean? = null, val installUrl: String? = null, val installations: List<Installed>? = null) {
    @Serializable data class Installed(val account: String)
}

/** A repository as people write it, and where it is read. */
object Repository {
    fun onGitHub(repo: String): Boolean = "://" !in repo
    private fun address(repo: String) = try { URI(repo) } catch (_: java.net.URISyntaxException) { null }

    /** "acme/shop", also for one with a whole address. */
    fun label(repo: String): String = if (onGitHub(repo)) repo else address(repo)?.path?.trim('/')?.removeSuffix(".git") ?: repo

    /** Where a pull request is read, as far as its address tells. */
    fun view(repo: String): String {
        if (onGitHub(repo)) return "View on GitHub"
        val host = address(repo)?.host?.lowercase().orEmpty()
        return listOf("gitlab" to "GitLab", "forgejo" to "Forgejo", "codeberg" to "Forgejo", "gitea" to "Gitea").firstOrNull { it.first in host }?.let { "View on ${it.second}" } ?: "View Request"
    }
}

/** What previews cannot do without, the first thing first. */
sealed interface PreviewsNeed {
    /** Nothing reads the pull requests: of these repositories, or of any. */
    data class Source(val repos: List<String>) : PreviewsNeed
    /** No service of the base environment is built from a repository; these could be. */
    data class Repository(val apps: List<Previews.App>) : PreviewsNeed

    val line: String get() = when (this) {
        is Repository -> "No service is built from a repository"
        is Source -> "Servera cannot read ${if (repos.isEmpty()) "your repositories" else Previews.listed(repos.map(build.servera.core.project.Repository::label))} yet"
    }
}

private val page = Regex("""<(!doctype|html|head|body)\b""", RegexOption.IGNORE_CASE)
private val trailing = Regex("""[\s:;,-]+$""")
private val tag = Regex("<[^>]*>")
private val entity = Regex("&[a-z]+;", RegexOption.IGNORE_CASE)
private val space = Regex("""\s+""")

/** An error page's markup and entities taken out of an answer, cut to a line (plainError). */
fun plainError(text: String, max: Int = 160): String {
    val at = page.find(text)?.range?.first ?: 0
    val said = if (at > 0) text.substring(0, at).replace(trailing, "") else text
    val plain = said.replace(tag, " ").replace(entity, " ").replace(space, " ").trim()
    return if (plain.length > max) plain.take(max - 1).trim() + "…" else plain
}
