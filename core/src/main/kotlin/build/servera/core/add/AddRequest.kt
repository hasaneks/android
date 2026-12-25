package build.servera.core.add

import okhttp3.HttpUrl.Companion.toHttpUrlOrNull

/** A request that a cron job sends (ADR 0118). */
object AddRequest {
    val methods = listOf("GET", "POST", "PUT", "PATCH", "DELETE")
    private val whole = Regex("""^https?://[^\s/]""", RegexOption.IGNORE_CASE)

    /** Whether a text is an address that can be called, as it stands. */
    fun isAddress(text: String): Boolean = whole.containsMatchIn(text) && text.none { it.isWhitespace() } && text.toHttpUrlOrNull() != null
}
