package build.servera.app.pages.settings.you

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.unit.dp
import build.servera.app.model.LocalHome
import build.servera.app.pages.settings.ProblemNote
import build.servera.app.pages.settings.rememberProof
import build.servera.core.said
import build.servera.core.settings.NewPassword
import build.servera.core.settings.PasswordPart
import build.servera.design.CancelButton
import build.servera.design.DialogFrame
import build.servera.design.Field
import build.servera.design.FormField
import build.servera.design.IconButton
import build.servera.design.Icons
import build.servera.design.Kind
import build.servera.design.LocalDismiss
import build.servera.design.WorkButton
import kotlinx.coroutines.CancellationException

private const val SHORTEST = 12

/** A new password for the one that is known now; every browser is signed out. `passkeys`: whoever has one of them can still sign in. */
@Composable
fun PasswordDialog(passkeys: Boolean, changed: () -> Unit) {
    val client = LocalHome.current.client
    val dismiss = LocalDismiss.current
    val proof = rememberProof()
    var current by remember { mutableStateOf("") }
    var next by remember { mutableStateOf("") }
    var shown by remember { mutableStateOf(false) }
    var failure by remember { mutableStateOf<Exception?>(null) }
    // How often the password was not the right one: its field then gets the keyboard back.
    var again by remember { mutableIntStateOf(0) }
    // Which field the installation's words are about.
    val about = failure?.let(PasswordPart::of)
    DialogFrame("Change Password", "Your browsers are signed out.${if (passkeys) " Passkeys keep working: remove any that is not yours." else ""}", actions = listOf(
        { CancelButton() },
        {
            WorkButton("Change", Kind.Primary) {
                failure = null
                try {
                    proof.run(current) { client.send("POST", "/me/password", NewPassword(current, next)) }
                    dismiss()
                    changed()
                } catch (e: CancellationException) { throw e } catch (e: Exception) { failure = e; if (PasswordPart.of(e) == PasswordPart.Current) again++ }
            }
        },
    )) {
        Column(verticalArrangement = Arrangement.spacedBy(20.dp)) {
            FormField("Current password", error = failure?.takeIf { about == PasswordPart.Current }?.said, wants = if (current.isEmpty()) "Enter the password you have" else null) {
                key(again) { Field("Current password", current, { current = it; if (about == PasswordPart.Current) failure = null }, secure = true, wrong = about == PasswordPart.Current, focusesFirst = true) }
            }
            FormField(
                "New password", hint = "At least $SHORTEST characters", error = failure?.takeIf { about == PasswordPart.Next }?.said,
                wants = if (next.length < SHORTEST) "Use at least $SHORTEST characters" else null,
            ) {
                Field("New password", next, { next = it; if (about == PasswordPart.Next) failure = null }, secure = !shown, wrong = about == PasswordPart.Next, trail = {
                    IconButton(if (shown) Icons.EyeOff else Icons.Eye, if (shown) "Hide" else "Show", 16.dp) { shown = !shown }
                })
            }
            if (about == PasswordPart.All) ProblemNote(failure)
        }
    }
}
