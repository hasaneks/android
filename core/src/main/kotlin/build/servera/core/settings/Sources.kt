package build.servera.core.settings

import build.servera.core.APIClient
import build.servera.core.APIError
import build.servera.core.Id
import build.servera.core.Tone
import kotlinx.serialization.Serializable

/** A failed check in the words a person can act on (ChannelProblem). */
@Serializable data class Problem(val summary: String, val fix: String? = null)

@Serializable data class Registries(val registries: List<Registry> = emptyList())
@Serializable data class Registry(val id: String, val registry: String, val username: String = "", val usedBy: Int = 0)
@Serializable data class SavedRegistry(val registry: Registry? = null, val error: String? = null, val problem: Problem? = null)
@Serializable data class RegistryRequest(val registry: String?, val username: String, val password: String, val skipCheck: Boolean) { override fun toString() = "RegistryRequest($registry)" }

/** GET /github. */
@Serializable
data class GitHubStatus(
    val configured: Boolean = false, val staticToken: Boolean? = null, val error: String? = null, val app: App? = null, val installations: List<Installed>? = null, val workspaces: List<Workspace>? = null,
) {
    @Serializable data class App(val name: String = "", val owner: String = "", val htmlUrl: String = "", val permissionsUrl: String = "", val advancedUrl: String = "", val public: Boolean? = null)
    @Serializable data class Installed(val id: Long, val account: String, val htmlUrl: String = "", val missingPermissions: List<String>? = null, val approved: Boolean = true)
    @Serializable data class Workspace(val id: Id, val name: String, val accounts: List<String> = emptyList())

    /** GitHub installs the app on its owner's account only. */
    val isPrivate: Boolean get() = configured && app?.public == false
}

@Serializable data class GitConnection(val id: String, val kind: String, val flavor: String? = null, val name: String = "", val account: String = "", val baseUrl: String = "", val hookError: String? = null)
@Serializable data class NewGitConnection(val kind: String, val baseUrl: String, val token: String, val workspaces: List<Id>) { override fun toString() = "NewGitConnection($baseUrl)" }

/** One line of Settings › Sources: an account somewhere, with what it lets Servera read. */
data class CodeSource(
    val id: String, val logo: String,
    /** The account, and where it is one. */
    val name: String, val place: String,
    val trouble: Pair<String, Tone>? = null,
    /** What it is to the workspaces that may use it: a login, "@token", "gitlab:<id>". */
    val account: String? = null,
    val of: Of,
) {
    sealed interface Of {
        data object App : Of
        data object Token : Of
        data class Installed(val it: GitHubStatus.Installed) : Of
        data class Server(val it: GitConnection) : Of
        data class Images(val it: Registry) : Of
    }

    companion object {
        /** GitHub's accounts first, then the other Git servers, then what images come from: one list. */
        fun all(github: GitHubStatus?, servers: List<GitConnection>, registries: List<Registry>): List<CodeSource> = buildList {
            val installations = github?.installations.orEmpty()
            val app = github?.app
            if (github != null && github.configured && app != null && (github.error != null || installations.isEmpty())) {
                add(CodeSource("github", "github", app.name, "GitHub", github.error?.let { it to Tone.Danger } ?: ("Not installed on an account yet, so it reads no repositories" to Tone.Warning), of = Of.App))
            }
            for (i in installations) {
                val trouble = if (!i.approved) "Installed the app by itself, so it waits for your approval" else if (!i.missingPermissions.isNullOrEmpty()) "The app cannot show deployments on GitHub yet" else null
                add(CodeSource("github-${i.id}", "github", i.account, "GitHub", trouble?.let { it to Tone.Warning }, i.account.lowercase(), Of.Installed(i)))
            }
            if (github?.staticToken == true) add(CodeSource("github-token", "github", "SERVERA_GITHUB_TOKEN", "GitHub", account = "@token", of = Of.Token))
            for (c in servers) {
                val trouble = c.hookError?.let { "${it.asSaid}${if ((it.lastOrNull() ?: ' ') in ".!?…") "" else "."} New commits are found within 30 seconds." to Tone.Warning }
                add(CodeSource("git-${c.id}", c.flavor ?: c.kind, c.account, address(c.baseUrl), trouble, "${c.kind}:${c.id}", Of.Server(c)))
            }
            for (r in registries) add(CodeSource("registry-${r.id}", logo(r.registry), r.username, name(r.registry), of = Of.Images(r)))
        }

        private val https = Regex("^https://", RegexOption.IGNORE_CASE)
        private val scheme = Regex("^https?://", RegexOption.IGNORE_CASE)
        private val reached = Regex("""^https?://[^/\s()]+""")

        /** A server's address as people say it; plain HTTP is worth the scheme. */
        fun address(baseURL: String): String = baseURL.replace(https, "").trimEnd('/')

        /** A server's address as it is typed or pasted: "git.acme.dev/" is https://git.acme.dev. */
        fun typed(server: String): String {
            val base = server.trim().trimEnd('/')
            if (base.isEmpty()) return ""
            val found = scheme.find(base)?.value ?: return "https://$base"
            return found.lowercase() + base.drop(found.length)
        }

        /** Where a token for a server is made, and what it must be allowed: with a link once the address is known. */
        fun tokenHint(kind: String, base: String): String {
            val page = if (kind == "gitlab") "/-/user_settings/personal_access_tokens?name=Servera&scopes=api,read_repository" else "/user/settings/applications"
            val make = if (reached.containsMatchIn(base)) "[Create one]($base$page)" else "Create one there"
            return "$make ${if (kind == "gitlab") "with the api and read_repository scopes" else "with repository read and write, and user read"}."
        }

        fun name(registry: String): String = if (registry == "docker.io") "Docker Hub" else registry

        fun logo(registry: String): String = when (registry.substringBefore('/')) {
            "ghcr.io" -> "github"
            "registry.gitlab.com" -> "gitlab"
            "docker.io" -> "docker"
            else -> "registry"
        }

        /**
         * The accounts a workspace may use after one is given or taken away. "*" is every account, those to come
         * too: taking one away from it names the ones that stay.
         */
        fun accounts(accounts: List<String>, every: List<String>, account: String, on: Boolean): List<String> =
            if ("*" in accounts) (if (on) accounts else every - account) else accounts.filter { it != account } + if (on) listOf(account) else emptyList()

        fun mayUse(accounts: List<String>, account: String): Boolean = "*" in accounts || account in accounts
    }
}

