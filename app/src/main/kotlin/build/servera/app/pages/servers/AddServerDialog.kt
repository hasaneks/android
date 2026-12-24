package build.servera.app.pages.servers

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.input.KeyboardCapitalization
import androidx.compose.ui.unit.dp
import build.servera.app.frame.WhileSeen
import build.servera.app.model.LocalHome
import build.servera.core.APIError
import build.servera.core.said
import build.servera.core.servers.ServerJoin
import build.servera.core.servers.ServerNode
import build.servera.design.CancelButton
import build.servera.design.Choice
import build.servera.design.DialogButton
import build.servera.design.DialogFrame
import build.servera.design.Field
import build.servera.design.FormField
import build.servera.design.Inks
import build.servera.design.Kind
import build.servera.design.LinkedText
import build.servera.design.LocalDismiss
import build.servera.design.LocalWide
import build.servera.design.MainButton
import build.servera.design.Step
import build.servera.design.WorkButton


private enum class Machine(val title: String, val text: String) {
    Server("Server", "In a data center, with a public address"),
    Computer("Computer", "At home or in an office, behind a router"),
    Mac("Mac", "The one you use, without a terminal"),
}

private const val MAC_APP = "https://github.com/servera-build/ios/releases/latest/download/Servera.dmg"

/**
 * Add Server: what it is and its name, then one command to run on it. The dialog sees it arrive and says so. A
 * Mac needs no command: it is added from its own app.
 */
@Composable
fun AddServerDialog() {
    val home = LocalHome.current
    val servers = ServersModel.of(home)
    val dismiss = LocalDismiss.current
    val context = LocalContext.current
    var kind by remember { mutableStateOf(Machine.Server) }
    // Until something is typed, a free name: the servers may still be on their way.
    var typed by remember { mutableStateOf<String?>(null) }
    val name = typed ?: ServerNode.nextName(servers.list.orEmpty().map { it.name })
    var wrong by remember { mutableStateOf<String?>(null) }
    var join by remember { mutableStateOf<ServerJoin?>(null) }
    // It is opened from Search too, where nothing has read them yet.
    WhileSeen(servers) { if (servers.list == null) servers.load() }

    val known = join
    if (known != null) return ServerJoinFrame(known, servers)
    // Installations nothing can join: the server refuses it as well (ADR 0086, 0099).
    val alone = when {
        home.session.door == "cloudflare" || servers.list?.any { it.tunnel == true } == true -> "This Servera is reached through a Cloudflare Tunnel, and runs on one server for now."
        home.session.door == "none" -> "This Servera is private, on this computer only. Other servers cannot join it."
        else -> null
    }
    if (alone != null) return DialogFrame("Add Server", alone, actions = listOf({ DialogButton("Close", leaves = true) { dismiss() } }))

    DialogFrame("Add Server", actions = listOf(
        { CancelButton() },
        {
            if (kind == Machine.Mac) MainButton("Share the Download") { context.share(MAC_APP) }
            else WorkButton("Add", Kind.Primary) {
                try { join = servers.add(name.trim(), kind == Machine.Computer) }
                catch (e: APIError) { wrong = if (e.status == 409) "Another server has this name" else e.said }
            }
        },
    )) {
        Column(verticalArrangement = Arrangement.spacedBy(20.dp)) {
            @Composable fun choices(modifier: Modifier) { for (k in Machine.entries) Choice(k.title, kind == k, k.text, modifier = modifier) { kind = k } }
            if (LocalWide.current) Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) { choices(Modifier.weight(1f)) }
            else Column(verticalArrangement = Arrangement.spacedBy(8.dp)) { choices(Modifier.fillMaxWidth()) }
            if (kind != Machine.Mac) FormField("Name", error = wrong, wants = if (name.isBlank()) "Enter a name" else null) {
                Field("Name", name, { typed = it; wrong = null }, wrong = wrong != null, capitals = KeyboardCapitalization.None)
            } else LinkedText("Open **Servera for Mac** on it, go to **Servers** and press **Use This Mac**.", Step.Body, Inks.FgMuted)
        }
    }
}
