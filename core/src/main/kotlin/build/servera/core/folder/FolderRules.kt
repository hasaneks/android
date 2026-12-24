package build.servera.core.folder

import build.servera.core.Json
import kotlinx.serialization.SerialName
import kotlinx.serialization.Serializable
import java.util.regex.PatternSyntaxException

/** Why something of a folder stays on this phone (the server's words, internal/plan/leave.go). */
@Serializable
enum class FolderWhy(val raw: String) {
    @SerialName("secret") Secret("secret"),
    @SerialName("installed") Installed("installed"),
    @SerialName("built") Built("built"),
    @SerialName("history") History("history"),
    @SerialName("ignored") Ignored("ignored"),
    @SerialName("link") Link("link"),
    @SerialName("name") Name("name"),
    @SerialName("junk") Junk("junk"),
}

/**
 * What of a folder never travels. The list is the server's (leave.json), which applies it once more;
 * vectors.json holds both to the same answers.
 */
object FolderRules {
    @Serializable private data class Beside(val why: FolderWhy, val files: List<String>)
    @Serializable private data class Private(val start: String, val files: List<String>, val marks: List<String>)
    @Serializable
    private data class File(
        val folders: Map<String, FolderWhy>, val holds: Map<String, FolderWhy>, val beside: Map<String, Beside>,
        val junk: List<String>, val secret: List<String>, val open: List<String>, val private: Private,
    )

    private val file: File = Json.api.decodeFromString(File.serializer(), FolderRules::class.java.getResourceAsStream("/leave.json")!!.use { it.readBytes().decodeToString() })
    private val beside = file.beside.mapValues { it.value.why to Globs(it.value.files) }
    private val junk = Globs(file.junk)
    private val open = Globs(file.open)
    private val secret = Globs(file.secret)
    private val mayHold = Globs(file.private.files)
    private val keyStart = Regex(file.private.start)
    private val keyMarks = file.private.marks.map(::Regex)

    /** Why a folder never travels, by its name. */
    fun folder(path: String): FolderWhy? {
        val parts = path.split("/").filter { it.isNotEmpty() }
        return file.folders[parts.lastOrNull() ?: return null] ?: if (parts.size > 1) file.folders[parts.takeLast(2).joinToString("/")] else null
    }

    /** Why a folder stays next to these files: `target` beside a Cargo.toml. */
    fun folder(path: String, beside: List<String>): FolderWhy? = this.beside[base(path)]?.let { (why, has) -> why.takeIf { beside.any(has::fit) } }

    /** Why a folder stays that has this file in it. */
    fun holds(name: String): FolderWhy? = file.holds[name]

    /** Why a file stays, by its name. ".env " and ".env." are .env on some computers. */
    fun file(path: String): FolderWhy? {
        val name = path.trimEnd('.', ' ')
        return if (junk.fit(name)) FolderWhy.Junk else if (!open.fit(name) && secret.fit(name)) FolderWhy.Secret else null
    }

    /** A .env file with values in it. */
    fun isEnv(path: String): Boolean {
        val name = base(path).lowercase()
        return (name == ".env" || name.startsWith(".env.")) && !open.fit(name)
    }

    /** Whether a file is a private key, by how it begins, whatever it is called. */
    fun startsAsKey(text: String): Boolean = keyStart.containsMatchIn(text)
    /** Whether a file of this name may hold a key in the middle of other things. */
    fun mayHoldKey(path: String): Boolean = mayHold.fit(path)
    /** Whether what is in such a file is a private key or an access token. */
    fun holdsKey(text: String): Boolean = keyMarks.any { it.containsMatchIn(text) }

    fun base(path: String): String = path.substringAfterLast('/')
}

/**
 * File names with "*" and "?" in them; one with a slash names its folder too. A folder may have a hundred
 * thousand files, so these are compared by hand.
 */
private class Globs(list: List<String>) {
    private val names = list.map { it.lowercase() }.filter { p -> p.none { it in "*?/" } }.toSet()
    private val patterns = list.map { it.lowercase() }.filter { it !in names }.map { it to it.count { c -> c == '/' } + 1 }

    fun fit(path: String): Boolean {
        val whole = path.lowercase()
        val name = whole.substringAfterLast('/')
        if (name in names) return true
        return patterns.any { (pattern, parts) -> fits(if (parts == 1) name else whole.split("/").takeLast(parts).joinToString("/"), pattern) }
    }

