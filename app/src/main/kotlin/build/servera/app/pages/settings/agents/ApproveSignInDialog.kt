package build.servera.app.pages.settings.agents

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.selection.selectableGroup
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.input.KeyboardCapitalization
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.unit.dp
import build.servera.app.model.LocalHome
import build.servera.app.model.OwnerCheck
import build.servera.app.pages.settings.FactList
import build.servera.core.APIError
import build.servera.core.Format
import build.servera.core.Unread
import build.servera.core.settings.WaitingTerminal
import build.servera.core.settings.answerTerminal
import build.servera.core.settings.waitingTerminal
import build.servera.design.CancelButton
import build.servera.design.Choice
import build.servera.design.DialogFrame
import build.servera.design.Field
import build.servera.design.FormField
import build.servera.design.Inks
import build.servera.design.Kind
import build.servera.design.LocalDismiss
import build.servera.design.Step
import build.servera.design.Text
import build.servera.design.WorkButton
import kotlinx.coroutines.CancellationException

/**
 * Allows a `servera login`, a person's or an agent's: the code is read off the terminal and typed here, never
 * taken from a link, and saying yes asks for the phone's owner.
 */
@Composable
fun ApproveSignInDialog(approved: suspend () -> Unit) {
    val home = LocalHome.current
    val dismiss = LocalDismiss.current
    var code by remember { mutableStateOf("") }
    var found by remember { mutableStateOf<WaitingTerminal?>(null) }
    // What it is for, once chosen: before that, an agent is for its project and a person for everything.
    var picked by remember { mutableStateOf<Boolean?>(null) }
    var problem by remember { mutableStateOf<String?>(null) }

    suspend fun look() {
        try {
            val answer = home.client.waitingTerminal(code)
            if (answer.approved) problem = "This terminal is signed in already." else { problem = null; found = answer }
        } catch (e: CancellationException) { throw e } catch (e: Exception) {
            problem = if (e is APIError && e.status == 404) "This code is not right, or it has expired." else Unread.why(e)
        }
    }

    val waiting = found
    if (waiting == null) {
        DialogFrame("Sign In a Terminal", "Enter the code it shows.", actions = listOf({ CancelButton() }, { WorkButton("Continue", Kind.Primary) { look() } })) {
            FormField("Code", error = problem, wants = if (code.length == 9) null else "Enter the whole code") {
                Field(
                    "Code", code, { typed -> WaitingTerminal.neat(typed).let { if (it != code) { code = it; problem = null } } }, prompt = "XXXX-XXXX", mono = true, wrong = problem != null,
                    focusesFirst = true, keyboard = KeyboardType.Ascii, capitals = KeyboardCapitalization.Characters,
                )
            }
        }
        return
    }

    val me = home.session.user?.email ?: "you"
    val project = waiting.project
    val onlyProject = project != null && picked ?: !waiting.agent.isNullOrEmpty()
    suspend fun answer(approve: Boolean) {
        if (approve && !OwnerCheck.confirm("Sign in ${waiting.who}", asked = true)) return
        problem = null
        try { home.client.answerTerminal(waiting, approve, project?.id?.takeIf { onlyProject }) }
        catch (e: CancellationException) { throw e } catch (e: Exception) {
            // It ran out while they were reading: a new one is asked for.
            if (e is APIError && e.status == 404) { code = ""; found = null; problem = "This code has expired. Enter a new one." } else problem = Unread.why(e)
            return
        }
        dismiss()
        approved()
    }
    DialogFrame(
        "Allow This Terminal?", if (project == null) "${waiting.who} asks to do everything $me can." else "${waiting.who} asks to sign in as $me.",
        actions = listOf({ WorkButton("Don’t Allow") { answer(false) } }, { WorkButton("Allow", Kind.Primary) { answer(true) } }),
    ) {
        Column(verticalArrangement = Arrangement.spacedBy(20.dp)) {
            if (project != null) Column(Modifier.selectableGroup().semantics { contentDescription = "What is it for?" }, Arrangement.spacedBy(8.dp)) {
                Choice("My agent, on this project", onlyProject, "Only ${project.name}, for 30 days") { picked = true }
                Choice("Me, everywhere", !onlyProject, "Everything you can do") { picked = false }
            }
            FactList(listOf("Code" to waiting.userCode, "Address" to waiting.address, "Requested" to Format.ago(waiting.createdAt)))
            Text(problem ?: "Did someone send you this code? Do not allow it.", Step.Caption, ink = if (problem == null) Inks.FgMuted else Inks.Danger)
        }
    }
}
