package build.servera.core.code

import build.servera.core.APIClient
import build.servera.core.APIError
import build.servera.core.JSONValue
import kotlinx.serialization.Serializable
import java.time.Instant
import java.util.UUID

// What a function's Code and Overview read and write (ADR 0067), named as the OpenAPI document names them:
// FunctionCode, File, FunctionAnswer, FunctionActivity, Invocation.

/** GET and PUT /services/{id}/code: a function's files, and where they come from. */
@Serializable
data class FnCode(
    val runtime: String = "",
    val runtimeVersion: String = "",
    val bundle: String? = null,
    val files: List<FnFile> = emptyList(),
    /** Set when the files are a folder of a repository: read here, changed there. */
    val repo: String? = null,
    val branch: String? = null,
    val rootDir: String? = null,
    val commit: String? = null,
)

/** One file of a function, its path relative to the function's root. */
@Serializable
data class FnFile(val path: String, val content: String = "") {
    val name: String get() = path.substringAfterLast('/')
    val folder: String get() = path.substringBeforeLast('/', "")
}

/** PUT /services/{id}/code: every file of the function (a file left out is removed). */
@Serializable
private class FnPutCode(
    val files: List<FnFile>,
    /** The bundle they were made from: when somebody saved another since, the answer is 412. */
    val base: String?,
)

/** Saves a function's files, made from `base`. An older installation knows no base and refuses to be told one. */
suspend fun APIClient.saveCode(files: List<FnFile>, base: String?, service: UUID, query: Map<String, String>): FnCode {
    val path = "/services/$service/code"
    val from = base?.ifEmpty { null }
    return try {
        call("PUT", path, FnPutCode(files, from), query)
    } catch (e: APIError) {
        if (from == null || "unknown field \"base\"" !in e.message) throw e
        call("PUT", path, FnPutCode(files, null), query)
    }
}

/** POST /services/{id}/invoke: one request to the running function. */
@Serializable
data class FnInvoke(val method: String, val path: String, val body: String? = null, val headers: Map<String, String>? = null)

/** The function's answer to a test request. */
@Serializable
data class FnAnswer(val status: Int = 0, val headers: Map<String, String> = emptyMap(), val body: String = "", val durationMs: Int = 0, val truncated: Boolean? = null)

/** GET /services/{id}/function-activity: what a serverless function's gateway saw. */
@Serializable
data class FnActivity(
    val serverless: Boolean = false, val running: Int = 0, val paused: Int = 0, val starting: Int = 0, val inFlight: Int = 0,
    val requests: Int = 0, val errors: Int = 0, val coldStarts: Int = 0, val lastError: String? = null, val recent: List<FnInvocation>? = null,
)

/** One request a serverless function answered (or did not: status 0). */
@Serializable
data class FnInvocation(
    /** Unix milliseconds. */
    val at: Long,
    val method: String = "", val path: String = "", val status: Int = 0, val durationMs: Int = 0, val cold: Boolean? = null, val instance: Int = 0,
) {
    val date: Instant get() = Instant.ofEpochMilli(at)
    /** Its path without the query. */
    val place: String get() = path.substringBefore('?')
    /** It broke, or gave no answer: trouble of the function's own. An answer of 400 to 499 is the caller's. */
    val broke: Boolean get() = status == 0 || status >= 500
    /** Each place once per outcome. */
    val key: String get() = "$method $place ${if (status in 1..399) "ok" else status.toString()}"
}

/** GET /services/{id}/variables, the part the editor offers as completions. */
@Serializable
data class FnVariables(val variables: List<Variable> = emptyList(), val provided: List<String> = emptyList()) {
    @Serializable data class Variable(val key: String)

    /** The function's own names first, then the ones Servera provides, as the dashboard orders them. */
    val names: List<String> get() = (variables.map { it.key }.sorted() + provided.sorted()).distinct()
}

/** The rules of a function's files. */
object FnRules {
    private val entries = setOf("index.ts", "index.tsx", "index.js", "index.mjs", "main.ts", "main.js", "main.py", "main.go", "index.php")
    private val part = Regex("[A-Za-z0-9_][A-Za-z0-9._-]{0,99}")

    /** The file a function starts from. */
    fun entry(files: List<FnFile>): String? = files.find { it.path in entries }?.path

    /** Why a function cannot have a file of this name (internal/codebundle), or null. */
    fun problem(path: String, taken: List<String>): String? {
        val lower = path.lowercase()
        val others = taken.map { it.lowercase() }
        val parts = path.split("/")
        return when {
            lower in others -> "There is a file with this name."
            others.any { it.startsWith("$lower/") || lower.startsWith("$it/") } -> "A file and a folder cannot have the same name."
            parts.size > 4 -> "At most three folders deep."
            parts.all(part::matches) -> null
            else -> "Use letters, digits, dots, dashes and underscores."
        }
    }

    /** A path as typed, without spaces around it or a leading ./ or /. */
    fun clean(path: String): String = path.trim().replace(Regex("^\\.?/+"), "")

