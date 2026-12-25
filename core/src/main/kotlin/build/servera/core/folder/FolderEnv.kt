package build.servera.core.folder

/**
 * The .env files of a folder. Their values stay on this phone until Deploy; what goes with the folder is
 * their names (ADR 0106, plan.NamesOnly).
 */
object FolderEnv {
    private val line = Regex("""^(?:export\s+)?([A-Za-z_][A-Za-z0-9_.]*)\s*(?:=|:\s)\s*(.*)\z""")
    private const val QUOTES = "\"'`"

    /** The variables of a .env file. A quoted value may go on over several lines. */
    fun read(content: String): List<Pair<String, String>> {
        val lines = content.removePrefix("\uFEFF").replace("\r\n", "\n").split("\n")
        val out = ArrayList<Pair<String, String>>()
        var i = 0
        while (i < lines.size) {
            val (name, rest) = line.find(lines[i++].trim())?.destructured ?: continue
            var value = rest
            val quote = value.firstOrNull()?.takeIf { it in QUOTES }
            if (quote != null && closing(value, 1, quote) < 0) {
                val more = (i until lines.size).firstOrNull { closing(lines[it], 0, quote) >= 0 }
                if (more != null) { value = (listOf(value) + lines.subList(i, more + 1)).joinToString("\n"); i = more + 1 }
            }
            out += name to value(value.trim())
        }
        return out
    }

    /** Where the quote is that ends a value; below zero when it never does. */
    private fun closing(text: String, from: Int, quote: Char): Int {
        var i = from
        while (i < text.length) {
            if (text[i] == quote) return i
            if (text[i] == '\\' && quote == '"') i++
            i++
        }
        return -1
    }

    /** A value without its quotes and without the note behind it. */
    private fun value(text: String): String {
        val quote = text.firstOrNull()?.takeIf { it in QUOTES }
        val end = if (quote != null) closing(text, 1, quote) else -1
        if (end >= 0) {
            val rest = text.substring(end + 1).trim()
            if (rest.isEmpty() || rest.startsWith("#") && "\n" !in rest) return text.substring(1, end).let { if (quote == '"') unescaped(it) else it }.trim()
        }
        return if (text.startsWith("#")) "" else text.substringBefore(" #").trim()
    }

    private fun unescaped(text: String): String = buildString {
        var slash = false
        for (c in text) {
            if (slash) {
                when (c) {
                    'n' -> append('\n')
                    'r' -> append('\r')
                    't' -> append('\t')
                    '"', '\\', '$', '`' -> append(c)
                    else -> append('\\').append(c)
                }
                slash = false
            } else if (c == '\\') slash = true else append(c)
        }
    }

    private fun loose(pattern: String) = Regex(pattern, RegexOption.IGNORE_CASE)
    private val which = Regex("""^(?:[A-Z0-9]+_)*(?:DB|DATABASE)_(?:CONNECTION|DRIVER|TYPE|ENGINE|CLIENT|DIALECT|PROVIDER|ADAPTER|VENDOR)\z""")
    private val engine = loose("""^(?:postgres.*|pg|pgsql|.*\.postgresql.*|cockroachdb|mysql.*|.*\.mysql|mariadb.*|mongo.*|sqlite.*|better-sqlite3?|.*\.sqlite3|turso|libsql|redis|valkey)\z""")
    /** The name of a kind of database, and not an address with a password in it. */
    private val word = Regex("""^[A-Za-z0-9_.+-]+\z""")
    private val here = loose("""^(?:localhost|127\.0\.0\.1|0\.0\.0\.0|\[?::1\]?|host\.docker\.internal)(?::[0-9]+)?\z""")
    private val plain = loose("""^(?:true|false|yes|no|on|off|[01]|development|production|staging|test|local|debug|info|warn(?:ing)?|error)\z""")
    private val hides = loose("""passw|passphrase|secret|token|credential|private|dsn|(?:^|_)pass\z|(?:^|_)pwd\z|(?:^|_)keys?\z|api_?key""")
    private val shown = loose("""(?:public|publishable|site)_?key|key_?id\z|anon_key""")
    private val page = loose("""^https?://(?:localhost|127\.0\.0\.1|0\.0\.0\.0)(?::[0-9]+)?(?:/[A-Za-z0-9_./-]*)?\z""")
    private val port = Regex("""(?:^|_)PORT\z""")
    private val number = Regex("""^[0-9]{2,5}\z""")
    private val file = loose("""^file:|^sqlite|\.(?:db|sqlite3?)\z|^:memory:\z""")
    private val noPath = Regex("[;=\\u0000-\\u001f\\u007f]")
    private val fileStart = loose("""^(?:sqlite[a-z0-9+.-]*|file)://""")
    private val scheme = loose("""^[a-z][a-z0-9+.-]*://""")
    private val near = loose("""^[a-z][a-z0-9+.-]*://(?:[^/@\s]*@)?(?:localhost|127\.0\.0\.1|0\.0\.0\.0|\[::1\]|host\.docker\.internal|[a-z0-9_-]+|10\.[0-9.]+|192\.168\.[0-9.]+)(?::[0-9]+)?(?:[/?#]\S*)?\z""")
    private infix fun Regex.finds(text: String) = containsMatchIn(text)

    /**
     * All that leaves this phone of a .env before Deploy: the names in it, and of the values only what cannot
     * be a secret and decides the plan: a switch, a port, an address of the computer it runs on, the path of a
     * database file, what kind of database an address is for.
     */
    fun namesOnly(content: String): String = read(content).joinToString("") { (name, value) -> "$name=${told(name, value)}\n" }

    private fun told(name: String, value: String): String {
        if (value.isEmpty() || which finds name && word finds value && engine finds value || here finds value) return value
        if (plain finds value && (!(hides finds name) || shown finds name) || page finds value || port finds name && number finds value) return value
        databaseFile(value)?.let { return it }
        val kind = scheme.find(value)?.value
        if (kind != null && !kind.startsWith("http", true)) return kind + if (near finds value) "localhost" else ""
        return "[kept]"
    }

    /** The path of a database file, without what is written behind it: a token may be. A list of settings is none. */
    private fun databaseFile(value: String): String? {
        val path = value.substringBefore("?")
        val rest = fileStart.replace(path, "")
        return path.takeIf { it.isNotEmpty() && file finds it && !(noPath finds it) && "://" !in rest && "@" !in rest }
    }
}
