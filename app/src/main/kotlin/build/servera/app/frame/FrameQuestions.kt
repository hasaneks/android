package build.servera.app.frame

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import build.servera.app.entrance.WelcomePage
import build.servera.app.model.FrameDialog
import build.servera.app.model.LocalApp
import build.servera.app.model.LocalHome
import build.servera.app.pages.home.RecentlyDeletedDialog
import build.servera.app.pages.project.NewEnvironmentDialog
import build.servera.app.pages.project.ReviewChanges
import build.servera.app.pages.project.SyncDialog
import build.servera.app.pages.servers.AddServerDialog
import build.servera.core.APIClient
import build.servera.core.Id
import build.servera.core.Me
import build.servera.core.attempt
import build.servera.core.isDemo
import build.servera.design.CancelButton
import build.servera.design.Dialog
import build.servera.design.DialogFrame
import build.servera.design.DialogSize
import build.servera.design.Field
import build.servera.design.FormField
import build.servera.design.Inks
import build.servera.design.Kind
import build.servera.design.LocalDismiss
import build.servera.design.Pane
import build.servera.design.QuestionFrame
import build.servera.design.SwitchRow
import build.servera.design.WorkButton
import build.servera.design.largeType
import kotlinx.coroutines.async
import kotlinx.coroutines.coroutineScope
import kotlinx.serialization.Serializable

/** The dialogs that belong to no page. */
@Composable
fun FrameQuestions() {
    val home = LocalHome.current
    val app = LocalApp.current
    val route = home.route
    val dialog = route.dialog
    val close = { route.dialog = null }
    val project = route.place.project?.let(home.model::open)
    when (dialog) {
        null -> {}
        FrameDialog.NewWorkspace -> Dialog(close) { NewWorkspaceDialog() }
        is FrameDialog.Invitation -> Dialog(close, DialogSize.Small) { InvitationDialog(dialog.invitation) }
        FrameDialog.Deleted -> Dialog(close, DialogSize.Large) { RecentlyDeletedDialog() }
        FrameDialog.NewEnvironment -> if (project != null) Dialog(close) { NewEnvironmentDialog(project) }
        FrameDialog.Sync -> if (project != null) Dialog(close, DialogSize.Large, scrolls = largeType) { SyncDialog(project) }
        FrameDialog.Review -> if (project != null) Dialog(close, DialogSize.Large, scrolls = largeType) { ReviewChanges(project) }
        FrameDialog.AddServer -> Dialog(close, DialogSize.Large) { AddServerDialog() }
        FrameDialog.SignOut -> Dialog(close, DialogSize.Small) { SignOutDialog() }
        FrameDialog.Licences -> Dialog(close, DialogSize.Large, scrolls = false) { LicencesDialog() }
        // It is the first page again, so it is shown as that.
        FrameDialog.Connect -> Box(Modifier.fillMaxSize().background(Inks.Bg.color)) {
            WelcomePage(onLink = { close(); app.offered = it }, onDemo = { close(); app.startDemo() }, onClose = close)
        }
    }
}

/** The way out of an installation, or of the demo. */
@Composable
private fun SignOutDialog() {
    val app = LocalApp.current
    val installation = LocalHome.current.installation
    val dismiss = LocalDismiss.current
    val demo = installation.isDemo
    QuestionFrame(if (demo) "Leave the demo?" else "Sign out of ${installation.title}?", if (demo) "Leave Demo" else "Sign Out", if (demo) null else "Your projects keep running.", danger = false) {
        dismiss()
        app.unpair(installation)
    }
}

