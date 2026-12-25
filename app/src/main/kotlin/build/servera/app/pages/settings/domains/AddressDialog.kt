package build.servera.app.pages.settings.domains

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.unit.dp
import build.servera.app.model.LocalHome
import build.servera.app.pages.settings.OwnerFields
import build.servera.app.pages.settings.rememberProof
import build.servera.core.Format
import build.servera.core.Tone
import build.servera.core.attempt
import build.servera.core.said
import build.servera.core.settings.DomainNames
import build.servera.core.settings.DomainNamesCheck
import build.servera.core.settings.Identity
import build.servera.core.settings.InstallationDomains
import build.servera.core.settings.NameStanding
import build.servera.core.settings.commitMove
import build.servera.design.Button
import build.servera.design.CancelButton
import build.servera.design.CopyButton
import build.servera.design.CopyField
import build.servera.design.DialogButton
import build.servera.design.DialogFrame
import build.servera.design.Dot
import build.servera.design.DrawnCheck
import build.servera.design.Field
import build.servera.design.FormField
import build.servera.design.Hairline
import build.servera.design.Inks
import build.servera.design.Kind
import build.servera.design.LocalDismiss
import build.servera.design.LocalWide
import build.servera.design.NumberedSteps
import build.servera.design.PickList
import build.servera.design.RedLine
import build.servera.design.Scale
import build.servera.design.Step
import build.servera.design.Text
import build.servera.design.TickLine
import build.servera.design.WantsLine
import build.servera.design.WorkButton
import build.servera.design.asSentence
import build.servera.design.breaking
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.delay
import kotlinx.serialization.json.JsonElement

/**
 * Changing the installation's addresses, walked through: the names, the DNS records to make for them, and the
 * move, which a person confirms once both names answer here. It can be closed on the way: the rows say how far
 * it is, and open it where it stands. `services`: their address was pressed, not the dashboard's.
 */
@Composable
fun AddressDialog(domains: InstallationDomains, services: Boolean, changed: suspend (InstallationDomains?) -> Unit) {
    val ready = domains.waitsForYou
    // The last check is seen before the next step takes its place.
    var seen by remember { mutableStateOf(ready) }
    LaunchedEffect(ready) { if (ready && !seen) { delay(1400); seen = true } }
    if (domains.move == null) NamesStep(domains, services, changed)
    else if (ready && seen) MoveStep(domains, changed)
    else RecordsStep(domains, changed)
}

/** The names: one domain for both, or each of its own. */
@Composable
private fun NamesStep(domains: InstallationDomains, services: Boolean, changed: suspend (InstallationDomains?) -> Unit) {
    val client = LocalHome.current.client
    val dismiss = LocalDismiss.current
    val wide = LocalWide.current
    var domain by remember { mutableStateOf("") }
    var each by remember { mutableStateOf(!domains.free) }
    var ownPanel by remember { mutableStateOf(domains.panel) }
    var ownBase by remember { mutableStateOf("*.${domains.base}") }
    var check by remember { mutableStateOf<DomainNamesCheck?>(null) }
    var failure by remember { mutableStateOf<String?>(null) }
    val target = if (each) DomainNames.typed(ownPanel, ownBase) else DomainNames.under(domain)
    val changes = target.panel.isNotEmpty() && target.base.isNotEmpty() && (target.panel != domains.panel || target.base != domains.base)

    // Asked a moment after typing stops: a name half typed is not worth asking about.
    LaunchedEffect(target) {
        check = null
        failure = null
        if (!changes) return@LaunchedEffect
        delay(400)
        try { check = client.call<DomainNamesCheck, DomainNames>("POST", "/settings/domains/check", target) } catch (e: CancellationException) { throw e } catch (e: Exception) { failure = e.said }
    }
    val wrongPanel = check?.problem("panel")
    val wrongBase = check?.problem("base")
    // What the new services' name takes with it.
    val moves = check?.takeIf { it.valid }?.renames.orEmpty().size
    @Composable fun takes() { if (moves > 0) Text("${Format.plural(moves, "service address changes", "service addresses change")} too", Step.Caption, ink = Inks.FgMuted) }
    fun chooseEach() {
        ownPanel = target.panel
        ownBase = if (target.panel.isEmpty()) "" else "*.${target.base}"
        each = true
    }

    DialogFrame(if (domains.free) "Use Your Own Domain" else "Change Addresses", "Nothing changes until the new names answer here.", actions = buildList {
        if (wide && !each) add { Button("Choose Each Name", Kind.Ghost) { chooseEach() } }
        add { CancelButton() }
        add {
            WorkButton("Continue", Kind.Primary) {
                if (!changes) return@WorkButton dismiss()
                failure = null
                val d = try { client.call<InstallationDomains, DomainNames>("POST", "/settings/domains/move", target) } catch (e: CancellationException) { throw e } catch (e: Exception) { failure = e.said; return@WorkButton }
                changed(d)
            }
        }
    }) {
        Column(verticalArrangement = Arrangement.spacedBy(20.dp)) {
            if (each) {
                FormField("Dashboard", error = wrongPanel, wants = wrongPanel ?: if (target.panel.isEmpty()) "Enter a name" else null) {
                    Field("Dashboard", ownPanel, { ownPanel = it }, prompt = "servera.example.com", wrong = wrongPanel != null, focusesFirst = !services, keyboard = KeyboardType.Uri)
                }
                Box(Modifier.fillMaxWidth()) {
                    FormField("New services", error = wrongBase, wants = wrongBase ?: if (target.base.isEmpty()) "Enter a name" else null) {
                        Field("New services", ownBase, { ownBase = it }, prompt = "*.apps.example.com", wrong = wrongBase != null, focusesFirst = services, keyboard = KeyboardType.Uri)
                    }
                    Box(Modifier.align(Alignment.TopEnd)) { takes() }
                }
            } else {
                val wrong = wrongPanel ?: wrongBase
                FormField("Domain", error = wrong, wants = wrong ?: if (domain.isBlank()) "Enter a domain" else null) {
                    Field("Domain", domain, { domain = it }, prompt = "example.com", wrong = wrong != null, focusesFirst = true, keyboard = KeyboardType.Uri)
                }
                Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                    @Composable fun line(label: String, name: String, end: @Composable () -> Unit = {}) = Row(Modifier.fillMaxWidth(), Arrangement.spacedBy(16.dp)) {
                        Text(label, Step.Body, ink = Inks.FgMuted, modifier = Modifier.width(96.dp))
                        Text(name, Step.Body, ink = if (target.panel.isEmpty()) Inks.FgSubtle else Inks.Fg, modifier = Modifier.weight(1f))
                        end()
                    }
                    line("Dashboard", target.panel.ifEmpty { "servera.example.com" })
                    line("New services", "*.${target.base.ifEmpty { "apps.example.com" }}") { if (wide) takes() }
                    // On a phone the foot has no room beside its two buttons.
                    if (!wide) Box(Modifier.offset(x = (-14).dp)) { Button("Choose Each Name", Kind.Ghost, Scale.Small) { chooseEach() } }
                }
            }
            if (check?.valid == true && check?.certificateWarning == true)
                Text("Certificates for so many names can take days, because Let’s Encrypt issues a limited number a week. The old names answer meanwhile.", Step.Body, ink = Inks.Warning)
            RedLine(failure)
        }
    }
}

