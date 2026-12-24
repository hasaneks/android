package build.servera.core.code

/** What is wrong with a text somebody wrote: the words to read first, the rest, and its place, counted in UTF-16. */
data class Refusal(val text: String, val more: String? = null, val at: IntRange? = null)

/** How an editor finds its way in a text. */
object CodeText {
    /** Where each line begins. */
    fun starts(text: CharSequence): IntArray {
        val out = ArrayList<Int>().apply { add(0) }
        for (i in text.indices) if (text[i] == '\n') out += i + 1
        return out.toIntArray()
    }

    /** Which line a place is in, from 0. */
    fun line(starts: IntArray, at: Int): Int = starts.binarySearch(at).let { if (it >= 0) it else -it - 2 }

    /** Where a line and its column are, both counted from 1; what is beyond the end is the end. */
    fun place(text: CharSequence, line: Int, column: Int): Int {
        val starts = starts(text)
        val at = (line - 1).coerceIn(starts.indices)
        val end = if (at + 1 < starts.size) starts[at + 1] - 1 else text.length
        return (starts[at] + maxOf(column - 1, 0)).coerceAtMost(end)
    }

    /** The indent of the line a place is in, as far as that place. */
    fun indent(text: String, at: Int): String =
        text.substring(text.lastIndexOf('\n', at - 1) + 1, at).takeWhile { it == ' ' || it == '\t' }

    /** The lines of a selection moved back by up to `by` spaces, and where the selection is then. */
    fun outdent(text: String, from: Int, to: Int, by: Int): Pair<String, IntRange> {
        val start = text.lastIndexOf('\n', from - 1) + 1
        val end = text.indexOf('\n', to).takeIf { it >= 0 } ?: text.length
        val lines = text.substring(start, end).split('\n')
        val moved = lines.map { it.drop(minOf(by, it.length - it.trimStart(' ').length)) }
        val first = maxOf(start, from - (lines[0].length - moved[0].length))
        return text.replaceRange(start, end, moved.joinToString("\n")) to first..maxOf(first, to - (lines.sumOf { it.length } - moved.sumOf { it.length }))
    }

    /** Whether the one thing that happened is a new line typed over what was selected: where it stands, or null. */
    fun newLine(before: String, start: Int, end: Int, after: String): Int? =
        start.takeIf { after.length == before.length - (end - start) + 1 && after.getOrNull(start) == '\n' && after.startsWith(before.substring(0, start)) && after.endsWith(before.substring(end)) }

    /** The variables that complete what is typed before the caret, and where that begins. */
    data class Completion(val from: Int, val names: List<String>)

    private val trigger = Regex("""(?:process\.env\.|Bun\.env\.|Deno\.env\.get\(["']|os\.environ\[["']|os\.environ\.get\(["']|os\.getenv\(["']|os\.Getenv\("|getenv\(["']|\${'$'}_ENV\[["'])(\w*)$""")

    /** Names after process.env., Bun.env., Deno.env.get(", os.environ[" and the like. */
    fun complete(text: String, caret: Int, variables: List<String>): Completion? {
        if (variables.isEmpty()) return null
        val typed = trigger.find(text.substring(maxOf(0, caret - 80), caret))?.groupValues?.get(1) ?: return null
        return Completion(caret - typed.length, variables.filter { typed.isEmpty() || it.startsWith(typed, ignoreCase = true) && it != typed })
    }
}

/**
 * What is wrong stands under the line it is about, and the lines below make room for it: the text as it is
 * shown has two more letters there, the second a line of its own that is as tall as the words.
 */
class CodeNote private constructor(
    /** The end of the line it is about, before its line break. */
    val at: Int,
    private val length: Int,
) {
    fun shown(original: Int): Int = if (original <= at) original else original + 1
    fun original(shown: Int): Int = if (shown <= at) shown else (shown - 1).coerceIn(at, length)

    /** The text with the room in it: at the end of the last line there is no line break to take the place of. */
    fun room(text: CharSequence): CharSequence =
        StringBuilder().append(text, 0, at).append(NOTHING).append(NOTHING).append(text, minOf(at + 1, text.length), text.length)

    companion object {
        /** A letter without a width. */
        const val NOTHING = '\u200b'

        /** What is said without a place, or of a place that is gone, stands under the field, not in it. */
        fun of(text: String, refusal: Refusal?): CodeNote? {
            val place = refusal?.at ?: return null
            if (place.first < 0 || place.last >= text.length) return null
            return CodeNote(text.indexOf('\n', place.last + 1).let { if (it < 0) text.length else it }, text.length)
        }
    }
}
