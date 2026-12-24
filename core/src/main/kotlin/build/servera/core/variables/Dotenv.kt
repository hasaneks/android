package build.servera.core.variables

/** Variables as .env text: what a file or a paste holds, and a list written as one. */
object Dotenv {
    data class Refusal(val line: Int, val why: String)

    /** `errors`: the lines that could not be read, and why. */
    data class Parsed(val values: Map<String, String> = emptyMap(), val errors: List<Refusal> = emptyList())

    fun isName(key: String): Boolean = key.isNotEmpty() && key[0] !in '0'..'9' && key.all(::isNameLetter) && key.length <= 256

    fun isNameLetter(c: Char): Boolean = c in 'a'..'z' || c in 'A'..'Z' || c in '0'..'9' || c == '_'

    private val breaks = Regex("\r\n|\r|\n")
    private val export = Regex("^export\\s+")

    /**
     * Reads KEY=value lines: comments, `export`, and values in single, double or back quotes, which may run
     * over several lines.
     */
    fun parse(text: String): Parsed {
        val values = LinkedHashMap<String, String>()
        val errors = ArrayList<Refusal>()
        val lines = text.removePrefix("\uFEFF").split(breaks)
        var next = 0
        while (next < lines.size) {
            var i = next++
            fun refuse(why: String) { errors += Refusal(i + 1, why) }
            val line = lines[i].trim().replace(export, "")
            if (line.isEmpty() || line[0] == '#') continue
            val equals = line.indexOf('=')
            if (equals < 1) { refuse("expected NAME=value"); continue }
            val key = line.substring(0, equals).trim()
            if (!isName(key)) { refuse("“$key” cannot be a variable's name"); continue }
            val value = line.substring(equals + 1)
            val quote = value.trim().firstOrNull()?.takeIf { it in "\"'`" }
            if (quote == null) {
                // Only a "#" after a space starts a comment, so COLOR=#fff is a colour.
                val comment = (1 until value.length).firstOrNull { value[it] == '#' && value[it - 1].isWhitespace() }
                values[key] = value.substring(0, comment ?: value.length).trim()
                continue
            }
            // The rest of the text as it stands, so that a value over several lines keeps its own spaces.
            val raw = lines[i]
            val rest = (listOf(raw.substring(raw.indexOf(quote, raw.indexOf('=')) + 1)) + lines.subList(i + 1, lines.size)).joinToString("\n")
            val end = closing(rest, quote)
            if (end == null) { refuse("the quote after $key= is never closed"); continue }
            val body = rest.substring(0, end)
            i += body.count { it == '\n' }
            next = i + 1
            val after = rest.substring(end + 1).substringBefore('\n').trim()
            if (after.isNotEmpty() && after[0] != '#') { refuse("text after the closing quote of $key"); continue }
            values[key] = if (quote == '"') unescaped(body) else body
        }
        return Parsed(values, errors)
    }

    /** Writes variables as NAME=value lines, by name, so that `parse` reads the same back. */
    fun write(values: Map<String, String>): String = values.toSortedMap().entries.joinToString("\n") { "${it.key}=${written(it.value)}" }

    private val keyLike = Regex("""\s*[\w+/-]+={1,2}\s*""")

    /**
     * The variables in a text that was pasted where nobody asked for one: none unless it is .env text, so
     * that a key, a snippet of code or a sentence is never taken for it.
     */
    fun pasted(text: String): Parsed? {
        // A key in base64 ends in equal signs of its own: read as NAME= it would stand there as a name.
        if ('=' !in text || keyLike.matches(text)) return null
        return parse(text).takeIf { it.values.isNotEmpty() && it.errors.size < it.values.size }
    }

    /** One value as it stands after NAME=, quoted only where `parse` would not read it back as it is. */
    private fun written(value: String): String {
        if (value.none { it.isWhitespace() || it in "#\"'`\\" }) return value
        // JSON and Windows paths stay readable in single quotes.
        if (value.any { it == '"' || it == '\\' } && value.none { it in "'\n\r" }) return "'$value'"
        return buildString {
            append('"')
            for (c in value) when (c) {
                '\\' -> append("\\\\")
                '"' -> append("\\\"")
                '\n' -> append("\\n")
                '\r' -> append("\\r")
                else -> append(c)
            }
            append('"')
        }
    }

    /** Where a quoted value ends. Only a double-quoted one has escapes. */
    private fun closing(text: String, quote: Char): Int? {
        var i = 0
        while (i < text.length) {
            if (quote == '"' && text[i] == '\\') i++ else if (text[i] == quote) return i
            i++
        }
        return null
    }

    private fun unescaped(body: String): String = buildString {
        var i = 0
        while (i < body.length) {
            if (body[i] != '\\' || i + 1 == body.length) { append(body[i++]); continue }
            when (val c = body[i + 1]) {
                'n' -> append('\n')
                'r' -> append('\r')
                '"', '\\' -> append(c)
                else -> append('\\').append(c)
            }
            i += 2
        }
    }
}
