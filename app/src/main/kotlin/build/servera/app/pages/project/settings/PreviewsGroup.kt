package build.servera.app.pages.project.settings

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.SpanStyle
import androidx.compose.ui.text.buildAnnotatedString
import androidx.compose.ui.text.withStyle
import androidx.compose.ui.unit.dp
import build.servera.app.frame.browse
import build.servera.app.model.LocalHome
import build.servera.app.model.ProjectModel
import build.servera.core.EnvironmentInfo
import build.servera.core.ServicePlace
import build.servera.core.SettingsPane
import build.servera.core.Tone
import build.servera.core.project.Previews
import build.servera.core.project.PreviewsNeed
import build.servera.core.project.Repository
import build.servera.design.Button
import build.servera.design.CancelButton
import build.servera.design.Confirm
import build.servera.design.Dialog
import build.servera.design.DialogFrame
import build.servera.design.DialogSize
import build.servera.design.EmptyRow
import build.servera.design.Icon
import build.servera.design.Icons
import build.servera.design.Inks
import build.servera.design.Kind
import build.servera.design.LocalDismiss
import build.servera.design.LocalWide
import build.servera.design.Medium
import build.servera.design.MenuItem
import build.servera.design.MenuPopup
import build.servera.design.Pane
import build.servera.design.PaneRow
import build.servera.design.RowMenu
import build.servera.design.Scale
import build.servera.design.Size
import build.servera.design.Step
import build.servera.design.Switch
import build.servera.design.Text
import build.servera.design.UnreadRow
import build.servera.design.WorkButton
import build.servera.design.pressRow
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.launch

private const val TITLE = "Pull request previews"

/** The switch for previews, what they are copies of, and the pull requests there are. `others` is the other switch, before the rows that a preview brings. */
@Composable
fun PreviewsGroup(project: ProjectModel, model: PreviewsModel, delete: (EnvironmentInfo) -> Unit, others: @Composable () -> Unit) {
    val previews = model.previews
    val failure = model.failure
    if (previews != null && model.known) Known(project, model, previews, delete, others)
    else Pane {
        // The row stands from the start; what it can do comes with the answers.
        if (failure != null) UnreadRow(TITLE, failure) { model.load() } else PaneRow(TITLE)
        others()
    }
}

@Composable
private fun Known(project: ProjectModel, model: PreviewsModel, previews: Previews, delete: (EnvironmentInfo) -> Unit, others: @Composable () -> Unit) {
    val home = LocalHome.current
    val context = LocalContext.current
    var turningOff by remember { mutableStateOf(false) }
    var changing by remember { mutableStateOf(false) }
    var approving by remember { mutableStateOf<Previews.Request?>(null) }
    var all by remember { mutableStateOf(false) }
    val admin = home.session.administers(project)
    val installs = home.session.isAdmin
    val need = previews.need(model.reach)
    val on = model.turning ?: previews.settings.enabled
    val live = previews.previews.count { it.environmentId != null }
    fun turn(on: Boolean) { home.saving.launch { try { model.turn(on) } catch (e: CancellationException) { throw e } catch (e: Exception) { home.toasts.fail(e) } } }
    @Composable fun Sources() = Button("Connect…", scale = Scale.Small) { home.route.openSettings(SettingsPane.Sources) }

    Pane {
        val note = need?.takeIf { admin || on }?.let { if (it is PreviewsNeed.Source && !installs) "${it.line}. An administrator of this Servera can change that." else it.line }
        PaneRow(TITLE, note = note, tone = if (on) Tone.Warning else null, value = if (admin) null else if (on) "On" else "Off", trail = if (!admin) null else { {
            Row(horizontalArrangement = Arrangement.spacedBy(16.dp), verticalAlignment = Alignment.CenterVertically) {
                when (need) {
                    is PreviewsNeed.Source -> if (installs) Sources()
                    is PreviewsNeed.Repository -> ConnectApp(project, previews, need.apps)
                    null -> {}
                }
                if (need == null || on) Switch(on, TITLE, enabled = model.turning == null) { if (!it && live > 0) turningOff = true else turn(it) }
            }
        } })
        others()
        if (!on || need != null) return@Pane
        EachRow(previews, if (admin) { { changing = true } } else null)
        for (repo in previews.unread.orEmpty()) PaneRow(Repository.label(repo), note = "Servera cannot read its pull requests", tone = Tone.Warning, trail = if (installs) { { Sources() } } else null)
        for (account in previews.withoutApp(model.reach)) {
            val url = model.reach?.installUrl?.takeIf { installs && it.isNotEmpty() }
            PaneRow(account, note = "The GitHub app is not installed there", tone = Tone.Warning, trail = if (url == null) null else { { Button("Install…", scale = Scale.Small) { context.browse(url) } } })
        }
        val rows = previews.inOrder
        val shown = rows.firstOnes(all)
        if (rows.isEmpty()) EmptyRow(if (model.turning != null) "Looking for pull requests…" else "No open pull requests")
        for (request in shown) key(request.id) {
            RequestRow(project, request, request.repo?.takeIf { previews.repos.size > 1 }?.let(Repository::label), admin, { approving = request }, delete)
        }
        MoreRow(rows.size - shown.size) { all = true }
    }
    if (turningOff) Confirm(
        "Turn Off Previews?", "Turn Off", { turningOff = false },
        "${if (live == 1) "The open one is deleted with its" else "The $live open ones are deleted with their"} data. Pull requests get new ones when previews are on again.",
    ) { turn(false) }
    if (changing) Dialog({ changing = false }) { PreviewSettingsDialog(project, model, previews) }
    Dialog(approving, { approving = null }, DialogSize.Small) { ApproveRequest(model, it, previews.base?.name) }
}

