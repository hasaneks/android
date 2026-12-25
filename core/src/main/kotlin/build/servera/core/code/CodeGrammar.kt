package build.servera.core.code

/** What a piece of code is, for its colour. */
enum class CodeRole { Quiet, String, Number, Literal, Type, Heading, Variable }

/** A coloured piece of a text, counted as an editor counts (UTF-16). */
data class CodeSpan(val start: Int, val end: Int, val role: CodeRole)

/**
 * One language: a pattern whose parts are, in order, the kinds given. One pass of one pattern, so a // inside
 * a string stays a part of the string. The colours are the dashboard's (--syntax-*).
 */
class CodeGrammar private constructor(
    private val pattern: Regex?, private val kinds: List<Kind>, private val keywords: Set<String> = emptySet(), private val atoms: Set<String> = emptySet(),
    /** Read by [Syntax] in place of a pattern. */
    private val lang: Syntax.Lang? = null,
    /** Whether it is code at all, typed on a keyboard of letters alone. */
    val isPlain: Boolean = pattern == null,
) {
    private enum class Kind(val role: CodeRole?) { Comment(CodeRole.Quiet), Text(CodeRole.String), Number(CodeRole.Number), Value(CodeRole.Literal), Key(CodeRole.Type), Heading(CodeRole.Heading), Word(null) }

    fun spans(text: CharSequence): List<CodeSpan> {
        if (lang != null) return Syntax.looks(text.toString(), lang).map { CodeSpan(it.start, it.end, role(it.look)) }
        // Colours of a very long text would slow the typing.
        if (pattern == null || text.length >= LONGEST) return emptyList()
        return pattern.findAll(text).mapNotNull { match ->
            val i = (1..kinds.size).firstOrNull { match.groups[it] != null } ?: return@mapNotNull null
            val range = match.groups[i]!!.range
            if (range.isEmpty()) return@mapNotNull null
            val role = kinds[i - 1].role ?: word(match.groups[i]!!.value, text, range.first)
            role?.let { CodeSpan(range.first, range.last + 1, it) }
        }.toList()
    }

    private fun word(word: String, text: CharSequence, at: Int): CodeRole? = when {
        word in keywords -> CodeRole.Type
        word in atoms -> CodeRole.Number
        // What stands after a dot is a property, whatever its letters: process.env.DATABASE_URL.
        at > 0 && text[at - 1] == '.' -> null
        word[0].isUpperCase() -> CodeRole.Literal
        else -> null
    }

    companion object {
        /** Its colour in an editor: one role for each ink. */
        private fun role(look: Syntax.Look) = when (look) {
            Syntax.Look.Key -> CodeRole.Type
            Syntax.Look.String -> CodeRole.String
            Syntax.Look.Number, Syntax.Look.Path -> CodeRole.Number
            Syntax.Look.Literal -> CodeRole.Literal
            Syntax.Look.Comment, Syntax.Look.Punct, Syntax.Look.Brace -> CodeRole.Quiet
            Syntax.Look.Variable, Syntax.Look.Broken -> CodeRole.Variable
        }

        private const val LONGEST = Syntax.MOST
        private const val LINE = """//[^\n]*"""
        private const val BLOCK = """/\*[\s\S]*?(?:\*/|\z)"""
        private const val HASH = """#[^\n]*"""
        private const val DOUBLE = """"(?:\\.|[^"\\\n])*"?"""
        private const val SINGLE = """'(?:\\.|[^'\\\n])*'?"""
        private const val NUMBER = """\b(?:0[xX][0-9a-fA-F_]+|\d[\d_]*(?:\.\d+)?(?:[eE][+-]?\d+)?n?)\b"""
        private const val WORD = """[A-Za-z_$][A-Za-z0-9_$]*"""
        /** In a query a number may have a sign, and is none inside a name. */
        private const val FIGURE = """(?<![\w$.])-?\d+(?:\.\d+)?(?:[eE][+-]?\d+)?\b"""
        private val lines = setOf(RegexOption.MULTILINE)

        private fun of(vararg parts: Pair<String, Kind>, keywords: String = "", atoms: String = "", options: Set<RegexOption> = lines) =
            CodeGrammar(Regex(parts.joinToString("|") { "(${it.first})" }, options), parts.map { it.second }, words(keywords), words(atoms))
        private fun words(text: String) = text.split(' ', '\n').filterTo(HashSet()) { it.isNotEmpty() }

        val Plain = CodeGrammar(null, emptyList())

        const val SQL_WORDS = "select from where and or not in is as on join left right inner outer full cross lateral group by order having limit offset distinct all union intersect except with recursive " +
            "insert into values update set delete returning create alter drop table view index unique primary key foreign references constraint default check generated always identity if exists " +
            "case when then else end between like ilike similar asc desc nulls first last using explain analyze vacuum truncate begin commit rollback grant revoke cascade interval cast over " +
            "partition window filter for materialized concurrently show describe use database schema column add rename to replace temporary trigger function procedure language returns"

        val Sql by lazy {
            of("""--[^\n]*|$BLOCK""" to Kind.Comment, """'(?:[^']|'')*'?""" to Kind.Text, FIGURE to Kind.Number, """\b(?:true|false|null)\b""" to Kind.Value,
                """(?<![\w."])\b(?:${SQL_WORDS.replace(' ', '|')})\b""" to Kind.Key, options = setOf(RegexOption.IGNORE_CASE))
        }
        val Redis by lazy {
            of("""^#[^\n]*""" to Kind.Comment, """$DOUBLE|$SINGLE""" to Kind.Text, FIGURE to Kind.Number, """^\s*[A-Za-z]+(?:\.[A-Za-z]+)?""" to Kind.Key)
        }
        /** MongoDB's shell, and the documents written in it. */
        val Shell by lazy {
            of("""$LINE|$BLOCK""" to Kind.Comment, """$DOUBLE|$SINGLE""" to Kind.Text, FIGURE to Kind.Number, """\b(?:true|false|null|undefined)\b""" to Kind.Value,
                """\b(?:db|ObjectId|ISODate|NumberLong|NumberInt|NumberDecimal|UUID|Timestamp|BinData|MinKey|MaxKey|new|const|let|function|return)\b""" to Kind.Key, options = emptySet())
        }

        private val script by lazy {
            of(LINE to Kind.Comment, BLOCK to Kind.Comment, """`(?:\\.|[^`\\])*`?""" to Kind.Text, DOUBLE to Kind.Text, SINGLE to Kind.Text, NUMBER to Kind.Number, WORD to Kind.Word,
                keywords = "import export from default const let var function return if else for while do switch case break continue new class extends async await try catch finally throw typeof " +
                    "instanceof in of type interface as enum implements public private protected readonly static yield delete void this super satisfies declare namespace keyof",
                atoms = "true false null undefined NaN Infinity")
        }
        private val python by lazy {
            val prefix = "[rRbBfFuU]{0,2}"
            of(HASH to Kind.Comment, "$prefix(?:\"\"\"[\\s\\S]*?(?:\"\"\"|\\z)|'''[\\s\\S]*?(?:'''|\\z))" to Kind.Text, prefix + DOUBLE to Kind.Text, prefix + SINGLE to Kind.Text, NUMBER to Kind.Number, WORD to Kind.Word,
                keywords = "def class return if elif else for while in not and or is import from as with try except finally raise lambda yield async await pass break continue global nonlocal del assert match case",
                atoms = "True False None")
        }
        private val go by lazy {
            of(LINE to Kind.Comment, BLOCK to Kind.Comment, "`[^`]*`?" to Kind.Text, DOUBLE to Kind.Text, """'(?:\\.|[^'\\\n])+'""" to Kind.Text, NUMBER to Kind.Number, WORD to Kind.Word,
                keywords = "package import func return if else for range switch case default break continue go defer select chan map struct interface type var const fallthrough goto",
                atoms = "true false nil iota")
        }
        private val php by lazy {
            of(LINE to Kind.Comment, BLOCK to Kind.Comment, HASH to Kind.Comment, DOUBLE to Kind.Text, SINGLE to Kind.Text, NUMBER to Kind.Number, WORD to Kind.Word,
                keywords = "function return if else elseif foreach for while as echo new class public private protected static use namespace require require_once include try catch throw fn match array isset unset extends implements",
                atoms = "true false null TRUE FALSE NULL")
        }
        val Json = CodeGrammar(null, emptyList(), lang = Syntax.Lang.Json, isPlain = false)
        val Yaml = CodeGrammar(null, emptyList(), lang = Syntax.Lang.Yaml, isPlain = false)
        /** One document, as MongoDB's shell writes it: its names are told from its values. */
        val Document = CodeGrammar(null, emptyList(), lang = Syntax.Lang.Mongo, isPlain = false)
        private val value = CodeGrammar(null, emptyList(), lang = Syntax.Lang.Value, isPlain = false)
        private val words = CodeGrammar(null, emptyList(), lang = Syntax.Lang.Value, isPlain = true)
        /** One value, as it is so far: an address, a number, JSON, or words of any script. */
        fun value(text: String): CodeGrammar = if (Syntax.looksJSON(text)) value else words

        private val config by lazy {
            of(HASH to Kind.Comment, """^[ \t-]*[A-Za-z0-9_."'-]+(?=\s*[:=])""" to Kind.Key, DOUBLE to Kind.Text, SINGLE to Kind.Text, NUMBER to Kind.Number, WORD to Kind.Word,
                atoms = "true false null yes no on off")
        }
        private val markdown by lazy { of("""^#{1,6}[^\n]*""" to Kind.Heading, "`[^`\\n]*`" to Kind.Text) }
        private val css by lazy {
            of(BLOCK to Kind.Comment, DOUBLE to Kind.Text, SINGLE to Kind.Text, """#[0-9a-fA-F]{3,8}\b""" to Kind.Number, NUMBER to Kind.Number, """[a-z-]+(?=\s*:)""" to Kind.Key)
        }

        /** The language of a file, by its name: "lib/db.ts", "compose.yml". */
        fun file(path: String): CodeGrammar = when (path.substringAfterLast('/').substringAfterLast('.', "").lowercase()) {
            "ts", "tsx", "mts", "cts", "js", "jsx", "mjs", "cjs" -> script
            "py" -> python
            "go" -> go
            "php" -> php
            "json" -> Json
            "yml", "yaml" -> Yaml
            "toml" -> config
            "md", "markdown" -> markdown
            "css" -> css
            else -> Plain
        }
    }
}
