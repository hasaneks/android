package build.servera.app.pages.settings.people

import androidx.compose.foundation.layout.Box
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
import build.servera.app.frame.WhileSeen
import build.servera.app.model.FrameDialog
import build.servera.app.model.InstallationHome
import build.servera.app.model.LocalHome
import build.servera.app.pages.add.AddShelf
import build.servera.app.pages.add.TemplatesDialog
import build.servera.app.pages.settings.FactsMenu
import build.servera.app.pages.settings.KeptItem
import build.servera.app.pages.settings.ListAction
import build.servera.app.pages.settings.NamePictureDialog
import build.servera.app.pages.settings.NamedRow
import build.servera.app.pages.settings.NewPicture
import build.servera.app.pages.settings.PaneMenu
import build.servera.app.pages.settings.ReadsAgain
import build.servera.app.pages.settings.RowLead
import build.servera.app.pages.settings.UnknownPerson
import build.servera.app.pages.settings.act
import build.servera.app.pages.settings.isPrivate
import build.servera.app.pages.settings.lit
import build.servera.core.Format
import build.servera.core.Me
import build.servera.core.Place
import build.servera.core.SettingsPane
import build.servera.core.Tone
import build.servera.core.Unread
import build.servera.core.settings.CreatedInvite
import build.servera.core.settings.Invite
import build.servera.core.settings.Member
import build.servera.core.settings.Members
import build.servera.core.settings.PeopleRules
import build.servera.core.settings.invite
import build.servera.design.Clipboard
import build.servera.design.Dialog
import build.servera.design.EmptyRow
import build.servera.design.EmptyState
import build.servera.design.Groups
import build.servera.design.Icon
import build.servera.design.Icons
import build.servera.design.MenuItem
import build.servera.design.MenuSection
import build.servera.design.Pane
import build.servera.design.PaneRow
import build.servera.design.QuestionFrame
import build.servera.design.SkeletonRows
import build.servera.design.UnreadRow
import java.util.UUID
import kotlinx.coroutines.CancellationException

private const val FIRST = 8

/** Who is in the workspace, and what is the workspace's: its name, how people sign in, what they did. */
@Composable
fun PeoplePane() {
    val session = LocalHome.current.session
    val workspace = session.workspace
    if (workspace != null) key(workspace.id) {
        Groups {
            PeopleList(workspace)
            if (session.isWorkspaceAdmin || session.isAdmin) WorkspaceRows(workspace)
        }
    } else if (session.user != null) EmptyState("You are in no workspace", "An invitation brings you into one.") else UnknownPerson()
}

private sealed interface Ask {
    data class Invitation(val link: CreatedInvite?) : Ask
    data class Remove(val member: Member) : Ask
    data object Leave : Ask
}