    /** The indent a file's language uses. */
    fun indent(path: String): String = if (path.endsWith(".py") || path.endsWith(".php")) "    " else if (path.endsWith(".go")) "\t" else "  "
}

/** What was done to a file and is not deployed. */
sealed interface FnEdit {
    data class Text(val text: String) : FnEdit
    data object Removed : FnEdit
}

/** A request for the function, as it is written. */
data class FnRequest(val method: String = "GET", val path: String = "/", val body: String = "") {
    /** As it goes to the installation: a path from the root, and a body where the method has one. */
    val sent: FnInvoke
        get() {
            val from = if (path.startsWith("/")) path else "/$path"
            return if (method == "GET") FnInvoke(method, from) else FnInvoke(method, from, body, if (FnPretty.looksJSON(body)) mapOf("content-type" to "application/json") else null)
        }
}

/** What was written on a function and is not deployed. */
data class FnDraft(
    val edits: Map<String, FnEdit> = emptyMap(),
    /**
     * The code the edits belong to: what they began with, or what was saved since and does not touch them. It
     * outlives a discard, which can be put back.
     */
    val base: FnCode? = null,
) {
    /** The files as they will be: the one it starts from first, the others by name. */
    fun files(saved: List<FnFile>): List<FnFile> {
        val all = saved.associateTo(LinkedHashMap()) { it.path to it.content }
        for ((path, edit) in edits) if (edit is FnEdit.Text) all[path] = edit.text else all.remove(path)
        val files = all.map { FnFile(it.key, it.value) }
        val entry = FnRules.entry(files.sortedBy { it.path })
        return files.sortedWith(compareBy<FnFile> { it.path != entry }.thenComparing({ it.path }, naturally))
    }

    /** The files whose edits change something: one that was taken back, by hand or by a save, does not. */
    fun changed(saved: List<FnFile>): Set<String> {
        val before = saved.associate { it.path to it.content }
        return edits.filter { (path, edit) -> if (edit is FnEdit.Text) before[path] != edit.text else before[path] != null }.keys
    }

    /** The edited files somebody else saved too, since the edits began: deployed as they are, theirs would be gone. */
    fun clashes(stored: FnCode): List<String> {
        if (base == null || base.bundle == stored.bundle) return emptyList()
        fun at(files: List<FnFile>, path: String) = files.find { it.path == path }?.content
        return changed(stored.files).filter { at(base.files, it) != at(stored.files, it) }.sorted()
    }

    /**
     * The code is another one by now. What was saved is no edit any more; what is typed goes on from it, unless
     * somebody else changed the same file.
     */
    fun following(stored: FnCode): FnDraft = settled(stored.files).let { if (base?.bundle != stored.bundle && it.clashes(stored).isEmpty()) it.copy(base = stored) else it }

    /** Only what still differs from what was saved. */
    fun settled(saved: List<FnFile>): FnDraft = changed(saved).let { real -> if (real.size == edits.size) this else copy(edits = edits.filterKeys { it in real }) }

    fun with(path: String, edit: FnEdit?): FnDraft = copy(edits = if (edit == null) edits - path else edits + (path to edit))
}

/** Names as people order them: "v2" before "v10", whatever their case. */
private val naturally = Comparator<String> { a, b ->
    val x = pieces.findAll(a.lowercase()).map { it.value }.toList()
    val y = pieces.findAll(b.lowercase()).map { it.value }.toList()
    x.zip(y).firstNotNullOfOrNull { (p, q) ->
        val m = p.toBigIntegerOrNull()
        val n = q.toBigIntegerOrNull()
        (if (m != null && n != null) m.compareTo(n) else p.compareTo(q)).takeIf { it != 0 }
    } ?: (x.size - y.size).takeIf { it != 0 } ?: a.compareTo(b)
}
private val pieces = Regex("\\d+|\\D")

/** A JSON body indented two spaces, its keys in the order they came (as JSON.stringify does); anything else as it is. */
object FnPretty {
    fun looksJSON(text: String): Boolean = text.trim().let { it.startsWith("{") && it.endsWith("}") || it.startsWith("[") && it.endsWith("]") }

    fun body(body: String): String {
        if (!looksJSON(body) || runCatching { JSONValue.parse(body) }.isFailure) return body
        val out = StringBuilder()
        var depth = 0
        var inString = false
        var escaped = false
        var i = 0
        fun newline() { out.append('\n').append("  ".repeat(maxOf(depth, 0))) }
        while (i < body.length) {
            val c = body[i]
            if (inString) {
                out.append(c)
                if (escaped) escaped = false else if (c == '\\') escaped = true else if (c == '"') inString = false
            } else when (c) {
                '"' -> { inString = true; out.append(c) }
                '{', '[' -> {
                    // An empty object or array stays on its line.
                    var j = i + 1
                    while (j < body.length && body[j].isWhitespace()) j++
                    if (body.getOrNull(j) == if (c == '{') '}' else ']') { out.append(c).append(body[j]); i = j } else { out.append(c); depth++; newline() }
                }
                '}', ']' -> { depth--; newline(); out.append(c) }
                ',' -> { out.append(c); newline() }
                ':' -> out.append(": ")
                else -> if (!c.isWhitespace()) out.append(c)
            }
            i++
        }
        return out.toString()
    }
}

