package build.servera.core.logs

/**
 * The search of the logs, on this side of the server: words, "phrases" and `@field:value`, all of which must
 * fit; `OR` between two ways, `-` before what must not be.
 */
object LogQuery {
    val levels = listOf("error", "warn", "info", "debug")
    val tags = listOf("service", "level", "deployment", "replica")

    private val token = Regex("""(?:[^\s"]|"[^"]*"?)+""")
    /** What stands between spaces, a phrase in quotes counting as one. */
    fun tokens(q: String): List<String> = token.findAll(q).map { it.value }.toList()

    /** The words a search looks for in the messages, to mark them where they are. */
    fun words(q: String): List<String> = tokens(q)
        .filter { !it.startsWith("@") && !it.startsWith("-@") && !(it.startsWith("-") && it.length > 1) && it.lowercase() !in setOf("and", "or") }
        .flatMap { it.replace("\"", "").split("*").filter(String::isNotEmpty) }
        // The longest first: "timeouts" before "time", or only the beginning would be marked.
        .distinct().sortedByDescending { it.length }

    private val broken = Regex("""["\n\r]+""")
    /** A value as a filter can hold it: the start of a long one, * where a quote stands or a line ends. */
    fun filter(name: String, value: String, not: Boolean = false): String {
        var v = value.replace(broken, "*")
        if (v.length > 80) v = v.take(80) + "*"
        return "${if (not) "-" else ""}@$name:${if (v.any { it.isWhitespace() }) "\"$v\"" else v}"
    }

    /** The search with one more condition; between the ways of an OR it belongs to each of them. */
    fun narrowed(q: String, by: String): String {
        val ways = arrayListOf(ArrayList<String>())
        for (t in tokens(q)) if (t.lowercase() == "or") ways += ArrayList<String>() else ways.last() += t
        return ways.filterIndexed { i, way -> way.isNotEmpty() || i == 0 }.joinToString(" OR ") { (if (by in it) it else it + by).joinToString(" ") }
    }

    /** `whole`: complete as it stands, choosing it searches. A tag without its value goes on to its values. */
    data class Suggestion(val text: String, val whole: Boolean)

    /** What a search can name. It is asked for only once suggestions show. */
    class Vocabulary(
        /** Left empty where there is one service only. */
        val services: List<String> = emptyList(),
        /** Fields of recent structured lines. */
        val fields: () -> List<String> = { emptyList() },
        /** The values a field, or a tag, was seen with. */
        val values: (String) -> List<String> = { emptyList() },
    )

    /** The word at the end of the field, which is the one being written. */
    fun lastWord(text: String): String {
        var quoted = false
        val word = StringBuilder()
        for (c in text) {
            if (c == '"') quoted = !quoted
            if (c.isWhitespace() && !quoted) word.clear() else word.append(c)
        }
        return word.toString()
    }

    private fun values(name: String, v: Vocabulary) = if (name == "service") v.services else if (name == "level") levels else v.values(name)

    private val bareTag = Regex("""-?@[^:]*:?""")
    private val tagged = Regex("""-?@([^:]+):(.+)""")
    /** Whether a search can be tried as it stands, or its last word is still being written: a tag, or the beginning of a value it has. */
    fun readable(text: String, v: Vocabulary? = null): Boolean {
        val w = lastWord(text)
        if (w.count { it == '"' } % 2 == 1) return false
        if (w == "-" || bareTag.matches(w)) return false
        val m = v?.let { tagged.matchEntire(w) } ?: return true
        val part = m.groupValues[2].replace("\"", "")
        val known = values(m.groupValues[1], v)
        return part in known || known.none { it.startsWith(part, true) }
    }

    fun suggestions(text: String, v: Vocabulary): List<Suggestion> {
        val word = lastWord(text)
        val not = word.startsWith("-")
        val bare = if (not) word.drop(1) else word
        val fields = v.fields().filter { it !in tags }
        val known = tags.filter { it != "service" || v.services.isNotEmpty() }
        fun tag(t: String) = Suggestion("${if (not) "-" else ""}@$t:", false)

        if (bare.startsWith("@")) {
            val colon = bare.indexOf(':')
            if (colon > 1) {
                val name = bare.substring(1, colon)
                val part = bare.substring(colon + 1).replace("\"", "")
                return values(name, v).filter { it.startsWith(part, true) && it != part }.take(50).map { Suggestion(filter(name, it, not), true) }
            }
            return (known + fields).filter { it.startsWith(bare.drop(1), true) }.map(::tag)
        }
        if (bare.isEmpty()) return (if (text.isBlank()) listOf(Suggestion("@level:error", true)) else emptyList()) + (known + fields).map(::tag)
        if (bare.length < 2 || '"' in bare) return emptyList()
        // A plain word may be the name of something: the search it probably means, below the one it is.
        return (levels.filter { it.startsWith(bare, true) }.map { Suggestion(filter("level", it, not), true) } +
            v.services.filter { it.startsWith(bare, true) }.map { Suggestion(filter("service", it, not), true) } +
            fields.filter { it.startsWith(bare, true) }.map(::tag)).take(6)
    }

    /** The text of the field once a suggestion is taken in place of the word being written. */
    fun taken(text: String, s: Suggestion): String = text.dropLast(lastWord(text).length) + s.text + if (s.whole) " " else ""
}
