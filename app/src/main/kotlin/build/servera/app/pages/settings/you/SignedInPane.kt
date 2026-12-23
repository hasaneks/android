package build.servera.app.pages.settings.you

import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import build.servera.app.model.FrameDialog
import build.servera.app.model.LocalHome
import build.servera.app.pages.project.settings.UnreadRow
import build.servera.app.pages.settings.FactsMenu
import build.servera.app.pages.settings.ListAction
import build.servera.app.pages.settings.NamedRow
import build.servera.app.pages.settings.RowLead
import build.servera.app.pages.settings.act
import build.servera.app.pages.settings.isPrivate
import build.servera.app.pages.settings.lit
import build.servera.core.Format
import build.servera.core.settings.AccountDevice
import build.servera.core.settings.AccountSecurity
import build.servera.core.settings.SignedIn
import build.servera.design.Dialog
import build.servera.design.DialogSize
import build.servera.design.EmptyRow
import build.servera.design.Icon
import build.servera.design.Icons
import build.servera.design.MenuItem
import build.servera.design.Pane
import build.servera.design.QuestionFrame

private const val FIRST = 5

/** Every browser and app signed in as you: this one first, each with its Sign Out. `noBrowsers` and `noApps`: why they are not known. */
@Composable
fun SignedInPane(security: AccountSecurity?, devices: List<AccountDevice>?, noBrowsers: String?, noApps: String?, reload: suspend () -> Unit) {
    val home = LocalHome.current
    val client = home.client
    val here = home.installation.deviceID
    var all by remember { mutableStateOf(false) }
    var leaving by remember { mutableStateOf(emptySet<String>()) }
    var connecting by remember { mutableStateOf(false) }
    var leavingOthers by remember { mutableStateOf(false) }
    var fresh by remember { mutableStateOf<String?>(null) }
    val list = remember(security, devices) { SignedIn.all(security?.sessions.orEmpty(), devices.orEmpty(), here) }
    val others = list.count { !it.current }
    val shown = if (all || list.size <= FIRST + 1) list else list.take(FIRST)

    fun end(place: SignedIn) = home.act {
        leaving = leaving + place.id
        try {
            client.delete(if (place.isApp) "/account/devices/${place.id}" else "/me/sessions/${place.id}")
            reload()
        } finally { leaving = leaving - place.id }
    }

    Pane("Where you are signed in") {
        if (noBrowsers != null) UnreadRow("Browsers", noBrowsers, reload)
        if (noApps != null) UnreadRow("Phones and Macs", noApps, reload)
        for (place in shown) key(place.id) {
            NamedRow(
                place.name, value = if (place.current) "This device" else if (place.id in leaving) "Signing out…" else place.lastSeen?.let { Format.ago(it) } ?: "Not used yet",
                modifier = Modifier.lit(fresh == place.id),
                lead = { RowLead { Icon(when (place.shape) { SignedIn.Shape.Laptop -> Icons.Laptop; SignedIn.Shape.Tablet -> Icons.Tablet; SignedIn.Shape.Phone -> Icons.Smartphone }, 20.dp) } },
            ) {
                FactsMenu("More for ${place.name}", place.facts) {
                    if (place.current) {
                        MenuItem("Sign Out Everywhere Else…", enabled = others > 0) { leavingOthers = true }
                        MenuItem("Sign Out…") { home.route.dialog = FrameDialog.SignOut }
                    } else MenuItem("Sign Out", enabled = place.id !in leaving) { end(place) }
                }
            }
        }
        if (shown.size < list.size) ListAction("Show ${list.size - shown.size} More", Icons.ChevronDown) { all = true }
        if (home.session.isPrivate) EmptyRow("A phone or a Mac can connect once this installation is published")
        else ListAction("Connect Phone or Mac", Icons.Plus) { connecting = true }
    }

    if (connecting) Dialog({ connecting = false }, DialogSize.Small) {
        val before = remember { devices.orEmpty().map { it.id }.toSet() }
        ConnectAppDialog(before) { arrived ->
            fresh = arrived.id.toString()
            connecting = false
            home.act { reload() }
        }
    }
    if (leavingOthers) Dialog({ leavingOthers = false }, DialogSize.Small) {
        QuestionFrame(
            "Sign Out Everywhere Else?", "Sign Out",
            "${Format.plural(others, "other browser or app is", "other browsers and apps are")} signed out. Agents and tokens keep working.", danger = false,
        ) {
            try {
                client.delete("/me/sessions/others")
                for (device in devices.orEmpty()) if (device.id != here) client.delete("/account/devices/${device.id}")
            } catch (e: Exception) { reload(); throw e }
            leavingOthers = false
            reload()
        }
    }
}
