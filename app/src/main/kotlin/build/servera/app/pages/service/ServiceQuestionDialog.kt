package build.servera.app.pages.service

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.size
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.min
import build.servera.app.model.LocalHome
import build.servera.app.model.OwnerCheck
import build.servera.app.model.ProjectModel
import build.servera.app.model.ServiceQuestion
import build.servera.app.model.client
import build.servera.core.APIError
import build.servera.core.Format
import build.servera.core.WayBack
import build.servera.core.attempt
import build.servera.core.said
import build.servera.core.service.WhoLosesIt
import build.servera.core.service.listed
import build.servera.core.service.reach
import build.servera.core.service.schedule
import build.servera.core.words
import build.servera.design.Dialog
import build.servera.design.DialogSize
import build.servera.design.LocalDismiss
import build.servera.design.QuestionFrame
import build.servera.design.Spinner
import build.servera.design.rememberHere
import java.util.UUID
import kotlinx.serialization.Serializable

/** The question before a service stops or goes. */
@Composable
fun ServiceQuestionDialog(question: ServiceQuestion, close: () -> Unit) = Dialog(close, DialogSize.Small) { Question(question, close) }

@Composable
private fun Question(question: ServiceQuestion, close: () -> Unit) {
    val home = LocalHome.current
    val project = home.model.open(question.project)
    val dismiss = LocalDismiss.current
    // Held, so the words stay while the service leaves the map behind them.
    var item by remember(question) { mutableStateOf(project.item(question.service)) }
    var way by remember(question) { mutableStateOf<WayBack>(WayBack.Unknown) }
    var reach by remember(question) { mutableStateOf(WhoLosesIt()) }
    /** Its last backup did not come through: whether to go on is another question. */
    var unsaved by remember(question) { mutableStateOf<String?>(null) }

    LaunchedEffect(question) {
        if (item != null) return@LaunchedEffect
        // Asked before the project was read, it waits for it; what is no longer there has nothing to ask.
        project.load()
        item = project.item(question.service)
        if (item == null) close()
    }
    if (question.kind == ServiceQuestion.Kind.Delete) {
        LaunchedEffect(question) { way = home.model.wayBack() }
        LaunchedEffect(question) { reach = project.whoLoses(question.service) }
    }
    val shown = item ?: return Box(Modifier.fillMaxWidth().heightIn(min = 160.dp), Alignment.Center) { Spinner(20.dp) }
    val name = shown.service.name
    val lasting = way != WayBack.None

    if (question.kind == ServiceQuestion.Kind.Stop) return QuestionFrame("Stop $name?", "Stop", when {
        shown.service.kind == "database" -> "Apps that use it lose their connection until it is started again. Its data stays."
        shown.schedule != null -> "It does not run again until you start it."
        else -> "It goes offline until it is started again."
    }) {
        val deployment = shown.deployment ?: return@QuestionFrame
        if (!OwnerCheck.confirm("Stop $name", asked = true)) return@QuestionFrame
        project.client.post("/deployments/${deployment.id}/cancel")
        project.loadServices()
        if (!project.showsCard(home.route)) home.toasts.show("$name stopped")
        dismiss()
    }

    val here = rememberHere()
    suspend fun remove(goOn: Boolean) {
        try {
            home.model.deleting(shown.id) { project.client.patient.send("DELETE", "/services/${shown.id}", Deletion(name, goOn)) }
        } catch (e: APIError) {
            if (e.code != "final_backup_failed") throw e
            val why = e.said.orEmpty().replace("final backup failed, nothing was deleted: ", "")
            if (here()) unsaved = why else home.toasts.fail("$name was not deleted: $why")
            return
        }
        dismiss()
        if (home.route.place.service == shown.id) home.route.settle { it.leavingService() }
        home.model.sayDeleted(shown.id, name, lasting, home.toasts)
        project.loadServices()
    }
    val reason = unsaved
    if (reason != null) QuestionFrame(
        "Delete $name Without a Backup?", "Delete Without Backup",
        "Backing it up failed, so nothing was deleted yet. ${if (lasting) way.words else "Deleted now, every change since its last backup is lost."}", warning = true, details = reason,
    ) { remove(true) }
    else QuestionFrame(
        "Delete $name?", "Delete",
        (if (reach.users.isEmpty()) "" else "${whoUses(reach.users)} ${if (reach.users.size == 1) "uses" else "use"} it. ") +
            "${if (shown.service.kind == "database") "It is backed up once more, then stops" else "It stops"}${if (reach.everywhere) " in every environment" else ""}. ${way.words}",
        typing = if (lasting) null else name,
    ) { remove(false) }
}

@Serializable private class Deletion(val confirmName: String, val skipFinalBackup: Boolean)

/** "web and worker", "4 services". */
internal fun whoUses(names: List<String>): String = if (names.size > 3) Format.plural(names.size, "service") else listed(names)

private suspend fun ProjectModel.whoLoses(service: UUID): WhoLosesIt {
    val lasting = environments.filter { it.preview == null }
    val canvases = lasting.mapNotNull { attempt { client.get<build.servera.core.Canvas>("/projects/$id/canvas", mapOf("environment" to it.id.toString())) } }
    return WhoLosesIt.of(service, canvases, environments.size - lasting.size)
}
