package build.servera.core.logs

/** JSON as it was written: its fields keep their order and its numbers their digits, so that a line reads as its program wrote it. */
sealed interface WrittenJSON {
    data object Null : WrittenJSON
    data class Bool(val value: Boolean) : WrittenJSON
    data class Number(val text: String) : WrittenJSON
    data class Text(val value: String) : WrittenJSON
    data class Array(val items: List<WrittenJSON>) : WrittenJSON
    data class Object(override val fields: List<Pair<String, WrittenJSON>>) : WrittenJSON

    operator fun get(name: String): WrittenJSON? = fields.firstOrNull { it.first == name }?.second
    val string: String? get() = (this as? Text)?.value
    val double: Double? get() = (this as? Number)?.text?.toDoubleOrNull()
    val long: Long? get() = (this as? Number)?.text?.toLongOrNull()
    val bool: Boolean? get() = (this as? Bool)?.value
    val array: List<WrittenJSON>? get() = (this as? Array)?.items
    val fields: List<Pair<String, WrittenJSON>> get() = emptyList()

    /** A text as it is, anything else as JSON. */
    val plain: String get() = string ?: json

    val json: String get() = when (this) {
        Null -> "null"
        is Bool -> value.toString()
        is Number -> text
        is Text -> quoted(value)
        is Array -> items.joinToString(",", "[", "]") { it.json }
        is Object -> fields.joinToString(",", "{", "}") { (name, value) -> quoted(name) + ":" + value.json }
    }

    /** Two spaces a level, to read. */
    fun printed(level: Int = 0): String {
        val pad = "  ".repeat(level + 1)
        val close = "  ".repeat(level)
        return when {
            this is Array && items.isNotEmpty() -> items.joinToString(",\n", "[\n", "\n$close]") { pad + it.printed(level + 1) }
            this is Object && fields.isNotEmpty() -> fields.joinToString(",\n", "{\n", "\n$close}") { (name, value) -> pad + quoted(name) + ": " + value.printed(level + 1) }
            else -> json
        }
    }

    class Unreadable : Exception("not JSON")

    companion object {
        fun of(vararg fields: Pair<String, String>): Object = Object(fields.map { it.first to Text(it.second) })
        fun read(text: String): WrittenJSON = Reader(text).value(0)

        private fun quoted(s: String) = buildString(s.length + 2) {
            append('"')
            for (c in s) when (c) {
                '"' -> append("\\\"")
                '\\' -> append("\\\\")
                '\n' -> append("\\n")
                '\r' -> append("\\r")
                '\t' -> append("\\t")
                else -> if (c < ' ') append("\\u%04x".format(c.code)) else append(c)
            }
            append('"')
        }
    }

    private class Reader(val s: String) {
        var i = 0

        fun skip() { while (i < s.length && (s[i] == ' ' || s[i] in '\t'..'\r')) i++ }
        fun take(c: Char): Boolean { skip(); if (i >= s.length || s[i] != c) return false; i++; return true }

        fun value(depth: Int): WrittenJSON {
            skip()
            if (i >= s.length || depth >= 200) throw Unreadable()
            return when (s[i]) {
                '{' -> {
                    i++
                    val fields = ArrayList<Pair<String, WrittenJSON>>()
                    if (take('}')) return Object(fields)
                    do { skip(); val name = text(); if (!take(':')) throw Unreadable(); fields += name to value(depth + 1) } while (take(','))
                    if (!take('}')) throw Unreadable()
                    Object(fields)
                }
                '[' -> {
                    i++
                    val items = ArrayList<WrittenJSON>()
                    if (take(']')) return Array(items)
                    do items += value(depth + 1) while (take(','))
                    if (!take(']')) throw Unreadable()
                    Array(items)
                }
                '"' -> Text(text())
                't' -> word("true", Bool(true))
                'f' -> word("false", Bool(false))
                'n' -> word("null", Null)
                else -> {
                    val start = i
                    while (i < s.length && (s[i] in '0'..'9' || s[i] in "+-.eE")) i++
                    if (i == start) throw Unreadable()
                    Number(s.substring(start, i))
                }
            }
        }

        private fun word(word: String, value: WrittenJSON): WrittenJSON { if (!s.startsWith(word, i)) throw Unreadable(); i += word.length; return value }

        private fun text(): String {
            if (i >= s.length || s[i] != '"') throw Unreadable()
            val start = ++i
            while (i < s.length && s[i] != '"' && s[i] != '\\') i++
            if (i >= s.length) throw Unreadable()
            if (s[i] == '"') return s.substring(start, i++)
            val out = StringBuilder(s.substring(start, i))
            while (i < s.length && s[i] != '"') {
                if (s[i] != '\\') { out.append(s[i++]); continue }
                if (i + 1 >= s.length) throw Unreadable()
                val c = s[i + 1]
                i += 2
                when (c) {
                    'n' -> out.append('\n')
                    't' -> out.append('\t')
                    'r' -> out.append('\r')
                    'b' -> out.append('\b')
                    'f' -> out.append('\u000c')
                    'u' -> { out.append((s.takeIf { i + 4 <= it.length }?.substring(i, i + 4)?.toIntOrNull(16) ?: throw Unreadable()).toChar()); i += 4 }
                    else -> out.append(c)
                }
            }
            if (i >= s.length) throw Unreadable()
            i++
            return out.toString()
        }
    }
}
