package build.servera.app.pages.service

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.text.selection.SelectionContainer
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import build.servera.app.frame.WhileSeen
import build.servera.app.model.LocalHome
import build.servera.app.model.LocalPlace
import build.servera.app.model.ProjectModel
import build.servera.app.model.client
import build.servera.app.pages.backups.BackupSubject
import build.servera.app.pages.backups.BackupsOf
import build.servera.core.CanvasService
import build.servera.core.DeploymentStatus
import build.servera.core.Id
import build.servera.core.ServicePlace
import build.servera.core.VolumeSummary
import build.servera.core.WayBack
import build.servera.core.attempt
import build.servera.core.service.copied
import build.servera.core.words
import build.servera.design.ActionRow
import build.servera.design.Button
import build.servera.design.CancelButton
import build.servera.design.Dialog
import build.servera.design.DialogFrame
import build.servera.design.DialogSize
import build.servera.design.FormField
import build.servera.design.Groups
import build.servera.design.Inks
import build.servera.design.Kind
import build.servera.design.LocalDismiss
import build.servera.design.Page
import build.servera.design.Pane
import build.servera.design.PaneRow
import build.servera.design.PickerButton
import build.servera.design.QuestionFrame
import build.servera.design.Scale
import build.servera.design.Step
import build.servera.design.Text
import build.servera.design.WorkButton
import build.servera.design.largeType
import java.util.UUID
import kotlin.math.roundToInt
import kotlinx.coroutines.delay
import kotlinx.serialization.Serializable

/** A volume, by the word it is on: its usage, its backups, its settings. */
@Composable
fun VolumePage(project: ProjectModel, item: CanvasService, volume: VolumeSummary) = key(volume.id) {
    when (LocalPlace.current.servicePlace) {
        ServicePlace.Backups -> BackupsOf(BackupSubject(project, item, volume))
        ServicePlace.Settings -> VolumeSettings(project, item, volume)
        else -> VolumeUsageSlot(project, item, volume)
    }
}

/** Where VolumeUsage stands: how full the volume is, and since when. */
@Composable
private fun VolumeUsageSlot(project: ProjectModel, item: CanvasService, volume: VolumeSummary) = Page {}

/** A server a volume can stand on, as GET /nodes lists it. */
@Serializable
private data class VolumeServer(
    val id: Id, val name: String = "", val online: Boolean? = null, val schedulable: Boolean? = null,
    /** Reached from the internet; a server at home is not. */
    val public: Boolean? = null,
)

/** Where a volume is mounted and on which server it stands; moving it, and deleting it. */
@Composable
private fun VolumeSettings(project: ProjectModel, item: CanvasService, volume: VolumeSummary) {
    val home = LocalHome.current
    var servers by remember { mutableStateOf(emptyList<VolumeServer>()) }
    var moving by remember { mutableStateOf(false) }
    var deleting by remember { mutableStateOf(false) }
    WhileSeen { while (true) { attempt { project.client.get<List<VolumeServer>>("/nodes") }?.let { servers = it }; delay(10_000) } }
    val here = servers.firstOrNull { it.id == volume.nodeId }
    // The server moves a service with one volume only.
    val others = if (item.volumes.orEmpty().size > 1) emptyList() else servers.filter { it.id != volume.nodeId && it.online == true && it.schedulable != false }
    // A move copies the data: its deployment is on the new server already, and says each step.
    val move = item.deployment?.takeIf { it.status == DeploymentStatus.Moving }
    val running = item.deployment?.status == DeploymentStatus.Active || move != null
    val admin = home.session.administers(project)
    Page {
        Groups {
            Pane {
                PaneRow("Mounted at") { SelectionContainer { Text(volume.mountPath.orEmpty(), Step.Body, ink = Inks.FgMuted, mono = true, lines = 1, overflow = TextOverflow.MiddleEllipsis) } }
                PaneRow("Service", value = item.service.name, onClick = { home.route.openService(item.id) })
                PaneRow("Server") {
                    if (move != null) {
                        val to = servers.firstOrNull { it.id == move.nodeId }?.name ?: "another server"
                        Text("Moving to $to" + (copied(move.statusDetail)?.let { ", ${(it * 100).roundToInt()}%" } ?: "…"), Step.Body, ink = Inks.Warning, tabular = true)
                    } else Row(horizontalArrangement = Arrangement.spacedBy(16.dp), verticalAlignment = Alignment.CenterVertically) {
                        Text(here?.name ?: if (volume.nodeId == null) "None yet" else "", Step.Body, ink = Inks.FgMuted, lines = 1, modifier = Modifier.weight(1f, fill = false))
                        if (admin && others.isNotEmpty()) Button(if (volume.nodeId == null) "Choose…" else "Move…", scale = Scale.Small) { moving = true }
                    }
                }
            }
            // A database keeps its data on it: the two are deleted together, in its own Settings.
            if (admin && item.service.kind != "database") Pane {
                if (running && volume.nodeId != null) PaneRow("Delete Volume…", value = "Stop ${item.service.name} first", enabled = false, stacks = largeType)
                else ActionRow("Delete Volume…", danger = true) { deleting = true }
            }
        }
    }
    if (moving) Dialog({ moving = false }) { MoveVolumeDialog(project, item, stored = volume.nodeId != null, from = here?.name, to = others) }
    if (deleting) Dialog({ deleting = false }, DialogSize.Small) { DeleteVolumeQuestion(project, item, volume) }
}

