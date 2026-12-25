package build.servera.app.pages.settings.domains

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.unit.dp
import build.servera.app.model.LocalApp
import build.servera.app.model.LocalHome
import build.servera.app.pages.settings.OwnerFields
import build.servera.app.pages.settings.rememberProof
import build.servera.core.Format
import build.servera.core.Tone
import build.servera.core.said
import build.servera.core.settings.Identity
import build.servera.core.settings.InstallationDomains
import build.servera.core.settings.moveBack
import build.servera.core.settings.retireAddresses
import build.servera.design.DialogButton
import build.servera.design.DialogFrame
import build.servera.design.Dot
import build.servera.design.DrawnCheck
import build.servera.design.Field
import build.servera.design.FoldRow
import build.servera.design.FormField
import build.servera.design.Hairline
import build.servera.design.Inks
import build.servera.design.Kind
import build.servera.design.LocalDismiss
import build.servera.design.RedLine
import build.servera.design.Size
import build.servera.design.Step
import build.servera.design.Text
import build.servera.design.WorkButton
import build.servera.design.layoutWider
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.async

private enum class Way { List, Back, Retire }

/**
 * The addresses from before a move: what still uses them, and the two ways out, back or for good. `again`: it
 * opened because someone wants to change the addresses again, one move at a time. `follow` takes this app to
 * the new address, before the old one stops answering.
 */
@Composable
fun OldAddressesDialog(domains: InstallationDomains, again: Boolean, changed: suspend (InstallationDomains?) -> Unit, follow: suspend () -> Unit) {
    val old = domains.previous ?: return
    var way by remember { mutableStateOf(Way.List) }
    // A move may have changed one of the two only.
    val two = old.panel != domains.panel && old.base != domains.base
    val one = if (old.panel != domains.panel) old.panel else "*.${old.base}"
    val both = if (two) "${old.panel} and *.${old.base}" else one
    val them = if (two) "them" else "it"
    when (way) {
        Way.List -> DialogFrame(
            "Old Addresses", "$both still ${if (two) "answer" else "answers"}, so nothing that uses $them breaks.${if (again) " Retire $them before you change the addresses again." else ""}",
            actions = listOf({ DialogButton("Move Back…") { way = Way.Back } }, { DialogButton("Retire…") { way = Way.Retire } }),
        ) {
            val todo = remember(domains) { listOf("pending", "info", "done").flatMap { state -> domains.todo.orEmpty().filter { it.state == state } } }
            Column(Modifier.layoutWider(20.dp).fillMaxWidth()) {
                todo.forEachIndexed { i, item -> key(item.id) { if (i > 0) Hairline(Modifier.padding(horizontal = 20.dp)); TodoLine(item) } }
            }
        }
        Way.Back -> {
            val passkeys = if (old.panel != domains.panel && (domains.passkeys ?: 0) > 0) " Passkeys made at ${domains.panel} stop working; those from ${old.panel} work again." else ""
            Confirmed(
                domains, "Move Back to $one?", "Every name made since the move goes back too. The addresses in use now keep answering until you retire them.$passkeys", "Move Back", old.panel, null, { way = Way.List }, changed,
            )
        }
        Way.Retire -> {
            val left = domains.pending
            val breaks = if (left == 0) "" else ", and ${Format.plural(left, "thing that still uses $them breaks", "things that still use $them break")}"
            Confirmed(
                domains, "Retire ${if (two) "the Old Addresses" else both}?", "$both ${if (two) "stop" else "stops"} answering for good$breaks. This cannot be undone.", "Retire", old.panel, follow, { way = Way.List }, changed,
            )
        }
    }
}

