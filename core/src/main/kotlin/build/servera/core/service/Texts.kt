package build.servera.core.service

import java.util.concurrent.ConcurrentHashMap

// The few ways the words of this package take a text apart.

private val compiled = ConcurrentHashMap<String, Regex>()
private fun regex(pattern: String) = compiled.getOrPut(pattern) { Regex(pattern) }

/** The parts of a text a pattern catches; null where it does not match, and for a part that took none in it. */
internal fun parts(pattern: String, text: String): List<String?>? = regex(pattern).find(text)?.groups?.map { it?.value }
internal fun has(pattern: String, text: String): Boolean = regex(pattern).containsMatchIn(text)
internal fun String.without(pattern: String): String = regex(pattern).replace(this, "")

internal fun upper(text: String): String = text.replaceFirstChar { it.uppercase() }

/** The server's own words as a sentence. */
internal fun sentence(text: String?): String? {
    val said = upper(text.orEmpty().trim())
    return if (said.isEmpty()) null else if (said.last() in ".!?…") said else "$said."
}

/** "a", "a and b", "a, b and c". */
fun listed(names: List<String>): String = if (names.size < 2) names.joinToString("") else "${names.dropLast(1).joinToString(", ")} and ${names.last()}"
