package build.servera.app.pages.project.settings

import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import build.servera.app.frame.WhileSeen
import build.servera.app.model.LocalHome
import build.servera.app.model.ProjectModel
import build.servera.app.pages.project.DeleteEnvironmentDialog
import build.servera.app.pages.project.NewEnvironmentDialog
import build.servera.app.pages.project.RenameEnvironmentDialog
import build.servera.core.EnvironmentInfo
import build.servera.core.ProjectGroup
import build.servera.core.Tone
import build.servera.core.said
import build.servera.design.ActionRow
import build.servera.design.Confirm
import build.servera.design.Dialog
import build.servera.design.DialogSize
import build.servera.design.Groups
import build.servera.design.Icons
import build.servera.design.MenuItem
import build.servera.design.Pane
import build.servera.design.PaneRow
import build.servera.design.RowMenu
import build.servera.design.Switch
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch

/** The project's environments, the previews its pull requests get, and what GitHub is shown of a build. */
@Composable
fun EnvironmentsPane(project: ProjectModel) {
    val home = LocalHome.current
    val details = project.project ?: return
    val admin = home.session.administers(project)
    val previews = remember(project) { PreviewsModel(project) }
    val fresh = remember { FreshRow() }
    var all by remember { mutableStateOf(false) }
    var adding by remember { mutableStateOf(false) }
    var renaming by remember { mutableStateOf<EnvironmentInfo?>(null) }
    var deleting by remember { mutableStateOf<EnvironmentInfo?>(null) }
    // Pull requests come and go by themselves.
    WhileSeen(project) { while (true) { previews.load(); delay(15_000) } }

    Groups(Modifier.ledTo(ProjectGroup.Environments)) {
        // Its own, and a preview that no pull request stands for, so that it can be deleted.
        val own = project.environments.filter { it.preview == null }
        val listed = previews.previews?.previews?.mapNotNull { it.environmentId }?.toSet()
        val lost = if (listed != null || previews.failure != null) project.environments.filter { it.preview != null && listed?.contains(it.id) != true } else emptyList()
        val rows = own + lost
        val shown = rows.firstOnes(all)
        Pane("Environments") {
            for (environment in shown) key(environment.id) {
                PaneRow(
                    environment.name, value = environment.preview?.title, onClick = { home.route.openProject(project.id, environment.id) }, modifier = Modifier.fresh(fresh, environment.id),
                    trail = if (!admin) null else { {
                        RowMenu("More for ${environment.name}") {
                            MenuItem("Rename…") { renaming = environment }
                            // A project keeps one, and previews are copies of one.
                            if (environment.preview != null || own.size > 1) MenuItem("Delete…", danger = true) { deleting = environment }
                        }
                    } },
                )
            }
            MoreRow(rows.size - shown.size) { all = true }
            if (admin) ActionRow("New Environment", Icons.Plus) { adding = true }
        }
        PreviewsGroup(project, previews, { deleting = it }) {
            if (previews.known && previews.previews?.tellsGitHub(previews.reach) == true || details.githubBuildLogs) BuildLogs(project, details.githubBuildLogs, admin)
        }
    }
    if (adding) Dialog({ adding = false }) { NewEnvironmentDialog(project) { all = true; fresh.mark(it) } }
    Dialog(renaming, { renaming = null }) { environment -> RenameEnvironmentDialog(project, environment) { fresh.mark(environment.id) } }
    Dialog(deleting, { deleting = null }, DialogSize.Small) { DeleteEnvironmentDialog(project, it) { previews.load() } }
}

/**
 * A failed build's last lines in its GitHub check (ADR 0064): off unless chosen, since everyone who reads the
 * repository reads the check. Public repositories never get them.
 */
@Composable
private fun BuildLogs(project: ProjectModel, on: Boolean, admin: Boolean) {
    val home = LocalHome.current
    val title = "Build logs on GitHub"
    var asking by remember { mutableStateOf(false) }
    var wanted by remember { mutableStateOf<Boolean?>(null) }
    // Why it could not be turned off.
    var problem by remember { mutableStateOf<String?>(null) }

    suspend fun set(next: Boolean) {
        wanted = next
        try {
            project.client.send("PATCH", "/projects/${project.id}", body = mapOf("githubBuildLogs" to next))
            project.load()
        } finally { wanted = null }
    }

    if (!admin) return PaneRow(title, value = if (on) "On" else "Off")
    PaneRow(title, note = problem, tone = Tone.Danger, trail = {
        Switch(wanted ?: on, title) { next ->
            problem = null
            if (next) asking = true
            else home.saving.launch { try { set(false) } catch (e: CancellationException) { throw e } catch (e: Exception) { problem = e.said } }
        }
    })
    if (asking) Confirm(
        "Show Build Logs on GitHub?", "Show", { asking = false },
        "The last 50 lines of a failed build are shown with its commit, to everyone who can read the repository. Those of a public repository stay here.", danger = false,
    ) { set(true) }
}