/** Everyone in the workspace with their role, and who was invited to it. */
@Composable
private fun PeopleList(workspace: Me.Workspace) {
    val home = LocalHome.current
    val session = home.session
    val client = home.client
    val context = LocalContext.current
    val path = "/workspaces/${workspace.id}"
    val mine = workspace.role ?: "viewer"
    val me = session.user?.id
    var found by remember { mutableStateOf<Members?>(null) }
    var failure by remember { mutableStateOf<String?>(null) }
    var all by remember { mutableStateOf(false) }
    var asking by remember { mutableStateOf<Ask?>(null) }
    var fresh by remember { mutableStateOf<UUID?>(null) }
    // The invitation that gets a new link.
    var renewing by remember { mutableStateOf<UUID?>(null) }

    suspend fun load() {
        try { found = client.get("$path/members"); failure = null }
        catch (e: CancellationException) { throw e } catch (e: Exception) { if (found == null) failure = Unread.why(e) }
    }
    WhileSeen(workspace.id) { load() }
    ReadsAgain { session.load(); load() }

    fun give(role: String, member: Member) = home.act { try { client.send("PATCH", "$path/members/${member.userId}", body = mapOf("role" to role)) } finally { load() } }
    fun withdraw(invite: Invite) = home.act { try { client.delete("$path/invites/${invite.id}") } finally { load() } }
    fun again(invite: Invite) = home.act {
        renewing = invite.id
        try {
            val sent = client.invite(workspace.id, invite.email, invite.role)
            fresh = sent.invite.id
            asking = Ask.Invitation(sent)
        } finally { renewing = null; load() }
    }

    @Composable fun row(member: Member, same: Set<String>, onlyOwner: Boolean) {
        val isMe = member.userId == me
        val manages = !isMe && PeopleRules.mayManage(mine, member.role)
        val disabled = member.disabled == true
        val label = PeopleRules.label(member.role)
        NamedRow(
            member.who, aside = if (isMe) "you" else null, note = if (member.name in same) member.email else null, value = if (disabled) "Disabled" else label,
            lead = { Box(Modifier.alpha(if (disabled) 0.5f else 1f)) { Avatar(member.who, member.avatar, 32.dp) } },
        ) {
            FactsMenu("More for ${member.who}", listOf(
                if (member.name.isEmpty()) null else member.email,
                if (disabled) "$label, disabled by the identity provider" else null,
                "Joined ${Format.ago(member.joinedAt)}",
                if (member.managed == true) "Role given by a group" else null,
            )) {
                if (manages) for (role in PeopleRules.roles(mine).reversed()) MenuItem(role.label, checked = role.role == member.role) { give(role.role, member) }
                MenuSection(first = !manages) { MenuItem("Copy Email") { Clipboard.copy(context, member.email) } }
                if (isMe) MenuSection { KeptItem("Leave Workspace…", if (member.role == "owner" && onlyOwner) "You are its only owner" else null) { asking = Ask.Leave } }
                else if (manages) MenuSection { MenuItem("Remove…", danger = true) { asking = Ask.Remove(member) } }
            }
        }
    }

    @Composable fun row(invite: Invite) {
        val again = renewing == invite.id
        val mailed = invite.notMailed != true
        NamedRow(
            invite.email, value = if (again) "Inviting again…" else if (mailed) "Invited" else "Not mailed", valueTone = if (mailed || again) null else Tone.Warning,
            modifier = Modifier.lit(fresh == invite.id), lead = { RowLead(32.dp) { Icon(Icons.Mail, 20.dp) } },
        ) {
            FactsMenu("More for ${invite.email}", listOf(
                PeopleRules.label(invite.role),
                "Invited ${Format.ago(invite.createdAt)}${invite.invitedBy?.takeIf { it.isNotEmpty() }?.let { " by $it" }.orEmpty()}",
                "Works until ${Format.shortDate(invite.expiresAt)}",
            )) {
                MenuItem("New Link", enabled = !session.isPrivate && renewing == null) { again(invite) }
                MenuSection { MenuItem("Withdraw", danger = true) { withdraw(invite) } }
            }
        }
    }

    val people = found
    val why = failure
    if (people == null) { if (why != null) Pane { UnreadRow("People", why) { load() } } else SkeletonRows(3, marks = true) }
    else {
        val members = remember(people, me) { PeopleRules.inOrder(people.members, me) }
        val same = remember(members) { PeopleRules.sharedNames(members) }
        val shown = if (all || members.size <= FIRST + 1) members else members.take(FIRST)
        val onlyOwner = members.count { it.role == "owner" } == 1
        Pane {
            for (member in shown) key(member.userId) { row(member, same, onlyOwner) }
            if (shown.size < members.size) ListAction("Show ${members.size - shown.size} More", Icons.ChevronDown, 32.dp) { all = true }
            if (session.isWorkspaceAdmin) {
                for (invite in people.invites.orEmpty()) key(invite.id) { row(invite) }
                if (session.isPrivate) EmptyRow("People can be invited once this installation is published")
                else ListAction("Invite People", Icons.Plus, 32.dp) { asking = Ask.Invitation(null) }
            }
        }
    }

    Dialog(asking, { asking = null }) { asked ->
        when (asked) {
            is Ask.Invitation -> InviteDialog(workspace, asked.link) { sent -> fresh = sent.invite.id; home.act { load() } }
            is Ask.Remove -> QuestionFrame("Remove ${asked.member.who}?", "Remove", "They lose access to ${workspace.name} at once. Their account stays, and they can be invited again.") {
                client.delete("$path/members/${asked.member.userId}")
                asking = null
                load()
            }
            Ask.Leave -> QuestionFrame("Leave ${workspace.name}?", "Leave", "Its projects leave your list. An owner or an admin can invite you back.") {
                if (me == null) return@QuestionFrame
                client.delete("$path/members/$me")
                asking = null
                home.goElsewhere(workspace)
                home.toasts.show("You left ${workspace.name}")
            }
        }
    }
}

