package build.servera.app.pages.servicesettings

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.text.selection.SelectionContainer
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalUriHandler
import androidx.compose.ui.platform.UriHandler
import androidx.compose.ui.unit.dp
import build.servera.app.frame.WhileSeen
import build.servera.app.pages.service.FirstFit
import build.servera.core.APIError
import build.servera.core.Format
import build.servera.core.JSONValue
import build.servera.core.SettingsPane
import build.servera.core.attempt
import build.servera.core.said
import build.servera.core.servicesettings.CloudflarePlan
import build.servera.core.servicesettings.ServiceDomain
import build.servera.design.CopyButton
import build.servera.design.DialogButton
import build.servera.design.DialogFrame
import build.servera.design.Dot
import build.servera.design.Hairline
import build.servera.design.HostName
import build.servera.design.Inks
import build.servera.design.Kind
import build.servera.design.LinkedText
import build.servera.design.LocalDismiss
import build.servera.design.LocalWide
import build.servera.design.Medium
import build.servera.design.Step
import build.servera.design.Text
import build.servera.design.WorkButton
import build.servera.design.breaking
import build.servera.design.type
import java.util.UUID
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.delay
import kotlinx.serialization.Serializable

private const val RECORD_GUIDE = "https://github.com/servera-build/servera/blob/main/docs/guides/domains.md#the-record-to-create"
private const val DOMAINS = "servera:cloudflare"

@Serializable private class CloudflareStatus(val connected: Boolean = false)

/**
 * What a domain needs, or how it is: the records to make, what is there now, and another look. While it is open
 * it looks by itself until the domain is live.
 */
@Composable
fun DomainDetails(id: UUID) {
    val settings = LocalSettings.current
    val addresses = LocalAddresses.current
    var failure by remember { mutableStateOf<String?>(null) }
    var plan by remember { mutableStateOf<CloudflarePlan?>(null) }
    // Whether the installation is connected to Cloudflare, asked only where it would help.
    var connected by remember { mutableStateOf<Boolean?>(null) }
    suspend fun readPlan() {
        try {
            val read: CloudflarePlan = settings.client.get("/domains/$id/cloudflare")
            failure = if (read.done) "The records in Cloudflare already lead here." else null
            plan = read
        } catch (e: CancellationException) { throw e } catch (e: Exception) { failure = e.said }
    }
    plan?.takeIf { !it.done }?.let { return ApplyPlan(id, it, ::readPlan) { plan = null } }
    val domain = addresses.domain(id) ?: return
    WhileSeen(id) {
        while (addresses.domain(id)?.isSettled == false) {
            delay(10_000)
            attempt { addresses.change(id, "POST", "/check") }
        }
    }
    LaunchedEffect(domain.state) {
        // Its DNS is there, and nobody has connected it: that is an installation admin's to do.
        connected = if (!settings.home.session.isAdmin || !domain.toMake || domain.dns?.dnsHost != "Cloudflare" || !domain.cloudflareZone.isNullOrEmpty()) null
        else attempt { settings.client.get<CloudflareStatus>("/settings/cloudflare") }?.connected
    }
    Details(domain, connected, failure, ::readPlan) {
        try { addresses.change(id, "POST", "/check"); failure = null } catch (e: CancellationException) { throw e } catch (e: Exception) { failure = e.said }
    }
}

@Composable
private fun Details(domain: ServiceDomain, connected: Boolean?, failure: String?, readPlan: suspend () -> Unit, check: suspend () -> Unit) {
    val settings = LocalSettings.current
    val dismiss = LocalDismiss.current
    val pages = LocalUriHandler.current
    val state = domain.condition
    val make = domain.toMake || domain.state == "unchecked" && domain.kind == "custom"
    val byServera = make && domain.cloudflare != null
    val byCloudflare = make && domain.cloudflare == null && !domain.cloudflareZone.isNullOrEmpty() && settings.isAdmin
    val links = remember(pages) { object : UriHandler {
        override fun openUri(uri: String) { if (uri == DOMAINS) { dismiss(); settings.home.route.openSettings(SettingsPane.Domains) } else pages.openUri(uri) }
    } }
    DialogFrame(domain.shown.breaking, actions = listOf(
        { WorkButton("Check Again", done = "Checked", action = check) },
        { if (byCloudflare) WorkButton("Set Up with Cloudflare", Kind.Primary, action = readPlan) else DialogButton("Done", Kind.Primary, leaves = true) { dismiss() } },
    )) {
        Column(Modifier.fillMaxWidth(), Arrangement.spacedBy(20.dp)) {
            @Composable fun word() = Row(horizontalArrangement = Arrangement.spacedBy(10.dp), verticalAlignment = Alignment.CenterVertically) {
                Dot(state.tone, state.busy)
                Text(state.label, Step.Body, Medium, Inks.Fg)
            }
            @Composable fun checked() { domain.dns?.checkedAt?.let { Text("Checked ${Format.ago(it)}", Step.Caption, ink = Inks.FgSubtle) } }
            FirstFit(Modifier.fillMaxWidth(), {
                Row(Modifier.fillMaxWidth(), Arrangement.spacedBy(10.dp), Alignment.CenterVertically) { word(); Spacer(Modifier.weight(1f)); checked() }
            }, { Column(verticalArrangement = Arrangement.spacedBy(4.dp)) { word(); checked() } })
            val words = words(domain, make, byServera, settings.home.session.isAdmin, connected)
            if (words.isNotEmpty()) CompositionLocalProvider(LocalUriHandler provides links) { LinkedText(words, Step.Body, Inks.FgMuted) }
            if (!byServera && domain.state != "ready") domain.records?.ifEmpty { null }?.let { DNSRecords(it) }
            val found = domain.found
            if (make && found != null) Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                Text("Now:", Step.Caption, ink = Inks.FgMuted)
                SelectionContainer { HostName(found, step = Step.Caption, ink = Inks.Fg) }
            }
            if (failure != null) Text(failure, Step.Caption, ink = Inks.Danger)
        }
    }
}

