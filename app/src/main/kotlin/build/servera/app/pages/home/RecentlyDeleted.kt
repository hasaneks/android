package build.servera.app.pages.home

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.SpanStyle
import androidx.compose.ui.text.buildAnnotatedString
import androidx.compose.ui.text.withStyle
import androidx.compose.ui.unit.dp
import build.servera.app.model.FrameDialog
import build.servera.app.model.LocalHome
import build.servera.app.model.LocalPlace
import build.servera.app.model.ProjectModel
import build.servera.core.DeletedList
import build.servera.core.Format
import build.servera.core.HomePlace
import build.servera.core.Tone
import build.servera.design.Button
import build.servera.design.DOUBLE_CLICK
import build.servera.design.Dialog
import build.servera.design.DialogFrame
import build.servera.design.DialogSize
import build.servera.design.Icon
import build.servera.design.Icons
import build.servera.design.Inks
import build.servera.design.LocalDismiss
import build.servera.design.LocalWide
import build.servera.design.Medium
import build.servera.design.MenuItem
import build.servera.design.PageError
import build.servera.design.QuestionFrame
import build.servera.design.RowMenu
import build.servera.design.Scale
import build.servera.design.ServiceIcon
import build.servera.design.Size
import build.servera.design.Spinner
import build.servera.design.Step
import build.servera.design.Text
import build.servera.design.Toasts
import build.servera.design.largeType
import kotlinx.coroutines.launch
import java.time.Instant
import java.util.UUID

/** What was deleted and is still kept (docs/design.md, "Deleting"): each with its way back. `project`: only what was deleted in this one. */
@Composable
fun RecentlyDeletedDialog(project: UUID? = null) {
    val home = LocalHome.current
    val model = home.model
    val dismiss = LocalDismiss.current
    var ending by remember { mutableStateOf<DeletedList.Item?>(null) }
    // The one that is on its way back.
    var returning by remember { mutableStateOf<UUID?>(null) }
    var pressed by remember { mutableStateOf(0L) }
    var asked by remember { mutableStateOf(false) }
    fun items() = model.deleted?.items.orEmpty().filter { project == null || it.projectId == project }
    // With the last one gone from it, the list has nothing left to do.
    fun leaveWhenEmpty() { if (model.deleted != null && items().isEmpty()) dismiss() }
    LaunchedEffect(Unit) { model.loadDeleted(); asked = true }

    val items = items()
    val failure = model.deletedFailure
    DialogFrame("Recently Deleted") {
        if (items.isNotEmpty()) Column(Modifier.offset(y = (-6).dp)) {
            for (item in items) key(item.id) {
                DeletedRow(item, named = project == null, twin = item.hasTwin(items), returning = returning == item.id, locked = returning != null, end = { ending = item }) {
                    // The next one takes the place of the one put back: the second half of a double click is not for it.
                    val now = System.currentTimeMillis()
                    if (now - pressed <= DOUBLE_CLICK) return@DeletedRow
                    pressed = now
                    returning = item.id
                    home.saving.launch {
                        model.putBack(item.id, item.name, home.toasts)
                        returning = null
                        leaveWhenEmpty()
                    }
                }
            }
        } else if (asked && model.deleted == null && failure != null) PageError(failure, "What was deleted could not be read") { model.loadDeleted() }
        else if (asked) Text("Nothing to put back", Step.Body, ink = Inks.FgMuted)
        else Box(Modifier.height(Size.Row), Alignment.CenterStart) { Spinner() }
    }
    Dialog(ending, { ending = null }, DialogSize.Small) { item ->
        QuestionFrame("Delete ${item.name} for Good?", "Delete for Good", "Its data is removed now and cannot be brought back. Backups stay.", typing = item.name) {
            home.client.delete("/deleted/${item.id}")
            ending = null
            model.loadDeleted()
            leaveWhenEmpty()
        }
    }
}