/** The credentials for a registry's private images as they are typed: which registry that is, and where its sign-in comes from. */
class RegistryDraft(
    /** The registry that was chosen; empty for one that is typed. */
    val host: String,
    /** The credentials being changed. */
    val registry: Registry?, registries: List<Registry>,
) {
    /** A second account on a registry is for one owner's images: that owner has to be named. */
    val other: Registry? = if (registry == null) registries.firstOrNull { it.registry == host } else null
    /** What stands in the field at first. */
    val start: String = if (other == null) host else "$host/"

    private val scheme = Regex("^https?://")
    /** As it is typed or pasted: "https://Ghcr.io/Acme/" is ghcr.io/acme. */
    fun name(typed: String): String {
        if (registry != null) return registry.registry
        val plain = typed.trim().lowercase().replace(scheme, "").trimEnd('/')
        // Just the owner, typed over the registry that stood there.
        return if (other == null || plain.isEmpty() || plain == host || plain.startsWith("$host/")) plain else "$host/$plain"
    }

    fun wants(typed: String): String? = name(typed).let { if (it.isEmpty()) "Enter a registry" else if (other != null && it == host) "Add the owner after the slash" else null }
    fun hint(typed: String): String =
        if (other != null) "${other.username} signs in there already. Add the owner this account is for, as in $host/acme."
        else name(typed).let { if ("/" in it) "Used for images under $it only." else "Add an owner, as in registry.example.com/acme, for its images only." }

    class SignIn(val user: String, val token: String, val hint: String? = null)
    /** Where a registry's sign-in comes from, for the ones whose way is known. */
    fun signIn(typed: String): SignIn = when (name(typed).substringBefore('/')) {
        "ghcr.io" -> SignIn("GitHub username", "Access token", "[Create a classic one](https://github.com/settings/tokens/new?scopes=read:packages&description=Servera) with read:packages.")
        "docker.io" -> SignIn("Docker Hub username", "Access token", "[Create one](https://app.docker.com/settings/personal-access-tokens) with read-only access.")
        "registry.gitlab.com" -> SignIn("Username", "Deploy token", "[Create one](https://docs.gitlab.com/user/project/deploy_tokens/) with read_registry. GitLab shows its username beside it.")
        else -> SignIn("Username", "Password or token")
    }
}

@Serializable private data class InstallLink(val url: String)

/**
 * Where GitHub is asked for an account and its repositories. The workspace it is connected from may use the
 * account at once; an installation that does not know of that refuses the word, and is asked without it.
 */
suspend fun APIClient.gitHubInstall(workspace: Id?, returnTo: String? = null): String {
    val back = listOfNotNull(returnTo?.let { "returnTo" to it }).toMap()
    suspend fun link(body: Map<String, String>) = call<InstallLink, Map<String, String>>("POST", "/github/install", body = body).url
    if (workspace == null) return link(back)
    return try { link(back + ("workspace" to workspace.toString())) } catch (e: APIError) { if (e.unknownField == "workspace") link(back) else throw e }
}
