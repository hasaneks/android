package build.servera.app.frame

import android.content.Intent
import android.net.Uri
import androidx.browser.customtabs.CustomTabsIntent
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.draw.clip
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.unit.dp
import build.servera.app.model.FrameDialog
import build.servera.app.model.InstallationHome
import build.servera.app.model.LocalApp
import build.servera.app.model.LocalHome
import build.servera.app.model.ProjectModel
import build.servera.core.EnvironmentInfo
import build.servera.core.FullPage
import build.servera.core.Installation
import build.servera.core.Place
import build.servera.core.ProjectNote
import build.servera.core.SettingsPane
import build.servera.core.Tone
import build.servera.core.byUse
import build.servera.core.isDemo
import build.servera.core.servers.natural
import build.servera.design.Hairline
import build.servera.design.Icon
import build.servera.design.Icons
import build.servera.design.Inks
import build.servera.design.LocalTight
import build.servera.design.LocalWide
import build.servera.design.MenuButton
import build.servera.design.MenuItem
import build.servera.design.MenuSection
import build.servera.design.Segmented
import build.servera.design.ServiceIcon
import build.servera.design.Size

object Links {
    const val PRIVACY = "https://servera.build/privacy"
    const val SUPPORT = "https://servera.build/support"
    const val GUIDES = "https://github.com/servera-build/servera/tree/main/docs/guides"
}

/** Opens a page in the phone's browser. Only a web address: what an installation says is not to start another app. */
fun android.content.Context.browse(address: String) {
    val uri = Uri.parse(address)
    if (uri.scheme?.lowercase() !in setOf("https", "http")) return
    runCatching { startActivity(Intent(Intent.ACTION_VIEW, uri).addCategory(Intent.CATEGORY_BROWSABLE)) }
}

/** Opens a page over the app, in the phone's browser; whether it could. */
fun android.content.Context.browseHere(address: String): Boolean = runCatching { CustomTabsIntent.Builder().build().launchUrl(this, Uri.parse(address)) }.isSuccess

@Composable
private fun PathMenu(hint: String, name: String, menu: @Composable ColumnScope.() -> Unit, label: @Composable () -> Unit) =
    MenuButton("$hint: $name", Modifier.clip(CircleShape), menu = menu, content = label)

/** The workspace at the start of the path. Someone alone in the only one sees the product's name; a second workspace, another person, an invitation or another installation makes it a menu. */
@Composable
fun WorkspaceMenu() {
    val app = LocalApp.current
    val home = LocalHome.current
    val session = home.session
    val shared = session.workspaces.size > 1 || session.invitations.isNotEmpty() || session.alone == false
    val others = app.installations.size > 1
    if (!shared && !others) {
        // Until it is known who else is here, nothing: the name would be replaced by another.
        Box(Modifier.alpha(if (session.alone == null) 0f else 1f)) { PathLabel("Servera") }
        return
    }
    val workspace = if (shared) session.workspace else null
    val name = workspace?.name ?: home.installation.title
    PathMenu(if (workspace == null) "Installation" else "Workspace", name, {
        var first = true
        @Composable fun section(title: String? = null, content: @Composable () -> Unit) { MenuSection(title, first, content); first = false }
        if (session.invitations.isNotEmpty()) section { for (i in session.invitations) MenuItem("Join ${i.workspace ?: "Workspace"}…") { home.route.dialog = FrameDialog.Invitation(i) } }
        // Alone in one workspace, there is none to choose.
        if (shared) section { WorkspaceChoice(home) }
        if (others) section(if (shared) "Installations" else null) { InstallationChoice(home) }
        val people = shared && session.workspace != null
        if (people || session.isAdmin) section {
            if (people) MenuItem("People") { home.route.openSettings(SettingsPane.People) }
            // Workspaces run on the installation's servers: its administrator makes them.
            if (session.isAdmin) MenuItem("New Workspace…") { home.route.dialog = FrameDialog.NewWorkspace }
        }
    }) { PathLabel(name, menu = true, news = session.invitations.isNotEmpty(), image = logo(workspace?.logo)) }
}

