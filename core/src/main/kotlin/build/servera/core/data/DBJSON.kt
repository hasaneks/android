package build.servera.core.data

/**
 * A JSON value that keeps its fields in the order they came: a MongoDB document reads in its own field
 * order, and an edit writes it back the same way. Numbers keep their text, so a 64-bit integer or a
 * decimal is never rounded on its way through.
 */
sealed interface DBJSON {
    data object Null : DBJSON
    data class Bool(val value: Boolean) : DBJSON
    data class Number(val text: String) : DBJSON
    data class Text(val value: String) : DBJSON
    data class Array(val items: List<DBJSON>) : DBJSON
    data class Object(val all: List<Field>) : DBJSON
    data class Field(val key: String, val value: DBJSON)

    val string: String? get() = (this as? Text)?.value
    val bool: Boolean? get() = (this as? Bool)?.value
    val number: Double? get() = (this as? Number)?.text?.toDoubleOrNull()
    val array: List<DBJSON>? get() = (this as? Array)?.items
    val fields: List<Field>? get() = (this as? Object)?.all

    operator fun get(key: String): DBJSON? = fields?.firstOrNull { it.key == key }?.value

    /** The same object without one field: a document without its _id. */
    fun removing(key: String): DBJSON = fields?.let { all -> Object(all.filter { it.key != key }) } ?: this

    /** As JSON.stringify writes it: on one line, or indented two spaces a level. */
    fun text(pretty: Boolean = false): String = StringBuilder().also { write(it, pretty, 0) }.toString()

    private fun write(out: StringBuilder, pretty: Boolean, depth: Int) {
        fun line(depth: Int) { if (pretty) { out.append('\n'); repeat(depth) { out.append("  ") } } }
        when (this) {
            Null -> out.append("null")
            is Bool -> out.append(value)
            is Number -> out.append(text)
            is Text -> quote(value, out)
            is Array -> {
                if (items.isEmpty()) { out.append("[]"); return }
                out.append('[')
                items.forEachIndexed { i, item -> if (i > 0) out.append(','); line(depth + 1); item.write(out, pretty, depth + 1) }
                line(depth)
                out.append(']')
            }
            is Object -> {
                if (all.isEmpty()) { out.append("{}"); return }
                out.append('{')
                all.forEachIndexed { i, field ->
                    if (i > 0) out.append(',')
                    line(depth + 1)
                    quote(field.key, out)
                    out.append(if (pretty) ": " else ":")
                    field.value.write(out, pretty, depth + 1)
                }
                line(depth)
                out.append('}')
            }
        }
    }

    /** An Extended JSON wrapper ({"$oid": "…"}) as mongosh writes it, in parts: ObjectId, "…". */
    class Wrapper(val name: String, val arg: String, val kind: Arg) { enum class Arg { String, Number, Other } }

    /** The wrapper this object is, or null when it is a plain object. */
    val wrapper: Wrapper? get() {
        val (key, x) = fields?.singleOrNull() ?: return null
        fun text(name: String) = Wrapper(name, x.text(), Wrapper.Arg.String)
        fun other(name: String, arg: String) = Wrapper(name, arg, Wrapper.Arg.Other)
        val inside = x is Object
        return when (key) {
            "\$oid" -> text("ObjectId")
            "\$date" -> if (x is Text) text("ISODate") else x["\$numberLong"]?.string?.let { Wrapper("new Date", it, Wrapper.Arg.Number) }
            "\$numberDecimal" -> text("NumberDecimal")
            "\$numberLong" -> text("NumberLong")
            "\$binary" -> if (!inside) null else other("BinData", "${x["subType"]?.string?.toIntOrNull(16) ?: 0}, ${(x["base64"] ?: Null).text()}")
            "\$uuid" -> text("UUID")
            "\$regularExpression" -> if (!inside) null else other("RegExp", "${(x["pattern"] ?: Null).text()}, ${(x["options"] ?: Text("")).text()}")
            "\$timestamp" -> if (!inside) null else other("Timestamp", "{ t: ${(x["t"] ?: Null).text()}, i: ${(x["i"] ?: Null).text()} }")
            "\$minKey" -> other("MinKey", "")
            "\$maxKey" -> other("MaxKey", "")
            else -> null
        }
    }