@Serializable private class MoveTo(val nodeId: Id)
@Serializable private class Moved(val node: String = "", val deploymentId: String? = null)

/** `stored`: there is something to copy. */
@Composable
private fun MoveVolumeDialog(project: ProjectModel, item: CanvasService, stored: Boolean, from: String?, to: List<VolumeServer>) {
    val home = LocalHome.current
    val dismiss = LocalDismiss.current
    var chosen by remember { mutableStateOf<UUID?>(null) }
    val target = to.firstOrNull { it.id == chosen } ?: to.firstOrNull()
    val name = item.service.name
    DialogFrame(if (stored) "Move $name" else "Choose a Server", actions = listOf({ CancelButton() }, {
        WorkButton(if (stored) "Move" else "Choose", Kind.Primary, enabled = target != null) {
            if (target == null) return@WorkButton
            val moved: Moved = project.client.call("POST", "/services/${item.id}/move", MoveTo(target.id), project.query)
            project.loadServices()
            dismiss()
            if (moved.deploymentId == null) home.toasts.show("$name is on ${moved.node}")
        }
    })) {
        Column(verticalArrangement = Arrangement.spacedBy(16.dp)) {
            FormField(if (stored) "To" else "$name runs on") {
                PickerButton(if (stored) "To" else "Server", target?.id, to.map { it.id to if (it.public == false) "${it.name} (behind a router)" else it.name }, asField = true) { chosen = it }
            }
            val does = if (stored) "$name stops while its volume is copied and checked, then starts on ${target?.name ?: "it"}. The old copy stays on ${from ?: "its server"}." else "It starts there when it is deployed."
            Text(does + if (target?.public == false) " While ${target.name} is off, $name is down." else "", Step.Body, ink = Inks.FgMuted)
        }
    }
}

@Composable
private fun DeleteVolumeQuestion(project: ProjectModel, item: CanvasService, volume: VolumeSummary) {
    val home = LocalHome.current
    val dismiss = LocalDismiss.current
    var back by remember { mutableStateOf<WayBack>(WayBack.Unknown) }
    LaunchedEffect(Unit) { back = home.model.wayBack() }
    val name = volume.name ?: "the volume"
    val loses = if (volume.nodeId == null) "Nothing is stored on it yet." else "${item.service.name} starts without what it stored at ${volume.mountPath ?: "its path"}."
    QuestionFrame("Delete $name?", "Delete", "$loses ${back.words}", typing = if (back == WayBack.None) name else null) {
        val id = volume.id ?: return@QuestionFrame
        home.model.deleting(id) { project.client.send("DELETE", "/services/${item.id}/volumes/$id", project.query) }
        dismiss()
        home.route.settle { it.leavingService() }
        home.model.sayDeleted(id, name, back != WayBack.None, home.toasts)
        project.loadServices()
    }
}
