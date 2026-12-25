package build.servera.core

import build.servera.core.data.DataPlace
import kotlinx.serialization.Serializable
import java.util.UUID

/**
 * A place of an installation, as the app leaves it with Android when it goes to the background: whatever ends the
 * app there, it comes back to it. Whatever is added later has to be optional: one that does not read is as good as
 * none, and the app starts at every project.
 */
@Serializable
data class KeptPlace(
    private val installation: Id, private val home: String, private val server: Id? = null, private val pane: String? = null,
    private val extension: Id? = null, private val extensionPages: List<String>? = null, private val extensionByAddress: Boolean? = null,
    private val project: Id? = null, private val environment: Id? = null, private val projectPlace: String, private val projectPane: String? = null,
    private val service: Id? = null, private val volume: Id? = null, private val servicePlace: String, private val section: String? = null, private val open: String? = null,
    private val deployment: Id? = null,
) {
    val text: String get() = Json.api.encodeToString(serializer(), this)

    /** Where the app starts on this installation; nowhere in particular when it was at another one. */
    fun on(id: UUID): Place? {
        if (id != installation) return null
        return Place(
            home = HomePlace.entries.firstOrNull { it.raw == home } ?: return null, server = server, pane = pane?.let(SettingsPane::of),
            extension = extension, extensionPages = extensionPages.orEmpty(), extensionByAddress = extensionByAddress == true, project = project, environment = environment,
            projectPlace = ProjectPlace.entries.firstOrNull { it.raw == projectPlace } ?: return null, projectPane = projectPane?.let(ProjectPane::of), service = service, volume = volume,
            servicePlace = ServicePlace.of(servicePlace) ?: return null, section = section, open = open, deployment = deployment,
        )
    }

    companion object {
        /** `names`: whether the name of what is open in a database may be kept; that of a key may be a secret. */
        fun of(installation: UUID, at: Place, names: Boolean): KeptPlace = at.kept(names).run {
            KeptPlace(
                installation, home.raw, server, pane?.raw, extension, extensionPages.ifEmpty { null }, extensionByAddress.takeIf { it }, project, environment, projectPlace.raw, projectPane?.raw,
                service, volume, servicePlace.raw, section, open, deployment,
            )
        }

        fun read(text: String?): KeptPlace? = text?.let { runCatching { Json.api.decodeFromString(serializer(), it) }.getOrNull() }
    }
}

/**
 * What of it is worth coming back to: the page, and not what was going on there. A question, a page with something
 * begun, a shell, a search and a line that was open are over when the app is.
 */
fun Place.kept(names: Boolean): Place {
    val inData = service != null && servicePlace == ServicePlace.Data
    return copy(
        page = null, terminal = false, section = section.takeIf { inData },
        open = open?.takeIf { inData && names && !it.startsWith(DataPlace.NEW_DOCUMENT) },
    ).asking(Look())
}
