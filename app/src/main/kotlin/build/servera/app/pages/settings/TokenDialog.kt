package build.servera.app.pages.settings

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import build.servera.app.frame.ProjectLogo
import build.servera.app.model.LocalHome
import build.servera.app.model.ProjectModel
import build.servera.core.Format
import build.servera.core.ProjectSummary
import build.servera.core.code.Syntax
import build.servera.core.settings.MadeToken
import build.servera.core.settings.TokenRules
import build.servera.core.settings.createToken
import build.servera.design.CancelButton
import build.servera.design.CodeBlock
import build.servera.design.DialogFrame
import build.servera.design.Field
import build.servera.design.FieldRow
import build.servera.design.FormField
import build.servera.design.Inks
import build.servera.design.Kind
import build.servera.design.MainButton
import build.servera.design.PickerButton
import build.servera.design.Segmented
import build.servera.design.Step
import build.servera.design.Text
import build.servera.design.WorkButton
import kotlinx.coroutines.CancellationException
import java.util.UUID

/**
 * Making a token: its name, what it may do and until when; then the token itself, once. It is for one project,
 * or without `project` for those that are chosen. `lock`: the token is there, which is shown only once, so
 * nothing but its own button ends the dialog.
 */
@Composable
fun TokenDialog(project: ProjectModel?, lock: (Boolean) -> Unit, made: (UUID) -> Unit) {
    val home = LocalHome.current
    val session = home.session
    var name by remember { mutableStateOf("") }
    var picked by remember { mutableStateOf<String?>(null) }
    var days by remember { mutableIntStateOf(90) }
    // Null: every project, later ones too.
    var only by remember { mutableStateOf<Set<UUID>?>(null) }
    var token by remember { mutableStateOf<MadeToken?>(null) }
    var failure by remember { mutableStateOf<Throwable?>(null) }
    token?.let { return CopyToken(it, lock, made) }

    val access = TokenRules.access(if (project != null) listOfNotNull(session.role(project)) else session.workspaces.mapNotNull { it.role }, project != null)
    val chosen = access.firstOrNull { it.role == picked } ?: access[0]
    DialogFrame("Create Token", actions = listOf(
        { CancelButton() },
        {
            WorkButton("Create", Kind.Primary) {
                failure = null
                try {
                    val answer = home.client.createToken(name, chosen.role, if (project != null) listOf(project.id) else only.orEmpty(), days)
                    lock(true)
                    token = answer
                } catch (e: CancellationException) { throw e } catch (e: Exception) { failure = e }
            }
        },
    )) {
        Column(verticalArrangement = Arrangement.spacedBy(20.dp)) {
            FormField("Name", wants = if (name.isBlank()) "Enter a name" else null) { Field("Name", name, { name = it; failure = null }, prompt = "GitHub Actions", focusesFirst = true) }
            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                val role: @Composable (Modifier) -> Unit = { m -> FormField("Access", modifier = m) { PickerButton("Access", chosen.role, access.map { it.role to it.label }, asField = true) { picked = it } } }
                val end: @Composable (Modifier) -> Unit = { m ->
                    FormField("Expires", modifier = m) { PickerButton("Expires", days, listOf(30 to "In 30 days", 90 to "In 90 days", 365 to "In a year", 0 to "Never"), asField = true) { days = it } }
                }
                if (access.size > 1) {
                    FieldRow(fields = arrayOf(role, end))
                    Text(chosen.hint, Step.Caption, ink = Inks.FgSubtle)
                } else end(Modifier)
            }
            if (project == null) ProjectChoice(home.model.projects.orEmpty(), only) { only = it }
            ProblemNote(failure, "agents")
        }
    }
}

@Composable
private fun CopyToken(token: MadeToken, lock: (Boolean) -> Unit, made: (UUID) -> Unit) {
    val home = LocalHome.current
    val end = rememberUnlock(lock)
    var way by remember { mutableStateOf(TokenRules.Way.Token) }
    DialogFrame("Copy Your Token", "It is not shown again.", closes = false, actions = listOf({ MainButton("Done") { made(token.id); end() } })) {
        Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
            Segmented("How it is used", way, TokenRules.Way.entries.map { it to it.name }) { way = it }
            CodeBlock(TokenRules.use(token.token, home.origin, way), secret = true, lang = when (way) { TokenRules.Way.Token -> Syntax.Lang.Text; TokenRules.Way.Terminal -> Syntax.Lang.Shell; TokenRules.Way.Agent -> Syntax.Lang.Json })
            token.expiresAt?.let { Text("Works until ${Format.shortDate(it)}", Step.Caption, ink = Inks.FgMuted) }
        }
    }
}

/** Past this many, projects are searched rather than read. */
private const val SEARCH_FROM = 8

/** Which projects a token reaches: all of them, later ones too (null), or only the ones that are ticked. */
@Composable
private fun ProjectChoice(projects: List<ProjectSummary>, only: Set<UUID>?, change: (Set<UUID>?) -> Unit) = FormField("Projects", wants = if (only?.isEmpty() == true) "Choose a project" else null) {
    var query by remember { mutableStateOf("") }
    // What was ticked is there again after a look at the other choice.
    var before by remember { mutableStateOf(emptySet<UUID>()) }
    val rows = remember(projects, query) { projects.filter { it.name.contains(query.trim(), ignoreCase = true) }.sortedBy { it.name.lowercase() } }
    Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
        Segmented("Projects", only != null, listOf(false to "All Projects", true to "Only Some")) { some -> if (some) change(before) else { before = only.orEmpty(); change(null) } }
        if (only == null) return@Column
        if (projects.size > SEARCH_FROM) Field("Search projects", query, { query = it }, prompt = "Search")
        LazyColumn(Modifier.fillMaxWidth().heightIn(max = 224.dp)) {
            items(rows, { it.id }) { project ->
                TickRow(project.name, project.id in only, lead = { ProjectLogo(project.logo, 24.dp) }) { change(if (project.id in only) only - project.id else only + project.id) }
            }
            if (rows.isEmpty()) item { Text("No project by that name", Step.Body, ink = Inks.FgMuted, modifier = Modifier.padding(vertical = 10.dp)) }
        }
    }
}
