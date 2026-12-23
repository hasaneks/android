package build.servera.app.pages.settings.domains

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import build.servera.app.frame.WhileSeen
import build.servera.app.model.LocalApp
import build.servera.app.model.LocalHome
import build.servera.app.model.client
import build.servera.app.pages.settings.ReadsAgain
import build.servera.app.pages.settings.isPrivate
import build.servera.core.APIClient
import build.servera.core.APIError
import build.servera.core.HomePlace
import build.servera.core.Place
import build.servera.core.SettingsPane
import build.servera.core.Tone
import build.servera.core.Unread
import build.servera.core.attempt
import build.servera.core.settings.InstallationDomains
import build.servera.core.settings.Publishing
import build.servera.design.ActionRow
import build.servera.design.Chevron
import build.servera.design.Dialog
import build.servera.design.DialogSize
import build.servera.design.EmptyRow
import build.servera.design.Kind
import build.servera.design.Loaded
import build.servera.design.NameLine
import build.servera.design.Pane
import build.servera.design.QuestionFrame
import build.servera.design.Scale
import build.servera.design.Size
import build.servera.design.SkeletonRows
import build.servera.design.Step
import build.servera.design.Text
import build.servera.design.WorkButton
import build.servera.design.asSentence
import build.servera.design.breaking
import build.servera.design.ink
import build.servera.design.pressRow
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.serialization.json.JsonElement
import java.net.URI

private sealed interface Ask {
    /** One of the two addresses was pressed. */
    data class Change(val services: Boolean) : Ask
    /** The addresses from before a move; `again` because they are in the way of a new one. */
    data class Old(val again: Boolean) : Ask
    data class Publish(val from: Publishing) : Ask
    data object Stop : Ask
}

internal fun hostOf(address: String): String? = runCatching { URI(address).host }.getOrNull()

/**
 * Where the dashboard is, the domain new services get their addresses under, and Cloudflare. A row says more
 * than its address only while something is on its way or wrong; everything there is to do is in the dialog it opens.
 */
@Composable
fun DomainsPane() {
    val home = LocalHome.current
    val app = LocalApp.current
    val session = home.session
    val client = home.client
    val here = home.installation
    var found by remember { mutableStateOf<InstallationDomains?>(null) }
    var failure by remember { mutableStateOf<String?>(null) }
    var asking by remember { mutableStateOf<Ask?>(null) }
    // Where publishing stands; null where it was not done from here.
    var publishing by remember { mutableStateOf<Publishing?>(null) }
    // An installation from before addresses could be changed here.
    var fromBefore by remember { mutableStateOf(false) }
    var following by remember { mutableStateOf(false) }

    /** The installation moved: this app goes on at its new address, once that answers here too. */
    suspend fun follow() {
        val d = found ?: return
        val old = d.previous ?: return
        val to = hostOf(d.panelUrl)
        if (following || hostOf(here.server) != old.panel || to == null || to == old.panel) return
        following = true
        try {
            APIClient(d.panelUrl, here.client().token).get<JsonElement>("/me")
            app.follow(here.id, d.panelUrl)
            app.open(Place(home = HomePlace.Settings, pane = SettingsPane.Domains), here.id)
        } finally { following = false }
    }
    // Not the page's own work: what it reads just before starts the page's watch anew.
    fun followSoon() { home.scope.launch { attempt { follow() } } }

    suspend fun loadPublishing() {
        if (!session.isPrivate && session.door != "cloudflare") { publishing = null; return }
        attempt { client.get<Publishing>("/settings/publish") }?.let { publishing = it }
    }
    suspend fun load() {
        try {
            var d: InstallationDomains = client.get("/settings/domains")
            if (asking is Ask.Change && d.move?.proven == false) d = attempt { client.call<InstallationDomains>("POST", "/settings/domains/move/check") } ?: d
            loadPublishing()
            found = d
            failure = null
            followSoon()
        } catch (e: CancellationException) { throw e } catch (e: Exception) {
            if (e is APIError && e.status == 404) {
                fromBefore = true
                val host = hostOf(here.server).orEmpty()
                found = InstallationDomains(host, session.baseDomain ?: host, here.server)
            } else if (found == null) failure = Unread.why(e)
        }
    }
    suspend fun changed(d: InstallationDomains?) { if (d == null) load() else { found = d; followSoon() } }

    // Published from here, and not answering yet; its dialog looks itself while it is open.
    val opening = publishing?.let { it.canStop && !it.open } == true && asking !is Ask.Publish
    // While its dialog is open the new names are looked for now, not when the server's own round comes.
    WhileSeen(found?.move != null, found?.previous != null, asking != null, opening) {
        if (found == null || asking != null) load()
        while (opening) { delay(5000); loadPublishing() }
        while (found?.move != null || found?.previous != null) { delay(if (found?.move != null) 5000 else 15_000); load() }
    }
    ReadsAgain { load() }

    Loaded(found, failure, { load() }, { SkeletonRows(3) }) { d ->
        // Published at its free name, the names are what they are: a domain of one's own is published instead.
        fun opens(services: Boolean): (() -> Unit)? =
            if (d.fixed || fromBefore || d.free && d.tunnel) null else { { asking = if (d.previous == null) Ask.Change(services) else Ask.Old(again = true) } }
        Pane {
            PublishRow(names = true) { asking = Ask.Publish(it) }
            // Its names lead nowhere until it is published.
            if (!session.isPrivate) {
                HostRow("Dashboard", d.panel, panelNote(d, publishing), opens(false))
                HostRow("New services", "*.${d.base}", d.moveNote(services = true), opens(true))
            }
            d.previous?.let { old -> HostRow("Old addresses", if (old.panel != d.panel) old.panel else "*.${old.base}", d.oldNote) { asking = Ask.Old(again = false) } }
            CloudflareRow(publishing?.zones)
            if (publishing?.canStop == true) ActionRow("Stop Publishing…") { asking = Ask.Stop }
        }
    }

    val changes = asking is Ask.Change || asking is Ask.Old
    Dialog(asking, { asking = null }, if (changes) DialogSize.Large else DialogSize.Medium) { ask ->
        val d = found ?: return@Dialog
        when (ask) {
            is Ask.Change -> AddressDialog(d, ask.services) { changed(it) }
            is Ask.Old -> OldAddressesDialog(d, ask.again, { changed(it) }) { follow() }
            is Ask.Publish -> PublishDialog(ask.from) { load() }
            Ask.Stop -> QuestionFrame("Stop Publishing?", "Stop Publishing", "Your apps and the dashboard open on this computer only again. What Servera made at Cloudflare is removed.") {
                client.send("POST", "/settings/publish/stop")
                session.load()
                load()
                asking = null
            }
        }
    }
}

