package build.servera.core.data

import build.servera.core.code.Refusal
import build.servera.core.service.parts
import build.servera.core.service.upper

/** What a database says when it refuses: the words to read first, the rest, and the place in the text a person wrote. */
data class Refused(val said: Refusal, /** It only reads, and this would change something. */ val writes: Boolean = false) {
    companion object {
        private val statements = ("abort alter analyze begin binlog call checkpoint close cluster comment commit copy create deallocate declare delete desc describe discard do drop end execute explain " +
            "fetch flush grant handler help import insert install kill listen load lock merge move notify optimize prepare purge reassign refresh reindex release rename repair " +
            "replace reset restore revoke rollback savepoint security select set show shutdown start stop table truncate uninstall unlisten unlock update use vacuum values with xa").split(' ').toSet()
        private val asksToWrite = Regex("""^(.*?)(?::| ) ?turn on Allow Writes""", setOf(RegexOption.DOT_MATCHES_ALL, RegexOption.IGNORE_CASE))
        private val aside = Regex("""(LINE [0-9]+|DETAIL|HINT|CONTEXT|WHERE): *(.*)""")
        private val manual = Regex("""^You have an error in your SQL syntax; check the manual that corresponds to your \w+ server version for the right syntax to use""", RegexOption.IGNORE_CASE)

        fun of(message: String, source: String = ""): Refused {
            asksToWrite.find(message)?.let { found ->
                val said = found.groupValues[1]
                // A word no database knows is a slip of the hand, not a change.
                val word = parts("""^(\S+) cannot run read-only$""", said)?.get(1)
                if (word != null && word.lowercase() !in statements) return Refused(Refusal("There is no statement $word", at = place(word, source)))
                return Refused(Refusal(upper(said.split('\n').lastOrNull { it.isNotEmpty() } ?: said)), writes = true)
            }
            val text = ArrayList<String>()
            val more = ArrayList<String>()
            var line: String? = null
            for (part in message.split('\n')) {
                val (what, said) = aside.matchEntire(part)?.destructured ?: run { (if (more.isEmpty()) text else more) += part; null } ?: continue
                if (what.startsWith("LINE")) line = line ?: said else if (what == "DETAIL" || what == "HINT") more += said
            }
            val words = manual.replace(text.joinToString("\n"), "Syntax error")
            val at = place(words, line, source)
            // Where it stands is shown, not told.
            val told = if (at == null) words else parts("""^This is not a mongosh expression: (.*?) \([0-9]+:[0-9]+\)$""", words)?.get(1) ?: words
            return Refused(Refusal(upper(told.replace(Regex(""" \([0-9]+:[0-9]+\)$"""), "")), more.takeIf { it.isNotEmpty() }?.joinToString("\n"), at))
        }

        private fun place(message: String, line: String?, source: String): IntRange? {
            if (source.isEmpty()) return null
            // mongosh counts from the line before the text.
            parts("""\(([0-9]+):([0-9]+)\)$""", message)?.let { g ->
                val row = g[1]?.toIntOrNull()
                val column = g[2]?.toIntOrNull()
                if (row != null && column != null) {
                    val from = source.split('\n').take(maxOf(0, row - 2)).sumOf { it.length + 1 } + column
                    return if (from < source.length) from..from else null
                }
            }
            val name = parts(""""([^"]+)"""", message)?.get(1) ?: parts("""'([^']+)'""", message)?.get(1)
            if (line != null) {
                // PostgreSQL writes the line it stopped at, and shortens a long one with dots.
                val wanted = line.removePrefix("...").removeSuffix("...").removeSuffix(";").trim()
                val found = if (wanted.isEmpty()) -1 else source.indexOf(wanted)
                if (found >= 0) return name?.let { place(it, wanted) }?.let { found + it.first..found + it.last } ?: (found until found + wanted.length)
            }
            if (name == null) return null
            // MySQL says near what it stopped, or the name it does not know: 'shop.orders'.
            return place(if (" near '" in message) name.substringBefore('\n') else name.substringAfterLast('.'), source)
        }

        /** Where a word stands by itself, or else where these letters do. */
        private fun place(word: String, source: String): IntRange? {
            if (word.isEmpty()) return null
            val alone = generateSequence(source.indexOf(word, ignoreCase = true)) { source.indexOf(word, it + 1, ignoreCase = true) }.takeWhile { it >= 0 }
                .firstOrNull { !part(source.getOrNull(it - 1)) && !part(source.getOrNull(it + word.length)) }
            val at = alone ?: source.indexOf(word, ignoreCase = true)
            return if (at < 0) null else at until at + word.length
        }
        private fun part(c: Char?) = c != null && (c.isLetterOrDigit() || c == '_' || c == '$')
    }
}
