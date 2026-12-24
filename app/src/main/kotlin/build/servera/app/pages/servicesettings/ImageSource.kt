package build.servera.app.pages.servicesettings

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.selection.toggleable
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.Stable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import build.servera.core.DeploymentStatus
import build.servera.core.Format
import build.servera.core.JSONValue
import build.servera.core.SettingsPane
import build.servera.core.attempt
import build.servera.core.said
import build.servera.core.servicesettings.ImageName
import build.servera.core.servicesettings.ImageUpdate
import build.servera.core.servicesettings.Registries
import build.servera.core.servicesettings.SettingCheck
import build.servera.core.servicesettings.UpdateWindow
import build.servera.core.words
import build.servera.design.Clipboard
import build.servera.design.Confirm
import build.servera.design.Dialog
import build.servera.design.FieldRow
import build.servera.design.FormField
import build.servera.design.Inks
import build.servera.design.LocalDismiss
import build.servera.design.Medium
import build.servera.design.MenuItem
import build.servera.design.MenuSection
import build.servera.design.Pane
import build.servera.design.PickerButton
import build.servera.design.Scale
import build.servera.design.ServiceIcon
import build.servera.design.Step
import build.servera.design.Text
import build.servera.design.WorkButton
import kotlinx.coroutines.CancellationException

/** A service made from an image: which one, what pulls it, and how it stays up to date. */
@Composable
fun ImageSource() {
    val settings = LocalSettings.current
    val context = LocalContext.current
    var asking by remember { mutableStateOf<SourceQuestion?>(null) }
    var registries by remember { mutableStateOf(Registries()) }
    val newer = remember(settings) { NewerImage(settings) }
    val running = newer.running
    val image = settings["source.image"].string.orEmpty()
    LaunchedEffect(settings.item.deployment?.id) { newer.load() }
    LaunchedEffect(settings) {
        val workspace = settings.home.session.workspace?.id ?: return@LaunchedEffect
        registries = attempt { settings.client.get<Registries>("/workspaces/$workspace/registries") } ?: Registries()
    }
    val credential = remember(registries, image) { registries.credential(image) }
    Pane {
        TextSetting("source.image", prompt = "ghcr.io/owner/app:latest", check = { if (it.isEmpty()) "It needs an image to run." else SettingCheck.image(it) }, mono = true,
            mark = { ServiceIcon("app", null, null, "image", null, image, 18.dp) }, menu = {
                if (running != null) MenuItem("Copy Digest") { Clipboard.copy(context, running) }
                MenuItem("Use a Repository Instead…") { asking = SourceQuestion.Repository }
                MenuSection { MenuItem("Disconnect…", danger = true) { asking = SourceQuestion.Disconnect } }
            }, read = { ImageName.read(it) ?: it })
        ImageUpdateSetting(newer)
        AutoUpdateSetting()
        // A public image needs none; a private one without them says so in the deployment that fails (ADR 0050).
        if (credential != null) SettingRow("Credentials", value = "${credential.username} at ${credential.registry}", modifier = Modifier.anchored("credentials"), onClick = { settings.home.route.openSettings(SettingsPane.Sources) })
    }
    SourceDialogs(asking, "the image") { asking = null }
}

/** Whether the tag of an image has a newer one than the one that runs. */
@Stable
class NewerImage(private val settings: ServiceSettings) {
    var update by mutableStateOf<ImageUpdate?>(null)
        private set

    /** The digest of the image that runs, for whoever compares it. */
    val running: String? get() {
        val deployment = settings.item.deployment?.takeIf { it.status == DeploymentStatus.Active } ?: return null
        return listOf(deployment.source?.digest, update?.currentDigest).firstOrNull { !it.isNullOrEmpty() }
    }

    /** What is looked at before a database starts on another image (ADR 0027); of MongoDB nothing is. */
    val dataCheck: String get() = if (settings.item.service.template == "mongo") "" else "The data is checked first: an image that cannot open it is refused, and the database keeps running."

    suspend fun load() {
        val list = attempt { settings.client.get<List<ImageUpdate>>("/projects/${settings.project.id}/image-updates", settings.query) } ?: return
        update = list.firstOrNull { it.serviceId == settings.service }
    }

