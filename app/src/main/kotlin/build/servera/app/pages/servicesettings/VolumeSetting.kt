package build.servera.app.pages.servicesettings

import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import build.servera.core.Format
import build.servera.core.servicesettings.SettingCheck
import build.servera.design.Button
import build.servera.design.Dialog
import build.servera.design.LocalDismiss
import build.servera.design.Scale
import kotlinx.serialization.Serializable

/** The volume a service keeps its files on, or the way to one. How full it is, its server and its removal are on its own page. */
@Composable
fun VolumeSetting() {
    val settings = LocalSettings.current
    val volumes = settings.item.volumes.orEmpty()
    var adding by remember { mutableStateOf(false) }
    if (volumes.isEmpty() && !settings.isDatabase) SettingRow(
        "Volume", hint = "A folder that outlives deployments. Files written anywhere else are lost with each.", value = if (settings.canEdit) null else "None", modifier = Modifier.anchored("volume"),
        control = if (!settings.canEdit) null else { { Button("Add…", scale = Scale.Small, modifier = Modifier.semantics { contentDescription = "Add Volume…" }) { adding = true } } },
    )
    for (volume in volumes) key(volume.id) {
        // The server it is on is known once something was deployed with it.
        val waits = settings.item.deployment != null && volume.nodeId == null
        val used = volume.usedBytes?.toDouble() ?: 0.0
        SettingRow(
            "Volume", waiting = if (waits) "Not deployed yet" else null, value = (volume.mountPath ?: volume.name.orEmpty()) + if (used > 0) " · ${Format.bytes(used)}" else "",
            modifier = Modifier.anchored(if (volume == volumes.first()) "volume" else volume.id.toString()), onClick = volume.id?.let { id -> { settings.home.route.openVolume(id) } },
        )
    }
    if (adding) Dialog({ adding = false }) { AddVolume() }
}

@Serializable private class MountAt(val mountPath: String)

@Composable
private fun AddVolume() {
    val settings = LocalSettings.current
    val dismiss = LocalDismiss.current
    var path by remember { mutableStateOf("") }
    val replicas = settings["deploy.replicas"].int ?: 1
    SettingForm("Add Volume", "A folder that outlives deployments." + if (replicas > 1) " The service then runs as 1 replica, not $replicas." else "", "Add", save = {
        settings.client.send("POST", "${settings.path}/volumes", MountAt(path.trim()), settings.project.query)
        // It is there with the next deployment.
        settings.project.loadServices()
        dismiss()
    }) {
        FormInput("Mount path", path, { path = it }, "/data", mono = true, focusesFirst = true, check = SettingCheck::mountPath, wants = "Enter a folder, like /data", patient = true)
    }
}
