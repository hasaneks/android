package build.servera.app.pages.project.settings

import android.content.Context
import android.graphics.Bitmap
import android.graphics.ImageDecoder
import android.net.Uri
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.input.key.key
import androidx.compose.ui.input.key.onPreviewKeyEvent
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import build.servera.app.frame.ProjectLogo
import build.servera.app.model.LocalHome
import build.servera.app.model.ProjectModel
import build.servera.app.model.Saving
import build.servera.app.pages.add.AddShelf
import build.servera.app.pages.home.RecentlyDeletedDialog
import build.servera.app.pages.settings.PictureMenu
import build.servera.core.APIError
import build.servera.core.DeletedList
import build.servera.core.Format
import build.servera.core.Id
import build.servera.core.Me
import build.servera.core.WayBack
import build.servera.core.attempt
import build.servera.core.project.Confirmed
import build.servera.core.project.noFinalBackup
import build.servera.core.project.whatStops
import build.servera.core.project.withoutBackup
import build.servera.core.said
import build.servera.design.ActionRow
import build.servera.design.CancelButton
import build.servera.design.Dialog
import build.servera.design.DialogFrame
import build.servera.design.DialogSize
import build.servera.design.DrawnCheck
import build.servera.design.Field
import build.servera.design.FormField
import build.servera.design.Groups
import build.servera.design.IconButton
import build.servera.design.Icons
import build.servera.design.Inks
import build.servera.design.Kind
import build.servera.design.LocalDismiss
import build.servera.design.LocalWide
import build.servera.design.Pane
import build.servera.design.PaneRow
import build.servera.design.PickerButton
import build.servera.design.QuestionFrame
import build.servera.design.Size
import build.servera.design.Spinner
import build.servera.design.Step
import build.servera.design.Text
import build.servera.design.WorkButton
import build.servera.design.fieldGround
import build.servera.design.rememberHere
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import kotlinx.serialization.Serializable
import java.io.ByteArrayOutputStream
import java.io.IOException
import kotlin.math.max
import kotlin.math.roundToInt

/** What a project is called and looks like, where it is, what it has (`content`), and its end. */
@Composable
fun ProjectGeneralPane(project: ProjectModel, content: @Composable ColumnScope.() -> Unit) {
    val home = LocalHome.current
    val session = home.session
    val details = project.project ?: return
    var moving by remember { mutableStateOf(false) }
    var saving by remember { mutableStateOf(false) }
    var deleting by remember { mutableStateOf(false) }
    var recent by remember { mutableStateOf(false) }
    // How much of it can be put back; null until that is known.
    var gone by remember { mutableStateOf<Int?>(null) }
    LaunchedEffect(recent) { gone = attempt { project.client.get<DeletedList>("/deleted") }?.items?.count { it.projectId == project.id } ?: 0 }

    val admin = session.administers(project)
    // Only the workspaces its admin may put it into.
    val elsewhere = if (admin) session.workspaces.filter { it.id != details.workspaceId && (it.role == "owner" || it.role == "admin") } else emptyList()
    val shelf = AddShelf.of(home)
    LaunchedEffect(admin, details.workspaceId) { if (admin && shelf.savesTemplates != true) shelf.readSaved(details.workspaceId) }
    val here = session.workspaces.firstOrNull { it.id == details.workspaceId }
    Groups {
        Pane {
            if (admin) NameRow(project, details.name) else PaneRow("Name", value = details.name)
            if (admin || details.logo != null) PictureRow(project, details.logo?.ifEmpty { null }, admin)
            if (elsewhere.isNotEmpty()) PaneRow("Workspace", value = here?.name, onClick = { moving = true })
            // An older installation cannot save one.
            if (admin && shelf.offersTemplates(details.workspaceId)) ActionRow("Save as Template…") { saving = true }
        }
        content()
        // Whole or not at all: nothing in it moves when the count arrives.
        val count = gone
        if (count != null && (count > 0 || session.owns(project))) Pane {
            if (count > 0) PaneRow("Recently Deleted", value = Format.count(count), onClick = { recent = true })
            if (session.owns(project)) ActionRow("Delete Project…", danger = true) { deleting = true }
        }
    }
    if (moving) Dialog({ moving = false }, DialogSize.Small) { MoveProjectDialog(project, details.name, here?.name, elsewhere) }
    if (saving) details.workspaceId?.let { Dialog({ saving = false }, DialogSize.Large) { SaveTemplateDialog(project, it, details.name) } }
    if (deleting) Dialog({ deleting = false }, DialogSize.Small) { DeleteProjectDialog(project, details.name) }
    if (recent) Dialog({ recent = false }, DialogSize.Large) { RecentlyDeletedDialog(project.id) }
}