    suspend fun apply() {
        settings.client.post("${settings.path}/image-update", settings.query)
        settings.home.toasts.show("Deploying the newest image of ${settings.name}")
        settings.project.loadServices()
        load()
    }
}

/** The tag has a newer image: Update deploys it. A database restarts on it after the checks of ADR 0027, so it asks first. */
@Composable
fun ImageUpdateSetting(newer: NewerImage) {
    val settings = LocalSettings.current
    val update = newer.update ?: return
    var asking by remember { mutableStateOf(false) }
    var problem by remember { mutableStateOf<String?>(null) }
    // When the window takes it by itself.
    val next = UpdateWindow.of(settings["source.autoUpdate"])?.next()?.let { if (it == "now") "within minutes" else "on $it" }
    val hint = listOfNotNull(update.foundAt?.let { "Found ${Format.ago(it)}." }, next?.let { "It is deployed by itself $it." }).joinToString(" ")
    SettingRow("Newer image", hint = hint.ifEmpty { null }, problem = problem, value = update.change, modifier = Modifier.anchored("update"), control = if (!settings.canEdit) null else { {
        WorkButton("Update", scale = Scale.Small) {
            if (settings.isDatabase) asking = true
            else try { newer.apply(); problem = null } catch (e: CancellationException) { throw e } catch (e: Exception) { problem = e.said }
        }
    } })
    if (asking) Confirm(
        "Update ${settings.name}?", "Update", { asking = false },
        "It restarts on the newest ${update.image} (${update.change}), usually within seconds. ${newer.dataCheck}".trim(), danger = false, perform = newer::apply,
    )
}

/**
 * Update automatically: a newer image of the tag is taken by itself inside a window. It is the server's own
 * setting, so it applies when it is saved and never waits for a deploy.
 */
@Composable
fun AutoUpdateSetting() {
    val settings = LocalSettings.current
    var open by remember { mutableStateOf(false) }
    val window = UpdateWindow.of(settings["source.autoUpdate"])
    SwitchControlRow("Update automatically", window != null, "Deploys a newer image of the tag by itself.", modifier = Modifier.anchored("source.autoUpdate")) {
        settings.save("source.autoUpdate", if (it) UpdateWindow().value else JSONValue.Null)
    }
    if (window == null) return
    SettingRow("Update window", value = window.words, onClick = if (settings.canEdit) { { open = true } } else null)
    if (open) Dialog({ open = false }) { UpdateWindowDialog(window) }
}

@Composable
private fun UpdateWindowDialog(now: UpdateWindow) {
    val settings = LocalSettings.current
    val dismiss = LocalDismiss.current
    var window by remember { mutableStateOf(now) }
    val hours = remember { (0..23).map { it to "${UpdateWindow.hour(it)} UTC" } }
    SettingForm("Update Window", "A newer image is deployed in this window, once. If that fails, the service keeps the image it has.", save = {
        settings.save("source.autoUpdate", window.value)
        dismiss()
    }) {
        Row(Modifier.fillMaxWidth(), Arrangement.SpaceBetween) {
            for (day in UpdateWindow.all) {
                val on = window.days.isEmpty() || day.number in window.days
                // The last day cannot go: none would mean all of them again.
                Box(
                    Modifier.size(40.dp).clip(CircleShape).background((if (on) Inks.Accent else Inks.Surface2).color)
                        .toggleable(on, enabled = window.days != listOf(day.number), role = Role.Checkbox) { window = window.toggled(day.number) }.semantics { contentDescription = day.name },
                    Alignment.Center,
                ) { Text(day.letter, Step.Body, Medium, if (on) Inks.AccentFg else Inks.FgMuted) }
            }
        }
        Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
            FieldRow(fields = arrayOf(
                { FormField("From", modifier = it) { PickerButton("From", window.start, hours, asField = true) { h -> window = window.copy(start = h) } } },
                { FormField("To", modifier = it) { PickerButton("To", window.end, hours, asField = true) { h -> window = window.copy(end = h) } } },
            ))
            window.note()?.let { Text(it, Step.Caption, ink = Inks.FgMuted) }
        }
    }
}
