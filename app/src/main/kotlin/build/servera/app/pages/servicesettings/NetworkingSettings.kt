package build.servera.app.pages.servicesettings

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.RowScope
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import build.servera.app.frame.browse
import build.servera.app.model.LocalHome
import build.servera.app.pages.project.settings.UnreadRow
import build.servera.app.pages.service.does
import build.servera.core.APIError
import build.servera.core.DeploymentStatus
import build.servera.core.Format
import build.servera.core.JSONValue
import build.servera.core.Tone
import build.servera.core.attempt
import build.servera.core.said
import build.servera.core.servicesettings.ServiceDomain
import build.servera.core.servicesettings.ServicePort
import build.servera.core.servicesettings.SettingCheck
import build.servera.design.ActionRow
import build.servera.design.Button
import build.servera.design.Clipboard
import build.servera.design.Dialog
import build.servera.design.Dot
import build.servera.design.EmptyRow
import build.servera.design.FieldRow
import build.servera.design.FormField
import build.servera.design.HostName
import build.servera.design.Icon
import build.servera.design.Icons
import build.servera.design.Inks
import build.servera.design.LocalDismiss
import build.servera.design.LocalWide
import build.servera.design.Medium
import build.servera.design.MenuButton
import build.servera.design.MenuItem
import build.servera.design.MenuSection
import build.servera.design.Pane
import build.servera.design.PickerButton
import build.servera.design.QuestionFrame
import build.servera.design.RowMenu
import build.servera.design.Scale
import build.servera.design.Size
import build.servera.design.SkeletonRows
import build.servera.design.Step
import build.servera.design.Text
import build.servera.design.breaking
import build.servera.design.dot
import build.servera.design.ink
import build.servera.design.largeType
import build.servera.design.type
import java.util.UUID
import kotlinx.coroutines.flow.drop
import kotlinx.serialization.Serializable

@Serializable private data class KnownPort(val port: Int? = null)

/** Where an app is reached: from the internet, and by the other services of its environment. */
@Composable
fun NetworkingSettings() {
    val settings = LocalSettings.current
    val addresses = remember(settings) { ServiceAddresses(settings) }
    // The port Servera asks it on, while none is set.
    var port by remember { mutableStateOf<Int?>(null) }
    LaunchedEffect(addresses) { addresses.load() }
    LaunchedEffect(settings) {
        if (settings.canEdit) port = attempt { settings.client.get<KnownPort>("${settings.path}/variables", settings.query) }?.port?.takeIf { it > 0 }
    }
    CompositionLocalProvider(LocalAddresses provides addresses) {
        Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
            Addresses()
            Pane {
                PrivateAddress()
                NumberSetting("networking.port", SettingCheck.whole(1..65535), "The port the app listens on. Automatic gives it a PORT variable to use.", port?.let { "Automatic, $it" } ?: "Automatic")
            }
        }
    }
}

/** Where the other services of its environment reach it. */
@Composable
fun PrivateAddress() {
    val settings = LocalSettings.current
    val slug = settings.item.service.slug ?: settings.name
    // Its name is one of them; others come with a compose file or a configuration file.
    val others = settings["networking.aliases"].array.orEmpty().mapNotNull { it.string }.filter { it.isNotEmpty() && it != slug }
    Box(Modifier.anchored("private")) {
        AddressRow(
            "Private address", "$slug.servera.internal", "The other services in ${settings.project.environment?.name ?: "its environment"} reach it here, and nothing outside does. “$slug” is enough too.",
            if (others.isEmpty()) null else "Also ${others.joinToString(", ")}",
        )
    }
}

private sealed interface Asked {
    data object Domain : Asked
    data object Port : Asked
    data class Details(val id: UUID) : Asked
    data class Limit(val domain: ServiceDomain) : Asked
    data class Proxy(val domain: ServiceDomain) : Asked
    data class Back(val domain: ServiceDomain) : Asked
    data class Remove(val domain: ServiceDomain) : Asked
    data class Close(val port: ServicePort) : Asked
}

