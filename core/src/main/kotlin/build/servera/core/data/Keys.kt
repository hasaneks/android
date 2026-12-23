package build.servera.core.data

import build.servera.core.APIError
import build.servera.core.Format
import kotlinx.serialization.Serializable
import java.text.Collator
import kotlin.math.roundToLong

// What a hash, a list, a set or a sorted set holds is changed like a table's rows, and held with the same
// edits until it is applied (web/src/features/database/redisEdits.ts).

/** What one part of a collection is called, the columns that say which one it is, and the one that can be changed. */
data class KeyShape(val part: String, val names: List<String>, val value: String) {
    companion object {
        /** Null for a string and for a stream, whose entries stay as they were written. */
        fun of(type: String?): KeyShape? = when (type) {
            "hash" -> KeyShape("Field", listOf("field"), "value")
            // An index alone would name another item once somebody else changed the list.
            "list" -> KeyShape("Item", listOf("index", "value"), "value")
            "set" -> KeyShape("Member", listOf("member"), "member")
            "zset" -> KeyShape("Member", listOf("member"), "score")
            else -> null
        }
    }
}

/** One change as the server writes it. */
@Serializable
data class KeyChange(
    val op: String, val name: String? = null,
    /** What a list's item held, to tell whether it still stands there. */
    val was: String? = null, val value: String? = null,
) {
    companion object {
        /** A collection's changes, in one step: all of them, or none. */
        fun of(type: String, edits: TableEdits): List<KeyChange> {
            val shape = KeyShape.of(type) ?: return emptyList()
            val name = shape.names[0]
            val list = type == "list"
            val changed = edits.rows.map { (key, row) ->
                KeyChange(if (row.removed) "remove" else "set", key.fields[name], if (list) key.fields["value"] else null, if (row.removed) null else row.values[shape.value].orEmpty())
            }
            val added = edits.added.asReversed().map { KeyChange("add", if (list) null else it.values[name].orEmpty(), value = it.values[shape.value].orEmpty()) }
            if (added.any { it.name == "" }) throw APIError(400, "A new ${shape.part.lowercase()} needs a name.")
            if (type == "zset" && added.any { it.value == "" }) throw APIError(400, "A new member needs a score.")
            return changed + added
        }
    }
}

/** A write to one key, by its bytes. */
@Serializable
data class KeyWrite(val op: String, val key: String, val value: String? = null, val ttl: Long? = null, val type: String? = null, val changes: List<KeyChange>? = null)

/** A key as the address names it: its text, or 0x and its bytes when it is no text. */
object KeyName {
    private val HEX = Regex("0x(?:[0-9a-f]{2})+")
    fun isHex(name: String): Boolean = HEX.matches(name)
    fun hex(address: String): String =
        if (isHex(address)) address.drop(2) else address.toByteArray().joinToString("") { (it.toInt() and 0xff).toString(16).padStart(2, '0') }

    /** A part of a name is looked for anywhere in it; a pattern is one already. */
    fun pattern(typed: String): String {
        val text = typed.trim()
        return if (text.isEmpty()) "*" else if (text.any { it in "*?[]\\" }) text else "*$text*"
    }
}

val DBRedisKey.address: String get() = key.text?.takeIf { !KeyName.isHex(it) } ?: "0x$hex"

/** What people call a type of key. */
fun keyWord(type: String): String = if (type == "zset") "sorted set" else type

/** How long a key stays, about, in its largest unit; null when it stays. */
fun keyLeft(ms: Long): String? {
    if (ms < 0) return null
    val units = listOf(86_400_000L, 3_600_000L, 60_000L, 1000L)
    fun near(unit: Long) = (ms.toDouble() / unit).roundToLong() * unit
    // Two hours are two hours a moment after they were set, too.
    val unit = units.withIndex().firstOrNull { near(units[minOf(it.index + 1, 3)]) >= it.value }?.value
    return Format.duration(unit?.let { near(it) / 1000.0 } ?: 0.0)
}