/** A row with a field at its end, and under it what is wrong with it. */
@Composable
private fun FieldLine(title: String, problem: String?, field: @Composable (Modifier) -> Unit) {
    val width = if (LocalWide.current) Modifier.width(320.dp) else Modifier.fillMaxWidth()
    Column(Modifier.fillMaxWidth()) {
        PaneRow(title, stacks = true, trail = { field(width) })
        if (problem != null) Box(Modifier.fillMaxWidth().padding(start = 20.dp, end = 20.dp, bottom = 12.dp), Alignment.CenterEnd) { Text(problem, Step.Caption, ink = Inks.Danger, modifier = width) }
    }
}

/**
 * The name saves when the field is left or Done is pressed, and says so with a check; Escape puts back what it
 * was. What cannot be saved stays in the field with the reason.
 */
@Composable
private fun NameRow(project: ProjectModel, name: String) {
    val home = LocalHome.current
    val focus = LocalFocusManager.current
    var draft by remember { mutableStateOf<String?>(null) }
    var problem by remember { mutableStateOf<String?>(null) }
    var saving by remember { mutableStateOf(false) }
    var saved by remember { mutableStateOf(false) }

    fun commit() {
        val wanted = draft?.trim() ?: return
        if (saving) return
        if (wanted == project.project?.name) { draft = null; return }
        if (wanted.isEmpty()) { problem = "It needs a name."; return }
        saving = true
        home.saving.launch {
            try {
                Saving.hold(home.installation.id) { project.client.send("PATCH", "/projects/${project.id}", body = mapOf("name" to wanted)) }
                coroutineScope { launch { project.load() }; launch { home.model.load() } }
                // Unless something else was typed in the meantime.
                if (draft?.trim() == wanted) draft = null
                saving = false
                saved = true
                delay(1800)
                saved = false
            } catch (e: CancellationException) { throw e } catch (e: Exception) { problem = e.said } finally { saving = false }
        }
    }

    val leave by rememberUpdatedState(::commit)
    DisposableEffect(Unit) { onDispose { leave() } }
    FieldLine("Name", problem) { width ->
        Field(
            "Name", draft ?: name, { if (draft != null || it != name) { draft = it.take(80); problem = null; saved = false } }, wrong = problem != null,
            modifier = width.testTag("project-name").onFocusChanged { if (!it.hasFocus) commit() }
                .onPreviewKeyEvent { if (it.key == Key.Escape && draft != null) { draft = null; problem = null; true } else false },
            trail = {
                Box(Modifier.width(32.dp), Alignment.Center) {
                    if (saving) Spinner(14.dp) else if (saved && draft == null) DrawnCheck(16.dp, Inks.Success, Modifier.semantics { contentDescription = "Saved" })
                }
            },
        ) { focus.clearFocus() }
    }
}

/** A field that shows it, and chooses another; what went wrong is read under it. */
@Composable
private fun PictureRow(project: ProjectModel, logo: String?, admin: Boolean) {
    if (!admin) return PaneRow("Icon", trail = { ProjectLogo(logo, 32.dp) })
    val home = LocalHome.current
    val context = LocalContext.current
    var working by remember { mutableStateOf(false) }
    var problem by remember { mutableStateOf<String?>(null) }

    fun change(work: suspend () -> Unit) {
        working = true
        problem = null
        home.saving.launch {
            try {
                work()
                coroutineScope { launch { project.load() }; launch { home.model.load() } }
            } catch (e: CancellationException) { throw e } catch (e: Exception) { problem = e.said } finally { working = false }
        }
    }

    var choosing by remember { mutableStateOf(false) }
    FieldLine("Icon", problem) { width ->
        PictureMenu(choosing, { choosing = false }) { uri ->
            change {
                val png = squarePicture(context, uri) ?: throw APIError(0, "This image cannot be read. Choose a PNG, JPEG or WebP file.")
                project.client.upload("PUT", "/projects/${project.id}/logo", png, "image/png")
            }
        }
        Row(width.fieldGround(false).heightIn(min = Size.Field), verticalAlignment = Alignment.CenterVertically) {
            Row(
                Modifier.weight(1f).clickable(enabled = !working, role = Role.Button) { choosing = true }.heightIn(min = Size.Field).padding(start = 14.dp),
                Arrangement.spacedBy(10.dp), Alignment.CenterVertically,
            ) {
                if (working) Spinner(16.dp) else if (logo != null) ProjectLogo(logo, 20.dp)
                Text(if (logo == null) "Choose an image" else "Choose another image", Step.Body, ink = if (logo == null) Inks.FgSubtle else Inks.Fg, lines = 1)
            }
            if (logo != null && !working) IconButton(Icons.X, "Remove") { change { project.client.delete("/projects/${project.id}/logo") } }
        }
    }
}

