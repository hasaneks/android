package build.servera.app.pages.settings.domains

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.SpanStyle
import androidx.compose.ui.text.buildAnnotatedString
import androidx.compose.ui.text.withStyle
import androidx.compose.ui.unit.dp
import build.servera.app.frame.WhileSeen
import build.servera.app.model.LocalHome
import build.servera.app.pages.settings.act
import build.servera.app.pages.settings.isPrivate
import build.servera.core.HomePlace
import build.servera.core.ProjectPlace
import build.servera.core.ServicePlace
import build.servera.core.Tone
import build.servera.core.Unread
import build.servera.core.said
import build.servera.core.settings.Cloudflare
import build.servera.core.settings.Publishing
import build.servera.core.settings.saveCloudflare
import build.servera.design.ActionRow
import build.servera.design.Dialog
import build.servera.design.DialogButton
import build.servera.design.DialogFrame
import build.servera.design.DialogSize
import build.servera.design.Field
import build.servera.design.FormField
import build.servera.design.Icons
import build.servera.design.Inks
import build.servera.design.Kind
import build.servera.design.LocalDismiss
import build.servera.design.MainButton
import build.servera.design.PaneRow
import build.servera.design.QuestionFrame
import build.servera.design.Step
import build.servera.design.Text
import build.servera.design.WorkButton
import build.servera.design.layoutWider
import kotlinx.coroutines.CancellationException

private const val FIRST = 6

/**
 * Cloudflare as one line of Domains: with an API token, Servera sets up the DNS of services' own domains there
 * (ADR 0023). The dialog connects it, or lists what it is used for. `under`: the domains publishing found with
 * the token; others, and it was replaced there.
 */
@Composable
fun CloudflareRow(under: List<Publishing.Zone>?) {
    val home = LocalHome.current
    var found by remember { mutableStateOf<Cloudflare?>(null) }
    var failure by remember { mutableStateOf<String?>(null) }
    var open by remember { mutableStateOf(false) }
    suspend fun load() {
        try { found = home.client.get("/settings/cloudflare"); failure = null }
        catch (e: CancellationException) { throw e } catch (e: Exception) { failure = Unread.why(e) }
    }
    WhileSeen(under) { load() }
    val now = found
    val error = failure ?: now?.error
    PaneRow("Cloudflare", note = error, tone = Tone.Danger, value = if (error == null) now?.value else null, onClick = { if (now == null) home.act { load() } else open = true })
    if (open && now != null) Dialog({ open = false }, if (now.connected) DialogSize.Large else DialogSize.Medium) { CloudflareDialog(now) { found = it } }
}

private enum class At { Connect, Zones, Disconnect }

@Composable
private fun CloudflareDialog(found: Cloudflare, changed: (Cloudflare) -> Unit) {
    val home = LocalHome.current
    val session = home.session
    val dismiss = LocalDismiss.current
    var at by remember { mutableStateOf(if (found.connected) At.Zones else At.Connect) }
    // Visitors come, or will come, through the account at Cloudflare: the token has to carry that too.
    val publishes = session.isPrivate || session.door == "cloudflare"
    when (at) {
        At.Connect -> TokenForm(found.connected, publishes, { if (found.connected) at = At.Zones else dismiss() }) { changed(it); at = At.Zones }
        At.Zones -> Zones(found, publishes) { at = it }
        At.Disconnect -> QuestionFrame(
            "Disconnect Cloudflare?", "Disconnect", "Servera forgets the token. The records it set up stay in Cloudflare and keep working; moving a domain back needs the token again.",
        ) {
            home.client.delete("/settings/cloudflare")
            changed(Cloudflare())
            dismiss()
        }
    }
}

@Composable
private fun TokenForm(connected: Boolean, publishes: Boolean, back: () -> Unit, took: (Cloudflare) -> Unit) {
    val client = LocalHome.current.client
    var token by remember { mutableStateOf("") }
    var failure by remember { mutableStateOf<String?>(null) }
    DialogFrame(
        if (connected) "Replace Token" else "Connect Cloudflare", if (connected) null else "Servera then sets up the DNS of your services’ domains there, each after you confirm it.",
        actions = listOf(
            { DialogButton("Cancel", leaves = !connected, onClick = back) },
            {
                WorkButton(if (connected) "Replace" else "Connect", Kind.Primary) {
                    try { took(client.saveCloudflare(token)) } catch (e: CancellationException) { throw e } catch (e: Exception) { failure = e.said }
                }
            },
        ),
    ) {
        FormField(
            "API token", hint = if (publishes) "[Create one in Cloudflare](${Publishing.newToken}): what it needs is chosen there." else "[Create one in Cloudflare](${Cloudflare.NEW_TOKEN}) with Zone Read and DNS Edit, for the domains you use here.",
            error = failure, wants = if (token.isBlank()) "Paste the token" else null,
        ) { Field("API token", token, { token = it; failure = null }, secure = true, wrong = failure != null, focusesFirst = true) }
    }
}

/** What it is used for. */
@Composable
private fun Zones(found: Cloudflare, publishes: Boolean, go: (At) -> Unit) {
    val route = LocalHome.current.route
    val dismiss = LocalDismiss.current
    var all by remember { mutableStateOf(false) }
    // One that does not arrive here comes first.
    val domains = found.domains.orEmpty().sortedBy { it.live }
    val shown = if (all || domains.size <= FIRST + 1) domains else domains.take(FIRST)
    val free = found.zones.filter { zone -> domains.none { it.zone == zone } }
    DialogFrame("Cloudflare", found.error, actions = listOf(
        { DialogButton("Disconnect…", Kind.Ghost) { go(At.Disconnect) } },
        // A token that Cloudflare does not take is what there is to do here.
        { if (found.error == null) DialogButton("Replace Token…") { go(At.Connect) } else MainButton("Replace Token…") { go(At.Connect) } },
    )) {
        Column(verticalArrangement = Arrangement.spacedBy(20.dp)) {
            if (domains.isNotEmpty()) Column(Modifier.layoutWider(20.dp).fillMaxWidth()) {
                for (d in shown) HostRow(d.hostname, d.place, d.note?.let { it to Tone.Warning }) {
                    dismiss()
                    route.go {
                        it.leavingProject().copy(
                            page = null, home = HomePlace.Projects, project = d.projectId, environment = d.environmentId, projectPlace = ProjectPlace.Services, service = d.serviceId, servicePlace = ServicePlace.Settings,
                        )
                    }
                }
                if (shown.size < domains.size) ActionRow("Show ${domains.size - shown.size} More", Icons.ChevronDown) { all = true }
            }
            if (free.isNotEmpty()) {
                val fg = Inks.Fg.color
                Text(buildAnnotatedString {
                    append(if (domains.isEmpty()) "Ready for services: " else "Also ready for services: ")
                    withStyle(SpanStyle(fg)) { append(free.take(12).joinToString(", ")) }
                    if (free.size > 12) append(" and ${free.size - 12} more")
                }, Step.Body, ink = Inks.FgMuted)
            }
            if (found.zones.isEmpty() && found.error == null)
                Text(if (publishes) "It reaches no domains, and the free name needs none." else "The token reaches no domains. Add them to it in Cloudflare, or replace it.", Step.Body, ink = Inks.FgMuted)
        }
    }
}
