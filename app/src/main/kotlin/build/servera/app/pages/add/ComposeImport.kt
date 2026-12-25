package build.servera.app.pages.add

import android.content.Context
import android.net.Uri
import androidx.compose.runtime.Stable
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateMapOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import build.servera.core.APIClient
import build.servera.core.APIError
import build.servera.core.add.ComposeChoice
import build.servera.core.add.ComposeMaker
import build.servera.core.add.ComposePlan
import build.servera.core.add.ComposePreview
import build.servera.core.add.ComposeProblem
import build.servera.core.add.ComposeRemark
import build.servera.core.add.ComposeRequest
import build.servera.core.add.ComposeService
import build.servera.core.add.ComposeValues
import build.servera.core.add.ImportFailure
import build.servera.core.add.previewCompose
import build.servera.core.words
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.runInterruptible
import java.util.UUID

/** An import that was started: the pill waits with it, and says why it did not work. */
@Stable
class ImportRun(private val scope: CoroutineScope) {
    var working by mutableStateOf(false)
        private set
    var failure by mutableStateOf<String?>(null)

    fun start(work: suspend () -> Unit) {
        if (working) return
        working = true
        failure = null
        scope.launch {
            try { work() } catch (e: CancellationException) { throw e } catch (e: Exception) { failure = ImportFailure.says(e) } finally { working = false }
        }
    }
}

/**
 * A Compose file on its way in: the text, what was typed and decided for it, and what the server makes of all
 * that. Nothing is created until `run`. Without a project the services would join, `into`, the import makes one.
 */
@Stable
class ComposeImport(private val client: APIClient, private val scope: CoroutineScope, val into: UUID?, start: String = "") {
    var content by mutableStateOf(start)
        private set
    val typed = mutableStateMapOf<String, String>()
    var choices by mutableStateOf(emptyMap<String, ComposeChoice>())
        private set
    /** The new project's name, once somebody typed one. */
    var name by mutableStateOf("")
    /** The import was pressed with values missing. */
    var asked by mutableStateOf(false)

    /** The last plan that could be read: it stays while the file is being changed. */
    var preview by mutableStateOf<ComposePreview?>(null)
        private set
    var problem by mutableStateOf<ComposeRemark?>(null)
        private set
    var remarks by mutableStateOf(emptyList<ComposeRemark>())
        private set
    var reading by mutableStateOf(false)
        private set
    /** There is a file: until then it is all the page asks for. */
    var begun by mutableStateOf(start.isNotBlank())
        private set
    /** Import, once it is pressed. */
    val pressed = ImportRun(scope)
    private val maker = ComposeMaker(client, into)

    /** While its services are made they have their names in the project already: a plan read now would name them anew. */
    private var importing = false
    /** Where the file came from, for the project's name. */
    private var origin: String? = null
    private var answered: ComposeRequest? = null
    /** What came in whole, and a choice, are read at once; typing is waited for. */
    private var hurried = true

    val isEmpty: Boolean get() = content.isBlank()
    val services: List<ComposeService> get() = preview?.plan?.services.orEmpty()
    val projectName: String by derivedStateOf { preview?.let { it.plan.projectName(it.content, origin) }.orEmpty() }
    val missesImage: Boolean get() = services.any { it.missingImage != null }
    val variables: List<ComposePlan.Variable> by derivedStateOf {
        val known = preview?.plan?.variables.orEmpty()
        known + problem?.needs.orEmpty().filter { n -> known.none { it.name == n } }.map { ComposePlan.Variable(it) }
    }
    val unanswered: List<ComposePlan.Variable> get() = ComposeValues.unanswered(variables, typed)
    val request: ComposeRequest by derivedStateOf { ComposeRequest(content, values = ComposeValues.typedOnly(typed.toMap()), choices = choices, projectId = into) }

    /** A planned service with the person's choice, which shows before the plan that follows it. */
    fun service(name: String): ComposeService? = services.firstOrNull { it.name == name }?.let { s ->
        choices[name]?.let { s.copy(managed = it.managed ?: s.managed, public = it.public ?: s.public) } ?: s
    }

    fun choose(name: String, change: (ComposeChoice) -> ComposeChoice) {
        hurried = true
        choices = choices + (name to change(choices[name] ?: ComposeChoice()))
    }

    // The file

    fun type(text: String, whole: Boolean) {
        if (text.isBlank() || isEmpty) origin = null
        hurried = whole
        content = text
    }

    private var fetching: Job? = null

    /** Reads a chosen file. One that lies in a cloud is fetched only then: what was written meanwhile stays, and of two the last one counts. */
    fun fetch(context: Context, uri: Uri, done: (Result<String>) -> Unit) {
        val before = content
        fetching?.cancel()
        fetching = scope.launch { val file = runInterruptible(Dispatchers.IO) { open(context, uri) }; if (content == before) done(file) }
    }

