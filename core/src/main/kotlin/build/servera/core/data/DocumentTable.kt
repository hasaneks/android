package build.servera.core.data

import build.servera.core.Format
import build.servera.core.service.has
import build.servera.core.service.parts
import java.time.Instant
import java.time.LocalDate
import java.time.LocalDateTime
import java.time.OffsetDateTime
import java.time.Year
import java.time.ZoneId
import java.time.ZoneOffset
import java.time.format.DateTimeFormatter
import java.time.format.DateTimeParseException

/** MongoDB's documents as the grid shows them, and the conditions its headers write into the filter. */
object DocumentTable {
    private val numbers = setOf("int", "long", "double", "decimal")
    private const val MOST = 9_007_199_254_740_991

    fun kind(type: String): ValueKind = when (type) {
        in numbers -> ValueKind.Number
        "bool" -> ValueKind.Boolean
        "date" -> ValueKind.Time
        "string" -> ValueKind.Text
        "object", "array" -> ValueKind.Json
        else -> ValueKind.Other
    }

    /** The fields of these documents as columns, in the order they first appear, and the documents as rows. */
    fun of(docs: List<DBJSON>): Pair<List<GridColumn>, List<DataRow>> {
        val types = LinkedHashMap<String, String>()
        val longest = HashMap<String, Int>()
        val plain = docs.map { doc ->
            doc.fields.orEmpty().filter { it.key != "\$serveraTooLarge" }.associate { (key, value) ->
                val type = value.bson
                val known = types[key]
                types[key] = when {
                    known == null || known == "null" -> type
                    type == "null" || known == type -> known
                    known in numbers && type in numbers -> "double"
                    else -> "mixed"
                }
                val text = value.plain
                longest[key] = maxOf(longest[key] ?: 4, minOf(400, text.length))
                key to (if (value == DBJSON.Null) GridValue.None else GridValue.Text(text))
            }
        }
        val names = types.keys.toList()
        val columns = names.map { GridColumn(it, types[it], kind(types.getValue(it)), longest[it] ?: 4) }
        val rows = docs.mapIndexed { at, doc ->
            val held = plain[at]
            DataRow("$at ${doc.documentID}", names.map { held[it] ?: GridValue.None }, blank = names.mapIndexed { i, name ->
                // A field that is null, and one that is not there, read differently.
                if (held[name] == GridValue.None) "null" else if (i == 1) doc.tooLarge?.let { Format.bytes(it) }.orEmpty() else ""
            })
        }
        return columns to rows
    }

    // The filter

    /** What was typed, as a filter: the braces may be left out, and an ObjectId alone looks for its document. */
    fun filter(typed: String): String {
        val text = typed.trim()
        return if (isObjectId(text)) "{ _id: ObjectId(\"$text\") }" else braced(text)
    }

    private fun braced(text: String) = if (text.isEmpty() || has("""^\{\s*\}$""", text)) "" else if (text.startsWith("{")) text else "{ $text }"
    internal fun isObjectId(text: String) = text.length == 24 && text.all { it.digitToIntOrNull(16) != null && it.code < 128 }

    private val isoFormat = DateTimeFormatter.ofPattern("yyyy-MM-dd'T'HH:mm:ss.SSS'Z'").withZone(ZoneOffset.UTC)
    fun iso(date: Instant): String = isoFormat.format(date)

    private val times = listOf("yyyy-MM-dd'T'HH:mm:ss", "yyyy-MM-dd HH:mm:ss", "yyyy-MM-dd HH:mm").map(DateTimeFormatter::ofPattern)
    /** A moment as people type it. A day alone is one in UTC, as MongoDB has it; a time without a zone is one here. */
    fun date(text: String, here: ZoneId = ZoneId.systemDefault()): Instant? {
        fun <T> tried(read: () -> T): T? = try { read() } catch (_: DateTimeParseException) { null }
        return tried { OffsetDateTime.parse(text).toInstant() }
            ?: times.firstNotNullOfOrNull { tried { LocalDateTime.parse(text, it).atZone(here).toInstant() } }
            ?: tried { LocalDate.parse(text).atStartOfDay(ZoneOffset.UTC).toInstant() }
            ?: if (text.length == 4) tried { Year.parse(text).atDay(1).atStartOfDay(here).toInstant() } else null
    }

    /** More digits than a double holds are a 64-bit number. */
    internal fun isLong(digits: String): Boolean = has("""^-?[0-9]+$""", digits) && digits.toLongOrNull().let { it == null || it > MOST || it < -MOST }