/** So many of those that are well show at first; those that need a hand always do. */
private const val FIRST = 8

/** The public addresses of an app: its domains, then the ports it has on the internet. */
@Composable
private fun Addresses() {
    val settings = LocalSettings.current
    val addresses = LocalAddresses.current
    var asked by remember { mutableStateOf<Asked?>(null) }
    var all by remember { mutableStateOf(false) }
    if (!addresses.isRead) return SkeletonRows(minOf(settings.item.domains?.size ?: 0, FIRST) + 1)
    val names = addresses.domains.orEmpty()
    val ports = addresses.ports.orEmpty()
    val quiet = names.filter { !it.isOff && it.state != "unchecked" }
    val folded = if (all || quiet.size <= FIRST + 2) emptySet() else quiet.drop(FIRST).map { it.id }.toSet()
    val failures = listOfNotNull(addresses.domainsFailure?.let { "Domains" to it }, addresses.portsFailure?.let { "TCP proxies" to it })
    Pane {
        for (domain in names) if (domain.id !in folded) key(domain.id) { DomainRow(domain) { asked = it } }
        if (folded.isNotEmpty()) ActionRow("Show ${folded.size} More") { all = true }
        for (port in ports) key(port.id) { PortRow(port) { asked = Asked.Close(port) } }
        for ((title, failure) in failures) UnreadRow(title, failure) { addresses.load() }
        if (names.isEmpty() && ports.isEmpty() && failures.isEmpty()) EmptyRow("Not reachable from the internet")
        if (names.isNotEmpty()) PublishSlot { addresses.loadDomains(); settings.project.loadServices() }
        if (settings.canEdit && failures.size < 2) AddAddress { asked = it }
    }
    Dialog(asked, { asked = null }) {
        when (it) {
            Asked.Domain -> AddDomain()
            Asked.Port -> AddPort()
            is Asked.Details -> DomainDetails(it.id)
            is Asked.Limit -> RateLimitDialog(it.domain)
            is Asked.Proxy -> ProxyQuestion(it.domain)
            is Asked.Back -> MoveBack(it.domain)
            is Asked.Remove -> RemoveAddress(it.domain.id, it.domain.shown, "/domains", "It stops leading to the service at once.")
            is Asked.Close -> RemoveAddress(it.port.id, it.port.address, "/tcp-proxies", "Whoever is connected through it loses the connection. Another one gets another port.")
        }
    }
}

@Composable
private fun AddAddress(ask: (Asked) -> Unit) {
    val home = LocalHome.current
    val addresses = LocalAddresses.current
    MenuButton("Add Address", Modifier.fillMaxWidth(), menu = {
        MenuItem("Custom Domain…") { ask(Asked.Domain) }
        // A name under the installation's own domain, made at once.
        if (addresses.domains?.none { it.kind == "generated" } == true) MenuItem("Generate Domain") { home.does { addresses.addDomain() } }
        MenuItem("TCP Proxy…") { ask(Asked.Port) }
    }) {
        Row(Modifier.fillMaxWidth().heightIn(min = Size.Row).padding(horizontal = 20.dp, vertical = 10.dp), Arrangement.spacedBy(16.dp), Alignment.CenterVertically) {
            Box(Modifier.width(20.dp), Alignment.Center) { Icon(Icons.Plus, ink = Inks.FgMuted) }
            Text("Add Address", Step.Body, Medium, Inks.FgMuted)
        }
    }
}

@Composable
private fun PortRow(port: ServicePort, close: () -> Unit) {
    val settings = LocalSettings.current
    val context = LocalContext.current
    val running = settings.item.deployment?.status == DeploymentStatus.Active
    AddressLine(port.address, "TCP · port ${port.applicationPort}", Modifier.anchored(port.address), dot = {
        Dot(if (running) Tone.Success else Tone.Neutral, label = if (running) "Open" else "Open, and nothing answers until the service runs")
    }) {
        RowMenu("${port.address}: more") {
            MenuItem("Copy Address") { Clipboard.copy(context, port.address) }
            if (settings.canEdit) MenuSection { MenuItem("Remove…", danger = true, onClick = close) }
        }
    }
}

