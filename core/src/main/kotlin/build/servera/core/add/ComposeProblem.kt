package build.servera.core.add

import build.servera.core.service.listed

/** What is wrong with a Compose file, or worth saying about it: one sentence, and the line it stands on when that is known. */
data class ComposeRemark(
    val line: Int? = null, val text: String,
    /** Variables without which the file cannot be read. */
    val needs: List<String>? = null,
    /** Nothing in the file is wrong: a link that did not answer, or Servera itself. */
    val again: Boolean = false,
)

/**
 * The server's message about a file, in words for the person who has to mend it. The parser says where it gave
 * up ("line 5: did not find expected key"), not what to change; anything not known here is said as it came.
 * The rules are the dashboard's (features/compose/problem.ts).
 */
class ComposeProblem(content: String) {
    private val file = ComposeLines(content)

    fun read(message: String): ComposeRemark {
        val msg = message.replace(notValid, "").replace(space, " ").trim(' ')
        val spot = file.spot(msg)
        for (rule in rules) {
            val m = rule.pattern.find(msg)?.groupValues ?: continue
            val found = rule.say(m, file, spot) ?: continue
            return found.copy(text = found.text.replace("{n}", found.line?.toString().orEmpty()))
        }
        val rest = msg.replace(before, "").removeSuffix(": invalid compose project")
        return ComposeRemark(spot.line, if (rest.isEmpty()) rest else rest.replaceFirstChar { it.uppercase() } + if (rest.last() in ".!?") "" else ".")
    }

    /** What of a sound file does not come along: services of a profile, what it includes, and what only another Servera knows. */
    fun leftOut(plan: ComposePlan): List<ComposeRemark> = buildList {
        val names = plan.skipped.orEmpty().map { it.name }
        if (names.isNotEmpty()) add(ComposeRemark(file.lineOf("services.${names[0]}.profiles"), when (names.size) {
            1 -> "“${names[0]}” is not imported: it has a profile."
            2 -> "“${names[0]}” and “${names[1]}” are not imported: they have a profile."
            else -> "${names.size} services are not imported: they have a profile."
        }))
        file.find { it.startsWith("include:") }?.let { add(ComposeRemark(it, "The files this one includes are not imported.")) }
        for (note in plan.notes.orEmpty()) ownKey.find(note)?.let { add(ComposeRemark(file.lineOf(it.groupValues[1]), note)) }
    }

    private class Rule(val pattern: Regex, val say: (m: List<String>, file: ComposeLines, spot: ComposeLines.Spot) -> ComposeRemark?)