/** The records to make, each with how it stands: looked for again and again while this is open. */
@Composable
private fun RecordsStep(domains: InstallationDomains, changed: suspend (InstallationDomains?) -> Unit) {
    val wide = LocalWide.current
    val dismiss = LocalDismiss.current
    val names = remember(domains) { domains.newNames }
    val one = names.sumOf { it.records.size } == 1
    val text = if (domains.tunnel) "Servera makes their DNS records through the Cloudflare Tunnel." else {
        val zone = DomainNames.shared(names.map { it.name })?.let { "Where $it is managed. " }.orEmpty()
        "${zone}Servera looks for ${if (one) "it" else "them"} and ${if (domains.movesByItself) "moves there" else "goes on"} by itself."
    }
    DialogFrame(if (domains.tunnel) "Setting Up the New Names" else if (one) "Make This DNS Record" else "Make These DNS Records", text, actions = listOf({ CancelMove(changed) }, { DialogButton("Close", leaves = true) { dismiss() } })) {
        if (wide) RecordTable(names) else RecordList(names)
    }
}

private val TYPE = 56.dp
private val STANDING = 176.dp

/** The words of the form they go into, over their columns. */
@Composable
private fun RecordTable(names: List<InstallationDomains.NewName>) = Column(Modifier.fillMaxWidth()) {
    val recorded = names.any { it.records.isNotEmpty() }
    @Composable fun cells(modifier: Modifier = Modifier, type: @Composable () -> Unit, name: @Composable () -> Unit, value: @Composable () -> Unit, end: @Composable () -> Unit) =
        Row(modifier.fillMaxWidth(), Arrangement.spacedBy(16.dp), Alignment.CenterVertically) {
            Box(Modifier.width(TYPE)) { type() }
            Box(Modifier.weight(1f)) { name() }
            Box(Modifier.weight(1f)) { value() }
            Box(Modifier.width(STANDING)) { end() }
        }
    @Composable fun word(text: String) = Text(text, Step.Caption, ink = Inks.FgSubtle)
    if (recorded) cells(Modifier.padding(bottom = 8.dp), { word("Type") }, { word("Name") }, { word("Value") }, {})
    names.forEachIndexed { at, name ->
        if (recorded || at > 0) Hairline(Modifier.padding(bottom = 6.dp))
        name.records.forEachIndexed { i, record ->
            cells(type = { Text(record.type, Step.Body, ink = Inks.FgMuted) }, name = { CopiedValue(name.name) }, value = { CopiedValue(record.value) }) { if (i == 0) StandingWord(name.standing) }
        }
        if (name.records.isEmpty()) Row(Modifier.fillMaxWidth().heightIn(min = 32.dp), Arrangement.spacedBy(16.dp), Alignment.CenterVertically) {
            Text(name.name, Step.Body, FontWeight.Medium, Inks.Fg, Modifier.weight(1f))
            StandingWord(name.standing)
        }
        // Under the name it is about.
        name.standing.fix?.let { Text(it, Step.Caption, ink = Inks.Warning, modifier = Modifier.padding(start = if (name.records.isEmpty()) 0.dp else TYPE + 16.dp, top = 2.dp)) }
        Box(Modifier.heightIn(min = 10.dp))
    }
}

