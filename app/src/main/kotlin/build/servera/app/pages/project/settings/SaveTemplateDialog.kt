package build.servera.app.pages.project.settings

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateMapOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import build.servera.app.model.LocalHome
import build.servera.app.model.ProjectModel
import build.servera.app.pages.add.AddShelf
import build.servera.core.add.SavedTemplate
import build.servera.core.attempt
import build.servera.core.project.SaveTemplate
import build.servera.core.project.TemplateDraft
import build.servera.core.said
import build.servera.design.CancelButton
import build.servera.design.DialogFrame
import build.servera.design.Field
import build.servera.design.FormField
import build.servera.design.Hairline
import build.servera.design.Inks
import build.servera.design.Kind
import build.servera.design.LocalDismiss
import build.servera.design.Medium
import build.servera.design.PageError
import build.servera.design.PickerButton
import build.servera.design.Semibold
import build.servera.design.Size
import build.servera.design.Skeleton
import build.servera.design.Step
import build.servera.design.Text
import build.servera.design.WorkButton
import build.servera.design.largeType
import build.servera.design.rememberHere
import kotlinx.coroutines.CancellationException
import java.util.UUID

/** An environment saved as a template of the workspace: its name, and what becomes of each value. */
@Composable
fun SaveTemplateDialog(project: ProjectModel, workspace: UUID, called: String) {
    val home = LocalHome.current
    val dismiss = LocalDismiss.current
    val here = rememberHere()
    // A pull request's preview is not what one starts from again.
    val environments = project.environments.filter { it.preview == null }
    var name by remember { mutableStateOf(called.take(SaveTemplate.LONGEST_NAME).trim()) }
    var description by remember { mutableStateOf("") }
    var environment by remember { mutableStateOf((environments.firstOrNull { it.id == project.environmentID } ?: environments.firstOrNull())?.id) }
    var draft by remember { mutableStateOf<TemplateDraft?>(null) }
    val chosen = remember { mutableStateMapOf<String, TemplateDraft.Use>() }
    // Why the values could not be read, and why it could not be saved.
    var unread by remember { mutableStateOf<String?>(null) }
    var problem by remember { mutableStateOf<String?>(null) }

    suspend fun ask(of: UUID) = project.client.get<TemplateDraft>("/projects/${project.id}/template", mapOf("environment" to "$of"))
    suspend fun read() {
        val of = environment ?: return
        draft = null
        unread = null
        // Another environment may have been chosen meanwhile.
        try { ask(of).let { if (environment == of) draft = it } } catch (e: CancellationException) { throw e } catch (e: Exception) { if (environment == of) unread = e.said }
    }
    LaunchedEffect(environment) { read() }

    suspend fun save() {
        val (of, now) = (environment ?: return) to (draft ?: return)
        problem = null
        val saved = try {
            project.client.call<SavedTemplate, SaveTemplate>("POST", "/projects/${project.id}/template", SaveTemplate.of(of, name, description, now, chosen.toMap()))
        } catch (e: CancellationException) { throw e } catch (e: Exception) {
            // Closed meanwhile: it is said where the person is.
            if (!here()) throw e
            problem = e.said
            // A variable may have been added meanwhile: the list is read again, and what was chosen stays.
            attempt { ask(of) }?.let { if (environment == of) draft = it }
            return
        }
        dismiss()
        home.toasts.show("${saved.name} is a template now")
        AddShelf.of(home).readSaved(workspace)
    }

    DialogFrame("Save as Template", "Data and custom domains are left out.", actions = listOf({ CancelButton() }, { WorkButton("Save", Kind.Primary, enabled = draft != null) { save() } })) {
        Column(verticalArrangement = Arrangement.spacedBy(20.dp)) {
            FormField("Name", wants = if (name.isBlank()) "Enter a name" else null) { Field("Name", name, { name = it.take(SaveTemplate.LONGEST_NAME) }) }
            FormField("Description") { Field("Description", description, { description = it.take(SaveTemplate.LONGEST_DESCRIPTION) }, "Optional") }
            if (environments.size > 1) FormField("Environment") { PickerButton("Environment", environment, environments.map { it.id to it.name }, asField = true) { environment = it } }
            val (values, why) = draft?.values to unread
            if (values != null) {
                Values("Secrets", "Never saved", values.filter { it.secret }, chosen) { id, use -> chosen[id] = use }
                Values("Other Values", null, values.filter { !it.secret }, chosen) { id, use -> chosen[id] = use }
            } else if (why != null) PageError(why) { read() }
            else Column(Modifier.padding(vertical = 12.dp).clearAndSetSemantics { contentDescription = "Loading" }, Arrangement.spacedBy(28.dp)) { for (width in listOf(176, 128, 208)) Skeleton(width.dp) }
            problem?.let { Text(it, Step.Body, ink = Inks.Danger) }
        }
    }
}

@Composable
private fun Values(title: String, note: String?, values: List<TemplateDraft.Value>, chosen: Map<String, TemplateDraft.Use>, choose: (String, TemplateDraft.Use) -> Unit) {
    if (values.isEmpty()) return
    Column(Modifier.fillMaxWidth()) {
        Row(Modifier.padding(top = 4.dp, bottom = 6.dp), Arrangement.spacedBy(10.dp)) {
            Text(title, Step.Subtitle, Semibold, Inks.Fg, Modifier.alignByBaseline(), header = true)
            if (note != null) Text(note, Step.Caption, ink = Inks.FgSubtle, modifier = Modifier.alignByBaseline())
        }
        for ((i, value) in values.withIndex()) {
            if (i > 0) Hairline()
            ValueRow(value, value.use(chosen)) { choose(value.id, it) }
        }
    }
}

/** One value and what becomes of it. */
@Composable
private fun ValueRow(value: TemplateDraft.Value, use: TemplateDraft.Use, choose: (TemplateDraft.Use) -> Unit) {
    val words: @Composable (Modifier) -> Unit = { modifier ->
        Column(modifier.semantics(mergeDescendants = true) { }, Arrangement.spacedBy(2.dp)) {
            // A long name breaks after an underscore.
            Text(value.name.replace("_", "_\u200B"), Step.Body, Medium, Inks.Fg)
            Text(value.note, Step.Caption, ink = Inks.FgMuted, lines = if (largeType) 3 else 1)
        }
    }
    val picker = @Composable { PickerButton("${value.name} of ${value.services}", use, value.uses.map { it to it.label }) { choose(it) } }
    // The largest text has no room for both.
    if (largeType) Column(Modifier.fillMaxWidth().padding(vertical = 10.dp), Arrangement.spacedBy(4.dp)) { words(Modifier); picker() }
    else Row(Modifier.fillMaxWidth().heightIn(min = Size.Row).padding(vertical = 10.dp), Arrangement.spacedBy(16.dp), Alignment.CenterVertically) { words(Modifier.weight(1f)); picker() }
}