private fun words(domain: ServiceDomain, make: Boolean, byServera: Boolean, admin: Boolean, connected: Boolean?): String {
    val unknown = make && !byServera && domain.isAddressUnknown
    val cloudflare = domain.cloudflare
    return listOfNotNull(
        (if (byServera) "Its record is in Cloudflare. Public DNS shows it within a few minutes, and Servera looks for it by itself."
        else if (unknown) "Servera does not know this server’s public address." else domain.advice).replace(domain.shown, domain.shown.breaking),
        if (domain.state == "live") domain.dns?.certExpiresAt?.let { "It renews by itself before ${Format.date(it)}." } else null,
        if (!make && cloudflare != null) "Its record was set up through Cloudflare ${Format.ago(cloudflare.appliedAt)}${if (cloudflare.isProxied) ", proxied" else ""}." else null,
        if (unknown && admin) "[Tell It]($RECORD_GUIDE)" else null,
        if (connected == false) "[Connect Cloudflare]($DOMAINS) and Servera does this for you." else null,
    ).filter { it.isNotEmpty() }.joinToString(" ")
}

/** The records to make for a domain, each field ready to be taken to the form it goes into. */
@Composable
private fun DNSRecords(records: List<ServiceDomain.Record>) = Column {
    val wide = LocalWide.current
    @Composable fun field(text: String, modifier: Modifier) = Row(modifier, verticalAlignment = Alignment.CenterVertically) {
        HostName(text, step = Step.Body, ink = Inks.Fg, modifier = Modifier.weight(1f, fill = false))
        // "this server's public IP" is not a value to paste.
        if (" " !in text) CopyButton(text, "Copy $text")
    }
    if (wide) Row(Modifier.padding(bottom = 6.dp), Arrangement.spacedBy(20.dp)) {
        Text("Type", Step.Caption, ink = Inks.FgSubtle, modifier = Modifier.width(52.dp))
        Text("Name", Step.Caption, ink = Inks.FgSubtle, modifier = Modifier.weight(1f))
        Text("Value", Step.Caption, ink = Inks.FgSubtle, modifier = Modifier.weight(1.4f))
    }
    records.forEachIndexed { i, record ->
        if (wide) {
            Hairline()
            Row(horizontalArrangement = Arrangement.spacedBy(20.dp), verticalAlignment = Alignment.CenterVertically) {
                Text(record.type, Step.Body, ink = Inks.FgMuted, modifier = Modifier.width(52.dp))
                field(record.name, Modifier.weight(1f))
                field(record.value, Modifier.weight(1.4f))
            }
        } else {
            if (i > 0) Hairline(Modifier.padding(vertical = 8.dp))
            for ((label, text) in listOf("Type" to record.type, "Name" to record.name, "Value" to record.value)) Row(Modifier.heightIn(min = 32.dp), Arrangement.spacedBy(12.dp), Alignment.CenterVertically) {
                Text(label, Step.Caption, ink = Inks.FgSubtle, modifier = Modifier.width(56.dp))
                if (label == "Type") Text(text, Step.Body, ink = Inks.Fg) else field(text, Modifier.weight(1f))
            }
        }
    }
}

/** The change in Cloudflare, record by record, made only when it is confirmed. `again`: the records can have changed since they were shown; then the ones there are now are. */
@Composable
private fun ApplyPlan(domain: UUID, plan: CloudflarePlan, again: suspend () -> Unit, back: () -> Unit) {
    val addresses = LocalAddresses.current
    var failure by remember { mutableStateOf<String?>(null) }
    DialogFrame(
        "Set Up with Cloudflare",
        if (plan.replaces) "Only these records of ${addresses.domain(domain)?.hostname ?: "it"} change. Move Back puts them back as they were." else "Servera makes this record in ${plan.zone}.",
        actions = listOf({ DialogButton("Back", onClick = back) }, {
            WorkButton("Apply", Kind.Primary) {
                try { addresses.change(domain, "POST", "/cloudflare", JSONValue.obj("hash" to JSONValue.Str(plan.hash))); back()
                } catch (e: CancellationException) { throw e
                } catch (e: Exception) { failure = e.said; if ((e as? APIError)?.status == 409) again() }
            }
        }),
    ) {
        Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
            plan.changes.orEmpty().forEachIndexed { i, change ->
                if (i > 0) Hairline()
                change.before?.let { PlanLine(change.word, it, change.action != "keep") }
                change.after?.let { PlanLine(if (change.before == null) change.word else "to", it) }
            }
            failure?.let { Text(it, Step.Caption, ink = Inks.Danger) }
        }
    }
}

@Composable
private fun PlanLine(word: String, record: ServiceDomain.ProxiedRecord, old: Boolean = false) = Row(horizontalArrangement = Arrangement.spacedBy(12.dp)) {
    Text(word, Step.Body, Medium, Inks.Fg, Modifier.width(64.dp))
    Text(record.type, Step.Body, ink = Inks.FgMuted, modifier = Modifier.width(56.dp))
    HostName(record.content, step = Step.Body, ink = if (old) Inks.FgMuted else Inks.Fg, modifier = Modifier.weight(1f))
    Text(record.proxy, Step.Body, ink = Inks.FgMuted, lines = 1)
}