    /** A value in the shell's notation, indented two spaces a level. */
    fun shell(depth: Int = 0): String {
        val pad = "  ".repeat(depth + 1)
        val end = "  ".repeat(depth)
        return when (this) {
            is Array -> {
                if (items.isEmpty()) return "[]"
                val texts = items.map { it.shell(depth + 1) }
                if (items.none { it is Object || it is Array }) texts.joinToString(", ").let { if (it.length < 60) return "[ $it ]" }
                texts.joinToString(",\n", "[\n", "\n$end]") { pad + it }
            }
            is Object -> wrapper?.let { "${it.name}(${it.arg})" }
                ?: if (all.isEmpty()) "{}" else all.joinToString(",\n", "{\n", "\n$end}") { "$pad${shellKey(it.key)}: ${it.value.shell(depth + 1)}" }
            else -> text()
        }
    }

    /** The shell's notation on one line. */
    val shellLine: String get() = when (this) {
        is Array -> if (items.isEmpty()) "[]" else items.joinToString(", ", "[ ", " ]") { it.shellLine }
        is Object -> wrapper?.let { "${it.name}(${it.arg})" } ?: if (all.isEmpty()) "{}" else all.joinToString(", ", "{ ", " }") { "${shellKey(it.key)}: ${it.value.shellLine}" }
        else -> text()
    }

    /** As one pastes it: an ObjectId's hex, a date's time, a text as it is, the rest in the shell's notation. */
    val plain: String get() = string ?: fields?.singleOrNull()?.takeIf { it.key in PASTED }?.value?.string ?: shellLine

    /** What MongoDB calls the type of a value. */
    val bson: String get() = when (this) {
        Null -> "null"
        is Number -> if (text.any { it in ".eE" }) "double" else "int"
        is Bool -> "bool"
        is Array -> "array"
        is Text -> "string"
        is Object -> if (wrapper == null) "object" else BSON[all[0].key] ?: "object"
    }

    /** What an object or an array holds, one after the other; null for a plain or typed value. */
    val entries: List<Field>? get() = when (this) {
        is Object -> all.takeIf { wrapper == null }
        is Array -> items.mapIndexed { i, item -> Field("$i", item) }
        else -> null
    }

    /** A short list of plain values reads best on one line: [ "admin", "billing" ]. */
    val isShortList: Boolean get() = this is Array && items.isNotEmpty() && items.size <= 32 && items.none { it is Array || it is Object && it.wrapper == null } && items.sumOf { it.text().length + 2 } <= 64

    /** A document over the server's limit comes as its _id and its size. */
    val tooLarge: Double? get() = this["\$serveraTooLarge"]?.number
    val documentID: String get() = (this["_id"] ?: Null).text()

    /** Why a text is not JSON, in the words JSON.parse would use. */
    class Unreadable(override val message: String) : Exception(message)

    companion object {
        private val PASTED = setOf("\$oid", "\$numberDecimal", "\$numberLong", "\$uuid", "\$date")
        private val BSON = mapOf(
            "\$oid" to "objectId", "\$date" to "date", "\$numberDecimal" to "decimal", "\$numberLong" to "long", "\$binary" to "binData", "\$uuid" to "uuid",
            "\$regularExpression" to "regex", "\$timestamp" to "timestamp",
        )
        private val BARE = Regex("""[A-Za-z_$][A-Za-z0-9_$]*""")

        fun parse(text: String): DBJSON = Reader(text).all()

        /** A key as the shell writes it: bare when it can be, quoted otherwise. */
        fun shellKey(key: String): String = if (BARE.matches(key)) key else quote(key)

        /** A string in JSON's quotes, escaped as JSON.stringify escapes it. */
        fun quote(s: String): String = StringBuilder(s.length + 2).also { quote(s, it) }.toString()

        private fun quote(s: String, out: StringBuilder) {
            out.append('"')
            s.forEachIndexed { i, c ->
                when (c) {
                    '"' -> out.append("\\\"")
                    '\\' -> out.append("\\\\")
                    '\n' -> out.append("\\n")
                    '\r' -> out.append("\\r")
                    '\t' -> out.append("\\t")
                    '\b' -> out.append("\\b")
                    '\u000C' -> out.append("\\f")
                    // Half a letter has no bytes of its own: written plainly it would arrive as another.
                    else -> if (c < ' ' || c.isHighSurrogate() && s.getOrNull(i + 1)?.isLowSurrogate() != true || c.isLowSurrogate() && s.getOrNull(i - 1)?.isHighSurrogate() != true) escaped(c, out) else out.append(c)
                }
            }
            out.append('"')
        }
        private fun escaped(c: Char, out: StringBuilder) { out.append("\\u").append(c.code.toString(16).padStart(4, '0')) }
    }