@Composable
private fun DeletedRow(
    item: DeletedList.Item, /** Says which project it was in. */ named: Boolean,
    /** Another one has the same name and as long to go: when it was deleted tells them apart. */ twin: Boolean,
    returning: Boolean, locked: Boolean, end: () -> Unit, putBack: () -> Unit,
) {
    val wide = LocalWide.current
    // Letters made large have a line of their own, and what one does about it stands under them.
    val large = largeType
    val days = item.daysLeft()
    val left = if (days <= 1) "Last day" else "${Format.plural(days, "day")} left"
    val leftInk = if (days <= 3) Inks.Warning else Inks.FgSubtle
    // What is cut is at the end, so what tells it apart goes first.
    val place = listOfNotNull(if (twin) Format.dayTime(item.deletedAt).replace(' ', '\u00A0') else null, if (named && item.kind != "project") item.project else null).joinToString(", ")

    @Composable
    fun name(modifier: Modifier = Modifier) = Text(item.name, Step.Body, Medium, Inks.Fg, modifier, lines = if (large) 3 else 1)

    @Composable
    fun what(modifier: Modifier) = Row(modifier, Arrangement.spacedBy(12.dp), Alignment.CenterVertically) {
        DeletedMark(item)
        if (wide) Row(Modifier.weight(1f), Arrangement.spacedBy(10.dp)) {
            name(Modifier.weight(1f, fill = false).alignByBaseline())
            if (place.isNotEmpty()) Text(place, Step.Caption, ink = Inks.FgSubtle, modifier = Modifier.alignByBaseline(), lines = 1)
        } else Column(Modifier.weight(1f), Arrangement.spacedBy(2.dp)) {
            // The name has the line to itself.
            name()
            Text(buildAnnotatedString {
                withStyle(SpanStyle(leftInk.color)) { append(left) }
                if (place.isNotEmpty()) withStyle(SpanStyle(Inks.FgSubtle.color)) { append(", $place") }
            }, Step.Caption, lines = if (large) 3 else if (twin) 2 else 1)
        }
    }

    @Composable
    fun actions(modifier: Modifier = Modifier) = Row(modifier, Arrangement.spacedBy(12.dp), Alignment.CenterVertically) {
        if (wide) Text(left, Step.Caption, ink = leftInk, lines = 1)
        if (returning) Spinner(14.dp)
        Button("Put Back", scale = Scale.Small, enabled = !locked, modifier = Modifier.semantics { contentDescription = "Put Back ${item.name}" }, onClick = putBack)
        RowMenu("More for ${item.name}", !locked) {
            val bytes = item.bytes ?: 0
            Column(Modifier.padding(horizontal = 16.dp, vertical = 8.dp), Arrangement.spacedBy(4.dp)) {
                Text("Deleted ${Format.ago(item.deletedAt)}${item.by}", Step.Caption, ink = Inks.FgMuted)
                Text("${if (bytes > 0) "${Format.bytes(bytes.toDouble())}, kept" else "Kept"} until ${Format.shortDate(item.keptUntil)}", Step.Caption, ink = Inks.FgMuted)
            }
            MenuItem("Delete for Good…", danger = true, onClick = end)
        }
    }

    if (large) Column(Modifier.fillMaxWidth().padding(vertical = 10.dp), Arrangement.spacedBy(8.dp)) { what(Modifier.fillMaxWidth()); actions(Modifier.padding(start = 36.dp)) }
    else Row(Modifier.fillMaxWidth().padding(vertical = if (twin && !wide) 8.dp else 0.dp).heightIn(min = if (wide) Size.Row else 60.dp), Arrangement.spacedBy(12.dp), Alignment.CenterVertically) { what(Modifier.weight(1f)); actions() }
}

@Composable
private fun DeletedMark(item: DeletedList.Item) {
    val (icon, label) = when (item.kind) {
        "project" -> Icons.FolderKanban to "Project"
        "environment" -> Icons.Layers to "Environment"
        "volume" -> Icons.HardDrive to "Volume"
        else -> Icons.Box to "Service"
    }
    Box(Modifier.width(24.dp).semantics(mergeDescendants = true) { contentDescription = label }, Alignment.Center) {
        val mark = item.mark
        if (mark != null) ServiceIcon(mark.kind, mark.template, mark.icon, null, null, null, 20.dp) else Icon(icon, 20.dp, Inks.FgMuted)
    }
}

/** What was seen of the deletions, and the notes that offer to put something back. It is the installation's: going from page to page forgets nothing. */
private class Seen {
    var last: Instant = Instant.MIN
    var before: DeletedList? = null
    val notes = HashMap<UUID, Toasts.Note>()
}

/** Says when someone else, or an agent holding a token, deletes something while the app is open: on the list of projects, and in the project it was in. */
@Composable
fun DeletedNews(project: ProjectModel?) {
    val home = LocalHome.current
    val place = LocalPlace.current
    val model = home.model
    val now = model.deleted
    LaunchedEffect(now) {
        val seen = home.keep("deleted-news") { Seen() }
        val before = seen.before
        // When the newest thing seen so far was deleted: what lay in something that came back is listed again, but is old.
        val last = listOfNotNull(seen.last, before?.items?.maxOfOrNull { it.deletedAt }).max()
        seen.last = listOfNotNull(last, now?.items?.maxOfOrNull { it.deletedAt }).max()
        seen.before = now
        // What was there when the app opened is no news.
        if (before == null || now == null) return@LaunchedEffect
        for ((item, note) in seen.notes.toMap()) if (now.items.none { it.id == item }) { home.toasts.remove(note); seen.notes -= item }
        // The list itself is open.
        if (home.route.dialog == FrameDialog.Deleted) return@LaunchedEffect
        val here = if (home.route.place.page != null) emptyList() else now.items.filter { if (project == null) place.home == HomePlace.Projects else it.projectId == project.id }
        for (item in here) if (item.deletedAt > last && item.id !in model.own && (item.byToken == true || item.deletedBy != home.session.user?.name)) {
            val what = if (item.kind == "project") item.name else "${item.name} in ${item.project}"
            seen.notes[item.id] = home.toasts.show("$what was deleted${item.by}", Tone.Neutral, news = true, action = "Put Back") {
                home.saving.launch { model.putBack(item.id, item.name, home.toasts) }
            }
        }
    }
}