/** A name the service is reached at. Its dot says how it is; short of live, words say it too. */
@Composable
private fun DomainRow(domain: ServiceDomain, ask: (Asked) -> Unit) {
    val settings = LocalSettings.current
    val addresses = LocalAddresses.current
    val context = LocalContext.current
    val state = domain.condition
    val url = if (domain.isWildcard) null else settings.project.installation.url(domain.hostname)
    val until = domain.dns?.certExpiresAt?.let { ", certificate until ${Format.date(it)}" }.orEmpty()
    fun change(method: String, path: String, body: JSONValue) { settings.home.does { addresses.change(domain.id, method, path, body) } }
    AddressLine(
        domain.shown, domain.facts, Modifier.anchored(domain.hostname), state = if (domain.isOff || domain.state == "unchecked") state else null, open = url?.let { { context.browse(it) } },
        // A local one works, as its name says, and the line under them all says for whom.
        dot = if (domain.state == "local") null else { { Dot(state.tone, state.busy, label = state.label + until) } },
    ) {
        if (domain.isOff) Button(if (domain.toMake && !domain.records.isNullOrEmpty()) "Set Up" else "Details", scale = Scale.Small) { ask(Asked.Details(domain.id)) }
        RowMenu("${domain.shown}: more") {
            if (url != null) MenuItem("Open") { context.browse(url) }
            MenuItem("Copy Address") { Clipboard.copy(context, if (domain.localHostname == null || url == null) domain.hostname else url) }
            if (domain.state == "live" || domain.state == "unchecked") MenuItem("DNS and Certificate…") { ask(Asked.Details(domain.id)) }
            if (!settings.canEdit) return@RowMenu
            MenuSection {
                MenuItem(if (domain.isProtected) "Open to Everyone" else "Only This Project’s Team") { change("PATCH", "", JSONValue.obj("protected" to JSONValue.Bool(!domain.isProtected))) }
                MenuItem("Rate Limit…") { ask(Asked.Limit(domain)) }
            }
            val cloudflare = domain.cloudflare
            if (settings.isAdmin && cloudflare != null) MenuSection {
                if (cloudflare.isProxied) MenuItem("Turn Off Cloudflare Proxy") { change("POST", "/cloudflare/proxy", JSONValue.obj("proxied" to JSONValue.Bool(false))) }
                else MenuItem("Turn On Cloudflare Proxy…", note = if (domain.state == "live") null else "Once it is live", enabled = domain.state == "live") { ask(Asked.Proxy(domain)) }
                if (!cloudflare.previous.isNullOrEmpty()) MenuItem("Move Back…") { ask(Asked.Back(domain)) }
            }
            MenuSection { MenuItem("Remove…", danger = true) { ask(Asked.Remove(domain)) } }
        }
    }
}

