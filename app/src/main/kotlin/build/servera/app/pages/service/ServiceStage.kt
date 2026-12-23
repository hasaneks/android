package build.servera.app.pages.service

import androidx.compose.animation.Crossfade
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.runtime.Composable
import androidx.compose.runtime.key
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import build.servera.app.model.LocalHome
import build.servera.app.model.LocalPlace
import build.servera.app.model.ProjectModel
import build.servera.app.pages.backups.BackupsPage
import build.servera.app.pages.data.DataPage
import build.servera.app.pages.logs.ServiceLogsPage
import build.servera.app.pages.project.ChangesPill
import build.servera.app.pages.servicesettings.ServiceSettingsPage
import build.servera.app.pages.terminal.TerminalPage
import build.servera.app.pages.variables.VariablesPage
import build.servera.core.CanvasService
import build.servera.core.ServicePlace
import build.servera.design.LocalPageInsets
import build.servera.design.LocalWide
import build.servera.design.Motion
import java.util.UUID

/**
 * A service: the page of the word it is on. What waits for a deploy floats over all of them. `pushed`: a step
 * of a phone's stack of its own, without the list before it: a pane of Settings, a table.
 */
@Composable
fun ServiceStage(project: ProjectModel, item: CanvasService, pushed: Boolean = false) {
    val place = LocalPlace.current
    val wide = LocalWide.current
    val reads = LocalHome.current.session.reads(project)
    val current = if (place.servicePlace in ServicePlace.of(item, reads)) place.servicePlace else ServicePlace.Overview
    val deployment = place.deployment
    Box(Modifier.fillMaxSize()) {
        // On a phone these are steps of their own.
        if (place.terminal && wide) TerminalPage(project, item)
        else if (deployment != null && wide) key(deployment) { DeploymentPage(project, item, deployment) }
        else Crossfade(current, animationSpec = Motion.surface(), label = "service") {
            when (it) {
                ServicePlace.Overview -> if (item.service.kind == "bucket") BucketOverviewPage(project, item) else ServiceOverviewPage(project, item)
                ServicePlace.Code -> CodePage(project, item)
                ServicePlace.Data -> DataPage(project, item, pushed)
                ServicePlace.Deployments -> DeploymentsPage(project, item)
                ServicePlace.Backups -> BackupsPage(project, item)
                ServicePlace.Logs -> ServiceLogsPage(project, item)
                ServicePlace.Variables -> VariablesPage(project, item)
                ServicePlace.Settings -> if (item.service.kind == "bucket") BucketSettingsPage(project, item) else ServiceSettingsPage(project, item)
            }
        }
        ChangesPill(project, item.id, Modifier.align(Alignment.BottomCenter).padding(bottom = LocalPageInsets.current.calculateBottomPadding() + if (wide) 24.dp else 12.dp))
    }
}

/** A volume: how full it is, its backups, and its settings. */
@Composable
fun VolumeStage(project: ProjectModel, item: CanvasService, volume: UUID) {
    item.volumes?.firstOrNull { it.id == volume }?.let { VolumePage(project, item, it) }
}
