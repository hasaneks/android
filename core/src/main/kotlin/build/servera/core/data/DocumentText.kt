package build.servera.core.data

import build.servera.core.code.Refusal
import java.time.Instant

/**
 * A MongoDB document as a person writes it, in the shell's notation or as Extended JSON, read into the
 * Extended JSON the server takes. Numbers keep the digits they were typed with.
 */
class DocumentText private constructor(private val source: String) {
    /** Why it cannot be read, and where. */
    class Stop(val refusal: Refusal) : Exception(refusal.text)

    private var i = 0
    private var depth = 0
    private val now: Char? get() = source.getOrNull(i)

    private fun stop(words: String, from: Int = i, to: Int? = null): Stop {
        // At the end there is nothing to underline but the last letter.
        val end = source.indexOfLast { !it.isWhitespace() } + 1
        val at = minOf(from, maxOf(0, end - 1))
        return Stop(Refusal(words, at = at until maxOf(at + 1, minOf(to ?: (at + 1), maxOf(1, end)))))
    }

    private fun space() {
        while (true) {
            val c = now ?: return
            if (c.isWhitespace()) i += 1
            else if (source.startsWith("//", i)) while (i < source.length && source[i] != '\n') i += 1
            else if (source.startsWith("/*", i)) i = source.indexOf("*/", i + 2).let { if (it < 0) source.length else it + 2 }
            else return
        }
    }

    private fun string(): String {
        val from = i
        val quote = source[i]
        i += 1
        val out = StringBuilder()
        fun open() = stop("The quote is not closed", from, i)
        while (now != quote) {
            val c = now ?: throw open()
            if (c == '\n') throw open()
            i += 1
            if (c != '\\') { out.append(c); continue }
            val e = now ?: throw open()
            i += 1
            when (e) {
                'u', 'x' -> {
                    val digits = if (e == 'u') 4 else 2
                    val code = if (i + digits <= source.length) source.substring(i, i + digits).takeIf { all -> all.all { it.digitToIntOrNull(16) != null } }?.toInt(16) else null
                    if (code == null) out.append(e) else { out.append(code.toChar()); i += digits }
                }
                'n' -> out.append('\n')
                't' -> out.append('\t')
                'r' -> out.append('\r')
                'b' -> out.append('\b')
                'f' -> out.append('\u000C')
                'v' -> out.append('\u000B')
                '0' -> out.append('\u0000')
                '\n' -> {}
                else -> out.append(e)
            }
        }
        i += 1
        return out.toString()
    }

    /** What stands between two brackets, separated by commas; one too many at the end is fine. */
    private fun list(end: Char, item: () -> String): List<String> {
        val from = i
        if (++depth > 400) throw stop("This is nested too deeply")
        i += 1
        val out = ArrayList<String>()
        while (true) {
            space()
            if (now == end) { i += 1; depth -= 1; return out }
            if (now == null) throw stop("${source[from]} is not closed", from)
            out += item()
            space()
            if (now == ',') i += 1 else if (now != end) {
                if (now == null) throw stop("${source[from]} is not closed", from)
                throw stop("A comma is missing before this", i, i + maxOf(1, word().length))
            }
        }
    }

    private fun word(): String {
        var end = i
        while (end < source.length && (source[end].isLetterOrDigit() || source[end] == '_' || source[end] == '$')) end += 1
        return source.substring(i, end)
    }

    private fun pair(): String {
        val from = i
        val name = if (now == '"' || now == '\'') string() else word().also {
            if (it.isEmpty() || it[0].isDigit()) throw stop("A name is missing here")
            i += it.length
        }
        space()
        if (now != ':') throw stop("A colon is missing after this name", from, i)
        i += 1
        return "${DBJSON.quote(name)}:${value()}"
    }

    private fun value(): String {
        space()
        val from = i
        val c = now ?: throw stop("A value is missing here")
        if (c == '{') return list('}', ::pair).joinToString(",", "{", "}")
        if (c == '[') return list(']', ::value).joinToString(",", "[", "]")
        if (c == '"' || c == '\'') return DBJSON.quote(string())
        NUMBER.matchAt(source, i)?.value?.let { number ->
            i += number.length
            return plain(number)
        }
        val found = NAME.matchAt(source, i) ?: throw stop("A value is missing here")
        val whole = found.value
        val name = found.groupValues[1]
        i += whole.length
        if (whole == "true" || whole == "false" || whole == "null") return whole
        space()
        val known = name in NAMES
        if (now != '(') throw stop(if (known) "$name takes its value in brackets" else "A text stands in quotes: \"$whole\"", from, from + whole.length)
        val args = list(')', ::value)
        return make(name, args) ?: throw stop(if (known) "$name does not take this" else "There is no $name here", from, i)
    }

