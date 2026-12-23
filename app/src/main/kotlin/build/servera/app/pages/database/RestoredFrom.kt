package build.servera.app.pages.database

import androidx.compose.foundation.layout.padding
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import build.servera.app.model.LocalHome
import build.servera.app.model.ProjectModel
import build.servera.app.model.ServiceQuestion
import build.servera.app.pages.project.changes
import build.servera.app.pages.project.deployChanges
import build.servera.app.pages.service.does
import build.servera.core.CanvasService
import build.servera.core.Tone
import build.servera.core.attempt
import build.servera.core.backups.BackupTime
import build.servera.core.database.RestoredUsers
import build.servera.core.database.broughtBack
import build.servera.core.database.missing
import build.servera.core.project.WaitingList
import build.servera.core.service.who
import build.servera.design.Button
import build.servera.design.Dot
import build.servera.design.Kind
import build.servera.design.Pane
import build.servera.design.PaneRow
import build.servera.design.Scale
import build.servera.design.Spinner
import build.servera.design.WorkButton
import java.util.UUID

/**
 * On a database restored beside another one: that its data is still coming, then the tables the other misses, on
 * their way back into it, and who uses the other, with the way to have them use this one. Their variables change,
 * which a deployment brings to them. Once the tables are back this one has done its work: using it now would lose
 * what was written since.
 */
@Composable
fun RestoredFrom(project: ProjectModel, item: CanvasService) {
    val to = item.service.restoringTo
    val from = item.service.restoredFrom
    if (to != null) Pane { PaneRow("Its data is still being restored", lead = { Dot(Tone.Warning) }, value = "to ${BackupTime.sinceThen(to)}") }
    // What it is for is not known without the lost tables; `LostTables` says when they cannot be read.
    else if (item.condition.serves && from != null && (item.service.database?.engine != "postgres" || project.losses.known)) Users(project, item, from)
}

@Composable
private fun Users(project: ProjectModel, item: CanvasService, from: UUID) {
    val home = LocalHome.current
    val focus = LocalFocusManager.current
    // What waits for a deployment: whether someone was pointed here is among it.
    var changes by remember(item.id) { mutableStateOf(emptyList<WaitingList.Entry>()) }
    // Deployed from here: until that is live they still use the other.
    var deployed by remember(item.id) { mutableStateOf(emptySet<UUID>()) }
    var deploying by remember(item.id) { mutableStateOf(false) }
    val services = project.services.orEmpty()
    val edited = RestoredUsers.edited(services, project.connections, item)
    LaunchedEffect(edited) { if (edited.isNotEmpty()) attempt { project.changes.list().services }?.let { changes = it } }
    val all = RestoredUsers(services, project.connections, item.id, from, if (edited.isEmpty()) emptyList() else changes)
    val next = all.waiting.ifEmpty { services.filter { it.id in deployed && it.condition.doing != null }.map { it.service } }
    val losses = project.losses.all
    val loss = losses.missing(item.id)
    val back = losses.broughtBack(item.id)
    val done = back?.takeIf { loss == null && project.connections.none { it.to == item.id } }
    val other = all.other?.takeIf { back == null && all.using.isNotEmpty() }
    if (loss == null && done == null && other == null && next.isEmpty()) return
    val deploys = home.session.deploys(project)
    Pane {
        if (loss != null) LossRow(project, loss, onCopy = true)
        if (done != null) PaneRow(done.backIn, whole = true, trail = if (!home.session.isWorkspaceAdmin) null else { {
            Button("Delete…", Kind.Destructive, Scale.Small) { home.route.asking = ServiceQuestion(ServiceQuestion.Kind.Delete, project.id, item.id) }
        } })
        if (other != null) PaneRow("${RestoredUsers.says(all.using)} ${other.name}", trail = if (!deploys) null else { {
            WorkButton("Use This One", scale = Scale.Small) {
                owner("Have ${RestoredUsers.who(all.using)} use ${item.service.name}")
                project.client.post("/services/${item.id}/use-instead", project.query)
                attempt { project.changes.list().services }?.let { changes = it }
                project.loadServices()
            }
        } }) else if (next.isNotEmpty()) PaneRow(
            "${RestoredUsers.says(next)} this one from ${if (next.size == 1) "its" else "their"} next deployment", lead = { Dot(Tone.Change) },
            trail = if (!deploys) null else { {
                if (deploying || all.waiting.isEmpty()) Spinner(modifier = Modifier.padding(end = 8.dp).semantics { contentDescription = "Deploying" })
                else Button("Deploy", scale = Scale.Small) {
                    val ids = all.waiting.map { it.id }
                    deploying = true
                    deployed = deployed + ids
                    home.does {
                        try {
                            val problems = project.deployChanges(ids, null, focus).problems
                            if (problems.isNotEmpty()) home.toasts.fail(problems.joinToString("\n"))
                        } finally { deploying = false }
                    }
                }
            } },
        )
    }
}
