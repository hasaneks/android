package build.servera.app.pages.settings.people

import android.content.Intent
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.SpanStyle
import androidx.compose.ui.text.buildAnnotatedString
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.withStyle
import androidx.compose.ui.unit.dp
import build.servera.app.model.LocalHome
import build.servera.app.pages.settings.ProblemNote
import build.servera.core.Me
import build.servera.core.said
import build.servera.core.settings.CreatedInvite
import build.servera.core.settings.PeopleRules
import build.servera.core.settings.invite
import build.servera.design.CancelButton
import build.servera.design.Clipboard
import build.servera.design.CopyField
import build.servera.design.DialogButton
import build.servera.design.DialogFrame
import build.servera.design.Field
import build.servera.design.FieldRow
import build.servera.design.FormField
import build.servera.design.Inks
import build.servera.design.Kind
import build.servera.design.LocalDismiss
import build.servera.design.PickerButton
import build.servera.design.Step
import build.servera.design.Text
import build.servera.design.WorkButton
import kotlinx.coroutines.CancellationException

/** Inviting someone: their email and role; then, when Servera sent no email itself, the link to pass on. `ready`: a link that was just made. */
@Composable
fun InviteDialog(workspace: Me.Workspace, ready: CreatedInvite?, sent: (CreatedInvite) -> Unit) {
    val home = LocalHome.current
    val dismiss = LocalDismiss.current
    var link by remember { mutableStateOf(ready) }
    var email by remember { mutableStateOf("") }
    var role by remember { mutableStateOf("member") }
    var failure by remember { mutableStateOf<Exception?>(null) }
    val typed = email.trim()
    link?.let { return InvitationLink(it) }

    // What is wrong with the address stands under it.
    val address = failure?.takeIf(CreatedInvite::aboutAddress)
    DialogFrame("Invite to ${workspace.name}", actions = listOf(
        { CancelButton() },
        {
            WorkButton("Invite", Kind.Primary) {
                failure = null
                try {
                    val answer = home.client.invite(workspace.id, typed, role)
                    sent(answer)
                    // Emailed: nothing is left to do.
                    if (answer.emailed) dismiss() else link = answer
                } catch (e: CancellationException) { throw e } catch (e: Exception) { failure = e }
            }
        },
    )) {
        Column(verticalArrangement = Arrangement.spacedBy(20.dp)) {
            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                FieldRow(fields = arrayOf(
                    { m ->
                        FormField("Email", error = address?.said, wants = if (typed.isEmpty()) "Enter an address" else null, modifier = m) {
                            Field("Email", email, { email = it; if (address != null) failure = null }, prompt = "name@example.com", wrong = address != null, focusesFirst = true, keyboard = KeyboardType.Email)
                        }
                    },
                    { m -> FormField("Role", modifier = m) { PickerButton("Role", role, PeopleRules.roles(workspace.role ?: "viewer").map { it.role to it.label }, asField = true) { role = it } } },
                ))
                // What is wrong takes its line, so nothing moves.
                if (address == null) Text(PeopleRules.roles.firstOrNull { it.role == role }?.hint.orEmpty(), Step.Caption, ink = Inks.FgSubtle)
            }
            if (address == null) ProblemNote(failure, "people")
        }
    }
}

@Composable
private fun InvitationLink(link: CreatedInvite) {
    val context = LocalContext.current
    val dismiss = LocalDismiss.current
    val address = link.link(LocalHome.current.installation.server)
    DialogFrame("Invitation Link", closes = false, actions = listOf(
        { DialogButton("Done", leaves = true) { dismiss() } },
        {
            DialogButton("Share…") {
                context.startActivity(Intent.createChooser(Intent(Intent.ACTION_SEND).setType("text/plain").putExtra(Intent.EXTRA_TEXT, address), null))
            }
        },
        { WorkButton("Copy Link", Kind.Primary, done = "Copied") { Clipboard.copy(context, address, secret = true) } },
    )) {
        val warning = Inks.Warning.color
        Column(verticalArrangement = Arrangement.spacedBy(20.dp)) {
            // The reason stands where the way out of it does.
            Text(buildAnnotatedString {
                if (link.emailed) append("Emailed again. ")
                link.why?.let { withStyle(SpanStyle(warning)) { append(it) } }
                append("It works for 7 days, and only for ${link.invite.email}.")
            }, Step.Body, ink = Inks.FgMuted)
            CopyField(address, copies = false)
        }
    }
}
