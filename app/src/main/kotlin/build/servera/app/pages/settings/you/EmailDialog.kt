package build.servera.app.pages.settings.you

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.unit.dp
import build.servera.app.model.LocalHome
import build.servera.app.pages.settings.IdentityFields
import build.servera.app.pages.settings.ProblemNote
import build.servera.core.said
import build.servera.core.settings.Identity
import build.servera.core.settings.changeEmail
import build.servera.core.settings.confirmEmail
import build.servera.core.settings.ofNewAddress
import build.servera.design.CancelButton
import build.servera.design.DialogButton
import build.servera.design.DialogFrame
import build.servera.design.Field
import build.servera.design.FormField
import build.servera.design.Kind
import build.servera.design.LocalDismiss
import build.servera.design.WorkButton
import build.servera.design.breaking
import kotlinx.coroutines.CancellationException

/**
 * Another address to sign in with, for the password. With an email server it changes once the code mailed to it
 * is entered; `fixed` says why it cannot change at all.
 */
@Composable
fun EmailDialog(fixed: String, changed: () -> Unit) {
    val dismiss = LocalDismiss.current
    var address by remember { mutableStateOf("") }
    /** Where the code went: it is asked for. */
    var sentTo by remember { mutableStateOf<String?>(null) }
    fun finish() { dismiss(); changed() }
    val at = sentTo
    if (fixed.isNotEmpty()) DialogFrame("Change Email", fixed, actions = listOf { CancelButton("Close") })
    else if (at != null) ConfirmEmail(at, { sentTo = null }, ::finish)
    else NewAddress(address, { address = it }) { codeSent -> if (codeSent) sentTo = address.trim() else finish() }
}

@Composable
private fun NewAddress(address: String, change: (String) -> Unit, asked: (codeSent: Boolean) -> Unit) {
    val home = LocalHome.current
    val user = home.session.user
    var identity by remember { mutableStateOf(Identity()) }
    var failure by remember { mutableStateOf<Exception?>(null) }
    val next = address.trim()
    val ofAddress = failure?.ofNewAddress == true
    DialogFrame("Change Email", "You sign in with the new address. Your browsers are signed out.", actions = listOf(
        { CancelButton() },
        {
            WorkButton("Change", Kind.Primary) {
                failure = null
                try { asked(home.client.changeEmail(next, identity).codeSent) } catch (e: CancellationException) { throw e } catch (e: Exception) {
                    // A code counts once.
                    identity = identity.copy(code = "")
                    failure = e
                }
            }
        },
    )) {
        Column(verticalArrangement = Arrangement.spacedBy(20.dp)) {
            FormField(
                "New email", error = failure?.takeIf { ofAddress }?.said,
                wants = if (next.isEmpty()) "Enter the new address" else if (next == user?.email) "This is the address you have" else null,
            ) { Field("New email", address, { change(it); if (ofAddress) failure = null }, wrong = ofAddress, focusesFirst = true, keyboard = KeyboardType.Email) }
            IdentityFields(identity, code = user?.twoStep == true, focuses = false) { identity = it; if (!ofAddress) failure = null }
            if (!ofAddress) ProblemNote(failure)
        }
    }
}

@Composable
private fun ConfirmEmail(sentTo: String, back: () -> Unit, done: () -> Unit) {
    val client = LocalHome.current.client
    var code by remember { mutableStateOf("") }
    var failure by remember { mutableStateOf<Exception?>(null) }
    DialogFrame("Confirm Your Email", "Enter the code sent to ${sentTo.breaking}.", actions = listOf(
        { DialogButton("Back", leaves = true, onClick = back) },
        {
            WorkButton("Change", Kind.Primary) {
                failure = null
                try { client.confirmEmail(code); done() } catch (e: CancellationException) { throw e } catch (e: Exception) { failure = e }
            }
        },
    )) {
        FormField("Code", hint = "It works for 15 minutes", error = failure?.said, wants = if (code.isBlank()) "Enter the code from the email" else null) {
            Field("Code", code, { code = it; failure = null }, mono = true, wrong = failure != null, focusesFirst = true)
        }
    }
}
