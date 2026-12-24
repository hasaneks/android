package build.servera.core.data

import build.servera.core.Format
import build.servera.core.service.has
import build.servera.core.service.upper

// What a column holds and what a value is, for every database: the same reading as the dashboard's
// (web/src/features/database).

/** What a column holds, from the type as PostgreSQL or MySQL writes it. */
enum class ValueKind {
    Number, Boolean, Time, Json, Binary, Choice, Text, Other;

    companion object {
        fun of(type: String?): ValueKind = when {
            type == null || type.endsWith("[]") -> Other
            has("""^(smallint|integer|bigint|numeric|real|double|decimal|money|int|tinyint|mediumint|float|oid)\b""", type) -> Number
            type.startsWith("bool") -> Boolean
            has("""^(timestamp|date|time|datetime|year)\b""", type) -> Time
            has("""^jsonb?\b""", type) -> Json
            has("""^(bytea|blob|tinyblob|mediumblob|longblob|binary|varbinary)\b""", type) -> Binary
            type.startsWith("enum(") -> Choice
            has("""^(text|character|varchar|char|bpchar|name|citext|tinytext|mediumtext|longtext)\b""", type) -> Text
            else -> Other
        }

        private val AMOUNT = Regex("""-?([0-9]+|[0-9]*\.[0-9]+)([eE][+-]?[0-9]+)?""")
        /** A leading zero makes a code of it, not an amount. */
        private val CODE = Regex("""^-?0[0-9]""")

        /** Results of a query come without types: what a column holds, by what is in it. */
        fun of(values: List<String?>): ValueKind {
            val some = values.filterNotNull()
            return when {
                some.isEmpty() -> Other
                some.all { AMOUNT.matches(it) && !CODE.containsMatchIn(it) } -> Number
                some.all { it.length % 2 == 0 && BinaryValue.hex(it) != null } -> Binary
                else -> Other
            }
        }
    }
}

object ColumnType {
    private val shorter = listOf(
        "^character varying" to "varchar", """^character(?=\(|$|\[)""" to "char",
        """^timestamp(\([0-9]\))? with time zone""" to "timestamptz", """^timestamp(\([0-9]\))? without time zone""" to "timestamp",
        """^time(\([0-9]\))? with time zone""" to "timetz", """^time(\([0-9]\))? without time zone""" to "time",
        "^double precision" to "double", "^bit varying" to "varbit", """^(enum|set)\(.*\)$""" to "$1",
        """^(?:"[^"]*"|\w+)\.(?=["\w])""" to "", """^"(.*)"(\[\]|)$""" to "$1$2",
    ).map { (pattern, word) -> Regex(pattern) to word }

    /** The type in as many letters as it needs: "timestamp with time zone" is timestamptz. */
    fun short(type: String): String = shorter.fold(type) { t, (pattern, word) -> pattern.replace(t, word) }

    private val choice = Regex("'((?:[^']|'')*)'")
    /** The values MySQL writes into a column's own type: enum('open','paid'). */
    fun choices(type: String?): List<String>? =
        if (type?.startsWith("enum(") != true) null else choice.findAll(type).map { it.groupValues[1].replace("''", "'") }.toList()
}

/** What a binary value is, from the hex a database writes it in. */
data class BinaryValue(
    /** "PNG image · 24 KB", or "Binary · 1.2 MB". */
    val text: String,
    /** What a file of it is called at its end. */
    val ending: String,
    /** A picture that can be shown. */
    val image: Boolean,
) {
    companion object {
        private class Mark(val hex: String, val name: String, val ending: String, val image: Boolean)
        private val marks = listOf(
            Mark("89504e470d0a1a0a", "PNG image", "png", true), Mark("ffd8ff", "JPEG image", "jpg", true), Mark("47494638", "GIF image", "gif", true),
            Mark("25504446", "PDF", "pdf", false), Mark("504b0304", "ZIP archive", "zip", false), Mark("1f8b", "gzip archive", "gz", false),
            Mark("4f676753", "Ogg audio", "ogg", false), Mark("494433", "MP3 audio", "mp3", false), Mark("53514c69746520666f726d6174", "SQLite database", "sqlite", false),
        )

        /** Null for one short enough to be read as hex. A value that was cut has no size to tell. */
        fun of(value: String, cut: Boolean = false): BinaryValue? {
            val size = (hex(value) ?: return null) / 2
            // Up to 32 bytes it is an id or a hash, which people read as hex.
            if (!cut && size <= 32) return null
            val start = value.substring(2, minOf(value.length, 34)).lowercase()
            val mark = if (start.startsWith("52494646") && start.startsWith("57454250", 16)) Mark("", "WebP image", "webp", true)
                else marks.firstOrNull { start.startsWith(it.hex) } ?: Mark("", "Binary", "bin", false)
            return BinaryValue(if (cut) mark.name else "${mark.name} · ${Format.bytes(size.toLong())}", mark.ending, mark.image)
        }

        /** How many digits of hex this is, or null when it is something else. */
        internal fun hex(value: String): Int? {
            if (!value.startsWith("\\x") && !value.startsWith("0x")) return null
            for (i in 2 until value.length) if (value[i] !in '0'..'9' && value[i] !in 'a'..'f' && value[i] !in 'A'..'F') return null
            return value.length - 2
        }

        /** The bytes themselves, to show a picture or save a file. */
        fun bytes(value: String): ByteArray {
            val digits = hex(value) ?: return ByteArray(0)
            return ByteArray(digits / 2) { (value[2 + it * 2].digitToInt(16) shl 4 or value[3 + it * 2].digitToInt(16)).toByte() }
        }
    }
}