    companion object {
        /** The document as Extended JSON; throws a `Stop` where it cannot be read. */
        fun read(text: String): String {
            val reader = DocumentText(text)
            reader.space()
            if (reader.now != '{') throw reader.stop("A document begins with {")
            val json = reader.value()
            reader.space()
            if (reader.i < text.length) throw reader.stop("There is more after the end of the document", reader.i, text.length)
            return json
        }

        private val NUMBER = Regex("""[+-]?(?:[0-9]+\.?[0-9]*|\.[0-9]+)(?:[eE][+-]?[0-9]+)?""")
        private val NAME = Regex("""(?:new\s+)?([A-Za-z_$][A-Za-z0-9_$]*)""")
        private val WHOLE = Regex(""""?-?[0-9]+"?""")
        private val UUID = Regex(""""[0-9a-fA-F-]{32,36}"""")
        private val NAMES = setOf("ObjectId", "ISODate", "Date", "NumberLong", "Long", "NumberDecimal", "Decimal128", "NumberInt", "Int32", "UUID", "BinData", "RegExp", "Timestamp", "MinKey", "MaxKey")

        /** A number as JSON writes it, with the digits it was typed with. */
        private fun plain(typed: String): String {
            val minus = if (typed.startsWith("-")) "-" else ""
            val body = typed.trimStart('+', '-')
            val power = body.indexOfAny(charArrayOf('e', 'E')).let { if (it < 0) body.length else it }
            var digits = body.substring(0, power).removeSuffix(".")
            if (digits.startsWith(".")) digits = "0$digits"
            while (digits.length > 1 && digits[0] == '0' && digits[1].isDigit()) digits = digits.substring(1)
            val number = minus + digits + body.substring(power)
            return if (DocumentTable.isLong(number)) "{\"\$numberLong\":${DBJSON.quote(number)}}" else number
        }

        private fun quoted(v: String) = if (v.startsWith("\"")) v else DBJSON.quote(v)

        /** What the shell's constructors stand for in Extended JSON; arguments come as JSON. */
        private fun make(name: String, args: List<String>): String? {
            val v = args.firstOrNull()
            return when (name) {
                "ObjectId" -> v?.takeIf { it.length == 26 && it.startsWith("\"") && DocumentTable.isObjectId(it.substring(1, 25)) }?.let { "{\"\$oid\":$it}" }
                "ISODate", "Date" -> date(v)
                "NumberLong", "Long" -> v?.let { if (WHOLE.matches(it)) "{\"\$numberLong\":${quoted(it)}}" else it.takeIf { it.startsWith("{\"\$numberLong\"") } }
                "NumberDecimal", "Decimal128" -> v?.let { "{\"\$numberDecimal\":${quoted(long(it) ?: it)}}" }
                "NumberInt", "Int32" -> v?.takeIf { WHOLE.matches(it) }?.replace("\"", "")
                "UUID" -> v?.takeIf { UUID.matches(it) }?.let { "{\"\$uuid\":$it}" }
                "BinData" -> args.getOrNull(0)?.toIntOrNull()?.takeIf { it in 0..255 && args.size == 2 && args[1].startsWith("\"") }
                    ?.let { "{\"\$binary\":{\"base64\":${args[1]},\"subType\":\"${it.toString(16).padStart(2, '0')}\"}}" }
                "RegExp" -> v?.takeIf { it.startsWith("\"") }?.let { "{\"\$regularExpression\":{\"pattern\":$it,\"options\":${args.getOrNull(1) ?: "\"\""}}}" }
                "Timestamp" -> v?.takeIf { it.startsWith("{") }?.let { "{\"\$timestamp\":$it}" }
                "MinKey" -> "{\"\$minKey\":1}"
                "MaxKey" -> "{\"\$maxKey\":1}"
                else -> null
            }
        }

        /** The digits of a number that was read as a 64-bit one. */
        private fun long(v: String): String? = if (v.startsWith("{\"\$numberLong\"")) DBJSON.parse(v)["\$numberLong"]?.string else null

        private fun date(v: String?): String? {
            if (v == null) return "{\"\$date\":${DBJSON.quote(DocumentTable.iso(Instant.now()))}}"
            if (v.isNotEmpty() && v.removePrefix("-").let { it.isNotEmpty() && it.all { c -> c in '0'..'9' } }) return "{\"\$date\":{\"\$numberLong\":${DBJSON.quote(v)}}}"
            if (v.startsWith("{\"\$numberLong\"")) return "{\"\$date\":$v}"
            if (!v.startsWith("\"")) return null
            val at = DBJSON.parse(v).string?.let { DocumentTable.date(it) } ?: return null
            return "{\"\$date\":${DBJSON.quote(DocumentTable.iso(at))}}"
        }
    }
}