/** The folder a function's files come from, and where it stands on the web. */
class CodeFolder(code: FnCode) {
    val label: String
    val url: String?

    init {
        val repo = code.repo.orEmpty().removeSuffix(".git")
        val dir = code.rootDir.orEmpty().trim('/')
        val github = "github.com" in repo || Regex("[\\w.-]+/[\\w.-]+").matches(repo)
        val name = repo.replace(Regex("^https?://(github\\.com/)?"), "")
        label = listOf(name, dir).filter { it.isNotEmpty() }.joinToString("/")
        val words = runCatching { java.net.URI(repo).host }.getOrNull().orEmpty().split('.', '-').toSet()
        val rest = if (dir.isEmpty()) "" else "/$dir"
        val base = if (github) "https://github.com/$name" else repo
        val commit = code.commit
        url = when {
            commit.isNullOrEmpty() -> base.takeIf { github }
            github -> "$base/tree/$commit$rest"
            "gitlab" in words -> "$base/-/tree/$commit$rest"
            words.any { it == "gitea" || it == "forgejo" || it == "codeberg" } -> "$base/src/commit/$commit$rest"
            else -> null
        }
    }
}

/** What differs between two texts, with a line or two around it; what is alike in between is left out. */
data class DiffLine(val kind: Kind, val text: String) {
    enum class Kind { Same, Theirs, Mine, Gap }

    companion object {
        fun between(theirs: String, mine: String, around: Int = 2): List<DiffLine> {
            val a = theirs.split("\n")
            val b = mine.split("\n")
            // What both begin and end with needs no looking for: most often one line of a long file is another.
            val head = a.zip(b).takeWhile { it.first == it.second }.size
            val tail = a.drop(head).asReversed().zip(b.drop(head).asReversed()).takeWhile { it.first == it.second }.size
            val x = a.subList(head, a.size - tail)
            val y = b.subList(head, b.size - tail)
            // How many lines are alike from here on, at most; two whole other files are not worth the memory.
            val small = x.size.toLong() * y.size < 4_000_000
            val alike = Array(if (small) x.size + 1 else 0) { IntArray(y.size + 1) }
            if (small) for (i in x.indices.reversed()) for (j in y.indices.reversed()) alike[i][j] = if (x[i] == y[j]) alike[i + 1][j + 1] + 1 else maxOf(alike[i + 1][j], alike[i][j + 1])
            val all = buildList {
                a.take(head).forEach { add(DiffLine(Kind.Same, it)) }
                var i = 0
                var j = 0
                while (i < x.size || j < y.size) when {
                    small && i < x.size && j < y.size && x[i] == y[j] -> { add(DiffLine(Kind.Same, x[i++])); j++ }
                    i < x.size && (!small || j == y.size || alike[i + 1][j] >= alike[i][j + 1]) -> add(DiffLine(Kind.Theirs, x[i++]))
                    else -> add(DiffLine(Kind.Mine, y[j++]))
                }
                a.takeLast(tail).forEach { add(DiffLine(Kind.Same, it)) }
            }
            val off = all.indices.filter { all[it].kind != Kind.Same }
            val last = off.lastOrNull() ?: return emptyList()
            val near = off.flatMapTo(HashSet()) { maxOf(0, it - around)..minOf(all.size - 1, it + around) }
            return all.indices.mapNotNull { if (it in near) all[it] else if (it - 1 in near && it < last) DiffLine(Kind.Gap, "…") else null }
        }
    }
}

/** A place in one of the function's files, as a line of its log names it. */
data class CodePlace(val path: String, val line: Int, val column: Int)

/** The places of a printed line that lead to the function's own code: each with where its words stand. */
object CodePlaces {
    private const val ROOT = "/fn/app/"
    // Each runtime says a line its own way: "index.ts:7:41", 'main.py", line 12', "index.php on line 3".
    private val named = Regex("""/fn/app/([\w./\-]+?)(?::(\d+)(?::(\d+))?|", line (\d+)| on line (\d+))""")
    private val colours = Regex("\u001b\\[[0-9;?]*[A-Za-z]")

    fun plain(printed: String): String = printed.replace(colours, "")

    /** The line as it is shown, without the folder the agent puts a function's files in (internal/agent/function.go). */
    fun of(line: String, files: Collection<String>): Pair<String, List<Pair<IntRange, CodePlace>>> {
        val out = StringBuilder()
        val places = mutableListOf<Pair<IntRange, CodePlace>>()
        var end = 0
        for (m in named.findAll(line)) {
            val (path, colon, column, quoted, on) = m.destructured
            if (path !in files) continue
            out.append(line, end, m.range.first)
            val from = out.length
            out.append(line, m.range.first + ROOT.length, m.range.last + 1)
            places += from until out.length to CodePlace(path, listOf(colon, quoted, on).firstNotNullOf { it.toIntOrNull() }, column.toIntOrNull() ?: 1)
            end = m.range.last + 1
        }
        return out.append(line, end, line.length).toString() to places
    }
}