/** One address: how it is, its name, what is unusual about it, and what can be done with it. */
@Composable
private fun AddressLine(
    name: String, facts: String, modifier: Modifier, state: ServiceDomain.Condition? = null, open: (() -> Unit)? = null, dot: (@Composable () -> Unit)?, trail: @Composable RowScope.() -> Unit,
) {
    // They stand at the end of the row, unless it has a second line anyway or its name needs the room.
    val under = facts.isNotEmpty() && (state != null || !LocalWide.current || name.length > 40)
    val alone = facts.replaceFirstChar { it.uppercase() }
    // Its name would be left a few letters wide beside a button.
    val stacks = largeType && state != null
    @Composable fun words(modifier: Modifier) = Row(modifier, Arrangement.spacedBy(16.dp), Alignment.CenterVertically) {
        if (dot != null) Box(Modifier.width(20.dp), Alignment.Center) { dot() }
        Column(Modifier.weight(1f), Arrangement.spacedBy(2.dp)) {
            Text(
                name.breaking, Step.Body, Medium, Inks.Fg,
                Modifier.then(if (open != null) Modifier.clickable(onClickLabel = "Opens it", role = Role.Button, onClick = open) else Modifier).semantics { contentDescription = name },
            )
            if (state != null) FlowRow {
                Text(state.label, Step.Caption, ink = if (state.tone == Tone.Neutral) Inks.FgMuted else state.tone.ink)
                if (under) Text(" · $facts", Step.Caption, ink = Inks.FgMuted)
            } else if (under) Text(alone, Step.Caption, ink = Inks.FgMuted)
        }
    }
    val edge = modifier.fillMaxWidth().heightIn(min = Size.Row).padding(start = 20.dp, end = 8.dp, top = 6.dp, bottom = 6.dp)
    if (stacks) Column(edge, Arrangement.spacedBy(8.dp)) {
        words(Modifier.fillMaxWidth())
        Row(Modifier.padding(start = if (dot != null) 36.dp else 0.dp), Arrangement.spacedBy(4.dp), Alignment.CenterVertically, trail)
    } else Row(edge, Arrangement.spacedBy(16.dp), Alignment.CenterVertically) {
        words(Modifier.weight(1f))
        if (!under && facts.isNotEmpty()) Text(alone, Step.Body, ink = Inks.FgMuted, tabular = true, lines = 1)
        Row(horizontalArrangement = Arrangement.spacedBy(4.dp), verticalAlignment = Alignment.CenterVertically, content = trail)
    }
}

// Adding

/** A name of one's own. Once it is added, the same dialog says what is to be made where its DNS is. */
@Composable
private fun AddDomain() {
    val addresses = LocalAddresses.current
    val dismiss = LocalDismiss.current
    var text by remember { mutableStateOf("") }
    var port by remember { mutableStateOf("") }
    var added by remember { mutableStateOf<UUID?>(null) }
    val checkPort = SettingCheck.whole(1..65535)
    added?.let { return DomainDetails(it) }
    SettingForm("Add Custom Domain", submit = "Add", save = {
        val typed = SettingCheck.address(text)
        // One that was typed at its end belongs there too.
        val to = port.trim().ifEmpty { if (SettingCheck.hasScheme(text)) "" else typed.port.orEmpty() }
        val body = JSONValue.obj("hostname" to JSONValue.Str(typed.hostname)).with("targetPort", JSONValue.number(to.toDoubleOrNull()))
        val domain = try { addresses.addDomain(body) } catch (e: APIError) {
            if (!e.said.equals("already exists", ignoreCase = true)) throw e
            throw APIError(409, "It is in use already, by another service or in another environment. Remove it there first.")
        }
        if (domain.isSettled) dismiss() else added = domain.id
    }) {
        FormInput("Domain", text, { typed ->
            // A port at the end of an address that was pasted goes into the field for it.
            val end = if (typed.length > text.length + 1 && !SettingCheck.hasScheme(typed)) SettingCheck.address(typed).port else null
            if (end == null) text = typed else { text = typed.replaceFirst(":$end", ""); port = end }
        }, "app.example.com", focusesFirst = true, check = { typed ->
            val (name, end) = SettingCheck.address(typed)
            SettingCheck.domain(name) ?: (if (port.isEmpty() && !SettingCheck.hasScheme(typed)) end?.let(checkPort) else null)
                ?: if (addresses.domains.orEmpty().any { it.hostname == name }) "This service has it already." else null
        }, wants = "Enter a domain", patient = true)
        FormInput("Port", port, { port = it }, "The one the service listens on", keys = Keys.Number, check = checkPort)
    }
}

