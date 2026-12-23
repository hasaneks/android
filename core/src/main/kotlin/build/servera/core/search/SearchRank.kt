package build.servera.core.search

import java.text.Normalizer
import java.util.concurrent.ConcurrentHashMap
import kotlin.math.abs

// How well something fits what is typed, the same as the dashboard's (web/src/features/search/rank.ts). The
// order is the one people expect: the exact name, then names that start with it, then a word inside a name,
// then what else it is called, then its letters.

interface Findable {
    val name: String
    /** What else people call it. */
    val words: String
    /** Where it is, as it stands beside the name: "storefront api" finds the api of Storefront. */
    val place: String?
    /** What it is in beyond that, which is not shown. */
    val within: String
    /** The names of what it belongs to, the nearest first. The one typed in full is meant: "api logs" is not about api-gateway. */
    val of: List<String>
    /** What it is or does, as good as its name: "volume" finds the volumes, "restart" what restarts. */
    val kind: String?
    /** A place or a setting of something: its own name has to be typed, not only that of what it belongs to. */
    val part: Boolean
    /** It belongs to something that is neither open nor named, so whatever fits by itself comes first. */
    val far: Boolean
    /** Nearness, 0 to 99: decides between what fits equally well, never against what fits better. */
    val near: Double
}

object SearchRank {
    private const val EXACT = 900.0
    private const val STARTS = 800.0
    private const val WORD = 750.0
    /** A whole other word for it: "2fa" for two-step sign-in. What can be seen to fit comes before it. */
    const val CALLED = 700.0
    private const val RELATED = 600.0
    private const val INSIDE = 500.0
    private const val IN_PLACE = 400.0
    private const val BELONGS = 100.0
    private const val FAR = 200.0

    private val folded = mapOf('ı' to "i", 'ß' to "ss", 'ø' to "o", 'æ' to "ae", 'œ' to "oe", 'ð' to "d", 'þ' to "th", 'ł' to "l")

    /** Small letters without accents, words apart: "Storefront-API" and "storefront api" are one name. */
    fun fold(text: String): String = buildString {
        var gap = false
        for (point in Normalizer.normalize(text.lowercase(), Normalizer.Form.NFD).codePoints()) {
            when (Character.getType(point).toByte()) {
                Character.NON_SPACING_MARK, Character.COMBINING_SPACING_MARK, Character.ENCLOSING_MARK -> {}
                Character.LOWERCASE_LETTER, Character.UPPERCASE_LETTER, Character.TITLECASE_LETTER, Character.MODIFIER_LETTER, Character.OTHER_LETTER,
                Character.DECIMAL_DIGIT_NUMBER, Character.LETTER_NUMBER, Character.OTHER_NUMBER -> {
                    if (gap && isNotEmpty()) append(' ')
                    gap = false
                    val plain = if (Character.isBmpCodePoint(point)) folded[point.toChar()] else null
                    if (plain != null) append(plain) else appendCodePoint(point)
                }
                else -> gap = true
            }
        }
    }

    /** The words typed, folded; none when nothing that can be found was typed. */
    fun typed(query: String): List<String> = fold(query).words()
    private fun String.words() = if (isEmpty()) emptyList() else split(' ')

    /** A word of `text` begins with `q`, which may be several words. Both are folded. */
    fun hasWord(text: String, q: String): Boolean = Letters(text).hasWord(Letters(q))

    /** A folded text, with what is asked of it again and again: the same few hundred names are looked at with every letter typed. */
    private class Letters(val text: String) {
        /** With a space before it, where its first word begins too, and one after it. */
        val spaced = " $text "
        val close by lazy(LazyThreadSafetyMode.PUBLICATION) { text.replace(" ", "") }
        val words by lazy(LazyThreadSafetyMode.PUBLICATION) { text.words() }

        /** A word begins with it. */
        fun hasWord(q: Letters) = q.text.isEmpty() || spaced.contains(q.begins)
        /** It is there as whole words. */
        fun hasWhole(q: Letters) = spaced.contains(q.spaced)
        private val begins = " $text"
    }

    private val kept = ConcurrentHashMap<String, Letters>()
    private fun letters(text: String): Letters {
        kept[text]?.let { return it }
        if (kept.size > 20_000) kept.clear()
        return Letters(fold(text)).also { kept[text] = it }
    }

    // Fit

    /** One phrase against what a thing is called: 0 when it is not called that. */
    private fun score(q: Letters, name: Letters, words: Letters, kind: String?): Double = when {
        name.text == q.text || kind == q.text -> EXACT
        name.text.startsWith(q.text) -> STARTS
        name.hasWord(q) -> WORD
        // "apitoken", "two step": spaces and dashes are no reason not to find it.
        q.text.length > 3 && name.close.startsWith(q.close) -> WORD
        words.hasWhole(q) -> if (q.text in name.text) WORD else CALLED
        words.hasWord(q) -> RELATED
        q.text.length > 1 && q.text in name.text -> INSIDE
        else -> 0.0
    }

