package build.servera.core.servers

import build.servera.core.Id
import kotlinx.serialization.Serializable

/** Everything on a server on its way to another one, or as far as that came. `state`: running, done or stopped. */
@Serializable
data class ServerEmptying(
    val toId: Id? = null, val toName: String = "", val state: String = "", val total: Int = 0, val moved: Int = 0,
    val left: List<Left>? = null, val now: String? = null, val detail: String? = null,
) {
    @Serializable data class Left(val serviceId: Id, val environmentId: Id, val name: String, val why: String? = null)

    val runs: Boolean get() = state == "running"

    val title: String get() = "Moving ${now?.ifEmpty { null } ?: "everything"} to $toName, ${minOf(total, moved + left.orEmpty().size + 1)} of $total"

    /** What stayed, each with its data there. What was moved by hand since is no longer worth a word. */
    fun stayed(volumes: List<ServerContents.Volume>): List<Pair<Left, ServerContents.Volume>> =
        left.orEmpty().mapNotNull { l -> volumes.firstOrNull { it.serviceId == l.serviceId && it.environmentId == l.environmentId }?.let { l to it } }
}

/** Everything on it was moved away: what is left to do is to remove it. */
fun ServerNode.emptied(contents: ServerContents?): ServerEmptying? =
    contents?.emptying?.takeIf { it.state == "done" && !leads && !schedulable && !builds && contents.services.isEmpty() && contents.volumes.isEmpty() }

/**
 * An emptied server can be removed: no name leads there, and visitors do not come in through it. What is not known
 * yet holds it back.
 */
fun ServerNode.canGo(names: NodeNames?, home: SystemHome?): Boolean = names != null && home != null && names.clear && home.address?.leadsThrough(this) != true
