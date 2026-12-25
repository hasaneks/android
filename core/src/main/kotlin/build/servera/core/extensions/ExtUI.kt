package build.servera.core.extensions

import build.servera.core.Format
import build.servera.core.JSONValue
import build.servera.core.Place
import build.servera.core.ServicePlace
import build.servera.core.Tone
import build.servera.core.instantOrNull
import build.servera.core.uuidOrNull
import java.time.Instant

/** A page of an extension: the server's `extui.View`. */
object ExtUI {
    /** The first page, which is called as its extension. */
    const val FIRST = "home"
    private val name = Regex("[a-z0-9._-]{1,80}")
    /** What a page may be called. It becomes a part of an address, so one that would lead elsewhere there is none. */
    fun isPage(text: String): Boolean = name.matches(text) && text.any { it != '.' }

    data class Page(
        val page: String, val title: String,
        /** The page it lies under; none for the first. */
        val under: String?,
        val state: State?, val main: Button?, val second: Button?, val menu: List<Button>, val blocks: List<Block>,
    ) {
        /** The same button as it is now, for one that was opened before the page changed. */
        fun like(old: Button): Button? =
            (listOfNotNull(main, second) + menu + blocks.flatMap { b -> listOfNotNull(b.add) + b.rows.flatMap { listOfNotNull(it.press) + it.menu } }).firstOrNull { it.id == old.id }

        /** What a button is about, where it stands on a row. */
        fun rowOf(button: Button): String? = button.row?.let { id -> blocks.firstOrNull { it.id == button.block }?.rows?.firstOrNull { it.id == id }?.title }

        companion object {
            fun of(v: JSONValue): Page? = Page(
                v["page"].string ?: return null, v["title"].string.orEmpty(), v["under"].string?.takeIf(::isPage), State.of(v["state"]), Button.of(v["main"]), Button.of(v["second"]),
                v["menu"].each(Button::of), v["blocks"].each(Block::of),
            )
        }
    }

    /** `raw`: the tone as it came. One of a newer server is drawn as neutral. */
    data class State(val raw: String, val busy: Boolean, val text: String?, val note: String?) {
        val tone: Tone get() = toneNamed(raw)
        companion object { fun of(v: JSONValue): State? = if (v.obj == null) null else State(v["tone"].string ?: "neutral", v["busy"].bool == true, v["text"].string, v["note"].string) }
    }

    data class Block(
        val id: String, val kind: String, val title: String?, val rows: List<Row>, val add: Button?, val empty: String?, val items: List<Figure>,
        val unit: String?, val from: Instant?, val step: Double?, val series: List<Series>, val lines: List<String>,
    ) {
        /** What is drawn, and what the test writes its outline from. */
        sealed interface Part {
            /** Rows, what stands there without any, and the button that ends them. */
            data class Rows(val rows: List<Row>, val empty: String?, val add: Button?) : Part
            data class Figures(val figures: List<Figure>) : Part
            data class Chart(val series: List<Series>) : Part
            data class Log(val lines: List<String>) : Part
            /** Of a newer server than this app knows. */
            data object Unknown : Part
        }

        val part: Part get() = when (kind) {
            "rows" -> Part.Rows(rows, empty, add)
            "figures" -> Part.Figures(items)
            "chart" -> Part.Chart(series)
            "log" -> Part.Log(lines)
            else -> Part.Unknown
        }

        companion object {
            fun of(v: JSONValue): Block? = Block(
                v["id"].string ?: return null, v["kind"].string ?: return null, v["title"].string, v["rows"].each(Row::of), Button.of(v["add"]), v["empty"].string, v["items"].each(Figure::of),
                v["unit"].string, instantOrNull(v["from"].string), v["step"].double, v["series"].each(Series::of), v["lines"].each { it.string },
            )
        }
    }

    data class Row(val id: String, val title: String, val state: State?, val note: String?, val value: Value?, val open: Open?, val press: Button?, val menu: List<Button>) {
        companion object {
            fun of(v: JSONValue): Row? = Row(
                v["id"].string ?: return null, v["title"].string ?: return null, State.of(v["state"]), v["note"].string, Value.of(v["value"]), Open.of(v["open"]), Button.of(v["press"]),
                v["menu"].each(Button::of),
            )
        }
    }

    /** Words, or a time that is said as how long ago it was. */
    data class Value(val text: String, val at: Instant?) {
        fun says(now: Instant = Instant.now()): String = at?.let { Format.ago(it, now) } ?: text
        companion object { fun of(v: JSONValue): Value? = v["text"].string?.let { Value(it, instantOrNull(v["at"].string)) } }
    }

    data class Figure(val label: String, val value: Value) {
        companion object { fun of(v: JSONValue): Figure? = Figure(v["label"].string ?: return null, Value.of(v["value"]) ?: return null) }
    }

    /** `values`: nothing where nothing was measured. */
    data class Series(val name: String, val values: List<Double?>) {
        companion object {
            fun of(v: JSONValue): Series? {
                val values = v["values"].array ?: return null
                return if (values.any { !it.isNull && it.double == null }) null else Series(v["name"].string ?: return null, values.map { it.double })
            }
        }
    }

    /** Where a row leads. */
    sealed interface Way {
        /** Another page of the extension. */
        data class Page(val name: String) : Way
        /** Outside Servera, in the browser. */
        data class Link(val address: String) : Way
        data class To(val place: Place) : Way
    }

