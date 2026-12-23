package build.servera.core.search

import build.servera.core.HomePlace
import build.servera.core.Id
import build.servera.core.Json
import build.servera.core.Place
import build.servera.core.SettingsPane
import kotlinx.serialization.Serializable
import kotlinx.serialization.SerializationException
import java.util.UUID

/**
 * Something that was opened, for Search to begin with. Only ids are kept, on this phone: the names come from
 * what the person can see now, so nothing shows that was deleted or belongs to someone else.
 */
@Serializable
data class SearchVisit(
    val kind: Kind, val id: String,
    /** What a service or a volume is in. */
    val project: Id? = null,
    /** Named only when it is not the environment a project opens on. */
    val environment: Id? = null,
) {
    @Serializable enum class Kind { project, service, volume, server, pane }

    companion object {
        /** What a place opens, if it is something one goes back to. `opening` is the environment its project opens on. */
        fun of(place: Place, opening: UUID? = null): SearchVisit? {
            if (place.page != null) return null
            val project = place.project
            if (project != null) {
                val environment = place.environment.takeIf { it != opening }
                place.volume?.let { return SearchVisit(Kind.volume, it.toString(), project, environment) }
                place.service?.let { return SearchVisit(Kind.service, it.toString(), project, environment) }
                return SearchVisit(Kind.project, project.toString(), environment = environment)
            }
            return when (place.home) {
                HomePlace.Servers -> place.server?.let { SearchVisit(Kind.server, it.toString()) }
                HomePlace.Settings -> place.pane?.let { SearchVisit(Kind.pane, it.raw) }
                HomePlace.Projects -> null
            }
        }

        /** More than are shown: some of them will be gone, or be what is open. */
        private const val MOST = 24

        /** The newest first, each once. */
        fun with(visit: SearchVisit, list: List<SearchVisit>): List<SearchVisit> = (listOf(visit) + list.filter { it != visit }).take(MOST)

        fun read(text: String?): List<SearchVisit> = try { text?.let { Json.api.decodeFromString<List<SearchVisit>>(it) }.orEmpty() } catch (_: SerializationException) { emptyList() }
        fun write(list: List<SearchVisit>): String = Json.api.encodeToString(list)
    }
}
