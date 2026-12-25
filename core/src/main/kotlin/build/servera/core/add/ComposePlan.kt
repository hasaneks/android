package build.servera.core.add

import build.servera.core.APIClient
import build.servera.core.APIError
import build.servera.core.Id
import build.servera.core.Unread
import build.servera.core.words
import kotlinx.coroutines.CancellationException
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.JsonElement
import java.net.URI
import java.net.URISyntaxException
import java.security.SecureRandom
import java.util.UUID

// What the server makes of a Compose file (POST /compose/preview), and how its parts are called: the same
// words as on the dashboard (features/compose/composeText.ts).

@Serializable
data class ComposePreview(
    val content: String, val plan: ComposePlan,
    /** Where each service's card will stand on the map. */
    val positions: Map<String, List<Double>>? = null,
)

@Serializable
data class ComposePlan(
    val services: List<ComposeService> = emptyList(), val variables: List<Variable> = emptyList(), val skipped: List<Skipped>? = null,
    /** About the file as a whole: its networks, and the x-servera keys the installation does not know. */
    val notes: List<String>? = null,
) {
    @Serializable
    data class Variable(val name: String, val required: Boolean = true, val secret: Boolean? = null, val default: String? = null, val usedBy: List<String>? = null)
    @Serializable data class Skipped(val name: String)

    /**
     * What a new project is called when nobody says: the file's own name for itself, else the folder it was
     * fetched from, else its first app that visitors reach, by its image when it is only called "web".
     */
    fun projectName(content: String, link: String?): String {
        ownName.find(content)?.let { return it.groupValues[1] }
        val path = link?.let { try { URI(it).path } catch (_: URISyntaxException) { null } }
        if (path != null) {
            val folders = path.split("/").filter { it.isNotEmpty() }.dropLast(1)
            // The nearest folder that says something; on a code host the first is its owner.
            folders.drop(if (folders.size > 1) 1 else 0).lastOrNull { !saysNothing.containsMatchIn(it) && !aVersion.containsMatchIn(it) }?.let { return it }
        }
        // The plan is in the order of the alphabet, the file in the order somebody thought of.
        val file = ComposeLines(content)
        val services = services.sortedBy { file.lineOf("services.${it.name}") ?: 0 }
        val apps = services.filter { !it.managed && it.database == null }
        val app = apps.firstOrNull { it.public == "domain" } ?: apps.firstOrNull() ?: services.firstOrNull() ?: return "compose"
        if (!app.title.isNullOrEmpty()) return app.title
        val image = app.image.substringAfterLast('/').split(':', '@').firstOrNull { it.isNotEmpty() }
        return if (anyName.containsMatchIn(app.name) && app.build == null) image ?: app.name else app.name
    }

    private companion object {
        val ownName = Regex("""^name:[ \t]*["']?([^"'#\s$][^"'#\n$]*?)["']?[ \t]*(?:#.*)?$""", RegexOption.MULTILINE)
        val saysNothing = Regex("^(main|master|develop|trunk|head|blob|raw|refs|heads|tree|docker|compose|deploy|deployment|examples?|self-?host(ed|ing)?|hosting|install|infra|config|src|public|static|files|download)$", RegexOption.IGNORE_CASE)
        val aVersion = Regex("""^v?\d""")
        /** Names a service has in any file. */
        val anyName = Regex("^(app|application|web|website|www|site|server|service|main|frontend|backend|api|client)$", RegexOption.IGNORE_CASE)
    }
}