private val alone = Regex("(?<![a-zA-Z0-9])[0-9]+(?![a-zA-Z0-9])")
/**
 * Once each, by their names, user:2 before user:10. The digits in an id like 0c6ad stand among its letters
 * and count as such.
 */
fun List<DBRedisKey>.inOrder(): List<DBRedisKey> {
    val words = Collator.getInstance()
    return distinctBy { it.hex }.map { key -> key to words.getCollationKey(alone.replace(key.key.text ?: key.hex) { it.value.padStart(20, '0') }) }
        .sortedWith { a, b -> a.second.compareTo(b.second) }.map { it.first }
}

private val kinds = mapOf("image/png" to "PNG image", "image/jpeg" to "JPEG image", "image/gif" to "GIF image", "image/webp" to "WebP image", "application/gzip" to "gzip archive", "application/pdf" to "PDF")
/** Bytes that are no text, in words: "PNG image · 24 KB". */
val DBRedisValue.words: String get() = "${kinds[mime] ?: "Binary"} · ${Format.bytes(bytes)}"

/** What it is, in one line: "hash · 12 fields · 1.2 KB · expires in 3 hr". */
val DBRedisKeyDetail.facts: String get() {
    val many = size
    val words = when (type) { "hash" -> "field" to "fields"; "list" -> "item" to "items"; "set", "zset" -> "member" to "members"; "stream" -> "entry" to "entries"; else -> null }
    return buildList {
        add(keyWord(type))
        if (words != null) add("${Format.count(many)} ${if (many == 1L) words.first else words.second}")
        if (type == "string") add(Format.bytes(many)) else if (memory >= 0) add(Format.bytes(memory))
        if (partial) add(if (words == null) "first ${Format.bytes(value?.bytes ?: 0)} shown" else "${if (type == "stream") "newest" else "first"} ${Format.count(fields?.size ?: items?.size ?: entries?.size ?: 0)} shown")
        keyLeft(ttl)?.let { add("expires in $it") }
    }.joinToString(" · ")
}

/** Fields, items, members or entries as the grid shows them. */
val DBRedisKeyDetail.table: Pair<List<GridColumn>, List<DataRow>> get() {
    fun made(names: List<String>, rows: List<List<DBRedisValue?>>, end: Boolean = false) = Pair(
        names.mapIndexed { i, name ->
            GridColumn(name, kind = if (end && i == 0) ValueKind.Number else ValueKind.Text, longest = rows.take(200).maxOfOrNull { row -> row[i]?.let { it.text ?: it.words }?.length ?: 4 }?.coerceAtLeast(4) ?: 4)
        },
        rows.mapIndexed { i, values -> DataRow("$i", values.map { it?.text?.let(GridValue::Text) ?: GridValue.None }, blank = values.map { if (it == null || it.text != null) "" else it.words }) },
    )
    fun plain(text: String) = DBRedisValue("text", text.length.toLong(), text)
    val pairs = fields.orEmpty().filter { it.size == 2 }
    return when (type) {
        "hash" -> made(listOf("field", "value"), pairs)
        "zset" -> made(listOf("score", "member"), pairs.map { it.reversed() }, end = true)
        "list" -> made(listOf("index", "value"), items.orEmpty().mapIndexed { i, item -> listOf(plain("$i"), item) }, end = true)
        "stream" -> {
            val held = entries.orEmpty().map { entry -> entry.id to entry.fields.orEmpty().filter { it.size == 2 }.associate { (it[0].text ?: it[0].words) to it[1] } }
            val names = held.flatMap { it.second.keys }.distinct()
            made(listOf("id") + names, held.map { (id, all) -> listOf(plain(id)) + names.map { all[it] } })
        }
        else -> made(listOf("member"), items.orEmpty().map { listOf(it) })
    }
}
