package build.servera.app.pages.settings.people

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import build.servera.app.frame.Avatar
import build.servera.app.model.LocalHome
import build.servera.app.frame.WhileSeen
import build.servera.app.pages.settings.FactsMenu
import build.servera.app.pages.settings.KeptItem
import build.servera.app.pages.settings.ListAction
import build.servera.app.pages.settings.NamedRow
import build.servera.app.pages.settings.ProblemNote
import build.servera.app.pages.settings.ReadsAgain
import build.servera.app.pages.settings.isPrivate
import build.servera.app.pages.settings.lit
import build.servera.app.pages.settings.rememberProof
import build.servera.core.APIError
import build.servera.core.SettingsPane
import build.servera.core.Unread
import build.servera.core.settings.Administrators
import build.servera.core.settings.PeopleRules
import build.servera.core.settings.Person
import build.servera.core.settings.addAdministrator
import build.servera.core.settings.administrators
import build.servera.core.settings.removeAdministrator
import build.servera.design.CancelButton
import build.servera.design.Clipboard
import build.servera.design.Dialog
import build.servera.design.DialogFrame
import build.servera.design.EmptyRow
import build.servera.design.EmptyState
import build.servera.design.Icons
import build.servera.design.Kind
import build.servera.design.LocalDismiss
import build.servera.design.MenuItem
import build.servera.design.MenuSection
import build.servera.design.Pane
import build.servera.design.PickList
import build.servera.design.QuestionFrame
import build.servera.design.SkeletonRows
import build.servera.design.TickLine
import build.servera.design.UnreadRow
import build.servera.design.WantsLine
import build.servera.design.WorkButton
import java.util.UUID
import kotlinx.coroutines.CancellationException

private sealed interface Asked {
    data object Add : Asked
    data class Remove(val person: Person) : Asked
}

/** Who administers the installation (the server's ADR 0128): everything on every server, and who else does. */
@Composable
fun AdministratorsPane() {
    val home = LocalHome.current
    val session = home.session
    val client = home.client
    val context = LocalContext.current
    val me = session.user?.id
    val proof = rememberProof()
    var found by remember { mutableStateOf<Administrators?>(null) }
    var failure by remember { mutableStateOf<Exception?>(null) }
    var asking by remember { mutableStateOf<Asked?>(null) }
    var fresh by remember { mutableStateOf<UUID?>(null) }

    suspend fun load() {
        // They may have become one since: a notification that says so leads here.
        if (session.user != null && !session.isAdmin) { session.load(); if (!session.isAdmin) return }
        try { found = client.administrators(); failure = null }
        catch (e: CancellationException) { throw e } catch (e: Exception) {
            // Somebody else took the role: what is an administrator's goes.
            if ((e as? APIError)?.status == 403) session.load()
            if (found == null) failure = e
        }
    }
    /** The list is not what it was, or the role went meanwhile: then there is nothing left to ask. */
    suspend fun refused() {
        load()
        if (!session.isAdmin) asking = null
    }
    WhileSeen(home) { load() }
    ReadsAgain { load() }

    @Composable fun row(person: Person, count: Int) = NamedRow(
        person.who, aside = if (person.userId == me) "you" else null, note = person.email.takeIf { person.name.isNotEmpty() }, value = if (person.disabled == true) "Disabled" else null,
        modifier = Modifier.lit(fresh == person.userId), lead = { Box(Modifier.alpha(if (person.disabled == true) 0.5f else 1f)) { Avatar(person.who, person.avatar, 32.dp) } },
    ) {
        FactsMenu("More for ${person.who}", listOf(if (person.disabled == true) "Disabled by the identity provider" else null)) {
            MenuItem("Copy Email") { Clipboard.copy(context, person.email) }
            MenuSection { KeptItem("Remove as Administrator…", PeopleRules.kept(person, count)) { asking = Asked.Remove(person) } }
        }
    }

    val all = found
    val why = failure
    if (!session.isAdmin && session.user != null) EmptyState("Only administrators can open this")
    else if (all != null) Pane {
        for (person in all.administrators) key(person.userId) { row(person, all.administrators.size) }
        if (all.people.isEmpty()) EmptyRow(if (session.isPrivate) "People can be invited once this installation is published" else "Everybody else needs an account first: invite them under People")
        else ListAction("Add Administrator…", Icons.Plus, 32.dp) { asking = Asked.Add }
    }
    else if ((why as? APIError)?.status == 404) EmptyState("Administrators need a newer Servera", "Update this installation in Settings, Updates.")
    else if (why != null) Pane { UnreadRow("Administrators", Unread.why(why)) { load() } }
    else SkeletonRows(2, marks = true)

    Dialog(asking, { asking = null }) { asked ->
        when (asked) {
            Asked.Add -> AddAdministratorDialog(found?.people.orEmpty(), ::refused) { fresh = it; load() }
            is Asked.Remove -> {
                val mine = asked.person.userId == me
                QuestionFrame(
                    if (mine) "Stop Being an Administrator?" else "Remove ${asked.person.who} as Administrator?", "Remove",
                    if (mine) "You lose the servers and the installation’s settings at once. Your account and your workspaces stay. Another administrator can add you again."
                    else "They lose the servers and the installation’s settings at once. Their account and their workspaces stay.",
                ) {
                    try { proof.run { client.removeAdministrator(asked.person.userId) } } catch (e: APIError) {
                        refused()
                        if (session.isAdmin) throw e else return@QuestionFrame
                    }
                    asking = null
                    if (mine) {
                        // This page is an administrator's too.
                        home.route.openSettings(SettingsPane.People)
                        session.load()
                    } else load()
                }
            }
        }
    }
}

/** Makes somebody who has an account an administrator of the installation. `refused`: it said no, so what this was opened with is read again. */
@Composable
private fun AddAdministratorDialog(people: List<Person>, refused: suspend () -> Unit, added: suspend (UUID) -> Unit) {
    val home = LocalHome.current
    val dismiss = LocalDismiss.current
    val proof = rememberProof()
    var who by remember { mutableStateOf(people.singleOrNull()?.userId) }
    var failure by remember { mutableStateOf<Exception?>(null) }
    // Nobody, once somebody else made them one.
    val chosen = people.firstOrNull { it.userId == who }?.userId
    DialogFrame("Add Administrator", "An administrator can do everything on every server of this installation, and add and remove other administrators.", actions = listOf(
        { CancelButton() },
        {
            WorkButton("Add", Kind.Primary) {
                failure = null
                val id = chosen ?: return@WorkButton
                try { proof.run { home.client.addAdministrator(id) } } catch (e: CancellationException) { throw e } catch (e: Exception) {
                    if (e is APIError) refused()
                    if (home.session.isAdmin) failure = e
                    return@WorkButton
                }
                dismiss()
                added(id)
            }
        },
    )) {
        Column(verticalArrangement = Arrangement.spacedBy(20.dp)) {
            WantsLine("Person", if (chosen == null) "Choose a person" else null) {
                PickList { for (person in people) TickLine(person.who, who == person.userId, note = person.email.takeIf { person.name.isNotEmpty() }, one = true) { who = person.userId; failure = null } }
            }
            ProblemNote(failure, "administrators")
        }
    }
}