    /** "*" is any text within a folder, "?" one letter. */
    private fun fits(text: String, pattern: String): Boolean {
        var t = 0; var p = 0; var star = -1; var from = 0
        while (t < text.length) {
            if (p < pattern.length && pattern[p] == '*') { star = p; from = t; p++ }
            else if (p < pattern.length && (pattern[p] == text[t] || pattern[p] == '?' && text[t] != '/')) { t++; p++ }
            else if (star >= 0 && text[from] != '/') { from++; t = from; p = star + 1 }
            else return false
        }
        return pattern.drop(p).all { it == '*' }
    }
}

/**
 * The .gitignore files of a folder (and .serveraignore, which is written the same), read as git reads them:
 * the last line that fits decides, "!" takes a path back, and a pattern with a slash in it counts from its
 * own folder.
 */
class FolderIgnore {
    private class Rule(val fits: (String) -> Boolean, val base: String, val back: Boolean, val dirOnly: Boolean)
    private val rules = ArrayList<Rule>()

    /** Adds one file; `at` is its folder. The outer ones come first. */
    fun add(at: String, content: String) {
        for (raw in content.removePrefix("\uFEFF").replace("\r\n", "\n").split("\n")) {
            var line = raw
            // Spaces at the end do not count, unless the last one is written "\ ".
            while (line.endsWith(" ") && !line.endsWith("\\ ")) line = line.dropLast(1)
            if (line.isEmpty() || line.startsWith("#")) continue
            val back = line.startsWith("!")
            if (back || line.startsWith("\\#") || line.startsWith("\\!")) line = line.drop(1)
            val dirOnly = line.endsWith("/")
            line = line.trimEnd('/')
            if (line.isNotEmpty()) read(line)?.let { rules += Rule(it, at, back, dirOnly) }
        }
    }

    /** Whether the path itself is ignored; what lies above it is the caller's to ask first. */
    fun has(path: String, dir: Boolean): Boolean {
        for (i in rules.indices.reversed()) {
            val rule = rules[i]
            if (rule.dirOnly && !dir) continue
            val own = if (rule.base.isEmpty()) path else if (path.startsWith(rule.base + "/")) path.substring(rule.base.length + 1) else continue
            if (rule.fits(own)) return !rule.back
        }
        return false
    }

    /** Most lines are a name or an ending, which are compared a hundred times faster than a pattern. None for a class git would not read either. */
    private fun read(whole: String): ((String) -> Boolean)? {
        val anchored = '/' in whole
        val line = whole.removePrefix("/")
        fun special(text: String) = text.any { it in "*?[\\" }
        if (!special(line)) return if (anchored) { path -> path == line } else { path -> path == line || path.endsWith("/$line") }
        if (!anchored && line.startsWith("*") && !special(line.drop(1))) return line.drop(1).let { end -> { path -> path.endsWith(end) } }
        return pattern(line, anchored)?.let { regex -> { path -> regex.containsMatchIn(path) } }
    }

    private fun pattern(line: String, anchored: Boolean): Regex? {
        val out = StringBuilder(if (anchored) "^" else "^(?:.*/)?")
        var i = 0
        while (i < line.length) {
            val c = line[i]
            val next = line.getOrNull(i + 1)
            val end = if (c == '[') line.indexOf(']', i + 2) else -1
            if (c == '*' && next != '*') out.append("[^/]*")
            else if (c == '*') {
                val before = i == 0 || line[i - 1] == '/'
                i++
                // "**/x" and "a/**/b"
                if (before && line.getOrNull(i + 1) == '/') { out.append("(?:.*/)?"); i++ } else out.append(if (before && i + 1 == line.length) ".+" else "[^/]*")
            } else if (c == '?') out.append("[^/]")
            else if (end > 0) {
                var set = line.substring(i + 1, end)
                if (set.startsWith("!")) set = "^" + set.drop(1)
                out.append('[')
                for (s in set) { if (s in "\\[&") out.append('\\'); out.append(s) }
                out.append(']')
                i = end
            } else {
                if (c == '\\' && next != null) i++
                out.append(Regex.escape(line[i].toString()))
            }
            i++
        }
        return try { Regex("$out\\z") } catch (_: PatternSyntaxException) { null }
    }
}
