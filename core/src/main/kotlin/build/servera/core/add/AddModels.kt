package build.servera.core.add

import build.servera.core.APIError
import build.servera.core.Id
import build.servera.core.Time
import build.servera.core.words
import kotlinx.serialization.Serializable
import kotlinx.serialization.Transient

// What Add reads from the API, named as the OpenAPI document names it.

/** A database the installation runs (GET /templates). */
@Serializable data class AddDatabase(val key: String, val name: String, val icon: String? = null, val image: String? = null, val license: String? = null, val versions: List<String>? = null)

/** A ready-made app with its databases (GET /stacks). */
@Serializable
data class AddTemplate(
    val key: String, val name: String, val description: String, val category: String, val icon: String? = null, val license: String? = null, val website: String? = null,
    /** It is no template of the installation but one a workspace saved. */
    @Transient val saved: SavedTemplate? = null,
)

/** A repository the workspace's Git accounts can deploy (GET /git/repos). */
@Serializable
data class AddRepo(
    val fullName: String, val defaultBranch: String? = null, val cloneUrl: String? = null, val pushedAt: Time? = null, val provider: String? = null, val connection: String? = null,
) {
    val host: AddProvider get() = AddProvider.entries.firstOrNull { it.raw == provider } ?: AddProvider.Github
    /** What it becomes in a service's source: GitHub's owner/name, or the address. */
    val source: String get() = if (host == AddProvider.Github) fullName else cloneUrl ?: fullName
}

/** A language functions are written in (GET /functions/runtimes). */
@Serializable data class AddRuntime(val key: String, val name: String, val version: String? = null, val entry: String? = null)

/** Everything there is to add by name. */
data class AddCatalogue(
    val databases: List<AddDatabase> = emptyList(), val templates: List<AddTemplate> = emptyList(), val repos: List<AddRepo> = emptyList(), val runtimes: List<AddRuntime> = emptyList(),
)

/** The installation's GitHub App, for its administrator (GET /github). */
@Serializable
data class AddGitHub(val configured: Boolean? = null, val app: App? = null, val installations: List<Account>? = null, val workspaces: List<Shared>? = null) {
    @Serializable data class App(val public: Boolean? = null, val advancedUrl: String? = null)
    @Serializable data class Account(val account: String)
    @Serializable data class Shared(val id: Id, val accounts: List<String>? = null)
}

/** What is in a repository (GET /git/tree); an older installation does not say its apps. */
@Serializable
data class AddTree(val folders: List<Folder>? = null, val apps: List<String>? = null) {
    @Serializable data class Folder(val path: String, val extensions: List<String>? = null)
}

/** A Compose file as the server reads it (POST /compose/preview), as much as Add needs of it. */
@Serializable
data class AddComposePreview(val content: String, val plan: Plan) {
    @Serializable
    data class Plan(val services: List<Service> = emptyList(), val variables: List<Variable>? = null, val notes: List<String>? = null) {
        /** Whether a person should see the plan first: a value is missing, or something would not come along. */
        val needsALook: Boolean get() = variables.orEmpty().any { it.required == true }
            || services.any { s -> s.notCarried.orEmpty().any { !answered.containsMatchIn("${it.what} ${it.why}") } }
            // Of the file as a whole, only its networks have their answer here.
            || notes.orEmpty().any { !it.startsWith("Networks: ") }
    }
    @Serializable data class Service(val name: String, val managed: Boolean? = null, val database: String? = null, val notCarried: List<Note>? = null)
    @Serializable data class Note(val what: String, val why: String)
    @Serializable data class Variable(val name: String, val required: Boolean? = null)

    private companion object {
        /**
         * What a file may ask for and Servera answers in its own way; a host's folder becomes a volume, unless
         * it brings settings.
         */
        val answered = Regex("""^(?:[A-Z_]+ |container_name|label_file|healthcheck|routing labels|extra_hosts and dns|platform|sysctls and ulimits|network_mode: (?!host)|host directory (?!.* /(?:etc|usr|docker-entrypoint)))""")
    }
}

@Serializable data class AddComposeFile(val content: String? = null, val url: String? = null, val projectId: Id? = null)

/** One service to make (POST /projects/{id}/services). */
@Serializable
data class AddNewService(
    val name: String, val source: Source? = null, val template: String? = null, val version: String? = null, val starter: String? = null,
    /** What it runs and when come with it: one that exists without its schedule would run all the time. */
    val startCommand: String? = null, val cronSchedule: String? = null, val canvasX: Double? = null, val canvasY: Double? = null,
) {
    @Serializable
    data class Source(
        val type: String, val repo: String? = null, val branch: String? = null, val rootDir: String? = null, val image: String? = null, val runtime: String? = null, val request: Request? = null, val autoDeploy: Boolean,
    )
    /** What a cron job sends that only calls a URL (ADR 0118). */
    @Serializable data class Request(val url: String, val method: String)
}

/** Something that is read elsewhere: there, on its way, or why it is not. */
data class AddReading<out T>(
    val data: T? = null, val error: String? = null,
    /** The server did not get to answer, so the question itself may be fine. */
    val unanswered: Boolean = false,
) {
    val pending: Boolean get() = data == null && error == null

    companion object {
        fun <T> failed(error: Throwable): AddReading<T> = AddReading(error = error.words, unanswered = error !is APIError || error.status == 0 || error.status >= 500)
    }
}

/** A repository's names, as the API takes them and as they read (web/src/lib/github.ts). */
object AddGit {
    private val ownerName = Regex("""^[A-Za-z0-9](?:[A-Za-z0-9-]{0,38})/[A-Za-z0-9._-]{1,100}$""")
    private val onGitHub = Regex("""^https://(?:www\.)?github\.com/""", RegexOption.IGNORE_CASE)
    private val hostOf = Regex("""^https?://([^/:?#]+)""", RegexOption.IGNORE_CASE)
    private val scheme = Regex("""^https?://""", RegexOption.IGNORE_CASE)

    fun isGitHub(text: String): Boolean = ownerName.containsMatchIn(text)

    /** owner/name on GitHub, any other server's repository by its address (ADR 0044). */
    fun name(repo: String): String {
        val r = repo.trim().trimEnd('/')
        return if (onGitHub.containsMatchIn(r)) onGitHub.replace(r, "").removeSuffix(".git") else r
    }

    /** How a repository reads: owner/name on GitHub, host/path elsewhere. */
    fun label(repo: String): String = scheme.replace(name(repo), "").removeSuffix(".git")

    /** The provider an address points at, when it says so: by name, or by the product in its host's. */
    fun provider(repo: String): AddProvider {
        val r = name(repo)
        if (isGitHub(r)) return AddProvider.Github
        val host = hostOf.find(r)?.groupValues?.get(1)?.lowercase().orEmpty()
        if (host == "codeberg.org") return AddProvider.Forgejo
        val words = host.split('.', '-')
        return listOf(AddProvider.Gitlab, AddProvider.Forgejo, AddProvider.Gitea).firstOrNull { it.raw in words } ?: AddProvider.Git
    }
}

enum class AddProvider(val raw: String, val label: String) {
    Github("github", "GitHub"), Gitlab("gitlab", "GitLab"), Gitea("gitea", "Gitea"), Forgejo("forgejo", "Forgejo"), Git("git", "Git")
}