@Serializable
data class ComposeService(
    val name: String, val title: String? = null, val slug: String = "", val image: String = "", val build: Build? = null, val database: String? = null, val version: String? = null,
    val managed: Boolean = false,
    /** domain, tcp or nothing. */
    val public: String = "",
    val port: Int? = null, val startCommand: String? = null, val healthcheckPath: String? = null, val replicas: Int? = null, val cpus: Double? = null, val memoryMB: Int? = null,
    val restart: String? = null, val user: String? = null, val workingDir: String? = null, val shmSizeMB: Int? = null, val volumes: List<Volume>? = null,
    val variables: Map<String, String> = emptyMap(), val rewrites: List<Rewrite>? = null, val notCarried: List<Note>? = null, val uses: List<String>? = null,
) {
    @Serializable data class Build(val context: String = "")
    @Serializable data class Volume(val path: String, val source: String? = null, val bind: Boolean? = null)
    @Serializable data class Rewrite(val variable: String, val from: String)

    @Serializable
    data class Note(val what: String, val why: String) {
        /**
         * Whether it is missed: a file, a second port, a volume that was shared. The rest (a container's name, a
         * network) has its answer on Servera.
         */
        val isMissed: Boolean get() = missed.containsMatchIn(what)
            // A directory that gets no volume in its place, or one of settings, which does not fill by itself.
            || what.startsWith("host directory ") && (!isVolume || ofSettings.containsMatchIn(why))

        /** The host's directory is said with the volume that takes its place. */
        val isVolume: Boolean get() = what.startsWith("host directory ") && why.endsWith(" gets a volume instead")

        /** It is missed, short enough for a card. */
        val short: String get() {
            shared.find(what)?.let { return "${it.groupValues[1]} is not shared" }
            value.find(what)?.let { return "${it.groupValues[1]} needs a new value" }
            if (what.startsWith("extends: ")) return "What it takes from ${what.removePrefix("extends: ")} stays behind"
            if (what.startsWith("command: ")) return "Its command stays behind"
            if (what == "the image's entrypoint") return "Check its start command"
            // A file is called what it is called; everything else starts the sentence.
            val name = file.find(what)?.groupValues?.get(1) ?: whose.replace(what.removePrefix("cap_add: "), "$1").sentenceStart
            return "$name ${if (name.startsWith("Devices") || name.startsWith("Secrets")) "stay" else "stays"} behind"
        }

        private companion object {
            val missed = Regex("""^(env_file|extends: |pre_start|port \d|file |directory |command: |the Docker socket|privileged|cap_add|devices|secrets and configs|network_mode: host|volumes_from|volume \S+ shared|user: |working_dir: |the image's entrypoint|x-servera\.|\w+=)""")
            val ofSettings = Regex(" /(etc|usr|docker-entrypoint)")
            val shared = Regex("""^volume (\S+) shared """)
            val value = Regex("""^(\w+)=""")
            val file = Regex("""^(?:file|host directory|directory) .*?([^/]+)/?$""")
            val whose = Regex("""^(user|working_dir): .*""")
        }
    }

    val isBucket: Boolean get() = managed && database == "bucket"

    /** The name on its card, also when the project already has a service called so: "db" is then "db-2". */
    val shownName: String get() {
        if (!title.isNullOrEmpty()) return title
        if (isBucket) return "Bucket"
        val n = numbered.find(slug)?.groupValues?.get(1) ?: return name
        return if (Regex("[^a-z0-9]$n$", RegexOption.IGNORE_CASE).containsMatchIn(name)) name else slug
    }

    /** What it becomes: "PostgreSQL 17", "Bucket", or the image it runs. */
    val becomes: String get() = if (isBucket) "Bucket" else if (managed && database != null) listOf(databases[database] ?: database, version.orEmpty()).filter { it.isNotEmpty() }.joinToString(" ") else image

    /** What its registry said about an image it did not hand over. */
    val missingImage: Note? get() = notCarried?.firstOrNull { it.what.startsWith("image ") }

    data class Line(val text: String, val warns: Boolean)
    /** The one line under its name: what a person has to see to, else what it becomes. */
    val line: Line get() {
        if (missingImage != null) return Line("Image not found", true)
        if (build != null) return Line("Needs its repository", true)
        val left = notCarried.orEmpty().filter { it.isMissed }
        return when (left.size) { 0 -> Line(becomes, false); 1 -> Line(left[0].short, true); else -> Line("${left.size} things stay behind", true) }
    }

    private companion object {
        val databases = mapOf("postgres" to "PostgreSQL", "mysql" to "MySQL", "mariadb" to "MariaDB", "redis" to "Redis", "valkey" to "Redis (Valkey)", "mongo" to "MongoDB")
        val numbered = Regex("""-(\d+)$""")
    }
}

/** What a person decided for one service, over what the file says. */
@Serializable data class ComposeChoice(val managed: Boolean? = null, val public: String? = null)

@Serializable
data class ComposeRequest(
    val content: String? = null, val url: String? = null, val values: Map<String, String> = emptyMap(), val choices: Map<String, ComposeChoice> = emptyMap(), val projectId: Id? = null,
)

private val aKey = Regex("""^(\w*_\w*\b|x-servera\.)""")
/** Starts a sentence; a key of a file stays as it is written there. */
val String.sentenceStart: String get() = if (aKey.containsMatchIn(this)) this else replaceFirstChar { it.uppercase() }

