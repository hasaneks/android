package build.servera.core.add

import okhttp3.HttpUrl.Companion.toHttpUrlOrNull

/** A request that a cron job sends (ADR 0118). */
object AddRequest {
    val methods = listOf("GET", "POST", "PUT", "PATCH", "DELETE")
    private val scheme = Regex("^https?://", RegexOption.IGNORE_CASE)
    private val named = Regex("""^https?://[^\s/]+[.:]\S+$""", RegexOption.IGNORE_CASE)
    private val other = Regex("""^(?!https?:)[^/?]*://""", RegexOption.IGNORE_CASE)
    private val inside = Regex("""^[\w.-]+\.internal(?:[:/]|$)""", RegexOption.IGNORE_CASE)
    private val whole = Regex("""^https?://[^\s/]""", RegexOption.IGNORE_CASE)

    /** Whether a text begins as an address does, so that nothing has to be guessed. */
    fun saysItself(text: String): Boolean = scheme.containsMatchIn(text.trim())

    /** A whole address, or one whose https:// was left out. The private network has no certificates. */
    fun read(text: String): String? {
        val typed = text.trim()
        if (other.containsMatchIn(typed)) return null // ftp:// and the like
        val url = if (scheme.containsMatchIn(typed)) typed else "${if (inside.containsMatchIn(typed)) "http" else "https"}://$typed"
        return url.takeIf { named.containsMatchIn(it) && isAddress(it) }
    }

    /** Whether a text is an address that can be called, as it stands. */
    fun isAddress(text: String): Boolean = whole.containsMatchIn(text) && text.none { it.isWhitespace() } && text.toHttpUrlOrNull() != null
}