    private companion object {
        val notValid = Regex("^this is not a valid Compose file: ", RegexOption.IGNORE_CASE)
        val space = Regex("""\s+""")
        val ownKey = Regex("""^(x-servera\.[^:]+): """)
        val before = Regex("""^((construct errors|validating compose\.yaml|line \d+): )+""")

        val takes = mapOf("mapping" to "settings below it, not a value", "array" to "a list", "string" to "a text", "integer" to "a whole number", "number" to "a number", "boolean" to "true or false")
        val sections = mapOf("volume" to "volumes", "network" to "networks", "secret" to "secrets", "config" to "configs")
        const val INDENTED = "Line {n} is not indented like the ones above it."
        const val QUOTED = "A quote is opened on line {n} and not closed."

        val opened = Regex("""[\[{](?=[^\]}]*$)""")
        val tabbed = Regex("""^ *\t""")
        val sign = Regex("""(?::|^\s*-)\s+([^\s\w"'])""")
        val named = Regex(""":(\s|$)""")
        val item = Regex("""^\s*- """)
        val colon = Regex(""":\s""")
        val quotes = listOf(Regex("\""), Regex("""(?<!\w)'|'(?!\w)"""))

        /** An odd number of quotes of one kind, an apostrophe in a word aside. */
        fun openQuote(l: String) = l.replace("\\\"", "").let { text -> quotes.any { it.findAll(text).count() % 2 == 1 } }

        fun rule(pattern: String, say: (List<String>, ComposeLines, ComposeLines.Spot) -> ComposeRemark?) = Rule(Regex(pattern), say)

        val rules = listOf(
            rule("""\(it needs ([^)]+)\)$""") { m, f, _ ->
                val needs = m[1].split(", ")
                ComposeRemark(f.find { l -> needs.any { "\${$it" in l || "$$it" in l } }, "Give ${listed(needs)} a value first.", needs)
            },
            rule("""mapping key "(.+?)" already defined at line (\d+)""") { m, _, s -> ComposeRemark(s.line, "“${m[1]}” is here twice: it is already on line ${m[2]}.") },
            rule("unknown anchor '(.+?)' referenced") { m, _, s -> ComposeRemark(s.line, "“${m[1]}” is not defined in this file.") },
            rule("""expected ',' or '([\]}])'""") { m, _, s ->
                val open = if (m[1] == "]") "[" else "{"
                ComposeRemark(if (open in s.above && m[1] !in s.above) s.aboveLine else s.line, "A “${m[1]}” is missing on line {n}.")
            },
            rule("did not find expected node content") { _, _, s -> opened.find(s.at)?.let { ComposeRemark(s.line, "A “${if (it.value == "[") "]" else "}"}” is missing on line {n}.") } },
            rule("expected '-' indicator") { _, _, s -> ComposeRemark(s.line, "Line {n} is in a list: it starts with “-”.") },
            // A quote left open is noticed further down, as something else.
            rule("did not find expected|cannot start any token|could not find expected|are not allowed in this context|end of stream") { _, _, s ->
                if (openQuote(s.above)) ComposeRemark(s.aboveLine, QUOTED) else if (openQuote(s.at)) ComposeRemark(s.line, QUOTED) else null
            },
            rule("cannot start any token") { _, _, s ->
                if (tabbed.containsMatchIn(s.at)) ComposeRemark(s.line, "Line {n} is indented with a tab: use spaces.")
                else ComposeRemark(s.line, sign.find(s.at)?.let { "A value that starts with “${it.groupValues[1]}” goes in quotes." } ?: "The value on line {n} goes in quotes.")
            },
            rule("could not find expected ':'") { _, f, s -> ComposeRemark(f.nameless(s.line ?: 0), "A “:” is missing on line {n}.") },
            rule("mapping values are not allowed") { _, _, s ->
                if (s.above.isNotEmpty() && !named.containsMatchIn(s.above) && !item.containsMatchIn(s.above)) ComposeRemark(s.aboveLine, "A “:” is missing on line {n}.")
                else ComposeRemark(s.line, if (colon.findAll(s.at).count() > 1) "The value on line {n} has a “:” in it: put it in quotes." else INDENTED)
            },
            rule("did not find expected|are not allowed in this context") { _, _, s -> ComposeRemark(s.line, INDENTED) },
            rule("cannot (?:construct|unmarshal)") { _, _, s -> if (s.line == 1) ComposeRemark(1, "This is not a Compose file.") else null },
            rule("^it has no services$") { _, _, _ -> ComposeRemark(text = "This file has no services.") },
            // Then what the file says, against what Compose knows.
            rule("""(services\.\S+) must be an? (\w+)""") { m, f, _ -> ComposeRemark(f.lineOf(m[1]), "“${ComposeLines.last(m[1])}” takes ${takes[m[2]] ?: m[2]}.") },
            rule("""(services\.\S+) false schema""") { m, f, _ -> ComposeRemark(f.lineOf(m[1]), "Compose does not know “${ComposeLines.last(m[1])}”.") },
            rule("""(services\S*) additional properties '(.+?)'""") { m, f, _ ->
                ComposeRemark(f.lineOf("${m[1]}.${m[2]}"), if (m[1] == "services") "A service cannot be called “${m[2]}”." else "Compose does not know “${m[2]}”.")
            },
            rule("""service "(.+?)" has neither an image""") { m, f, _ -> ComposeRemark(f.lineOf("services.${m[1]}"), "“${m[1]}” needs an image or a build.") },
            rule("""service "(.+?)" depends on undefined service "(.+?)"""") { m, f, _ -> ComposeRemark(f.lineOf("services.${m[1]}.depends_on"), "“${m[2]}” is not a service of this file.") },
            rule("""service "(.+?)" refers to undefined (\w+) (.+?):""") { m, f, _ ->
                val section = sections[m[2]] ?: m[2]
                ComposeRemark(f.lineOf("services.${m[1]}.$section"), "“${m[3]}” is not among the file's $section.")
            },
            rule("""'services\[(.+?)\]\.(\S+)' invalid \w+: '(.*?)'""") { m, f, _ -> ComposeRemark(f.lineOf("services.${m[1]}.${m[2]}"), "“${ComposeLines.last(m[2])}” cannot be “${m[3]}”.") },
            rule("""interpolating (services\.\S+): failed to cast.*parsing "(.*?)"""") { m, f, _ -> ComposeRemark(f.only(m[2]) ?: f.lineOf(m[1]), "“${ComposeLines.last(m[1])}” cannot be “${m[2]}”.") },
            rule("""invalid interpolation format for (services\.\S+?)\.? """) { m, f, _ -> ComposeRemark(f.lineOf(m[1]), "A “$” that starts no variable is written “$$”.") },
            rule("""invalid (?:host|container)Port: (.+)$""") { m, f, _ -> ComposeRemark(f.only(m[1]), "“${m[1]}” is not a port.") },
            rule("""open /?(.+?): no such file""") { m, f, _ -> ComposeRemark(f.only(m[1]), "${m[1]} is not part of this import: put what it holds in this file.") },
            rule("(?i)^circular reference") { _, _, _ -> ComposeRemark(text = "These services extend each other in a circle.") },
        )
    }
}

/** The file by its lines, counted from 1 as the parser counts them. */
class ComposeLines(content: String) {
    /** Where the parser stopped: that line, and the one above it that says something. */
    data class Spot(val line: Int? = null, val at: String = "", val above: String = "", val aboveLine: Int? = null)