/** One of the ways out, behind the person's password. The one for good, which has to `follow` first, has the name typed too. */
@Composable
private fun Confirmed(
    domains: InstallationDomains, title: String, text: String, action: String, name: String, follow: (suspend () -> Unit)?, back: () -> Unit, changed: suspend (InstallationDomains?) -> Unit,
) {
    val app = LocalApp.current
    val home = LocalHome.current
    val dismiss = LocalDismiss.current
    val device = if (LocalConfiguration.current.smallestScreenWidthDp >= 600) "tablet" else "phone"
    val proof = rememberProof()
    var identity by remember { mutableStateOf(Identity()) }
    var typed by remember { mutableStateOf("") }
    var failure by remember { mutableStateOf<String?>(null) }
    var sure by remember { mutableStateOf(false) }
    DialogFrame(title, text, actions = listOf(
        { DialogButton("Back", onClick = back) },
        {
            WorkButton(action, if (follow == null) Kind.Primary else Kind.Danger) {
                failure = null
                // Following takes this dialog away, and nothing could be asked then. An app that is there already stays.
                val leaves = follow != null && name != domains.panel && hostOf(home.installation.server) == name
                if (leaves && !sure && identity.password.isEmpty()) { proof.first(); sure = true }
                try { follow?.invoke() } catch (e: CancellationException) { throw e } catch (e: Exception) {
                    failure = "This $device does not reach ${domains.panel} yet: ${e.said} Try again once it does, or it would lose this Servera."
                    return@WorkButton
                }
                val d = try {
                    if (follow == null) proof.run { home.client.moveBack(identity, name) }
                    // Having followed, the app shows the installation anew and this page's work ends: not this request.
                    else proof.run { app.scope.async { runCatching { home.client.retireAddresses(identity, name) } }.await().getOrThrow() }
                } catch (e: CancellationException) { throw e } catch (e: Exception) { failure = e.said; return@WorkButton }
                dismiss()
                changed(d)
            }
        },
    )) {
        Column(verticalArrangement = Arrangement.spacedBy(20.dp)) {
            if (follow != null) {
                val written = typed.trim()
                FormField("Type $name to confirm", wants = if (written == name) null else if (written.isEmpty()) "Type the name" else "That is another name") {
                    Field("Name", typed, { typed = it }, focusesFirst = true, keyboard = KeyboardType.Uri)
                }
            }
            OwnerFields(identity, focuses = follow == null) { identity = it; failure = null }
            RedLine(failure)
        }
    }
}

private const val FIRST = 20

/** One thing that may still use an old address: its name, and on a press what to do about it. */
@Composable
private fun TodoLine(todo: InstallationDomains.Todo) {
    if (todo.state == "done") return Row(Modifier.fillMaxWidth().heightIn(min = Size.Row).padding(horizontal = 20.dp, vertical = 10.dp), Arrangement.spacedBy(16.dp), Alignment.CenterVertically) {
        DrawnCheck(16.dp, Inks.Success)
        Text(todo.title, Step.Body, ink = Inks.FgMuted, modifier = Modifier.weight(1f))
    }
    val items = todo.items.orEmpty()
    FoldRow(todo.title, if (items.isEmpty()) null else "${items.size} left", lead = {
        Box(Modifier.width(16.dp), Alignment.Center) { Dot(if (todo.state == "pending") Tone.Warning else Tone.Neutral) }
    }) {
        Column(Modifier.padding(start = 32.dp), Arrangement.spacedBy(10.dp)) {
            if (todo.detail.isNotEmpty()) Text(todo.detail, Step.Body, ink = Inks.FgMuted)
            if (items.isNotEmpty()) Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                for (item in items.take(FIRST)) Text(item, Step.Body, ink = Inks.Fg)
                if (items.size > FIRST) Text("And ${items.size - FIRST} more", Step.Body, ink = Inks.FgMuted)
            }
            for (v in todo.values.orEmpty()) Column {
                Text(v.label, Step.Body, ink = Inks.FgMuted)
                if (' ' in v.value) Text(v.value, Step.Body, ink = Inks.Fg) else CopiedValue(v.value)
            }
        }
    }
}
