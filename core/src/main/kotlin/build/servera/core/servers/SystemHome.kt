package build.servera.core.servers

import build.servera.core.Format
import build.servera.core.Id
import build.servera.core.Time
import kotlinx.serialization.Serializable
import java.util.UUID

// Servera itself on one of its servers (ADR 0115 in the main repository), and the names that lead to a server
// (web/src/features/nodes/home.ts).

/** Where Servera runs, as it says itself (GET /system/home). */
@Serializable
data class SystemHome(
    val nodeId: Id, val name: String,
    /** The dashboard's address, and whether it leads to the new home by now. */
    val url: String? = null, val reachable: Boolean? = null,
    /** The servers that keep what Servera had there before it moved away. */
    val copies: List<Copy>? = null,
    /** The servers it has been on, whose addresses may still be in somebody's DNS. */
    val former: List<Id>? = null,
    val address: Address? = null,
    /** The last move, or the one under way. */
    val move: HomeMove? = null,
) {
    @Serializable data class Copy(val nodeId: Id, val name: String? = null)

    /** What still leads through the server that was the home. `step`: certificate, pointed or tunnel. */
    @Serializable
    data class Address(val through: String, val step: String = "", val problem: String? = null, val throughId: Id? = null) {
        fun leadsThrough(node: ServerNode): Boolean = if (throughId != null) throughId == node.id else through == node.name

        /** In one line. */
        val note: String get() = problem?.ifEmpty { null } ?: when (step) {
            "tunnel" -> "Its tunnel is moving."
            "pointed" -> "The address leads here now. The old way closes in a few minutes."
            else -> "The address moves once its certificate is here."
        }
    }

    val moving: Boolean get() = move?.runs == true

    fun wasOn(node: UUID): Boolean = nodeId != node && former?.contains(node) == true
    fun hasCopyOn(node: UUID): Boolean = copies?.any { it.nodeId == node } == true

    /** How soon it is asked again, in seconds: closely through a move, while Servera is away too. */
    val pause: Int get() = if (moving) 2 else if (address != null) 5 else 60
}

/** A move of Servera itself. `state`: running, done, failed or cancelled. */
@Serializable
data class HomeMove(
    val attempt: String, val fromId: Id, val fromName: String, val toId: Id, val toName: String, val state: String,
    /** check, prepare, hold, switch, start, follow or done. */
    val step: String,
    val detail: String? = null, val endedAt: Time? = null, val error: String? = null,
    val expectedSeconds: Double? = null, val percent: Double? = null, val waitsFor: List<String>? = null,
) { val runs: Boolean get() = state == "running" }

/** GET /nodes/{id}/names: the DNS records that lead to a server. */
@Serializable
data class NodeNames(
    val names: List<Name> = emptyList(),
    /** Where they should lead. */
    val to: String? = null, val toName: String? = null,
    /** Those that could not be looked up. */
    val unread: List<String>? = null,
) {
    /** `kind`: dashboard, apps, domain or databases. `cloudflare`: Servera can change it itself. */
    @Serializable
    data class Name(val record: String, val kind: String = "", val type: String? = null, val value: String? = null, val cloudflare: Boolean? = null) {
        /** What it is for; a domain says so itself. */
        val purpose: String? get() = when (kind) { "dashboard" -> "The dashboard"; "apps" -> "Generated addresses"; "databases" -> "Databases from outside"; else -> null }
        val says: String get() = if (value.isNullOrEmpty()) "Behind Cloudflare: change it there" else listOfNotNull(type, value).joinToString(" ")
    }

    /** Whether Servera can point any of them there. */
    val own: Boolean get() = names.any { it.cloudflare == true }

    /** What keeps a server from being removed. What an IPv6 address leads to is not known: it is listed only. */
    private val known: Int get() = names.count { it.type != "AAAA" }

    /** "2 names still lead here" */
    val still: String? get() = if (known == 0) null else "${Format.plural(known, "name")} still ${if (known == 1) "leads" else "lead"} here"

    /** Nothing is known to lead there any more, and everything was looked up. */
    val clear: Boolean get() = known == 0 && unread.isNullOrEmpty()

    /** What stops working with the server. */
    val warning: String? get() = names.map { it.record }.distinct().ifEmpty { null }?.let { "${lead(it)} here and will stop working." }

    companion object {
        /** What may stop working with it. Null `names`: they could not be asked for. */
        fun doubt(names: NodeNames?): String? {
            val unread = (names ?: return "Could not check whether names still lead here.").unread
            return if (unread.isNullOrEmpty()) null else "Could not check whether ${lead(unread)} here."
        }

        private fun lead(records: List<String>): String {
            val who = if (records.size > 3) "${records.size} names" else if (records.size > 1) "${records.dropLast(1).joinToString(", ")} and ${records.last()}" else records.first()
            return "$who still ${if (records.size == 1) "leads" else "lead"}"
        }
    }
}
