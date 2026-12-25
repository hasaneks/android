package build.servera.core.settings

import build.servera.core.APIClient
import build.servera.core.APIError
import build.servera.core.Answer
import build.servera.core.JSONValue
import build.servera.core.service.without

private val word = Regex("""^[a-z]+(?=[\s,:]|$)""")
/** The server's words as a sentence. One that begins with an address keeps it as it is written. */
internal val String.asSaid: String get() = if (word.find(this) == null) this else replaceFirstChar { it.uppercase() }

/** A failure's text without the page it came in, short enough for a line. */
fun plainError(text: String, max: Int = 160): String {
    val page = Regex("""<(!doctype|html|head|body)\b""", RegexOption.IGNORE_CASE).find(text)?.range?.first ?: 0
    val plain = (if (page > 0) text.take(page).without("""[\s:;,-]+$""") else text)
        .replace(Regex("<[^>]*>"), " ").replace(Regex("&[a-z]+;", RegexOption.IGNORE_CASE), " ").replace(Regex("""\s+"""), " ").trim()
    return if (plain.length > max) "${plain.take(max - 1).trim()}…" else plain
}

private val unknown = Regex("""unknown field "([^"]+)"""", RegexOption.IGNORE_CASE)
/** The field an older installation does not know, and refused before it did anything. */
internal val APIError.unknownField: String? get() = unknown.takeIf { status == 400 || status == 422 }?.find(said.orEmpty())?.groupValues?.get(1)

/**
 * Saves settings that are stored whole, with the fields this version of the app does not know as they were
 * read (`kept`): what a newer installation has set there is not lost by a save from here. `body` names every
 * field the app does know, null for one that goes. One that is only told, and not taken, is refused by its
 * name, before anything is written; the save then goes without it.
 */
internal suspend fun APIClient.saveWhole(method: String, path: String, body: Map<String, JSONValue>, kept: Map<String, JSONValue>): Answer {
    val whole = JSONValue.Obj(body)
    var rest = JSONValue.Obj(kept).beyond(whole)
    while (true) {
        try {
            return ask(method, path, body = whole.over(rest).element().toString())
        } catch (e: APIError) {
            val less = rest.without(e.unknownField)
            if (less == rest) throw e
            rest = less
        }
    }
}

/** What stands here and not in `known`, down to the fields inside others. */
private fun JSONValue.Obj.beyond(known: JSONValue.Obj): JSONValue.Obj = JSONValue.Obj(buildMap {
    for ((key, value) in fields) {
        if (key !in known.fields) { put(key, value); continue }
        val inner = known.fields[key] as? JSONValue.Obj ?: continue
        (value as? JSONValue.Obj)?.beyond(inner)?.takeIf { it.fields.isNotEmpty() }?.let { put(key, it) }
    }
})

/** This, with what `rest` has besides; without what is null here. */
private fun JSONValue.Obj.over(rest: JSONValue.Obj): JSONValue.Obj = JSONValue.Obj(rest.fields - fields.keys + fields.filterValues { !it.isNull }.mapValues { (key, value) ->
    if (value is JSONValue.Obj) value.over(rest.fields[key] as? JSONValue.Obj ?: JSONValue.Obj(emptyMap())) else value
})

private fun JSONValue.Obj.without(name: String?): JSONValue.Obj =
    JSONValue.Obj((fields - name.orEmpty()).mapValues { (_, value) -> if (value is JSONValue.Obj) value.without(name) else if (value is JSONValue.Arr) JSONValue.Arr(value.items.map { (it as? JSONValue.Obj)?.without(name) ?: it }) else value })