/** The picture's centre square, 256 pixels a side, as PNG. */
private suspend fun squarePicture(context: Context, uri: Uri): ByteArray? = withContext(Dispatchers.IO) {
    val side = 256
    val whole = try {
        ImageDecoder.decodeBitmap(ImageDecoder.createSource(context.contentResolver, uri)) { decoder, info, _ ->
            val scale = side.toFloat() / minOf(info.size.width, info.size.height)
            decoder.setTargetSize(max(side, (info.size.width * scale).roundToInt()), max(side, (info.size.height * scale).roundToInt()))
            decoder.allocator = ImageDecoder.ALLOCATOR_SOFTWARE
        }
    } catch (_: IOException) { return@withContext null }
    val square = Bitmap.createBitmap(whole, (whole.width - side) / 2, (whole.height - side) / 2, side, side)
    ByteArrayOutputStream().also { square.compress(Bitmap.CompressFormat.PNG, 100, it) }.toByteArray()
}

@Serializable private data class Moved(val workspaceId: Id)

/** Moving a project to another workspace (ADR 0042): nothing it runs changes, only who sees it. */
@Composable
private fun MoveProjectDialog(project: ProjectModel, name: String, from: String?, to: List<Me.Workspace>) {
    val home = LocalHome.current
    val dismiss = LocalDismiss.current
    var target by remember { mutableStateOf(to.first()) }
    val several = to.size > 1
    DialogFrame(
        if (several) "Move $name?" else "Move $name to ${target.name}?",
        "The people of ${from ?: "this workspace"} no longer see it, those of ${if (several) "the other workspace" else target.name} do. What it runs stays as it is.",
        actions = listOf({ CancelButton() }, {
            WorkButton("Move", Kind.Primary) {
                val chosen = target.id
                project.client.send("POST", "/projects/${project.id}/move", Moved(chosen))
                // The app follows it: where it was, it is no longer on the list.
                home.session.workspaceID = chosen
                project.load()
                home.model.load()
                dismiss()
            }
        }),
        content = if (several) { { FormField("To") { PickerButton("To", target.id, to.map { it.id to it.name }, asField = true) { id -> target = to.first { it.id == id } } } } } else null,
    )
}

/**
 * Deletes a project, which can be put back for a while (ADR 0100). When a database cannot be backed up first,
 * nothing is deleted, and the dialog says why and offers to go on without that backup.
 */
@Composable
internal fun DeleteProjectDialog(project: ProjectModel, name: String) {
    val home = LocalHome.current
    val dismiss = LocalDismiss.current
    var back by remember { mutableStateOf<WayBack>(WayBack.Unknown) }
    // What the last backup failed with: it is another question then.
    var failure by remember { mutableStateOf<String?>(null) }
    val here = rememberHere()
    LaunchedEffect(Unit) { back = home.model.wayBack() }

    suspend fun delete(skipping: Boolean) {
        try {
            home.model.deleting(project.id) { project.client.patient.send("DELETE", "/projects/${project.id}", Confirmed(name, skipping)) }
        } catch (e: APIError) {
            val why = e.noFinalBackup ?: throw e
            if (here()) failure = why else home.toasts.fail("$name was not deleted: $why")
            return
        }
        dismiss()
        // Someone who went on to another page meanwhile stays there.
        if (home.route.place.project == project.id) home.route.home()
        home.model.sayDeleted(project.id, name, back != WayBack.None, home.toasts)
        home.model.load()
    }

    val failed = failure
    if (failed != null) QuestionFrame("Delete $name Without a Backup?", "Delete Without Backup", back.withoutBackup, warning = true, details = failed) { delete(skipping = true) }
    else QuestionFrame("Delete $name?", "Delete", whatStops(home.model.project(project.id)) + back.words, typing = name.takeIf { back == WayBack.None }) { delete(skipping = false) }
}