private fun logo(address: String?): (@Composable () -> Unit)? = address?.takeIf { it.isNotEmpty() }?.let { { ProjectLogo(it, 20.dp) } }

@Composable
private fun WorkspaceChoice(home: InstallationHome) {
    for (w in home.session.workspaces) MenuItem(w.name, checked = w.id == home.session.workspace?.id) { home.session.workspaceID = w.id; home.route.home() }
}

@Composable
private fun InstallationChoice(home: InstallationHome) {
    val app = LocalApp.current
    for (other in app.installations) MenuItem(other.title, checked = other.id == home.installation.id) { app.select(other.id) }
}

/** The project in view, with the others of its workspace in the order they stand on Projects. On a phone there is room for one name: its menu holds the environments too. */
@Composable
fun ProjectMenu(project: ProjectModel, name: String) {
    val home = LocalHome.current
    val here = home.model.project(project.id)
    val several = project.environments.size > 1
    val both = several && !LocalWide.current
    PathMenu("Project", name, {
        if (both) EnvironmentChoice(project, home)
        MenuSection(first = !both) {
            for (other in home.model.projects(here?.workspaceId).orEmpty().byUse) {
                // Only what is not as it should be needs words.
                val note = ProjectNote.of(other).takeIf { it.tone == Tone.Danger || it.tone == Tone.Warning }
                MenuItem(other.name, checked = other.id == project.id, note = note?.whole, noteTone = note?.tone) { home.route.openProject(other.id, at = home.route.place.projectPlace) }
            }
        }
        if (both) EnvironmentActions(project, home)
        if (home.session.workspaces.firstOrNull { it.id == here?.workspaceId }?.role != "viewer") MenuSection { MenuItem("New Project") { home.route.show(FullPage.NewProject) } }
    }) {
        // Beside an environment, both names give up their arrow where there is little room.
        PathLabel(name, menu = !several || !LocalTight.current, image = logo(here?.logo), under = project.environment?.short.takeIf { both && project.environment?.id != project.opening?.id })
    }
}

/** The environment in view: only where there is more than one is there anything to say. */
@Composable
fun EnvironmentMenu(project: ProjectModel, leads: Boolean = false) {
    val home = LocalHome.current
    val here = project.environment
    val name = (if (LocalBrief.current) here?.short else here?.label).orEmpty()
    PathMenu("Environment", name, { EnvironmentChoice(project, home); EnvironmentActions(project, home) }) {
        PathLabel(name, leads = leads, menu = !LocalTight.current, image = if (here?.preview == null) null else { { Icon(Icons.GitPullRequest, 16.dp, Inks.FgMuted) } }, most = 224.dp)
    }
}

@Composable
private fun EnvironmentChoice(project: ProjectModel, home: InstallationHome) {
    @Composable fun row(e: EnvironmentInfo) = MenuItem(e.label, checked = e.id == project.environmentID) { home.route.go { it.copy(environment = e.id) } }
    val (previews, own) = project.environments.partition { it.preview != null }
    MenuSection(first = true) { for (e in own) row(e) }
    if (previews.isNotEmpty()) MenuSection("Pull Requests") { for (e in previews) row(e) }
}

@Composable
private fun EnvironmentActions(project: ProjectModel, home: InstallationHome) {
    val context = LocalContext.current
    val url = project.environment?.preview?.url
    val deploys = home.session.deploys(project)
    if (url == null && !deploys) return
    MenuSection {
        if (url != null) MenuItem("Open Pull Request") { context.browse(url) }
        if (deploys) MenuItem("Sync ${project.environment?.let { if (it.preview == null) it.name else "This Environment" }.orEmpty()} From…") { home.route.dialog = FrameDialog.Sync }
        if (home.session.administers(project)) MenuItem("New Environment…") { home.route.dialog = FrameDialog.NewEnvironment }
    }
}

