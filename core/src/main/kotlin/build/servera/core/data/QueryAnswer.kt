package build.servera.core.data

import build.servera.core.Format
import build.servera.core.Json

/** What a statement or a command was answered with, as Query shows it. */
sealed interface QueryAnswer {
    class Rows(val look: List<GridColumn>, val rows: List<DataRow>, val truncated: Boolean) : QueryAnswer {
        val cutShort: Boolean = rows.any { it.cut.isNotEmpty() }
        val csv: String get() = RowText.csv(look.map { it.name }, rows.map { row -> row.cells.map { it.written } })
        fun json(index: Int): String = RowText.json(look, rows[index].cells)
    }
    /** How a statement would run: a text of many lines, not rows. */
    class Plan(val text: String) : QueryAnswer
    class Documents(val docs: List<DBJSON>, val more: Boolean) : QueryAnswer
    class Value(val value: DBJSON) : QueryAnswer
    class Text(val text: String) : QueryAnswer
    /** What a statement without rows to show did. */
    class Done(val words: String) : QueryAnswer

    /** "first 1,000 rows · 12 ms", "3 rows changed · 12 ms" */
    fun words(ms: Double): String = listOfNotNull(when (this) {
        is Rows -> (if (truncated) "first " else "") + Format.plural(rows.size, "row")
        is Documents -> (if (more) "first " else "") + Format.plural(docs.size, "document")
        is Done -> words
        else -> null
    }, Format.latency(ms)).joinToString(" · ")

    companion object {
        /** An answer has only the beginning of a long value, and there is no row to read it whole from. */
        const val CUT = "values are cut after 2,000 characters"

        fun read(text: String, asked: String): QueryAnswer {
            val json = DBJSON.parse(text)
            if (json["columns"] != null) return rows(text, asked)
            json["reply"]?.let { reply -> return table(reply)?.let(::rows) ?: json["text"]?.string?.let(::said) ?: Value(reply) }
            val result = json["result"] ?: return Done("Done")
            val items = result.array
            if (!items.isNullOrEmpty() && items.all { it is DBJSON.Object }) return Documents(items, json["more"]?.bool == true)
            return result.string?.let(::said) ?: Value(result)
        }

        private fun said(text: String): QueryAnswer = JSONText.parse(text)?.let(::Value) ?: Text(text)

        private fun rows(text: String, asked: String): QueryAnswer {
            val set = Json.api.decodeFromString(DBResultSet.serializer(), text)
            if (set.columns.singleOrNull().let { it == "QUERY PLAN" || it == "EXPLAIN" }) return Plan(set.rows.joinToString("\n") { it.firstOrNull().orEmpty() })
            return if (set.columns.isEmpty()) Done(StatusWords.of(set.status, asked)) else rows(set)
        }

        private fun rows(set: DBResultSet): Rows {
            val cuts = cuts(set.cut)
            return Rows(set.columns.mapIndexed { i, name ->
                val values = set.rows.map { it.getOrNull(i) }
                val kind = ValueKind.of(values)
                GridColumn(name, kind = kind, longest = if (kind == ValueKind.Binary) 22 else maxOf(4, values.take(500).maxOfOrNull { it?.length ?: 4 } ?: 4))
            }, set.rows.mapIndexed { i, row -> DataRow("$i", set.columns.indices.map { GridValue.of(row.getOrNull(it)) }, cuts[i].orEmpty()) }, set.truncated == true)
        }

        /** A Redis answer that is a list of plain values reads as rows. */
        private fun table(reply: DBJSON): DBResultSet? {
            fun word(v: DBJSON): Held? = when (v) {
                DBJSON.Null -> Held(null)
                is DBJSON.Text -> Held(v.value)
                is DBJSON.Number -> Held(v.text)
                is DBJSON.Bool -> Held(v.value.toString())
                else -> null
            }
            reply.fields?.takeIf { it.isNotEmpty() }?.let { fields ->
                return DBResultSet(listOf("field", "value"), fields.map { listOf(it.key, (word(it.value) ?: return null).value) })
            }
            val items = reply.array?.takeIf { it.isNotEmpty() } ?: return null
            return DBResultSet(listOf("index", "value"), items.mapIndexed { i, item -> listOf("$i", (word(item) ?: return null).value) })
        }
    }
}
