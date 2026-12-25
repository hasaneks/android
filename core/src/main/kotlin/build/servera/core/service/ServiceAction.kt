package build.servera.core.service

import build.servera.core.CanvasService
import build.servera.core.Canvas
import build.servera.core.Deployment
import build.servera.core.DeploymentStatus
import build.servera.core.hasSource
import java.util.UUID

/**
 * What can be done with a service now, in one order and with one set of words, for its page's ⋯ and its
 * card's menu (docs/design.md, "Actions").
 */
enum class ServiceAction {
    Cancel, Wake, Run, StopRun, Deploy, Redeploy, Start, Terminal, Stop, Delete;

    val danger: Boolean get() = this == Delete
    /** It stands beside the state as a button: what comes first where nothing can happen before it. */
    val leads: Boolean get() = this == Deploy || this == Start
    /** It stands there as a quiet one, where it only may be done. */
    val mayLead: Boolean get() = this == Wake || this == Run || this == StopRun

    fun label(item: CanvasService): String = when (this) {
        Cancel -> "Cancel Deployment"
        Wake -> "Wake Up"
        Run -> "Run Now"
        StopRun -> "Stop Run"
        Deploy -> "Deploy"
        Redeploy -> "Redeploy"
        Start -> "Start"
        Terminal -> "Terminal"
        Stop -> "Stop…"
        Delete -> if (item.service.kind == "bucket") "Delete Bucket…" else "Delete Service…"
    }

    companion object {
        /**
         * Only what the person may do. `admin`: of the project. They alone delete a service, and have a shell
         * in a database, which is its superuser's. A `viewer` only looks. `running`: a run of its schedule is
         * under way.
         */
        fun of(item: CanvasService, admin: Boolean, viewer: Boolean = false, running: Boolean = false): List<ServiceAction> {
            if (viewer) return emptyList()
            if (item.service.kind == "bucket") return if (admin) listOf(Delete) else emptyList()
            val state = item.condition
            val deployment = item.deployment
            return buildList {
                if (item.going != null) add(Cancel) else {
                    if (state.now == "asleep") add(Wake)
                    if (item.schedule != null && state.serves) add(if (running) StopRun else Run)
                    // What its first deployment failed of is mended before it, so another try is not the first thing to do.
                    if (deployment != null) add(if (deployment.status == DeploymentStatus.Removed) Start else Redeploy)
                    else if (item.failed != null) add(Redeploy)
                    else if (item.hasSource) add(Deploy)
                }
                // It opens in a running container, not in one that is idle or waits for its hour.
                if (state.now == "online" && (item.service.kind != "database" || admin)) add(Terminal)
                if (deployment?.status == DeploymentStatus.Active || deployment?.status == DeploymentStatus.Crashed) add(Stop)
                if (admin) add(Delete)
            }
        }
    }
}

/** The schedule it runs on; before its first deployment, the one it will. One that is only saved starts nothing yet. */
val CanvasService.schedule: String? get() {
    val runs = deployment?.takeIf { it.status != DeploymentStatus.Removed }?.config
    return (if (runs != null) runs["deploy.cronSchedule"].string else config?.deploy?.cronSchedule)?.ifEmpty { null }
}
/** A cron job that only sends a request (ADR 0118), by what runs: a directory deployed over it is no request. */
val CanvasService.sendsRequest: Boolean get() {
    val runs = deployment?.takeIf { it.status != DeploymentStatus.Removed }?.config
    return (if (runs != null) runs["source.type"].string else config?.source?.type) == "http" && deployment?.source?.upload.isNullOrEmpty()
}
/** A preview is a copy with the same addresses in it: what it would call by itself is somebody's real one. */
fun CanvasService.onlyByHand(preview: Boolean): Boolean = preview && sendsRequest
const val ONLY_BY_HAND = "Only with Run Now in a preview"
/** The deployment on its way. */
val CanvasService.going: Deployment? get() = next ?: deployment?.takeIf { it.inProgress }

/** Who loses a service when it is deleted: those that use it, in any environment, and whether it is in more than one of them. */
data class WhoLosesIt(val users: List<String> = emptyList(), val everywhere: Boolean = false) {
    companion object {
        /** `previews`: a pull request's environment has what its base has. */
        fun of(id: UUID, canvases: List<Canvas>, previews: Int): WhoLosesIt {
            val users = canvases.flatMap { canvas ->
                val from = canvas.connections.orEmpty().filter { it.to == id }.map { it.from }.toSet()
                // Its standby follows it, and goes with it.
                canvas.services.filter { it.id in from && it.service.standbyOf != id }.map { it.service.name }
            }
            return WhoLosesIt(users.distinct(), canvases.count { canvas -> canvas.services.any { it.id == id } } + previews > 1)
        }
    }
}