    data class Open(val way: Way?) {
        companion object {
            fun of(v: JSONValue): Open? = if (v.obj == null) null else Open(way(v))

            private fun way(v: JSONValue): Way? {
                v["page"].string?.let { return if (isPage(it)) Way.Page(it) else null }
                // Only how it begins counts here. A browser takes "?a=b|c", which java.net.URI does not.
                v["url"].string?.let { url -> return if (url.substringBefore("://", "").lowercase() in setOf("http", "https")) Way.Link(url) else null }
                val project = uuidOrNull(v["projectId"].string) ?: return null
                val service = uuidOrNull(v["serviceId"].string)
                val deployment = if (service == null) null else uuidOrNull(v["deploymentId"].string)
                return Way.To(Place(
                    project = project, environment = uuidOrNull(v["environmentId"].string), service = service, deployment = deployment,
                    servicePlace = if (deployment == null) ServicePlace.Overview else ServicePlace.Deployments,
                ))
            }
        }
    }

    /** Something to press. Action, block, row and seen go back as they came. */
    data class Button(
        val action: String, val block: String?, val row: String?, val label: String, val danger: Boolean,
        /** Stands for what the button said and asked: a press is refused when it is no longer that. */
        val seen: String,
        val confirm: String?,
        /** The button of its dialog. */
        val submit: String?,
        val fields: List<Field>,
    ) {
        val id: String get() = "$spot/$action"
        /** Where it stands: a row, a block, or the page itself. What came of it is said there. */
        val spot: String get() = "${block.orEmpty()}/${row.orEmpty()}"
        val asks: Boolean get() = !confirm.isNullOrEmpty() || fields.isNotEmpty()
        /** "Assign…" as the title of its dialog. */
        val name: String get() = label.removeSuffix("…")

        companion object {
            fun of(v: JSONValue): Button? {
                val given = v["fields"]
                val fields = given.each(Field::of)
                // Without one of its fields it would ask for less than it needs: then there is no button.
                if (!given.isNull && fields.size != given.array?.size) return null
                return Button(
                    v["action"].string ?: return null, v["block"].string, v["row"].string, v["label"].string ?: return null, v["danger"].bool == true, v["seen"].string ?: return null,
                    v["confirm"].string, v["submit"].string, fields,
                )
            }
        }
    }

    data class Field(
        val id: String,
        /** text, lines, number, switch or choice. */
        val kind: String,
        val label: String, val required: Boolean, val value: JSONValue,
        /** The letters it may have. */
        val max: Int?,
        val least: Double?, val most: Double?, val options: List<Option>,
    ) {
        data class Option(val value: String, val label: String)

        val isKnown: Boolean get() = kind in setOf("text", "lines", "number", "switch", "choice")

        /** What it holds when the form opens, as it is typed. */
        val typed: String get() = when (kind) {
            "number" -> value.double?.let(::plain).orEmpty()
            "switch" -> if (value.bool == true) "true" else ""
            // One that is no longer there is not chosen.
            "choice" -> value.string?.takeIf { chosen -> options.any { it.value == chosen } }.orEmpty()
            else -> value.string.orEmpty()
        }

        private fun plain(n: Double) = JSONValue.numberText(n)
        /** A number however its decimals are typed. */
        private fun number(text: String): Double? = text.trim().replace(',', '.').takeIf { digits.matches(it) }?.toDoubleOrNull()?.takeIf { it.isFinite() }

        /** What is sent for what was typed; null where nothing was. */
        fun answer(typed: String): JSONValue = when (kind) {
            "switch" -> JSONValue.Bool(typed == "true")
            "number" -> JSONValue.number(number(typed))
            else -> if (typed.isBlank()) JSONValue.Null else JSONValue.Str(typed)
        }

        /** What is wrong with it, in the server's words for it. */
        fun wants(typed: String): String? {
            if (!isKnown) return if (required) NEWER else null
            if (kind == "switch") return null
            if (typed.isBlank()) return if (required) "Required" else null
            return when (kind) {
                "number" -> {
                    val n = number(typed) ?: return "This is not a number"
                    if (least != null && n < least) "At least ${plain(least)}" else if (most != null && n > most) "At most ${plain(most)}" else null
                }
                "choice" -> null
                else -> {
                    val most = max ?: if (kind == "lines") 10_000 else 200
                    if (typed.codePointCount(0, typed.length) > most) "At most $most letters" else null
                }
            }
        }

        companion object {
            private val digits = Regex("[+-]?(\\d+\\.?\\d*|\\.\\d+)([eE][+-]?\\d+)?")
            fun of(v: JSONValue): Field? = Field(
                v["id"].string ?: return null, v["kind"].string ?: return null, v["label"].string ?: return null, v["required"].bool == true, v["value"], v["max"].int, v["least"].double, v["most"].double,
                v["options"].each { o -> o["value"].string?.let { value -> o["label"].string?.let { Option(value, it) } } },
            )
        }
    }

    /** What stands in place of something a newer server sends. */
    const val NEWER = "This needs a newer version of the app"
}

/** Those of a list that can be read. */
private fun <T : Any> JSONValue.each(read: (JSONValue) -> T?): List<T> = array.orEmpty().mapNotNull(read)