    /** A text from a form as a value of the field's type, in the shell's notation. */
    private fun literal(text: String, type: String): String {
        if (type in numbers || type == "mixed") {
            if (isLong(text)) return "NumberLong(\"$text\")"
            if (has("""^-?([0-9]+|[0-9]*\.[0-9]+)$""", text)) return text
        }
        if (type == "bool" && (text == "true" || text == "false")) return text
        if (type == "date") date(text)?.let { return "ISODate(\"${iso(it)}\")" }
        if (type == "objectId" && isObjectId(text)) return "ObjectId(\"$text\")"
        return if (type == "uuid") "UUID(${DBJSON.quote(text)})" else DBJSON.quote(text)
    }

    private val special = Regex("""[.*+?^$\{\}()|\[\]\\/]""")

    /** One condition on a field of this type: `{ $gt: 5 }`. */
    fun condition(f: DBFilter, type: String): String {
        val v = f.v.orEmpty()
        return when (f.op) {
            "eq" -> literal(v, type)
            "neq" -> "{ \$ne: ${literal(v, type)} }"
            "gt" -> "{ \$gt: ${literal(v, type)} }"
            "lt" -> "{ \$lt: ${literal(v, type)} }"
            "contains" -> "/${special.replace(v) { "\\" + it.value }}/i"
            "null" -> "null"
            else -> "{ \$ne: null }"
        }
    }

    private class Part(val name: String, val value: String, val text: String)
    private fun ranges(all: List<Part>?) = !all.isNullOrEmpty() && all.all { has("""^\$[gl]te?$""", it.name) }

    /**
     * The filter with this condition too. A field has one: another takes its place, but more than and less
     * than go together.
     */
    fun with(filter: String, field: String, value: String): String {
        val name = DBJSON.shellKey(field)
        val pairs = pairs(filter) ?: return "{ \$and: [${filter.trim()}, { $name: $value }] }"
        val at = pairs.indexOfFirst { it.name == field }
        if (at < 0) return "{ ${(pairs.map { it.text } + "$name: $value").joinToString(", ")} }"
        val old = pairs(pairs[at].value)
        val next = pairs(value)
        val both = if (ranges(old) && ranges(next)) "{ ${(old!!.filter { p -> next!!.none { it.name.take(3) == p.name.take(3) } } + next!!).joinToString(", ") { it.text }} }" else value
        return "{ ${pairs.withIndex().joinToString(", ") { (i, pair) -> if (i == at) "$name: $both" else pair.text }} }"
    }

    /** The pairs of an object as it is written, or null when it is not one that can be read here. */
    private fun pairs(text: String): List<Part>? {
        val s = text.trim()
        if (s.isEmpty()) return emptyList()
        if (!s.startsWith("{") || !s.endsWith("}")) return null
        val parts = ArrayList<String>()
        var depth = 0
        var from = 1
        var i = 0
        var last = ' '
        while (i < s.length) {
            val c = s[i]
            if (c == '"' || c == '\'' || c == '/' && last in ":,([") {
                i += 1
                while (i < s.length && s[i] != c) i += if (s[i] == '\\') 2 else 1
            } else if (c in "{[(") depth += 1 else if (c in "}])") {
                depth -= 1
                if (depth == 0 && i < s.length - 1) return null
            }
            if (c == ',' && depth == 1 || depth == 0 && i == s.length - 1) {
                if (from <= i) parts += s.substring(from, i).trim()
                from = i + 1
            }
            if (!c.isWhitespace()) last = c
            i += 1
        }
        return parts.filter { it.isNotEmpty() }.map { part ->
            val g = parts("""^(?:([\w$]+)|"((?:[^"\\]|\\.)*)"|'((?:[^'\\]|\\.)*)')\s*:\s*([\s\S]+)$""", part) ?: return null
            Part(g[1] ?: g[2] ?: g[3] ?: return null, g[4] ?: return null, part)
        }
    }

    // The order

    /** The order a header shows, when it is by one field. */
    fun sort(text: String): DataSort? = pairs(text)?.singleOrNull()?.takeIf { it.value == "1" || it.value == "-1" }?.let { DataSort(it.name, it.value == "-1") }

    fun write(sort: DataSort?): String = sort?.let { "{ ${DBJSON.shellKey(it.column)}: ${if (it.desc) -1 else 1} }" }.orEmpty()

    /** An order as it may be typed: `created`, `-created`, or the whole expression. */
    fun order(typed: String): String {
        val text = typed.trim()
        parts("""^(-?)([\w$.]+)$""", text)?.let { g -> return write(DataSort(g[2].orEmpty(), g[1] == "-")) }
        return braced(text)
    }
}