    private class Reader(private val s: String) {
        private var i = 0
        private var depth = 0

        fun all(): DBJSON {
            space()
            val value = value()
            space()
            if (i < s.length) throw unexpected()
            return value
        }

        private fun space() { while (i < s.length && s[i] in " \t\n\r") i += 1 }
        private fun unexpected() = Unreadable(if (i < s.length) "Unexpected token '${String(Character.toChars(s.codePointAt(i)))}' at position $i" else "Unexpected end of JSON input")

        private fun value(): DBJSON {
            if (i >= s.length) throw unexpected()
            return when (s[i]) {
                '{' -> within(::obj)
                '[' -> within(::list)
                '"' -> Text(string())
                't' -> { word("true"); Bool(true) }
                'f' -> { word("false"); Bool(false) }
                'n' -> { word("null"); Null }
                else -> number()
            }
        }

        /** Brackets without end would take all the room there is to read them. */
        private fun within(read: () -> DBJSON): DBJSON {
            if (++depth > 400) throw Unreadable("Nested too deeply at position $i")
            return read().also { depth -= 1 }
        }

        private fun word(w: String) { if (!s.startsWith(w, i)) throw unexpected(); i += w.length }

        private fun digits() {
            if (i >= s.length || s[i] !in '0'..'9') throw unexpected()
            while (i < s.length && s[i] in '0'..'9') i += 1
        }

        private fun number(): DBJSON {
            val start = i
            if (i < s.length && s[i] == '-') i += 1
            digits()
            if (i < s.length && s[i] == '.') { i += 1; digits() }
            if (i < s.length && s[i] in "eE") {
                i += 1
                if (i < s.length && s[i] in "+-") i += 1
                digits()
            }
            return Number(s.substring(start, i))
        }

        private fun string(): String {
            i += 1
            val out = StringBuilder()
            while (i < s.length) {
                val c = s[i]
                if (c == '"') { i += 1; return out.toString() }
                if (c < ' ') throw Unreadable("Bad control character in string literal at position $i")
                i += 1
                if (c != '\\') { out.append(c); continue }
                if (i >= s.length) throw unexpected()
                val e = s[i]
                if (e == 'u') {
                    val code = if (i + 4 < s.length) s.substring(i + 1, i + 5).takeIf { four -> four.all { it.digitToIntOrNull(16) != null } }?.toInt(16) else null
                    out.append((code ?: throw Unreadable("Bad Unicode escape at position $i")).toChar())
                    i += 5
                    continue
                }
                val at = "\"\\/bfnrt".indexOf(e)
                if (at < 0) throw Unreadable("Bad escaped character at position $i")
                out.append("\"\\/\b\u000C\n\r\t"[at])
                i += 1
            }
            throw Unreadable("Unterminated string in JSON at position $i")
        }

        private fun list(): DBJSON {
            i += 1
            val items = ArrayList<DBJSON>()
            space()
            if (i < s.length && s[i] == ']') { i += 1; return Array(items) }
            while (true) {
                space()
                items += value()
                space()
                if (i >= s.length) throw unexpected()
                when (s[i]) { ',' -> i += 1; ']' -> { i += 1; return Array(items) }; else -> throw unexpected() }
            }
        }

        private fun obj(): DBJSON {
            i += 1
            // A repeated key keeps its first place and its last value, as JSON.parse does.
            val fields = LinkedHashMap<String, DBJSON>()
            space()
            if (i < s.length && s[i] == '}') { i += 1; return Object(emptyList()) }
            while (true) {
                space()
                if (i >= s.length || s[i] != '"') throw unexpected()
                val key = string()
                space()
                if (i >= s.length || s[i] != ':') throw unexpected()
                i += 1
                space()
                fields[key] = value()
                space()
                if (i >= s.length) throw unexpected()
                when (s[i]) { ',' -> i += 1; '}' -> { i += 1; return Object(fields.map { Field(it.key, it.value) }) }; else -> throw unexpected() }
            }
        }
    }
}
