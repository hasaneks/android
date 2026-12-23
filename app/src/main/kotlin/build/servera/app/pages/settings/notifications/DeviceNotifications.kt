package build.servera.app.pages.settings.notifications

import android.content.Intent
import android.provider.Settings
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import build.servera.app.frame.WhileSeen
import build.servera.app.model.LocalHome
import build.servera.app.pages.settings.act
import build.servera.app.push.PushNotices
import build.servera.app.push.PushRegistry
import build.servera.core.Tone
import build.servera.core.attempt
import build.servera.core.push.PhoneNotifications
import build.servera.core.settings.count
import build.servera.core.settings.groups
import build.servera.design.Button
import build.servera.design.Dialog
import build.servera.design.DialogFrame
import build.servera.design.EmptyRow
import build.servera.design.Inks
import build.servera.design.LocalDismiss
import build.servera.design.MainButton
import build.servera.design.Pane
import build.servera.design.PaneRow
import build.servera.design.Scale
import build.servera.design.Size
import build.servera.design.SkeletonRows
import build.servera.design.Spinner
import build.servera.design.Step
import build.servera.design.Switch
import build.servera.design.Text
import build.servera.design.WorkButton
import kotlinx.coroutines.CancellationException

/**
 * Whether this installation's notifications come to this device (ADR 0077, 0082), and which. Each is sealed to
 * a key only this device holds; what carries it reads nothing. `alone`: nothing else is on the page.
 */
@Composable
fun DeviceNotifications(alone: Boolean) {
    val home = LocalHome.current
    val installation = home.installation
    val context = LocalContext.current
    val device = if (LocalConfiguration.current.smallestScreenWidthDp >= 600) "tablet" else "phone"
    var settings by remember { mutableStateOf<PhoneNotifications?>(null) }
    var asked by remember { mutableStateOf(false) }
    var on by remember { mutableStateOf(false) }
    var working by remember { mutableStateOf(false) }
    // The system has the last word: whether it lets Servera notify at all.
    var refused by remember { mutableStateOf(false) }
    // It was asked for and refused: allowed there, it goes on by itself.
    var wanted by remember { mutableStateOf(false) }
    var choosing by remember { mutableStateOf(false) }

    suspend fun load() {
        attempt { home.client.get<PhoneNotifications>("/devices/current/notifications") }?.let { settings = it; on = it.enabled && PushRegistry.isOn(installation.id) }
        refused = !PushNotices.allowed
        asked = true
    }
    suspend fun turn(value: Boolean) {
        working = true
        wanted = value
        refused = false
        try {
            if (!value) { PushRegistry.turnOff(installation); on = false; load(); return }
            if (!PushNotices.ask()) { refused = true; return }
            settings = PushRegistry.turnOn(installation)
            on = true
            wanted = false
        } catch (e: CancellationException) { throw e } catch (e: Exception) { wanted = false; home.toasts.fail(e) } finally { working = false }
    }
    WhileSeen(installation.id) {
        if (!asked) return@WhileSeen load()
        refused = !PushNotices.allowed
        if (wanted && !refused && !working) turn(true)
    }

    val now = settings
    // An app built without a relay has no way to be told; what is on can always be turned off.
    if (now != null && (PushRegistry.possible || on)) Pane {
        val title = "Notifications on this $device"
        if (refused && (on || wanted)) PaneRow(title, note = "Not allowed in Settings", tone = Tone.Warning, stacks = true, trail = {
            Button("Open Settings", scale = Scale.Small) { context.startActivity(Intent(Settings.ACTION_APP_NOTIFICATION_SETTINGS).putExtra(Settings.EXTRA_APP_PACKAGE, context.packageName)) }
        }) else PaneRow(title, trail = {
            Row(horizontalArrangement = Arrangement.spacedBy(12.dp), verticalAlignment = Alignment.CenterVertically) {
                if (working) Spinner()
                Switch(on || working, title, enabled = !working) { value -> home.act { turn(value) } }
            }
        })
        if (on) PaneRow("What it gets", value = now.count, onClick = { choosing = true })
    } else if (alone && asked) Pane { EmptyRow("An administrator chooses who is told") }
    else if (!asked && (alone || PushRegistry.possible)) SkeletonRows(1)

    if (choosing && now != null) Dialog({ choosing = false }) {
        DeviceEvents(device, now) { type, value ->
            home.act {
                val events = now.events - type + if (value) listOf(type) else emptyList()
                // Shown at once; the installation's answer settles it.
                settings = now.copy(events = events)
                try { settings = PushRegistry.update(installation, events) } catch (e: Exception) { settings = now; throw e }
            }
        }
    }
}

/** Every kind of event with its switch, and a test on the way they all come. */
@Composable
private fun DeviceEvents(device: String, settings: PhoneNotifications, set: (String, Boolean) -> Unit) {
    val client = LocalHome.current.client
    val dismiss = LocalDismiss.current
    DialogFrame("What this $device gets", actions = listOf(
        { WorkButton("Send a Test", done = "Sent") { client.send("POST", "/devices/current/notifications/test") } },
        { MainButton("Done", leaves = true) { dismiss() } },
    )) {
        Column(verticalArrangement = Arrangement.spacedBy(24.dp)) {
            for ((name, events) in settings.groups) Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
                Text(name, Step.Caption, FontWeight.Medium, Inks.FgSubtle, header = true)
                for (event in events) Row(Modifier.fillMaxWidth().heightIn(min = Size.Target), Arrangement.spacedBy(12.dp), Alignment.CenterVertically) {
                    Text(event.label, Step.Body, FontWeight.Medium, Inks.Fg, Modifier.weight(1f))
                    Switch(event.type in settings.events, "${event.label}. ${event.description}") { set(event.type, it) }
                }
            }
        }
    }
}
