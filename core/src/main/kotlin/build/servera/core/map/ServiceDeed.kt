package build.servera.core.map

import build.servera.core.CanvasService
import build.servera.core.DeploymentStatus
import build.servera.core.hasSource

/** What a card's menu offers to do with its service, in the order it stands there. */
enum class ServiceDeed {
    Cancel, Wake, Run, StopRun, Deploy, Redeploy, Start, Terminal, Stop, Delete;

    fun label(item: CanvasService) = when (this) {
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
        fun of(item: CanvasService, admin: Boolean, viewer: Boolean = false, running: Boolean = false): List<ServiceDeed> {
            if (viewer) return emptyList()
            if (item.service.kind == "bucket") return if (admin) listOf(Delete) else emptyList()
            val state = item.condition
            val status = item.deployment?.status
            return buildList {
                if (item.going != null) add(Cancel) else {
                    if (state.now == "asleep") add(Wake)
                    if (!item.schedule.isNullOrEmpty() && state.serves) add(if (running) StopRun else Run)
                    if (item.deployment != null) add(if (status == DeploymentStatus.Removed) Start else Redeploy)
                    else if (item.failed != null) add(Redeploy)
                    else if (item.hasSource) add(Deploy)
                }
                // A database's own shell reaches everything in it.
                if (state.now == "online" && (item.service.kind != "database" || admin)) add(Terminal)
                if (status == DeploymentStatus.Active || status == DeploymentStatus.Crashed) add(Stop)
                if (admin) add(Delete)
            }
        }
    }
}

/** The deployment that is on its way. */
val CanvasService.going get() = next ?: deployment?.takeIf { it.inProgress }

/** When its job runs: as it is deployed, else as it is set. */
val CanvasService.schedule: String?
    get() {
        val live = deployment?.takeIf { it.status != DeploymentStatus.Removed }?.config
        return if (live != null && !live.isNull) live["deploy.cronSchedule"].string else config?.deploy?.cronSchedule
    }