/** The file's own ${VARIABLES}: which have to be typed, and which are made here (values.ts). */
object ComposeValues {
    /** Words of a name whose secret is handed out by somebody else: a random one would not open anything. */
    private val given = ("API ACCESS CLIENT PUBLIC PRIVATE LICENSE LICENCE SSH DEPLOY SITE SMTP MAIL EMAIL IMAP LDAP AWS S3 GCP AZURE GOOGLE GITHUB " +
        "GITLAB GH OPENAI ANTHROPIC HF NPM STRIPE PAYPAL TWILIO SENDGRID MAILGUN RESEND POSTMARK SLACK DISCORD TELEGRAM BOT CLOUDFLARE CF TUNNEL OAUTH " +
        "OAUTH2 OIDC SAML SSO WEBHOOK SENTRY CAPTCHA RECAPTCHA HCAPTCHA TURNSTILE").split(" ").toSet()
    private val apart = Regex("[^A-Z0-9]+")
    private val ownToken = Regex("(^|_)(ADMIN|INTERNAL|SESSION|JWT|ROOT|RPC|METRICS|SETUP|CSRF|AUTH)(_|$)")

    /**
     * A secret only the file's own services have to agree on, such as a new database's password: any random
     * value will do, so Servera makes one instead of asking.
     */
    fun madeHere(v: ComposePlan.Variable): Boolean {
        if (v.secret != true || !v.required) return false
        val name = v.name.uppercase()
        // A token is somebody else's too, unless its name says it guards this very app.
        return name.split(apart).none { it in given } && ("TOKEN" !in name || ownToken.containsMatchIn(name))
    }

    private const val ALPHABET = "ABCDEFGHJKLMNPQRSTUVWXYZabcdefghijkmnopqrstuvwxyz23456789"
    private val random = SecureRandom()
    fun randomSecret(): String = buildString { repeat(32) { append(ALPHABET[random.nextInt(ALPHABET.length)]) } }

    fun unanswered(variables: List<ComposePlan.Variable>, typed: Map<String, String>) = variables.filter { it.required && typed[it.name].isNullOrBlank() && !madeHere(it) }

    /** What was typed. A field left empty is no answer: the file's own default stands. */
    fun typedOnly(typed: Map<String, String>) = typed.filterValues { it.isNotBlank() }

    /** What the import is given: what was typed, and a secret for each one that is made here. */
    fun answers(variables: List<ComposePlan.Variable>, typed: Map<String, String>): Map<String, String> =
        typedOnly(typed) + variables.filter { typed[it.name].isNullOrBlank() && madeHere(it) }.associate { it.name to randomSecret() }

    private val alone = Regex("""^\s*(https?://[^\s"'<>]+)\s*$""", RegexOption.IGNORE_CASE)
    /** The address, when the text is one and nothing else: the file is then fetched from it. */
    fun link(text: String): String? = alone.find(text)?.groupValues?.get(1)
}

/** Why an import failed that may have nothing wrong with it. */
object ImportFailure {
    fun isAway(error: Throwable): Boolean = Unread.isAway(error)
    /** The project it goes into was deleted meanwhile. */
    fun isGone(error: Throwable): Boolean = (error as? APIError)?.status == 404
    fun says(error: Throwable): String = if (isAway(error)) "Cannot reach Servera." else if (isGone(error)) "This project no longer exists." else error.words
}

suspend fun APIClient.previewCompose(request: ComposeRequest): ComposePreview = call("POST", "/compose/preview", request)

/** Makes what a Compose file says, `into` a project or in one made for it: a second try goes into the same one. */
class ComposeMaker(private val client: APIClient, private val into: UUID?) {
    data class Made(val project: UUID, val environment: UUID?)
    private data class New(val id: UUID, val environment: UUID, val name: String)
    private var made: New? = null

    @Serializable private data class NewProject(val name: String, val workspaceId: Id?)

    /** `request` is what the plan was read from, with what was typed; `name` what a new project is called. */
    suspend fun make(request: ComposeRequest, plan: ComposePlan, typed: Map<String, String>, name: String, workspace: UUID?): Made = try {
        val project = into ?: project(name, workspace)
        client.call<List<JsonElement>, _>("POST", "/projects/$project/compose", request.copy(projectId = null, values = ComposeValues.answers(plan.variables, typed)))
        Made(project, made?.environment)
    } catch (e: CancellationException) {
        throw e
    } catch (e: Exception) {
        // One made here is made anew by the next try.
        if (ImportFailure.isGone(e)) made = null
        throw e
    }

    private suspend fun project(name: String, workspace: UUID?): UUID {
        val there = made
        if (there == null) {
            val new: CreatedProject = client.call("POST", "/projects", NewProject(name, workspace))
            made = New(new.project.id, new.environment.id, name)
            return new.project.id
        }
        if (there.name != name) {
            client.send("PATCH", "/projects/${there.id}", body = mapOf("name" to name))
            made = there.copy(name = name)
        }
        return there.id
    }
}