/** The way to a service that could be built from a repository. */
@Composable
private fun ConnectApp(project: ProjectModel, previews: Previews, apps: List<Previews.App>) {
    val route = LocalHome.current.route
    fun source(app: Previews.App) {
        route.go { it.copy(project = project.id, environment = previews.base?.id) }
        route.openService(app.id, ServicePlace.Settings, "source")
    }
    when (apps.size) {
        0 -> Button("Add Service…", scale = Scale.Small) { route.add() }
        1 -> Button("Connect…", scale = Scale.Small) { source(apps[0]) }
        else -> {
            var open by remember { mutableStateOf(false) }
            Row {
                Button("Connect", scale = Scale.Small, opens = true) { open = true }
                MenuPopup(open, { open = false }) { for (app in apps) MenuItem(app.name) { source(app) } }
            }
        }
    }
}

@Composable
private fun EachRow(previews: Previews, change: (() -> Unit)?) {
    val seeds = previews.databases.orEmpty()
    val gone = seeds.filter { it.seed?.missing == true }.map { it.name }
    val withData = seeds.any { it.seed != null && it.seed?.missing != true }
    PaneRow(
        "Each preview", note = if (gone.isEmpty()) null else "The backup chosen for ${Previews.listed(gone)} is gone: ${if (gone.size > 1) "they start" else "it starts"} empty", tone = Tone.Warning,
        value = "${if (LocalWide.current) "Copy of " else ""}${previews.base?.name ?: "production"}${if (withData) ", with data" else ""}", onClick = change,
    )
}

/** `repo`: named only where there are several. */
@Composable
private fun RequestRow(project: ProjectModel, request: Previews.Request, repo: String?, admin: Boolean, approve: () -> Unit, delete: (EnvironmentInfo) -> Unit) {
    val home = LocalHome.current
    val context = LocalContext.current
    val wide = LocalWide.current
    val asks = request.asks
    val problem = if (asks == null) request.problem else null
    // On a phone its title needs the whole line.
    val line = listOfNotNull(repo, asks, request.word.takeIf { !wide && problem == null }).joinToString(" · ")
    val opens = request.environmentId?.let { id -> Modifier.pressRow { home.route.openProject(project.id, id) } } ?: Modifier
    Row(Modifier.fillMaxWidth().padding(end = 20.dp), Arrangement.spacedBy(16.dp), Alignment.CenterVertically) {
        Row(Modifier.weight(1f).then(opens).heightIn(min = Size.Row).padding(start = 20.dp, top = 10.dp, bottom = 10.dp), Arrangement.spacedBy(16.dp), Alignment.CenterVertically) {
            Column(Modifier.weight(1f), Arrangement.spacedBy(2.dp)) {
                Text(buildAnnotatedString {
                    withStyle(SpanStyle(Inks.FgMuted.color)) { append("#${request.number} ") }
                    append(request.title)
                }, Step.Body, Medium, Inks.Fg, lines = if (wide) 1 else 2)
                if (problem != null) Text(problem, Step.Caption, ink = Inks.Warning) else if (line.isNotEmpty()) Text(line, Step.Caption, ink = Inks.FgMuted)
            }
            if (wide) request.word?.let { Text(it, Step.Body, ink = Inks.FgMuted, lines = 1) }
        }
        if (asks != null && admin) Button("Run…", scale = Scale.Small, onClick = approve)
        RowMenu("More for #${request.number}") {
            MenuFacts(request.facts)
            if (request.url.isNotEmpty()) MenuItem(Repository.view(request.repo.orEmpty())) { context.browse(request.url) }
            val environment = project.environments.firstOrNull { it.id == request.environmentId }
            if (admin && environment != null) MenuItem("Delete Preview…", danger = true) { delete(environment) }
        }
    }
}

/** A fork's pull request runs somebody else's code: at the commit that is shown, and only when asked. */
@Composable
private fun ApproveRequest(model: PreviewsModel, request: Previews.Request, base: String?) {
    val context = LocalContext.current
    val dismiss = LocalDismiss.current
    DialogFrame(
        request.question, "Commit ${request.headSha.take(7)} runs with a copy of the variables of ${base ?: "production"}, except sealed ones. The next commit asks again.",
        actions = listOf({ CancelButton() }, { WorkButton("Run", Kind.Primary) { model.approve(request); dismiss() } }),
    ) {
        if (request.url.isNotEmpty()) Row(Modifier.clickable(role = Role.Button) { context.browse(request.url) }.heightIn(min = Size.Target), Arrangement.spacedBy(6.dp), Alignment.CenterVertically) {
            Text("Read the Changes", Step.Body, Medium, Inks.Fg)
            Icon(Icons.ExternalLink, 14.dp, Inks.FgMuted)
        }
    }
}