/** An invitation is taken or declined; closing it leaves it for later. */
@Composable
private fun InvitationDialog(invitation: Me.Invitation) {
    val home = LocalHome.current
    val dismiss = LocalDismiss.current
    var answering by remember { mutableStateOf(false) }
    val role = invitation.role ?: "member"
    val a = if (role == "owner" || role == "admin") "an $role" else "a $role"
    suspend fun answer(join: Boolean) {
        answering = true
        try {
            if (join) {
                val accepted: Accepted = home.client.act("POST", "/me/invites/${invitation.id}/accept")
                home.session.load()
                home.session.workspaceID = accepted.workspaceId
                home.model.load()
                home.route.home()
            } else {
                home.client.post("/me/invites/${invitation.id}/decline")
                home.session.load()
            }
            dismiss()
        } finally { answering = false }
    }
    DialogFrame("Join ${invitation.workspace ?: "the workspace"}?", invitation.invitedBy?.let { "$it invited you as $a." } ?: "You are invited as $a.", actions = listOf(
        { WorkButton("Decline", enabled = !answering) { answer(false) } },
        { WorkButton("Join", Kind.Primary, enabled = !answering) { answer(true) } },
    ))
}

@Serializable private data class Accepted(val workspaceId: Id)
@Serializable private data class NewWorkspace(val name: String, val github: List<String>)
@Serializable private data class Created(val id: Id, val name: String)

/** A name, and the installation's Git accounts it may use: all of them, unless one is turned off. */
@Composable
private fun NewWorkspaceDialog() {
    val home = LocalHome.current
    val dismiss = LocalDismiss.current
    var accounts by remember { mutableStateOf(emptyList<GitAccount>()) }
    var name by remember { mutableStateOf("") }
    var off by remember { mutableStateOf(emptySet<String>()) }
    LaunchedEffect(Unit) { accounts = GitAccount.all(home.client) }
    DialogFrame("New Workspace", actions = listOf({ CancelButton() }, {
        WorkButton("Create", Kind.Primary) {
            // With those still on their way left out, the workspace could deploy from nowhere.
            if (accounts.isEmpty()) accounts = GitAccount.all(home.client)
            val created: Created = home.client.call("POST", "/workspaces", NewWorkspace(name.trim(), accounts.map { it.id }.filter { it !in off }))
            home.session.load()
            home.session.workspaceID = created.id
            dismiss()
            home.route.home()
            home.toasts.show("${created.name} created")
        }
    })) {
        Column(verticalArrangement = Arrangement.spacedBy(24.dp)) {
            FormField("Name", wants = if (name.isBlank()) "Enter a name" else null) { Field("Name", name, { name = it.take(60) }, focusesFirst = true) }
            if (accounts.isNotEmpty()) FormField("Can deploy from") {
                Pane { for (account in accounts) SwitchRow(account.name, account.id !in off, if (account.twin) account.host else null) { on -> off = if (on) off - account.id else off + account.id } }
            }
        }
    }
}

/** An account of a Git host the installation is connected to. */
class GitAccount(val id: String, val name: String, val host: String, /** Another one has the same name: then its host tells them apart. */ val twin: Boolean = false) {
    @Serializable private data class Status(val installations: List<App>? = null, val staticToken: Boolean? = null) { @Serializable data class App(val account: String) }
    @Serializable private data class Connection(val id: Id, val kind: String, val flavor: String? = null, val name: String, val account: String)

    companion object {
        private val hosts = mapOf("github" to "GitHub", "gitlab" to "GitLab", "gitea" to "Gitea", "forgejo" to "Forgejo")
        suspend fun all(client: APIClient): List<GitAccount> = coroutineScope {
            val github = async { attempt { client.get<Status>("/github") } }
            val others = attempt { client.get<List<Connection>>("/git/connections") }.orEmpty()
            val status = github.await()
            val list = buildList {
                status?.installations?.forEach { add(GitAccount(it.account.lowercase(), it.account, "GitHub")) }
                if (status?.staticToken == true) add(GitAccount("@token", "Access token", "GitHub"))
                others.forEach { add(GitAccount("${it.kind}:${it.id}", it.name, "${it.account} on ${hosts[it.flavor ?: it.kind] ?: it.kind}")) }
            }
            list.map { a -> GitAccount(a.id, a.name, a.host, list.count { it.name == a.name } > 1) }
        }
    }
}
