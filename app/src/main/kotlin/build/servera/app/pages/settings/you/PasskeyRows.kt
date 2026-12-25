package build.servera.app.pages.settings.you

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.rotate
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.stateDescription
import androidx.compose.ui.text.input.KeyboardCapitalization
import androidx.compose.ui.unit.dp
import build.servera.app.model.LocalHome
import build.servera.app.pages.settings.FactsMenu
import build.servera.app.pages.settings.InBrowser
import build.servera.app.pages.settings.NamedRow
import build.servera.app.pages.settings.OwnerFields
import build.servera.app.pages.settings.ProblemNote
import build.servera.app.pages.settings.dashboard
import build.servera.app.pages.settings.lit
import build.servera.app.pages.settings.rememberOpener
import build.servera.app.pages.settings.rememberProof
import build.servera.core.Format
import build.servera.core.said
import build.servera.core.settings.AccountPasskeys
import build.servera.core.settings.Identity
import build.servera.design.ActionRow
import build.servera.design.CancelButton
import build.servera.design.Dialog
import build.servera.design.DialogFrame
import build.servera.design.Field
import build.servera.design.FormField
import build.servera.design.Icon
import build.servera.design.Icons
import build.servera.design.Inks
import build.servera.design.Kind
import build.servera.design.LocalDismiss
import build.servera.design.MenuItem
import build.servera.design.PaneRow
import build.servera.design.WorkButton
import kotlinx.coroutines.CancellationException
import java.util.UUID

/** The account's passkeys: one row with how many, which opens to them. A browser makes one, for the dashboard's address. */
@Composable
fun PasskeyRows(keys: AccountPasskeys, changed: suspend () -> Unit) {
    val home = LocalHome.current
    val browse = rememberOpener()
    var open by remember { mutableStateOf(false) }
    var renaming by remember { mutableStateOf<AccountPasskeys.Passkey?>(null) }
    var removing by remember { mutableStateOf<AccountPasskeys.Passkey?>(null) }
    var fresh by remember { mutableStateOf<UUID?>(null) }
    fun add() { browse(home.dashboard("you")) }

    if (keys.passkeys.isEmpty()) PaneRow("Passkeys", trail = { InBrowser("Add", "Add a passkey in the dashboard", ::add) })
    else {
        PaneRow("Passkeys", value = keys.count, chevron = false, onClick = { open = !open }, modifier = Modifier.semantics { stateDescription = if (open) "Open" else "Closed" }, trail = {
            Icon(Icons.ChevronDown, 16.dp, Inks.FgSubtle, Modifier.offset(x = 4.dp).rotate(if (open) 180f else 0f))
        })
        if (open) {
            for (key in keys.passkeys) key(key.id) {
                NamedRow(key.name, note = key.note, value = key.lastUsedAt?.let { Format.ago(it) } ?: "Not used yet", modifier = Modifier.lit(fresh == key.id).padding(start = 16.dp)) {
                    FactsMenu("More for ${key.name}", key.facts) {
                        MenuItem("Rename…") { renaming = key }
                        MenuItem("Remove…", danger = true) { removing = key }
                    }
                }
            }
            if (keys.canAdd) ActionRow("Add a Passkey", Icons.Plus, end = { Icon(Icons.ArrowUpRight, 16.dp, Inks.FgSubtle) }, onClick = ::add)
        }
    }
    Dialog(renaming, { renaming = null }) { key -> RenamePasskey(key) { changed(); fresh = key.id } }
    Dialog(removing, { removing = null }) { key -> RemovePasskey(key, changed) }
}

@Composable
private fun RenamePasskey(key: AccountPasskeys.Passkey, changed: suspend () -> Unit) {
    val client = LocalHome.current.client
    val dismiss = LocalDismiss.current
    var name by remember { mutableStateOf(key.name) }
    var failure by remember { mutableStateOf<String?>(null) }
    val typed = name.trim()
    DialogFrame("Rename ${key.name}", actions = listOf(
        { CancelButton() },
        {
            WorkButton("Rename", Kind.Primary) {
                if (typed == key.name) return@WorkButton dismiss()
                try {
                    client.send("PATCH", "/account/passkeys/${key.id}", body = mapOf("name" to typed))
                    dismiss()
                } catch (e: CancellationException) { throw e } catch (e: Exception) { failure = e.said; return@WorkButton }
                changed()
            }
        },
    )) {
        FormField("Name", error = failure, wants = if (typed.isEmpty()) "Enter a name" else null) {
            Field("Name", name, { name = it.take(60); failure = null }, wrong = failure != null, focusesFirst = true, capitals = KeyboardCapitalization.Words)
        }
    }
}

@Composable
private fun RemovePasskey(key: AccountPasskeys.Passkey, changed: suspend () -> Unit) {
    val home = LocalHome.current
    val dismiss = LocalDismiss.current
    val proof = rememberProof()
    var identity by remember { mutableStateOf(Identity()) }
    var failure by remember { mutableStateOf<Throwable?>(null) }
    DialogFrame("Remove ${key.name}?", "It cannot sign you in any more. Browsers that signed in with it are signed out.", actions = listOf(
        { CancelButton() },
        {
            WorkButton("Remove", Kind.Danger) {
                failure = null
                try {
                    proof.run { home.client.send("DELETE", "/account/passkeys/${key.id}", identity.trimmed) }
                    dismiss()
                } catch (e: CancellationException) { throw e } catch (e: Exception) { failure = e; return@WorkButton }
                changed()
            }
        },
    )) {
        Column(verticalArrangement = Arrangement.spacedBy(20.dp)) {
            OwnerFields(identity) { identity = it; failure = null }
            ProblemNote(failure)
        }
    }
}