/** Text that is JSON, without a value in it changing: 1.0 stays 1.0. */
object JSONText {
    fun parse(text: String): DBJSON? {
        val t = text.trim()
        if (!(t.startsWith("{") && t.endsWith("}") || t.startsWith("[") && t.endsWith("]"))) return null
        return try { DBJSON.parse(t) } catch (_: DBJSON.Unreadable) { null }
    }

    fun pretty(text: String): String? = parse(text)?.text(pretty = true)

    fun same(a: String, b: String): Boolean {
        val one = parse(a)
        val other = parse(b)
        return if (one == null || other == null) a == b else one == other
    }

    /** What was typed over a JSON value, as it is written back: on one line when it was on one. */
    fun rewrite(was: String, typed: String): String {
        if (parse(was) == null || '\n' in was.trim()) return typed
        return parse(typed)?.text() ?: typed
    }
}

/** Rows as other programs take them. */
object RowText {
    /** As a CSV file; NULL is an empty field, an empty text a quoted one. */
    fun csv(names: List<String>, rows: List<List<String?>>): String {
        fun field(v: String?) = if (v == null) "" else if (v.isEmpty() || v.any { it in "\",\r\n" } || v.first().isWhitespace() || v.last().isWhitespace()) "\"${v.replace("\"", "\"\"")}\"" else v
        return (listOf(names) + rows).joinToString("") { row -> row.joinToString(",", transform = ::field) + "\r\n" }
    }

    /** As JSON: numbers, booleans and JSON as themselves, digit for digit, the rest as text. */
    fun json(columns: List<GridColumn>, cells: List<GridValue>): String = DBJSON.Object(columns.zip(cells).mapNotNull { (column, cell) ->
        when (cell) {
            GridValue.None -> null
            GridValue.Null -> DBJSON.Field(column.name, DBJSON.Null)
            is GridValue.Text -> {
                val own = column.kind == ValueKind.Number || column.kind == ValueKind.Boolean || column.kind == ValueKind.Json
                DBJSON.Field(column.name, (if (own) try { DBJSON.parse(cell.value) } catch (_: DBJSON.Unreadable) { null } else null) ?: DBJSON.Text(cell.value))
            }
        }
    }).text(pretty = true)
}

/** What a statement did, from the words the database answers with: "UPDATE 3", "CREATE TABLE". */
object StatusWords {
    private val counted = Regex("""(INSERT 0|UPDATE|DELETE|MERGE|COPY|SELECT) ([0-9]+)""")
    private val touched = Regex("""([0-9,]+) rows? affected""")
    private val asks = Regex("""^\s*(create|drop|alter|truncate)\s+(?:or replace\s+)?(?:unique\s+)?(\w+)""", RegexOption.IGNORE_CASE)
    private val command = Regex("""(\w+) ([A-Z ]+)""")
    private val past = mapOf("create" to "created", "drop" to "dropped", "alter" to "changed", "truncate" to "emptied", "refresh" to "refreshed")

    /** MySQL tells how many rows it touched, whatever was asked. */
    fun of(status: String?, asked: String = ""): String {
        val said = status.orEmpty()
        counted.matchEntire(said)?.let {
            val (verb, n) = it.destructured
            val did = when (verb) { "INSERT 0", "SELECT" -> "added"; "DELETE" -> "deleted"; "COPY" -> "copied"; else -> "changed" }
            n.toIntOrNull()?.let { many -> return "${Format.plural(many, "row")} $did" }
        }
        val affected = touched.matchEntire(said)?.groupValues?.get(1)?.replace(",", "")?.toIntOrNull()
        val about = if (affected == null) null else asks.find(asked)
        if (affected != null && about == null) return "${Format.plural(affected, "row")} changed"
        val (did, what) = (about ?: command.matchEntire(said))?.destructured ?: return "Done"
        return past[did.lowercase()]?.let { "${upper(what.lowercase())} $it" } ?: "Done"
    }
}
