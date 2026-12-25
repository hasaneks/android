package build.servera.core.servicesettings

import build.servera.core.Deployment
import build.servera.core.Format
import build.servera.core.Id
import build.servera.core.JSONValue
import build.servera.core.service.parts
import kotlinx.serialization.Serializable

/** A server a service can run on (GET /nodes). Only an administrator of the installation is told what it has. */
@Serializable
data class ServerChoice(
    val id: Id, val name: String, val online: Boolean? = null, val schedulable: Boolean? = null, val public: Boolean? = null, val capacity: Capacity? = null,
    /** It builds for the others and takes no new services. */
    val buildServer: Boolean? = null,
) {
    @Serializable data class Capacity(val cpus: Double? = null, val memoryBytes: Double? = null, val memoryUsed: Double? = null)
    data class About(val hint: String?, val disabled: Boolean)

    val isBehindRouter: Boolean get() = public == false
    val memory: Double? get() = capacity?.memoryBytes?.takeIf { it > 0 }
    val processors: Double? get() = capacity?.cpus?.takeIf { it > 0 }

    /** What to know of it before something is moved to it. */
    fun about(admin: Boolean): About {
        if (online == false) return About("Offline", true)
        if (schedulable == false && !admin) return About("Takes no new services", true)
        val hints = listOfNotNull(
            if (isBehindRouter) "Behind a router" else null, if (schedulable != false) null else if (buildServer == true) "Build server" else "Takes no new services",
            memory?.let { "${Format.bytes(it - (capacity?.memoryUsed ?: 0.0))} of ${Format.bytes(it)} free" },
        )
        return About(hints.joinToString(" · ").ifEmpty { null }, false)
    }

    companion object {
        /** The servers of a deployment; its replicas can be spread over several. */
        fun names(deployment: Deployment?, servers: List<ServerChoice>): String {
            val ids = deployment?.replicaNodes?.ifEmpty { null } ?: listOfNotNull(deployment?.nodeId)
            return ids.distinct().mapNotNull { id -> servers.firstOrNull { it.id == id }?.name }.joinToString(", ")
        }
    }
}

/** How many instances of a function there are, with the server's own numbers where none is set (ScaleConfig.Defaults). */
fun instanceWords(scale: JSONValue): String {
    val least = scale["minInstances"].int ?: 0
    val most = maxOf(scale["maxInstances"].int?.takeIf { it > 0 } ?: 3, least)
    return if (least == most) "$most" else if (least == 0) "Up to $most" else "$least to $most"
}

private val units = mapOf("bytes" to 1.0, "KB" to 1024.0, "MB" to 1_048_576.0, "GB" to 1_073_741_824.0)

/**
 * How far a move's copy got, from its step ("Copying the data to mac: 72.1 MB of 118.0 MB", ADR 0090;
 * lib/status.ts moveProgress): 0 to 1, or null when the step says no amounts.
 */
fun moveProgress(detail: String?): Double? {
    val m = parts("""([\d.]+) (bytes|KB|MB|GB) of ([\d.]+) (bytes|KB|MB|GB)""", detail.orEmpty()) ?: return null
    val done = (m[1]!!.toDoubleOrNull() ?: return null) * units.getValue(m[2]!!)
    val all = (m[3]!!.toDoubleOrNull() ?: return null) * units.getValue(m[4]!!)
    return if (all > 0) minOf(1.0, done / all) else null
}