    /** Nearer first; of two just as near, the one that is typed more completely. */
    private fun nearness(q: Letters, item: Findable): Double = item.near * 0.9 + 9 * minOf(1.0, q.text.length.toDouble() / maxOf(1, letters(item.name).text.length))

    /** For the names it belongs to that are typed in full, as long as something is left that means the item itself. */
    private fun named(typed: List<Letters>, of: List<String>): Double {
        var left = typed.map { it.text }
        var sum = 0.0
        of.forEachIndexed { i, name ->
            val words = letters(name).words
            if (!left.containsAll(words)) return@forEachIndexed
            left = left.filter { it !in words }
            sum += if (i > 0) BELONGS / 2 else BELONGS
        }
        return if (left.isEmpty()) 0.0 else sum
    }

    /** How well an item fits; 0 when it does not. Every word typed has to be somewhere in it. */
    fun fit(query: String, item: Findable, near: Boolean = true): Double {
        val q = Letters(fold(query))
        if (q.text.isEmpty()) return 0.0
        val fit = fit(q, q.words.map(::Letters), item)
        return if (near || fit == 0.0) fit else fit - item.near * 0.9
    }

    private fun fit(q: Letters, typed: List<Letters>, item: Findable): Double {
        val name = letters(item.name)
        val words = letters(item.words)
        val place = item.place?.let(::letters)
        val within = letters(item.within)
        val near = nearness(q, item) - if (item.far) FAR else 0.0
        val whole = score(q, name, words, item.kind)
        var sum = 0.0
        var own = false
        for (w in typed) {
            var at = if (typed.size == 1) whole else score(w, name, words, item.kind)
            if (at > 0) own = true
            else if (place?.hasWhole(w) == true || within.hasWhole(w)) at = IN_PLACE + 50
            else if (place?.hasWord(w) == true || within.hasWord(w)) at = IN_PLACE
            if (at <= 0) return if (whole > 0) whole + near else 0.0
            sum += at
        }
        if (item.part && !own) return 0.0
        return maxOf(whole, sum / typed.size + if (typed.size > 1) named(typed, item.of) else 0.0) + near
    }

    // Guesses

    /** Its letters in order, from the beginning of a word and close together: "pg" for postgres, "sa" for storefront-api. */
    private fun byLetters(q: String, name: Letters): Boolean {
        if (q.length < 2) return false
        if (q in name.words.joinToString("") { it.take(1) }) return true
        val text = name.text
        for (start in text.indices) {
            if (text[start] != q[0] || start > 0 && text[start - 1] != ' ') continue
            var at = start
            var i = 1
            while (i < q.length) {
                at = text.indexOf(q[i], at + 1).takeIf { it >= 0 } ?: break
                i++
            }
            if (i == q.length && at - start < q.length * 3) return true
        }
        return false
    }

    /** The same but for one wrong, missing, doubled or swapped letter. */
    fun oneSlip(a: String, b: String): Boolean {
        if (abs(a.length - b.length) > 1) return false
        val same = a.commonPrefixWith(b).length
        val x = a.substring(same)
        val y = b.substring(same)
        if (x.drop(1) == y.drop(1) || x.drop(1) == y || x == y.drop(1)) return true
        return x.length > 1 && y.length > 1 && x[0] == y[1] && x[1] == y[0] && x.drop(2) == y.drop(2)
    }

    /** Every word typed is there, or begins like a word that is but for one slip: "postgers", "memroy". */
    private fun bySlip(typed: List<Letters>, item: Findable): Boolean {
        val all = listOf(letters(item.name), letters(item.words), letters(item.place.orEmpty()))
        fun slips(w: String, word: String) = (w.length - 1..w.length + 1).any { it <= word.length && oneSlip(w, word.take(it)) }
        return typed.all { w -> all.any { it.hasWord(w) } || w.text.length > 3 && all.any { text -> text.words.any { slips(w.text, it) } } }
    }

    /**
     * The items that fit, best first; equal ones keep the order they came in. Only when none does is there a
     * guess.
     */
    fun <T : Findable> rank(query: String, items: List<T>, most: Int = 50): List<T> {
        val q = Letters(fold(query))
        if (q.text.isEmpty()) return emptyList()
        val typed = q.words.map(::Letters)
        fun best(score: (T) -> Double): List<T> = items.mapNotNull { item -> score(item).takeIf { it > 0 }?.let { item to it } }.sortedByDescending { it.second }.take(most).map { it.first }
        fun guess(does: (T) -> Boolean) = best { if (does(it)) 1 + nearness(q, it) else 0.0 }
        return best { fit(q, typed, it) }.ifEmpty { guess { byLetters(q.close, letters(it.name)) } }.ifEmpty { guess { bySlip(typed, it) } }
    }
}