    private val lines = content.split("\n")

    /**
     * The parser stops after the last line when something was left open: the last that says something is
     * meant.
     */
    fun spot(msg: String): Spot {
        val said = aLine.find(msg)?.groupValues?.get(1)?.toIntOrNull()?.takeIf { it > 0 } ?: return Spot()
        val line = maxOf(up(said), 1)
        val above = up(line - 1)
        return Spot(line, lines[line - 1], if (above > 0) lines[above - 1] else "", above.takeIf { it > 0 })
    }

    private fun up(n: Int): Int { var line = minOf(n, lines.size); while (line > 0 && blank(lines[line - 1])) line--; return line }

    /** The setting without its colon: this line, or the one whose list or text runs down to it. */
    fun nameless(line: Int): Int? {
        for (i in line downTo 1) {
            val l = lines[i - 1]
            if (blank(l) || item.containsMatchIn(l)) continue
            if (!named.containsMatchIn(l)) return i
            if (i < line) break
        }
        return line.takeIf { it > 0 }
    }

    fun find(test: (String) -> Boolean): Int? = lines.indexOfFirst { !blank(it) && test(it) }.takeIf { it >= 0 }?.plus(1)

    /** The one line that holds a word of the message. */
    fun only(word: String): Int? = if (word.isEmpty()) null else lines.indices.filter { word in lines[it] }.singleOrNull()?.plus(1)

    /** The line of a setting, by its path ("services.web.ports"), or of the last part of it that is there. */
    fun lineOf(path: String): Int? {
        var from = 0
        var parent = -1
        var line: Int? = null
        for (key in steps(path)) {
            val pattern = Regex("""^\s*(?:- )?["']?${Regex.escape(key)}["']?\s*:(\s|$)""")
            var at = -1
            for (i in from until lines.size) {
                if (blank(lines[i])) continue
                // The block has ended.
                if (indent(lines[i]) <= parent) break
                if (pattern.containsMatchIn(lines[i])) { at = i; break }
            }
            if (at < 0) return line
            line = at + 1
            parent = indent(lines[at])
            from = at + 1
        }
        return line
    }

    companion object {
        private val aLine = Regex("""\bline (\d+)\b""")
        private val item = Regex("""^\s*- """)
        private val named = Regex(""":(\s|$)""")
        /** A line that says nothing: empty, or a comment. */
        private fun blank(l: String) = l.trimStart().let { it.isEmpty() || it[0] == '#' }
        private fun indent(l: String) = l.length - l.trimStart().length
        private fun steps(path: String) = path.split(".").filter { !it.startsWith("[") }
        internal fun last(path: String) = steps(path).lastOrNull().orEmpty()
    }
}
