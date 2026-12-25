package build.servera.core.servers

import build.servera.core.APIClient
import build.servera.core.APIError
import build.servera.core.Id
import build.servera.core.Time
import build.servera.core.charts.after
import build.servera.core.charts.secondsUntil
import build.servera.core.settings.Identity
import kotlinx.serialization.SerialName
import kotlinx.serialization.Serializable
import java.time.Instant
import java.util.UUID

/** GET /nodes/{id}/metrics: CPU, memory and disk over a time. */
@Serializable
data class ServerMetrics(val points: List<Point> = emptyList()) {
    @Serializable
    data class Point(val ts: Time, val cpuPercent: Double = 0.0, val memoryBytes: Double = 0.0, val memoryTotal: Double = 0.0, val diskTotal: Double? = null, val diskFree: Double? = null) {
        /** As a share of the most there can be. */
        fun share(measure: ServerMeasure): Double? = when (measure) {
            ServerMeasure.CPU -> cpuPercent / 100
            ServerMeasure.Memory -> if (memoryTotal > 0) memoryBytes / memoryTotal else null
            ServerMeasure.Disk -> if (diskTotal != null && diskTotal > 0 && diskFree != null) 1 - diskFree / diskTotal else null
        }?.takeIf { it.isFinite() }?.coerceIn(0.0, 1.0)
    }

    /** A measure over its range, as it is drawn. */
    class Line(val times: List<Instant>, val values: List<Double?>, val step: Double, val span: ClosedRange<Instant>)

    /** `whole`: the most there is of it, in its own unit. */
    fun line(measure: ServerMeasure, whole: Double, hours: Int, to: Instant): Line {
        val from = to.minusSeconds(hours * 3600L)
        val known = points.mapNotNull { p -> p.share(measure)?.let { p.ts to it * whole } }
        // How far apart they are, most of the time.
        val gaps = known.zipWithNext { a, b -> a.first.secondsUntil(b.first) }.sorted()
        val step = if (gaps.isEmpty()) 60.0 else gaps[gaps.size / 2]
        val times = ArrayList<Instant>()
        val values = ArrayList<Double?>()
        for ((at, value) in known) {
            // An empty one wherever nothing was measured for longer than usual.
            times.lastOrNull()?.let { if (it.secondsUntil(at) > step * 2.5) { times += it.after(step); values += null } }
            times += at; values += value
        }
        // A measurement stands for the time around it, so a line that has something of its first and last moments reaches both edges.
        val first = known.firstOrNull()?.first
        val last = known.lastOrNull()?.first
        val span = if (known.size < 2 || first == null || last == null) from..to
        else (if (from.secondsUntil(first) < step * 2) first else from)..(if (last.secondsUntil(to) < step * 2.5) last else to)
        return Line(times, values, step, span)
    }
}

/** The command that makes a machine a server, shown once. */
@Serializable
class ServerJoin(val joinCommand: String, val node: Node) {
    @Serializable class Node(val id: Id, val name: String, @SerialName("public") val isPublic: Boolean? = null)
}

/** POST /nodes/{id}/drain: what moved, and what stays with its data. */
@Serializable
data class ServerMoved(val moved: List<String> = emptyList(), val needsVolumeMove: List<String> = emptyList())

/** GET /system/upgrade, as far as servers are asked about. */
@Serializable
data class ServersUpgrade(val available: Boolean? = null, val nodesRunning: Boolean? = null, val nodesCurrent: String? = null)

/** What is asked of the servers of an installation, and done with them. */
class ServerCalls(private val client: APIClient) {
    suspend fun list(): List<ServerNode> = client.get("/nodes")
    suspend fun upgrade(): ServersUpgrade = client.get("/system/upgrade")
    suspend fun contents(id: UUID): ServerContents = client.get("/nodes/$id/services")
    suspend fun metrics(id: UUID, hours: Int): ServerMetrics = client.get("/nodes/$id/metrics", mapOf("since" to "${hours}h"))

    suspend fun take(id: UUID, new: Boolean) = client.send("PATCH", "/nodes/$id", body = mapOf("schedulable" to new))
    /** Makes it a build server, or an ordinary one again. */
    suspend fun build(id: UUID, on: Boolean) = client.send("PATCH", "/nodes/$id", body = mapOf("buildServer" to on))
    /** Everything that can move by itself goes to the other servers, and nothing new comes here. */
    suspend fun moveAway(id: UUID): ServerMoved = client.act("POST", "/nodes/$id/drain")
    @Serializable private class Taker(val toId: Id)
    /** Everything on it goes to another one, its data with it. One of before that answers 404. */
    suspend fun empty(id: UUID, to: UUID) = client.send("POST", "/nodes/$id/empty", Taker(to))
    /** What is moving still arrives; nothing further begins. */
    suspend fun stopEmptying(id: UUID) = client.delete("/nodes/$id/empty")
    /** `address`: where an installation without a public address of its own finds the server. */
    suspend fun add(name: String, behindRouter: Boolean, address: String? = null): ServerJoin {
        @Serializable class New(val name: String, val noPublicAddress: Boolean, val address: String? = null)
        return client.call("POST", "/nodes", New(name, behindRouter, address))
    }
    /** A new command to join with; the one before it stops working. */
    suspend fun newCommand(id: UUID): ServerJoin = client.act("POST", "/nodes/$id/token")
    suspend fun remove(id: UUID) = client.delete("/nodes/$id")

    /** Where Servera itself runs. One of before it could move answers 404. */
    suspend fun home(): SystemHome = client.get("/system/home")
    @Serializable private class Target(val nodeId: Id)
    @Serializable private class Move(val nodeId: Id, val password: String, val code: String)
    /** What keeps Servera from moving there, asked before the question. */
    suspend fun checkHome(to: UUID): HomeCheck = client.call("POST", "/system/home/check", Target(to))
    suspend fun moveHome(to: UUID, identity: Identity): HomeMove = client.call("POST", "/system/home/move", identity.trimmed.let { Move(to, it.password, it.code) })
    suspend fun cancelHomeMove() = client.send("POST", "/system/home/move/cancel")
    /** What Servera had on a server before it moved away from there. */
    suspend fun deleteHomeCopy(id: UUID) = client.delete("/nodes/$id/home-copy")
    suspend fun names(id: UUID): NodeNames = client.get("/nodes/$id/names")
    /** Has Servera change the records it can change itself. */
    suspend fun pointNames(id: UUID): NodeNames = client.act("POST", "/nodes/$id/names/point")

    @Serializable private class Outcome(val node: String = "", val bytes: Double? = null, val error: String? = null)

    /** Removes at once what Servera removes by itself in time: old images, and volumes nobody can put back. Says how much that was. */
    suspend fun freeSpace(name: String): Double {
        var freed = 0.0
        for (what in listOf("volume-gc", "image-gc")) for (outcome in client.act<List<Outcome>?>("POST", "/system/$what").orEmpty()) {
            if (outcome.node != name) continue
            if (!outcome.error.isNullOrEmpty()) throw APIError(0, outcome.error)
            freed += outcome.bytes ?: 0.0
        }
        return freed
    }
}