@Composable
private fun RecordList(names: List<InstallationDomains.NewName>) = Column(Modifier.fillMaxWidth()) {
    names.forEachIndexed { at, name ->
        if (at > 0) Hairline()
        val inset = if (name.records.isEmpty()) 0.dp else 56.dp
        Column(Modifier.padding(vertical = 14.dp), Arrangement.spacedBy(4.dp)) {
            if (name.records.isEmpty()) Text(name.name, Step.Body, FontWeight.Medium, Inks.Fg)
            for (record in name.records) Row(horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                Text(record.type, Step.Body, ink = Inks.FgMuted, modifier = Modifier.widthIn(min = 44.dp).padding(top = 12.dp))
                Column { CopiedValue(name.name); CopiedValue(record.value) }
            }
            Box(Modifier.padding(start = inset)) { StandingWord(name.standing) }
            name.standing.fix?.let { Text(it, Step.Caption, ink = Inks.Warning, modifier = Modifier.padding(start = inset)) }
        }
    }
}

/** One field of a record, to take to the form it goes into. */
@Composable
fun CopiedValue(text: String) = Row(horizontalArrangement = Arrangement.spacedBy(2.dp), verticalAlignment = Alignment.CenterVertically) {
    Text(text.breaking, Step.Body, ink = Inks.Fg, modifier = Modifier.weight(1f, fill = false))
    CopyButton(text, "Copy $text")
}

@Composable
private fun StandingWord(standing: NameStanding) = Row(Modifier.semantics(mergeDescendants = true) { }, Arrangement.spacedBy(8.dp), Alignment.CenterVertically) {
    Box(Modifier.width(16.dp), Alignment.Center) {
        if (standing.state == NameStanding.State.Ready) DrawnCheck(16.dp, Inks.Success) else Dot(Tone.Warning, busy = standing.state == NameStanding.State.Waiting)
    }
    Text(standing.says, Step.Body, ink = Inks.FgMuted)
}

@Composable
private fun CancelMove(changed: suspend (InstallationDomains?) -> Unit) {
    val client = LocalHome.current.client
    val dismiss = LocalDismiss.current
    WorkButton("Cancel Move", Kind.Ghost) {
        client.delete("/settings/domains/move")
        dismiss()
        changed(null)
    }
}

/** The move itself: what happens, and the password that lets it. */
@Composable
private fun MoveStep(domains: InstallationDomains, changed: suspend (InstallationDomains?) -> Unit) {
    val home = LocalHome.current
    val dismiss = LocalDismiss.current
    val m = domains.move ?: return
    val proof = rememberProof()
    var identity by remember { mutableStateOf(Identity()) }
    var told by remember { mutableStateOf(false) }
    var servers by remember { mutableIntStateOf(1) }
    var failure by remember { mutableStateOf<String?>(null) }
    val panelMoves = m.panel != domains.panel
    val url = "${if (domains.panelUrl.startsWith("http://")) "http" else "https"}://${m.panel}"
    val tellFirst = panelMoves && domains.signInProviders > 0
    LaunchedEffect(panelMoves) { if (panelMoves) attempt { home.client.get<List<JsonElement>>("/nodes") }?.let { servers = it.size } }
    DialogFrame("Move to ${if (panelMoves) m.panel else "*.${m.base}"}?", actions = listOf(
        { CancelMove(changed) },
        { DialogButton("Not Now", leaves = true) { dismiss() } },
        {
            WorkButton("Move", Kind.Primary) {
                failure = null
                val d = try { proof.run { home.client.commitMove(identity, told) } } catch (e: CancellationException) { throw e } catch (e: Exception) { failure = e.said; return@WorkButton }
                dismiss()
                changed(d)
            }
        },
    )) {
        Column(verticalArrangement = Arrangement.spacedBy(24.dp)) {
            RedLine(m.error?.asSentence)
            NumberedSteps(domains.steps(servers))
            if (tellFirst) Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
                Text(
                    "Your sign-in ${if (domains.signInProviders == 1) "provider has" else "providers have"} to know the new address first. For SAML, the entity ID and the addresses are under $url/api/v1/auth/saml/.",
                    Step.Body, ink = Inks.Fg,
                )
                CopyField("$url/api/v1/auth/sso/callback")
                WantsLine("I added it", if (told) null else "Add it there first") { PickList { TickLine("I added it", told) { told = !told } } }
            }
            OwnerFields(identity, focuses = !tellFirst) { identity = it; failure = null }
            RedLine(failure)
        }
    }
}
