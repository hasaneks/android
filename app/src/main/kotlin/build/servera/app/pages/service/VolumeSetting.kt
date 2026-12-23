package build.servera.app.pages.service

import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.onClick
import androidx.compose.ui.semantics.semantics
import build.servera.app.entrance.Field
import build.servera.app.model.LocalHome
import build.servera.app.model.ProjectModel
import build.servera.app.model.client
import build.servera.core.CanvasService
import build.servera.core.Format
import build.servera.core.Tone
import build.servera.core.service.mountProblem
import build.servera.core.service.problem
import build.servera.design.Button
import build.servera.design.CancelButton
import build.servera.design.Dialog
import build.servera.design.DialogFrame
import build.servera.design.Field
import build.servera.design.FormField
import build.servera.design.Kind
import build.servera.design.LocalDismiss
import build.servera.design.PaneRow
import build.servera.design.Scale
import build.servera.design.WorkButton
import kotlinx.serialization.Serializable

/**
 * The volume a service keeps its files on, or the way to one, as rows of its Settings. How full it is, its
 * server and its removal are on its own page. `replicas`: as many as its settings say now.
 */
@Composable
fun VolumeSetting(project: ProjectModel, item: CanvasService, replicas: Int) {
    val home = LocalHome.current
    val edits = home.session.deploys(project)
    var adding by remember { mutableStateOf(false) }
    val volumes = item.volumes.orEmpty()
    if (volumes.isEmpty() && item.service.kind != "database") {
        PaneRow("Volume", note = "A folder that outlives deployments. Files written anywhere else are lost with each.", value = if (edits) null else "None", trail = if (!edits) null else { {
            Button("Add…", scale = Scale.Small, modifier = Modifier.semantics { contentDescription = "Add Volume…" }) { adding = true }
        } })
    }
    for (volume in volumes) key(volume.id) {
        // The server it is on is known once something was deployed with it.
        val waits = item.deployment != null && volume.nodeId == null
        val used = volume.usedBytes?.toDouble() ?: 0.0
        PaneRow("Volume", note = if (waits) "Not deployed yet" else null, tone = Tone.Change, value = (volume.mountPath ?: volume.name.orEmpty()) + if (used > 0) " · ${Format.bytes(used)}" else "", onClick = volume.id?.let { id -> { home.route.openVolume(id) } })
    }
    if (adding) Dialog({ adding = false }) { AddVolume(project, item, replicas) }
}

@Serializable private class MountAt(val mountPath: String)

@Composable
private fun AddVolume(project: ProjectModel, item: CanvasService, replicas: Int) {
    val dismiss = LocalDismiss.current
    var typed by remember { mutableStateOf("") }
    var problem by remember { mutableStateOf<String?>(null) }
    val path = typed.trim()
    DialogFrame("Add Volume", "A folder that outlives deployments." + if (replicas > 1) " The service then runs as 1 replica, not $replicas." else "", actions = listOf({ CancelButton() }, {
        WorkButton("Add", Kind.Primary) {
            problem = mountProblem(path)
            if (problem != null) return@WorkButton
            project.client.send("POST", "/services/${item.id}/volumes", MountAt(path), project.query)
            // It is there with the next deployment.
            project.loadServices()
            dismiss()
        }
    })) {
        FormField("Mount path", error = problem, wants = if (path.isEmpty()) "Enter a folder, like /data" else null) {
            Field("Mount path", typed, { typed = it; problem = null }, "/data", mono = true, wrong = problem != null, focusesFirst = true)
        }
    }
}
