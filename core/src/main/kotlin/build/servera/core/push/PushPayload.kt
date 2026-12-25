package build.servera.core.push

import build.servera.core.Id
import build.servera.core.Installation
import build.servera.core.Json
import build.servera.core.Time
import build.servera.core.uuidOrNull
import kotlinx.serialization.Serializable
import kotlinx.serialization.SerializationException
import java.util.Base64
import java.util.UUID

/** What a notification says, once opened: the server's phonePayload. */
@Serializable
data class PushPayload(
    val v: Int = 1, val type: String, val severity: String? = null, val title: String, val body: String, val time: Time? = null,
    val installation: Id, val project: Id? = null, val environment: Id? = null, val service: Id? = null, val node: String? = null,
    /** A question of an agent, which a tap opens. */
    val approval: Id? = null,
) {
    /** The app's link to the place the notification is about (`Destination`). */
    val link: String
        get() {
            val items = mutableListOf("installation" to "$installation")
            if (approval != null) items += "at" to "%2Fapprove%2F$approval" else {
                project?.let { items += "project" to "$it" }
                environment?.let { items += "environment" to "$it" }
                if (service != null) {
                    items += "service" to "$service"
                    if (type.startsWith("deployment.")) items += "tab" to "deployments"
                    if (type.startsWith("backup.")) items += "tab" to "backups"
                } else if (project == null && node != null) uuidOrNull(node)?.let { items += "at" to "%2Fservers%2F$it" }
                else if (project == null && type == "platform.administrators") items += "at" to "%2Fsettings%2Fadministrators"
            }
            return "servera://open?" + items.joinToString("&") { "${it.first}=${it.second}" }
        }

    /** What it is about, for putting those of one project together. */
    val thread: String get() = project?.toString() ?: "platform"

    companion object {
        /**
         * Opens a message as it arrives: `e` the sealed bytes, `i` the installation whose key opens them. Null
         * when it is not one, or the key is gone.
         */
        fun of(e: String?, i: String?, key: (UUID) -> ByteArray?): PushPayload? {
            val installation = uuidOrNull(i) ?: return null
            val sealed = try { Base64.getDecoder().decode(e ?: return null) } catch (_: IllegalArgumentException) { return null }
            val plain = PushBox.open(sealed, key(installation) ?: return null) ?: return null
            val payload = try { Json.api.decodeFromString(serializer(), plain.decodeToString()) } catch (_: SerializationException) { return null }
            // What opened must say it is for the installation whose key opened it.
            return payload.takeIf { it.installation == installation }
        }
    }
}

/** What an installation sends this phone (GET /devices/current/notifications). */
@Serializable
data class PhoneNotifications(
    val enabled: Boolean = false, val events: List<String> = emptyList(), val projects: List<Id>? = null,
    val catalog: List<Event> = emptyList(), val admin: Boolean = false,
) {
    @Serializable data class Event(val type: String, val group: String, val label: String, val severity: String = "", val description: String = "")
}
