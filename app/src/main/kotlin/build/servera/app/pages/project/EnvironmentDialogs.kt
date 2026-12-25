package build.servera.app.pages.project

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.unit.dp
import build.servera.app.model.LocalHome
import build.servera.app.model.ProjectModel
import build.servera.core.APIError
import build.servera.core.EnvironmentInfo
import build.servera.core.Id
import build.servera.core.WayBack
import build.servera.core.project.Confirmed
import build.servera.core.project.noFinalBackup
import build.servera.core.project.whatStops
import build.servera.core.project.withoutBackup
import build.servera.core.said
import build.servera.design.CancelButton
import build.servera.design.DialogFrame
import build.servera.design.Field
import build.servera.design.FormField
import build.servera.design.Kind
import build.servera.design.LocalDismiss
import build.servera.design.PickerButton
import build.servera.design.QuestionFrame
import build.servera.design.WorkButton
import build.servera.design.rememberHere
import kotlinx.coroutines.CancellationException
import kotlinx.serialization.Serializable
import java.util.UUID

@Serializable private data class NewEnvironment(val name: String, val from: Id?)

/** A new environment, empty or as another one is. `made`: who asked shows the new one itself; else the app goes to it. */
@Composable
fun NewEnvironmentDialog(project: ProjectModel, made: ((UUID) -> Unit)? = null) {
    val home = LocalHome.current
    val dismiss = LocalDismiss.current
    val own = project.environments.filter { it.preview == null }
    var name by remember { mutableStateOf("") }
    var from by remember { mutableStateOf((own.firstOrNull { it.id == project.environmentID } ?: own.firstOrNull())?.id) }
    var problem by remember { mutableStateOf<String?>(null) }
    DialogFrame("New Environment", actions = listOf({ CancelButton() }, {
        WorkButton("Create", Kind.Primary) {
            try {
                val new: EnvironmentInfo = project.client.call("POST", "/projects/${project.id}/environments", NewEnvironment(name.trim().take(60), from))
                project.load()
                dismiss()
                if (made != null) made(new.id) else home.route.go { it.copy(environment = new.id) }
            } catch (e: CancellationException) { throw e } catch (e: Exception) { problem = e.said }
        }
    })) {
        Column(verticalArrangement = Arrangement.spacedBy(20.dp)) {
            FormField("Name", error = problem, wants = if (name.isBlank()) "Enter a name" else null) {
                Field("Name", name, { name = it; problem = null }, "staging", wrong = problem != null, focusesFirst = true)
            }
            FormField("Copy from", if (from == null) "The same services, each still to be set up" else "Its services and variables, without data, domains and sealed values") {
                PickerButton("Copy from", from, own.map { it.id to it.name } + (null to "Empty environment"), asField = true) { from = it }
            }
        }
    }
}

@Composable
fun RenameEnvironmentDialog(project: ProjectModel, environment: EnvironmentInfo, renamed: () -> Unit) {
    val dismiss = LocalDismiss.current
    var name by remember { mutableStateOf(environment.name) }
    var problem by remember { mutableStateOf<String?>(null) }
    DialogFrame("Rename ${environment.name}", actions = listOf({ CancelButton() }, {
        WorkButton("Rename", Kind.Primary) {
            if (name.trim() == environment.name) return@WorkButton dismiss()
            try {
                project.client.send("PATCH", "/projects/${project.id}/environments/${environment.id}", body = mapOf("name" to name.trim().take(60)))
                project.load()
                dismiss()
                renamed()
            } catch (e: CancellationException) { throw e } catch (e: Exception) { problem = e.said }
        }
    })) {
        FormField("Name", error = problem, wants = if (name.isBlank()) "Enter a name" else null) {
            Field("Name", name, { name = it; problem = null }, wrong = problem != null, focusesFirst = true)
        }
    }
}

/**
 * Deletes an environment, which can be put back for a while (ADR 0100). A preview cannot: its data is a pull
 * request's, and is not backed up (ADR 0041). When a database cannot be backed up first, nothing is deleted:
 * the dialog says why, and offers to go on without that backup.
 */
@Composable
fun DeleteEnvironmentDialog(project: ProjectModel, environment: EnvironmentInfo, deleted: suspend () -> Unit = {}) {
    val home = LocalHome.current
    val dismiss = LocalDismiss.current
    var back by remember { mutableStateOf<WayBack>(WayBack.Unknown) }
    // What the last backup failed with: it is another question then.
    var failure by remember { mutableStateOf<String?>(null) }
    val here = rememberHere()
    LaunchedEffect(Unit) { back = home.model.wayBack() }

    suspend fun delete(skipping: Boolean = false) {
        try {
            home.model.deleting(environment.id) { project.client.patient.send("DELETE", "/projects/${project.id}/environments/${environment.id}", Confirmed(environment.name, skipping)) }
        } catch (e: APIError) {
            val why = e.noFinalBackup ?: throw e
            if (here()) failure = why else home.toasts.fail("${environment.name} was not deleted: $why")
            return
        }
        // The app may have it in view behind the settings.
        if (home.route.place.environment == environment.id) home.route.settle { it.copy(environment = null) }
        project.load()
        deleted()
        dismiss()
        if (environment.preview == null) home.model.sayDeleted(environment.id, environment.name, back != WayBack.None, home.toasts)
    }

    val failed = failure
    val preview = environment.preview
    if (failed != null) QuestionFrame("Delete ${environment.name} Without a Backup?", "Delete Without Backup", back.withoutBackup, warning = true, details = failed) { delete(skipping = true) }
    else if (preview != null) QuestionFrame("Delete the Preview of #${preview.number}?", "Delete", "It stops and its data goes, without a backup. The pull request gets a new one when it is reopened.") { delete() }
    else QuestionFrame("Delete ${environment.name}?", "Delete", whatStops(home.model.project(project.id), environment.id) + back.words, typing = environment.name.takeIf { back == WayBack.None }) { delete() }
}