    /** Another file in its place. */
    fun replace(text: String, from: String? = null) {
        hurried = true
        preview = null
        problem = null
        remarks = emptyList()
        origin = from
        choices = emptyMap()
        asked = false
        content = text
    }

    // Reading

    /** Reads the file as it is now, unless that is what was read last. `again` asks anyway: a private image may have its registry by now. */
    suspend fun read(again: Boolean = false) {
        if (isEmpty) { preview = null; problem = null; remarks = emptyList(); answered = null; reading = false; begun = false; return }
        val now = request
        if (now == answered && !again) { reading = false; return }
        if (!hurried) delay(450)
        hurried = false
        reading = true
        begun = true
        // A link is replaced by the file it leads to.
        val link = ComposeValues.link(now.content.orEmpty())
        try {
            val answer = client.previewCompose(link?.let { ComposeRequest(url = it, projectId = into) } ?: now)
            if (now.content == content && !importing) {
                if (link != null) replace(answer.content, link)
                take(answer, request)
            }
        } catch (e: CancellationException) { throw e } catch (e: Exception) {
            if (now == request && !importing) fail(e, now)
        }
        reading = false
    }

    private fun take(answer: ComposePreview, request: ComposeRequest) {
        preview = answer
        problem = null
        remarks = ComposeProblem(content).leftOut(answer.plan)
        answered = request
    }

    private fun fail(error: Exception, request: ComposeRequest) {
        val away = ImportFailure.isAway(error)
        val gone = ImportFailure.isGone(error)
        val found = if (away || gone) ComposeRemark(text = ImportFailure.says(error)) else ComposeProblem(content).read(error.words)
        problem = found.copy(again = !gone && (away || ComposeValues.link(content) != null || (error as? APIError)?.status !in 400..499))
        remarks = emptyList()
        answered = request
    }

    // Importing

    /**
     * Makes the project if it is a new one, and the services in it. Null when the file as it is now cannot be
     * read or leaves something open: then that is said before anything exists.
     */
    suspend fun run(workspace: UUID?): ComposeMaker.Made? {
        importing = true
        var done = false
        try {
            val made = create(workspace)
            // With a project made the page is left, and what it shows stays as it was until then.
            done = made != null
            return made
        } catch (e: CancellationException) { throw e } catch (e: Exception) {
            importing = false
            // Of a given project, reading the file again says that it is gone.
            val gone = ImportFailure.isGone(e) && into != null
            read(again = gone)
            if (gone) return null
            throw e
        } finally { if (!done) importing = false }
    }

    private suspend fun create(workspace: UUID?): ComposeMaker.Made? {
        val now = request
        val known = preview.takeIf { now == answered && problem == null }
        val fresh = known ?: try { client.previewCompose(now).also { take(it, now) } } catch (e: CancellationException) { throw e } catch (e: Exception) { fail(e, now); return null }
        if (unanswered.isNotEmpty()) return null
        return maker.make(now, fresh.plan, typed.toMap(), name.trim().ifEmpty { projectName }, workspace)
    }

    companion object {
        /** A file to try the page with: an app, its database, and a password both share. */
        val example = """
            services:
              wordpress:
                image: wordpress:6
                ports: ["80:80"]
                environment:
                  WORDPRESS_DB_HOST: db
                  WORDPRESS_DB_USER: wordpress
                  WORDPRESS_DB_PASSWORD: ${'$'}{DB_PASSWORD}
                  WORDPRESS_DB_NAME: wordpress
                volumes:
                  - wordpress:/var/www/html
                depends_on: [db]

              db:
                image: mariadb:11.4
                environment:
                  MARIADB_DATABASE: wordpress
                  MARIADB_USER: wordpress
                  MARIADB_PASSWORD: ${'$'}{DB_PASSWORD}
                  MARIADB_RANDOM_ROOT_PASSWORD: "1"
                volumes:
                  - db:/var/lib/mysql

            volumes:
              wordpress:
              db:

        """.trimIndent()

        /** A file as it was chosen, or why it is none. */
        fun open(context: Context, uri: Uri): Result<String> = runCatching {
            val file = context.folderNode(uri, tree = false)
            fun refuse(why: String): Nothing = throw APIError(0, "${file.name} $why")
            if (file.name.substringAfterLast('.', "").lowercase() !in setOf("yml", "yaml")) refuse("is not a Compose file: choose a .yml or .yaml file")
            if (file.size > 256 * 1024) refuse("is larger than 256 KiB")
            context.smallText(uri) ?: refuse("could not be read")
        }
    }
}