/** The service or volume in view, with the project's other services. */
@Composable
fun ServiceMenu(project: ProjectModel, place: Place) {
    val home = LocalHome.current
    val volume = project.itemOfVolume(place.volume)
    val item = project.item(place.service)
    val preview = home.model.preview(place.service, project.id)
    val name = volume?.volumes?.firstOrNull { it.id == place.volume }?.name ?: item?.service?.name ?: preview?.name.orEmpty()
    val image: (@Composable () -> Unit)? = when {
        volume != null -> { { Icon(Icons.HardDrive, 18.dp, Inks.Fg) } }
        item != null -> { { ServiceIcon(item, 20.dp) } }
        preview != null -> { { ServiceIcon(preview, 20.dp) } }
        else -> null
    }
    // Where the path has no room for the environment, one that is not the usual one stands under the name.
    val under = project.environment?.takeIf { (!LocalWide.current || LocalTight.current || LocalBrief.current) && it.id != project.opening?.id }?.short
    val others = project.services.orEmpty()
    // Alone in its project, it is only its name.
    if (others.size < 2) return PathLabel(name, image = image, under = under)
    PathMenu(if (volume == null) "Service" else "Volume", name, {
        for (other in others.sortedWith { a, b -> natural(a.service.name, b.service.name) }) {
            val word = other.condition.word.takeIf { it.tone == Tone.Danger || it.tone == Tone.Warning }
            MenuItem(other.service.name, checked = volume == null && other.id == place.service, note = word?.label, noteTone = word?.tone) { home.route.openService(other.id, home.route.place.servicePlace) }
        }
    }) { PathLabel(name, menu = true, image = image, under = under) }
}

/** Who is signed in, what is theirs wherever they are, and the way out. */
@Composable
fun AccountMenu() {
    val app = LocalApp.current
    val home = LocalHome.current
    val context = LocalContext.current
    val installation: Installation = home.installation
    val user = home.session.user
    val name = listOf(user?.name, installation.userName, user?.email).firstOrNull { !it.isNullOrEmpty() } ?: "Account"
    var help by remember { mutableStateOf(false) }
    MenuButton("Account", Modifier.clip(CircleShape).testTag("account"), menu = {
        MenuSection(first = true) { MenuItem(name) { home.route.openSettings(SettingsPane.You) } }
        // Outside a project the path names these, and is the menu of the others.
        if (home.route.place.project != null) {
            val workspaces = home.session.workspaces.size > 1
            if (workspaces) MenuSection { WorkspaceChoice(home) }
            if (app.installations.size > 1) MenuSection(if (workspaces) "Installations" else null) { InstallationChoice(home) }
        }
        Hairline(Modifier.padding(vertical = 4.dp))
        Box(Modifier.fillMaxWidth().padding(horizontal = 12.dp, vertical = 6.dp)) {
            Segmented("Appearance", app.appearance, listOf("light" to "Light", "dark" to "Dark", "automatic" to "Auto"), onSelect = app::look)
        }
        MenuSection {
            // A menu inside a menu would hide this one: its lines open here.
            Row(Modifier.fillMaxWidth().clickable { help = !help }.padding(horizontal = 16.dp, vertical = 13.dp), Arrangement.SpaceBetween, Alignment.CenterVertically) {
                build.servera.design.Text("Help", build.servera.design.Step.Body, ink = Inks.Fg)
                Icon(if (help) Icons.ChevronUp else Icons.ChevronDown, 14.dp, Inks.FgSubtle)
            }
            if (help) {
                MenuItem("Guides") { context.browse(Links.GUIDES) }
                MenuItem("Help and Support") { context.browse(Links.SUPPORT) }
                MenuItem("Privacy Policy") { context.browse(Links.PRIVACY) }
                MenuItem("Licences") { home.route.dialog = FrameDialog.Licences }
            }
        }
        MenuSection {
            MenuItem("Connect Another…") { home.route.dialog = FrameDialog.Connect }
            MenuItem(if (installation.isDemo) "Leave Demo…" else "Sign Out…") { home.route.dialog = FrameDialog.SignOut }
        }
    }) { Box(Modifier.size(Size.Target), Alignment.Center) { Avatar(name, user?.avatar) } }
}
