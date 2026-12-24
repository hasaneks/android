package build.servera.core.database

import build.servera.core.Format
import build.servera.core.Id
import build.servera.core.Time
import build.servera.core.service.listed
import build.servera.core.service.upper
import kotlinx.serialization.Serializable
import java.time.Instant

/** A copy of a Postgres on another server that follows it (ADR 0032). */
@Serializable
data class Standby(
    val state: String = "none", val lagBytes: Long = 0, val node: String? = null, val primaryNode: String? = null, val canAdd: Boolean = false, val reason: String? = null,
    val primaryLost: Boolean = false, val previous: List<Previous> = emptyList(), val standby: Named? = null, val sync: String? = null, val takeover: Takeover? = null,
) {
    /** The data on a server the database left. */
    @Serializable
    data class Previous(val name: String = "", val node: String = "", val docker: String = "") {
        val on: String get() = node.ifEmpty { "a lost server" }
    }
    @Serializable data class Named(val id: Id? = null, val name: String = "")
    @Serializable data class Voter(val nodeId: String = "", val name: String = "", val online: Boolean = false, val voting: Boolean = false, val reason: String? = null)

    /** Automatic takeover: a majority of the servers decides, and nothing acknowledged is lost. */
    @Serializable
    data class Takeover(
        val automatic: Boolean = false, val available: Boolean = false, val fresh: Boolean = false, val mode: String? = null, val reason: String? = null,
        val readAt: Time? = null, val fenced: List<String>? = null, val voters: List<Voter> = emptyList(),
    ) {
        data class Said(val text: String, val warning: Boolean)

        /** Who decides together that the database's server is lost. */
        val decides: String? get() = if (automatic && voters.isNotEmpty()) "${listed(voters.map { it.name })} decide together that the server is lost." else null

        /** What keeps it from taking over by itself, or from being turned on. Nothing when it is ready. */
        fun says(now: Instant = Instant.now()): Said? {
            if (!automatic) return if (!available && !reason.isNullOrEmpty()) Said("${upper(reason)}.", false) else null
            if (!fresh) {
                val last = readAt?.let { " for ${Format.ago(it, now).replace(" ago", "")}" }.orEmpty()
                return Said("Most of the servers that decide cannot be reached from here$last. They still decide among themselves.", true)
            }
            if (mode != "sync") return Said("Not ready: the standby has to catch up first.", true)
            val away = voters.filter { !it.voting }.map { it.name }
            if (away.isNotEmpty()) return Said("${listed(away)} cannot vote.", true)
            return fenced?.ifEmpty { null }?.let { Said("${listed(it)} stopped its copy after it was cut off or replaced.", false) }
        }
    }

    data class Said(val value: String, val busy: Boolean = false, val problem: String? = null)

    /** Beside its name in grey, and under it when something is wrong. */
    val says: Said get() {
        val on = node ?: "another server"
        return when {
            // Nothing is left to follow; what to do about that is said first on the page.
            primaryLost -> Said("On $on")
            state == "none" -> Said("None")
            state == "copying" -> Said("Copying to $on", true)
            state == "disconnected" -> Said("On $on", problem = "It is not connected, so it no longer follows the database.")
            state == "needs-copy" -> Said("On $on", problem = "It fell too far behind. Remove it and add it again: it is copied anew.")
            state == "streaming" && sync == "sync" -> Said("In sync on $on")
            else -> Said("Catching up on $on${if (lagBytes > 0) " · ${Format.bytes(lagBytes)} behind" else ""}", true)
        }
    }

    /** Whether it takes over without anybody's word. */
    val takesOverAlone: Boolean get() = takeover?.let { it.automatic && it.fresh && it.mode == "sync" } == true
}
