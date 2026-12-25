package build.servera.core.project

import build.servera.core.Id
import kotlinx.serialization.SerialName
import kotlinx.serialization.Serializable
import java.util.UUID

/** What an environment would be as a template (GET /projects/{id}/template): the values to decide about. */
@Serializable
data class TemplateDraft(val values: List<Value> = emptyList()) {
    @Serializable
    enum class Use(val label: String) {
        @SerialName("keep") Keep("Keep"), @SerialName("generate") Generate("Generate New"), @SerialName("ask") Ask("Ask Each Time")
    }

    /** A variable by its service's slug; a shared one has none. */
    @Serializable data class Place(val service: String = "", val key: String)

    /**
     * A value, and every variable that holds it. Of a secret it is not said what it is. A suggestion this app
     * does not know is to ask: that saves nothing and makes nothing up.
     */
    @Serializable
    data class Value(val places: List<Place>, val value: String? = null, val secret: Boolean = true, val suggested: Use = Use.Ask) {
        val id: String get() = places.firstOrNull()?.let { "${it.service}.${it.key}" }.orEmpty()
        val name: String get() = places.map { it.key }.distinct().joinToString(", ")
        val services: String get() = places.map { it.service.ifEmpty { "shared" } }.distinct().joinToString(", ")
        /** Under its name: whose it is, and what it is where that is no secret. */
        val note: String get() = listOf(services, if (secret) "" else value.orEmpty()).filter { it.isNotEmpty() }.joinToString(" · ")
        /** A secret is never kept, and nothing else is made anew. */
        val uses: List<Use> get() = listOf(if (secret) Use.Generate else Use.Keep, Use.Ask)

        /** What becomes of it. In another environment it may be a secret, or no longer one; and what is suggested may not fit it either. */
        fun use(chosen: Map<String, Use>): Use = chosen[id]?.takeIf { it in uses } ?: suggested.takeIf { it in uses } ?: Use.Ask
    }
}

/** Saves an environment as a template (POST /projects/{id}/template). */
@Serializable
data class SaveTemplate(val environmentId: Id, val name: String, val description: String? = null, val values: List<Value>) {
    /** Every variable is decided about by itself, so `use` is always said. */
    @Serializable data class Value(val service: String, val key: String, val use: TemplateDraft.Use)

    companion object {
        const val LONGEST_NAME = 60
        const val LONGEST_DESCRIPTION = 200

        fun of(environment: UUID, name: String, description: String, draft: TemplateDraft, chosen: Map<String, TemplateDraft.Use>) = SaveTemplate(
            environment, name.trim(), description.trim().ifEmpty { null }, draft.values.flatMap { value -> value.places.map { Value(it.service, it.key, value.use(chosen)) } },
        )
    }
}
