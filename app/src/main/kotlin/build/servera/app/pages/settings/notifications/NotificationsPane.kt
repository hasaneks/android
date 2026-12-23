package build.servera.app.pages.settings.notifications

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import build.servera.app.frame.WhileSeen
import build.servera.app.model.LocalHome
import build.servera.app.pages.settings.BrandLogo
import build.servera.app.pages.settings.ReadsAgain
import build.servera.app.pages.settings.UnknownPerson
import build.servera.app.pages.settings.act
import build.servera.app.pages.settings.domains.HostRow
import build.servera.app.pages.settings.lit
import build.servera.core.Format
import build.servera.core.Unread
import build.servera.core.settings.Channel
import build.servera.core.settings.ChannelScope
import build.servera.core.settings.CheckResult
import build.servera.core.settings.NotificationSettings
import build.servera.design.ActionRow
import build.servera.design.Dialog
import build.servera.design.DialogSize
import build.servera.design.DrawnCheck
import build.servera.design.EmptyRow
import build.servera.design.Groups
import build.servera.design.Icons
import build.servera.design.Inks
import build.servera.design.Loaded
import build.servera.design.MenuItem
import build.servera.design.MenuSection
import build.servera.design.NameLine
import build.servera.design.Pane
import build.servera.design.PaneRow
import build.servera.design.QuestionFrame
import build.servera.design.RowMenu
import build.servera.design.Size
import build.servera.design.SkeletonRows
import build.servera.design.Step
import build.servera.design.Text
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.delay

private const val PACE = 60_000L

private sealed interface Ask {
    data object Add : Ask
    data object Email : Ask
    data class Edit(val it: Channel) : Ask
    data class Delete(val it: Channel) : Ask
}

/** Who is told, and of what: this device first, then the installation's channels and the email server that emails go through, which are its administrators'. */
@Composable
fun NotificationsPane() {
    val home = LocalHome.current
    val session = home.session
    val client = home.client
    val admin = session.isAdmin
    var found by remember { mutableStateOf<NotificationSettings?>(null) }
    var failure by remember { mutableStateOf<String?>(null) }
    var asking by remember { mutableStateOf<Ask?>(null) }
    var fresh by remember { mutableStateOf<String?>(null) }

    suspend fun load() {
        try { found = client.get("/settings/notifications"); failure = null }
        catch (e: CancellationException) { throw e } catch (e: Exception) { failure = Unread.why(e) }
    }
    /** The dialog has gone: the row is seen to change. */
    suspend fun saved(channel: Channel) {
        found = found?.let { d -> d.copy(channels = if (d.channels.any { it.id == channel.id }) d.channels.map { if (it.id == channel.id) channel else it } else d.channels + channel) }
        load()
        fresh = channel.id
        delay(2400)
        fresh = null
    }
    WhileSeen(admin) { while (admin) { load(); delay(PACE) } }
    ReadsAgain { if (admin) load() }

    Groups {
        if (session.user == null) UnknownPerson() else DeviceNotifications(alone = !admin)
        if (admin) Loaded(found, failure, { load() }, { SkeletonRows(3) }) { d ->
            Groups {
                Pane {
                    for (channel in d.channels) key(channel.id) { ChannelRow(channel, ChannelScope.of(channel.events, d), Modifier.lit(fresh == channel.id), { load() }) { asking = it } }
                    if (d.channels.isEmpty()) EmptyRow("Nobody is told about problems")
                    ActionRow("Add Channel", Icons.Plus) { asking = Ask.Add }
                }
                Pane {
                    val mail = d.mail
                    if (mail.configured && mail.host.isNotEmpty()) HostRow("Email server", mail.host) { asking = Ask.Email } else PaneRow("Email server", value = "Not set up", onClick = { asking = Ask.Email })
                }
            }
        }
    }

    Dialog(asking, { asking = null }, if (asking is Ask.Delete) DialogSize.Small else DialogSize.Medium) { ask ->
        val d = found ?: return@Dialog
        when (ask) {
            Ask.Add -> AddChannelDialog(d, { load() }) { channel -> home.act { saved(channel) } }
            is Ask.Edit -> EditChannelDialog(ask.it, d) { channel -> home.act { saved(channel) } }
            Ask.Email -> EmailServerForm(d.mail, "Email Server", null, null, d.channels) { load() }
            is Ask.Delete -> QuestionFrame("Delete ${ask.it.name}?", "Delete", "Servera stops sending alerts there. To stop only for a while, pause it instead.") {
                client.delete("/settings/notifications/${ask.it.id}")
                asking = null
                load()
            }
        }
    }
}

/** One place that is told: its mark and name, and words only when it is paused, is told something else than problems, or could not be reached. */
@Composable
private fun ChannelRow(channel: Channel, scope: ChannelScope, modifier: Modifier, reload: suspend () -> Unit, ask: (Ask) -> Unit) {
    val home = LocalHome.current
    var testing by remember { mutableStateOf(false) }
    var delivered by remember { mutableStateOf(false) }
    val path = "/settings/notifications/${channel.id}"
    val value = when {
        testing -> "Sending…"
        !channel.enabled -> "Paused"
        else -> when (scope) { ChannelScope.Problems -> null; ChannelScope.All -> "Everything"; ChannelScope.Servers -> "Servers only"; ChannelScope.Some -> Format.plural(channel.events.size, "event") }
    }
    fun test() {
        if (testing) return
        testing = true
        home.act {
            try {
                // The list knows by then why it failed, and the row says it.
                delivered = home.client.act<CheckResult>("POST", "$path/test").error.isEmpty()
            } catch (e: CancellationException) { throw e } catch (e: Exception) { home.toasts.fail(e) } finally { testing = false }
            reload()
            delay(2400)
            delivered = false
        }
    }
    Row(modifier.fillMaxWidth().heightIn(min = Size.Row).padding(horizontal = 20.dp, vertical = 10.dp), Arrangement.spacedBy(16.dp), Alignment.CenterVertically) {
        Box(Modifier.alpha(if (channel.enabled) 1f else 0.5f)) { BrandLogo(channel.kind) }
        Column(Modifier.weight(1f).semantics(mergeDescendants = true) { }, Arrangement.spacedBy(2.dp)) {
            NameLine(channel.name, value = when {
                delivered -> { { Row(horizontalArrangement = Arrangement.spacedBy(6.dp), verticalAlignment = Alignment.CenterVertically) { DrawnCheck(14.dp, Inks.Success); Text("Delivered", Step.Body, ink = Inks.Success) } } }
                value != null -> { { Text(value, Step.Body, ink = Inks.FgMuted, tabular = true) } }
                else -> null
            })
            if (channel.enabled) channel.trouble?.let { Text(it, Step.Caption, ink = Inks.Danger) }
        }
        RowMenu("More for ${channel.name}") {
            MenuItem("Send a Test", enabled = channel.enabled && !testing) { test() }
            MenuItem("Edit…") { ask(Ask.Edit(channel)) }
            MenuItem(if (channel.enabled) "Pause" else "Resume") { home.act { home.client.send("PATCH", path, body = mapOf("enabled" to !channel.enabled)); reload() } }
            MenuSection { MenuItem("Delete…", danger = true) { ask(Ask.Delete(channel)) } }
        }
    }
}
