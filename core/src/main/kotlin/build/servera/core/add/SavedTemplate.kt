package build.servera.core.add

import build.servera.core.Id
import kotlinx.serialization.SerialName
import kotlinx.serialization.Serializable

/** A project a workspace saved to create again (GET /workspaces/{id}/templates; the server's ADR 0124). */
@Serializable
data class SavedTemplate(val id: Id, val name: String, val description: String = "", val services: List<Service> = emptyList(), val asks: List<Ask> = emptyList()) {
    @Serializable data class Service(val name: String)

    /** A value it was saved without. `uses`: the services that use it; none for a shared variable. */
    @Serializable
    data class Ask(val id: String, val key: String, val secret: Boolean = true, @SerialName("for") val uses: List<String> = emptyList()) {
        val hint: String get() = if (uses.isEmpty()) "For every service" else "For ${uses.joinToString(", ")}"
    }

    val parts: String get() = services.joinToString(", ") { it.name }
    /** What is said of it: its own words, or what is in it. */
    val about: String get() = description.ifEmpty { parts }
    /** As one of the list of templates. */
    val listed: AddTemplate get() = AddTemplate("$id", name, about, CATEGORY, saved = this)

    /** What is sent when it is used: the server wants an answer to each, and an empty one can be set later. */
    fun answers(given: Map<String, String>): Map<String, String> = asks.associate { it.id to given[it.id].orEmpty() }

    companion object {
        const val CATEGORY = "Your Templates"

        /** Whether a value has several lines, as a key file has. */
        fun several(value: String): Boolean = value.trim().any { it == '\n' }

        /** As it was copied, with the line ends a key file has. The end of a single line is no part of a value. */
        fun lines(pasted: String): String {
            val text = pasted.replace("\r\n", "\n").replace('\r', '\n')
            return if (several(text)) text else text.replace("\n", "")
        }
    }
}