@Composable
private fun AddPort() {
    val addresses = LocalAddresses.current
    val dismiss = LocalDismiss.current
    var port by remember { mutableStateOf("") }
    SettingForm("Add TCP Proxy", "For what does not speak HTTP. It gets a port of its own on the internet, open to everyone.", "Add", save = {
        addresses.addPort(JSONValue.obj("applicationPort" to JSONValue.number(port.trim().toDoubleOrNull())))
        dismiss()
    }) { FormInput("Port of the service", port, { port = it }, "5432", keys = Keys.Number, focusesFirst = true, check = SettingCheck.whole(1..65535), wants = "Enter a port") }
}

@Composable
private fun RemoveAddress(id: UUID, name: String, path: String, text: String) {
    val settings = LocalSettings.current
    val addresses = LocalAddresses.current
    val dismiss = LocalDismiss.current
    QuestionFrame("Remove ${name.breaking}?", "Remove", text) {
        settings.client.delete("$path/$id")
        addresses.remove(id)
        dismiss()
    }
}

// What was asked of a domain

/** How many requests one visitor's address may make (ADR 0063). */
@Composable
private fun RateLimitDialog(domain: ServiceDomain) {
    val addresses = LocalAddresses.current
    val dismiss = LocalDismiss.current
    var requests by remember { mutableStateOf((domain.rateLimit?.requests ?: 100).toString()) }
    var per by remember { mutableStateOf(domain.rateLimit?.windowSeconds ?: 60) }
    suspend fun set(requests: Int, seconds: Int) {
        addresses.change(domain.id, "PATCH", "", JSONValue.obj("rateLimit" to JSONValue.obj("requests" to JSONValue.number(requests), "windowSeconds" to JSONValue.number(seconds))))
        dismiss()
    }
    SettingForm(
        "Rate Limit", "What one visitor may ask of ${domain.shown.breaking}. More is answered with 429.", removal = if (domain.rateLimit == null) null else Removal("Remove Limit") { set(0, 0) },
        save = { set(requests.trim().toIntOrNull() ?: 0, per) },
    ) {
        FieldRow(fields = arrayOf(
            { FormInput("Requests", requests, { r -> requests = r }, keys = Keys.Number, focusesFirst = true, check = SettingCheck.whole(1..1_000_000), wants = "Enter a number", modifier = it) },
            { FormField("Per", modifier = it) { PickerButton("Per", per, ServiceDomain.Limit.windows(domain.rateLimit?.windowSeconds ?: 60), asField = true) { p -> per = p } } },
        ))
    }
}

/** The proxy asks for something of the zone first, or visitors meet an error. */
@Composable
private fun ProxyQuestion(domain: ServiceDomain) {
    val addresses = LocalAddresses.current
    val dismiss = LocalDismiss.current
    QuestionFrame("Turn On Cloudflare’s Proxy for ${domain.hostname.breaking}?", "Turn On", "In Cloudflare, the zone’s SSL/TLS mode has to be Full (strict), or visitors get an error.", danger = false) {
        addresses.change(domain.id, "POST", "/cloudflare/proxy", JSONValue.obj("proxied" to JSONValue.Bool(true)))
        dismiss()
    }
}

@Composable
private fun MoveBack(domain: ServiceDomain) {
    val addresses = LocalAddresses.current
    val dismiss = LocalDismiss.current
    SettingForm("Move ${domain.hostname.breaking} Back?", "Servera puts these records back in Cloudflare and takes its own away. Visitors go to where the domain was before.", "Move Back", save = {
        addresses.change(domain.id, "POST", "/cloudflare/revert")
        dismiss()
    }) {
        Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
            for (record in domain.cloudflare?.previous.orEmpty()) Row(horizontalArrangement = Arrangement.spacedBy(16.dp)) {
                Text(record.type, Step.Body, ink = Inks.FgMuted)
                HostName(record.content, step = Step.Body, ink = Inks.Fg, modifier = Modifier.weight(1f))
                Text(record.proxy, Step.Body, ink = Inks.FgMuted)
            }
        }
    }
}