/** The rest of People: the workspace itself, how people sign in and what they did. Each row is there for who may use it. */
@Composable
private fun WorkspaceRows(workspace: Me.Workspace) {
    val home = LocalHome.current
    val session = home.session
    val path = "/workspaces/${workspace.id}"
    val owns = workspace.role == "owner"
    var editing by remember { mutableStateOf(false) }
    var deleting by remember { mutableStateOf(false) }
    var listing by remember { mutableStateOf(false) }
    val shelf = AddShelf.of(home)
    val templates = shelf.saved(workspace.id).data.orEmpty()
    WhileSeen(workspace.id) { shelf.readSaved(workspace.id) }
    // What the server would refuse is said before anybody asks.
    val kept = if (session.workspaces.size < 2) "It is your only one"
    else home.model.projects.orEmpty().count { it.workspaceId == workspace.id }.takeIf { it > 0 }?.let { "It has ${Format.plural(it, "project")}" }

    Pane {
        // Workspaces run on the installation's servers: its administrator makes them. Owners delete theirs.
        PaneRow("Workspace", value = workspace.name, onClick = if (session.isWorkspaceAdmin) { { editing = true } } else null, trail = if (!session.isAdmin && !owns) null else { {
            PaneMenu("More for the workspace") {
                if (session.isWorkspaceAdmin) MenuItem("Name and Picture…") { editing = true }
                if (session.isAdmin) MenuItem("New Workspace…") { home.route.dialog = FrameDialog.NewWorkspace }
                if (owns) MenuSection { KeptItem("Delete Workspace…", kept) { deleting = true } }
            }
        } })
        if (session.isWorkspaceAdmin && templates.isNotEmpty()) PaneRow("Templates", value = Format.count(templates.size), onClick = { listing = true })
        if (session.isAdmin && session.knowsAdministrators == true) PaneRow("Administrators", onClick = { home.route.openSettings(SettingsPane.Administrators) })
        if (session.isAdmin) PaneRow("Sign-In", onClick = { home.route.openSettings(SettingsPane.SignIn) })
        if (session.isWorkspaceAdmin) PaneRow("Activity Log", onClick = { home.route.openSettings(SettingsPane.Activity) })
    }
    if (listing) Dialog({ listing = false }) { TemplatesDialog(shelf, workspace.id) }
    if (editing) Dialog({ editing = false }) {
        NamePictureDialog(workspace.name, workspace.logo, person = false, longest = 60) { name, picture ->
            when (picture) {
                NewPicture.Kept -> {}
                NewPicture.Gone -> home.client.delete("$path/logo")
                is NewPicture.New -> home.client.upload("PUT", "$path/logo", picture.data, "image/png")
            }
            if (name != null) home.client.send("PATCH", path, body = mapOf("name" to name))
            session.load()
        }
    }
    if (deleting) Dialog({ deleting = false }) {
        QuestionFrame("Delete ${workspace.name}?", "Delete", "Everyone in it loses it. It cannot be put back.", typing = workspace.name) {
            home.client.delete(path)
            deleting = false
            home.goElsewhere(workspace)
            home.toasts.show("${workspace.name} deleted")
        }
    }
}

/** Goes to another workspace once this one is left or gone. */
private suspend fun InstallationHome.goElsewhere(from: Me.Workspace) {
    session.workspaces.firstOrNull { it.id != from.id }?.let { session.workspaceID = it.id }
    session.load()
    model.load()
    route.go(Place())
}