/** What the dashboard's address says besides itself. */
private fun panelNote(d: InstallationDomains, publishing: Publishing?): Pair<String, Tone>? {
    d.moveNote(services = false)?.let { return it }
    if (publishing != null && publishing.canStop && !publishing.open) return publishing.problem?.let { it.asSentence to Tone.Warning } ?: ("Opening…" to Tone.Neutral)
    if (d.fixed) return "Set by SERVERA_PUBLIC_URL on the server" to Tone.Neutral
    return d.freeNameError?.let { "This free name could not be renewed: $it. It stays for 30 days, and Servera tries again by itself." to Tone.Danger }
}

/** One address: at the end of its row, or under its name where there is no room for both. */
@Composable
fun HostRow(title: String, address: String, note: Pair<String, Tone>? = null, action: (() -> Unit)? = null) = Row(
    Modifier.fillMaxWidth().then(if (action == null) Modifier.semantics(mergeDescendants = true) { } else Modifier.pressRow(onClick = action)).heightIn(min = Size.Row).padding(horizontal = 20.dp, vertical = 10.dp),
    Arrangement.spacedBy(16.dp), Alignment.CenterVertically,
) {
    Column(Modifier.weight(1f), Arrangement.spacedBy(2.dp)) {
        NameLine(title) { Text(address.breaking) }
        if (note != null) Text(note.first.breaking, Step.Caption, ink = note.second.ink)
    }
    // Where the others have a chevron, so that every address ends at one line.
    Box(Modifier.alpha(if (action == null) 0f else 1f)) { Chevron() }
}

/**
 * Says that nothing here is open to anyone yet, and opens it (ADR 0113): only while the installation is
 * private, the button for its administrators. `names`: says which name waits, where the addresses of the
 * installation itself would be.
 */
@Composable
fun PublishRow(names: Boolean = false, publish: (Publishing) -> Unit) {
    val home = LocalHome.current
    val session = home.session
    // Not on an installation from before it could be published from here.
    var can by remember { mutableStateOf(false) }
    if (!session.isPrivate) return
    WhileSeen(session.isAdmin) { if (session.isAdmin) attempt { home.client.get<Publishing>("/settings/publish") }?.let { can = it.canPublish } }
    val name = session.baseDomain
    EmptyRow("On this computer only", if (names && can && Publishing.waits(name)) "${name.orEmpty().breaking} opens when you publish" else null, if (!can) null else { {
        // As it is now: Cloudflare may have been connected since.
        WorkButton("Publish…", Kind.Primary, Scale.Small) { publish(home.client.get("/settings/publish")) }
    } })
}
