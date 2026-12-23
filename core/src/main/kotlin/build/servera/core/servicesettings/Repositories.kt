package build.servera.core.servicesettings

import build.servera.core.Time
import build.servera.core.service.has
import build.servera.core.service.without
import kotlinx.serialization.Serializable
import java.net.URI
import java.net.URISyntaxException

/** A repository as the dashboard names it: owner/name on GitHub, any other server's by its address (lib/github.ts). */
object RepoName {
    private const val ON_GITHUB = """^[A-Za-z0-9][A-Za-z0-9-]{0,38}/[A-Za-z0-9._-]{1,100}$"""

    fun of(repo: String?): String {
        val plain = repo.orEmpty().trim().trimEnd('/')
        val short = plain.without("""(?i)^https://(www\.)?github\.com/""")
        return if (short == plain) plain else short.removeSuffix(".git")
    }

    fun isRef(repo: String?): Boolean = of(repo).let { has(ON_GITHUB, it) || has("""^https?://[^/\s?#]+/[^\s?#]+/[^\s?#]+$""", it) }
    fun label(repo: String?): String = of(repo).without("^https?://").removeSuffix(".git")
    fun isGitHub(repo: String?): Boolean = has(ON_GITHUB, of(repo))
    fun same(a: String, b: String): Boolean = of(a).equals(of(b), ignoreCase = true)
    /** Where it is read. */
    fun url(repo: String?): String = of(repo).let { if (has(ON_GITHUB, it)) "https://github.com/$it" else it.removeSuffix(".git") }

    /** What the products that serve repositories are called. */
    val providers = mapOf("github" to "GitHub", "gitlab" to "GitLab", "gitea" to "Gitea", "forgejo" to "Forgejo")

    /** The provider a repository's address points at, when the address says it; null for plain Git. */
    fun provider(repo: String): String? {
        if (isGitHub(repo)) return "github"
        val host = try { URI(repo).host?.lowercase() } catch (_: URISyntaxException) { null } ?: return null
        return if (host == "codeberg.org") "forgejo" else host.split('.', '-').firstOrNull { it != "github" && it in providers }
    }
}

/** One of the repositories of the workspace's Git accounts (GET /git/repos). */
@Serializable
data class GitRepository(
    val fullName: String, val private: Boolean? = null, val defaultBranch: String? = null, val cloneUrl: String? = null, val pushedAt: Time? = null,
    val provider: String? = null, val connection: String? = null,
) {
    /** What it becomes in a service's source: GitHub's owner/name, the address elsewhere. */
    val source: String get() = if (provider == null || provider == "github" || cloneUrl.isNullOrEmpty()) fullName else cloneUrl

    companion object {
        fun find(all: List<GitRepository>, typed: String): List<GitRepository> {
            val text = typed.trim().lowercase()
            return if (text.isEmpty()) all else all.filter { text in "${it.fullName} ${it.connection.orEmpty()} ${it.source}".lowercase() }
        }
    }
}

/** GET /git/branches. */
@Serializable
data class GitBranches(val defaultBranch: String? = null, val branches: List<String>? = null) {
    /** The default one first. */
    val all: List<String> get() = listOfNotNull(defaultBranch?.ifEmpty { null }) + branches.orEmpty().filter { it != defaultBranch }
}

/** A repository's folders, to choose one from and to make patterns of (GET /git/tree). */
@Serializable
data class RepositoryTree(val folders: List<Folder>? = null, val truncated: Boolean? = null) {
    @Serializable data class Folder(val path: String, val extensions: List<String>? = null)

    /** Said under what it offers when the server listed only part of a large repository. */
    val note: String? get() = if (truncated == true) "Only part of this repository was listed." else null

    /** Those under the root directory first, then the rest. */
    private fun ordered(rootDirectory: String?): List<Folder> {
        val root = root(rootDirectory)
        val all = folders.orEmpty().filter { it.path.isNotEmpty() }
        if (root.isEmpty()) return all
        val (inside, others) = all.partition { it.path == root || it.path.startsWith("$root/") }
        return inside + others
    }

    fun folders(under: String?): List<String> = ordered(under).map { "/${it.path}" }

    /** Each folder, and each kind of file in it. */
    fun patterns(under: String?): List<String> = ordered(under).flatMap { f -> listOf("/${f.path}/**") + f.extensions.orEmpty().map { "/${f.path}/**/*.$it" } }

    companion object {
        /** A root directory without slashes: "apps/api". */
        fun root(text: String?): String = text.orEmpty().trim().removePrefix("./").trim('/')

        /** Those that contain what was typed; where a folder's name starts with it, first. */
        fun filter(all: List<String>, typed: String, without: List<String>): List<String> {
            val text = typed.trim().lowercase().trimStart('/')
            val hits = all.filter { it !in without && (text.isEmpty() || text in it.lowercase()) }
            if (text.isEmpty()) return hits
            val (starts, others) = hits.partition { "/$text" in it.lowercase() }
            return starts + others
        }
    }
}
