package build.servera.app.pages.home

import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.interaction.collectIsPressedAsState
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.calculateEndPadding
import androidx.compose.foundation.layout.calculateStartPadding
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.lazy.grid.GridCells
import androidx.compose.foundation.lazy.grid.GridItemSpan
import androidx.compose.foundation.lazy.grid.LazyVerticalGrid
import androidx.compose.foundation.lazy.grid.items
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.drawscope.scale
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.layout.Layout
import androidx.compose.ui.platform.LocalLayoutDirection
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.coerceAtLeast
import androidx.compose.ui.unit.dp
import androidx.core.content.edit
import build.servera.app.frame.Cards
import build.servera.app.frame.ProjectLogo
import build.servera.app.frame.card
import build.servera.app.model.FrameDialog
import build.servera.app.model.LocalHome
import build.servera.app.model.Store
import build.servera.app.pages.add.ADD_HEIGHT
import build.servera.app.pages.add.AddSurface
import build.servera.app.pages.add.mayAddTo
import build.servera.app.pages.project.settings.DeleteProjectDialog
import build.servera.core.ProjectNote
import build.servera.core.ProjectPlace
import build.servera.core.ProjectSummary
import build.servera.core.held
import build.servera.design.Button
import build.servera.design.Corner
import build.servera.design.Dialog
import build.servera.design.DialogSize
import build.servera.design.Dot
import build.servera.design.Icons
import build.servera.design.Inks
import build.servera.design.Kind
import build.servera.design.LocalAway
import build.servera.design.LocalWide
import build.servera.design.MenuItem
import build.servera.design.MenuPopup
import build.servera.design.Motion
import build.servera.design.PageError
import build.servera.design.PageWidth
import build.servera.design.Refreshes
import build.servera.design.Semibold
import build.servera.design.Skeleton
import build.servera.design.Step
import build.servera.design.Text
import build.servera.design.ink
import build.servera.design.largeType
import build.servera.design.onPane
import build.servera.design.pagePadding
import build.servera.design.path
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.joinAll
import kotlinx.coroutines.launch
import java.util.UUID

/** Projects (docs/design.md, "Projects"): each as its map, seen from afar, and its name. */
@Composable
fun ProjectsPage() {
    val home = LocalHome.current
    val model = home.model
    val workspace = home.session.workspace
    val wide = LocalWide.current
    val scope = rememberCoroutineScope()
    // The projects as they stood when someone came to look at them.
    var held by remember(workspace?.id) { mutableStateOf(emptyList<UUID>()) }
    val list = model.projects(workspace?.id)?.held(held)
    val ids = list?.map { it.id }.orEmpty()
    // How many there were last time in this workspace.
    val key = "projects.${home.installation.id}.${workspace?.id ?: ""}"
    val before = remember(key) { Store.settings.getInt(key, 6).coerceIn(1, 24) }
    LaunchedEffect(ids) {
        held = ids
        if (ids.isNotEmpty()) Store.settings.edit { putInt(key, ids.size) }
    }
    // Asked over the page: the card goes while its project is being deleted, and the question may not be over then.
    var deleting by remember { mutableStateOf<ProjectSummary?>(null) }
    deleting?.let { Dialog({ deleting = null }, DialogSize.Small) { DeleteProjectDialog(home.model.open(it.id), it.name) } }
    Refreshes({ coroutineScope { listOf(launch { model.load() }, launch { model.loadNeeds() }, launch { model.loadDeleted() }).joinAll() } }) {
        BoxWithConstraints(Modifier.fillMaxSize()) {
            val count = if (model.projects == null) before else list?.size ?: before
            LazyVerticalGrid(
                columns(count), contentPadding = middle(maxWidth, count),
                verticalArrangement = Arrangement.spacedBy(if (wide) 32.dp else 20.dp), horizontalArrangement = Arrangement.spacedBy(if (wide) 20.dp else 12.dp),
            ) {
                val failure = model.failure
                if (list != null) {
                    // A new workspace of someone with projects elsewhere is not their first app.
                    if (list.isEmpty()) item(span = { GridItemSpan(maxLineSpan) }) { FirstApp(if (model.projects.isNullOrEmpty()) null else workspace?.name) }
                    else items(list, { it.id }) { ProjectTile(it, Modifier.animateItem()) { deleting = it } }
                    // There only while something can be put back.
                    if (!model.deleted?.items.isNullOrEmpty()) item("deleted", { GridItemSpan(maxLineSpan) }) {
                        Box(Modifier.fillMaxWidth().padding(top = 8.dp), Alignment.Center) { Button("Recently Deleted", Kind.Ghost, modifier = Modifier.testTag("recently-deleted")) { home.route.dialog = FrameDialog.Deleted } }
                    }
                } else if (failure != null) item(span = { GridItemSpan(maxLineSpan) }) { PageError(failure, "The projects could not be read") { model.load() } }
                // As many as last time.
                else items(before) { i -> TileShape(Modifier.clearAndSetSemantics { if (i == 0) contentDescription = "Loading projects" }) }
            }
        }
    }
}

/** One or two stand in the middle; many stand closer, so that they are still seen at once. */
@Composable
private fun columns(count: Int): GridCells {
    val wide = LocalWide.current
    return when {
        count < 3 && wide -> GridCells.Fixed(count.coerceAtLeast(1))
        // Letters made large need the room of both.
        count <= 1 || !wide && largeType -> GridCells.Fixed(1)
        !wide -> GridCells.Fixed(2)
        else -> GridCells.Adaptive(if (count > 12) 200.dp else 300.dp)
    }
}

/** The page's own room, and as much more at the sides as puts what is narrower into the middle. */
@Composable
private fun middle(width: Dp, count: Int): PaddingValues {
    val wide = LocalWide.current
    val room = pagePadding()
    val way = LocalLayoutDirection.current
    val most = when {
        count == 0 -> 640.dp
        wide && count < 3 -> (360 * count + 20 * (count - 1)).dp
        count == 1 || !wide && largeType -> 360.dp
        else -> PageWidth.Broad.width ?: width
    }
    val more = ((width - room.calculateStartPadding(way) - room.calculateEndPadding(way) - most) / 2).coerceAtLeast(0.dp)
    return PaddingValues(room.calculateStartPadding(way) + more, room.calculateTopPadding(), room.calculateEndPadding(way) + more, room.calculateBottomPadding())
}

@Composable
private fun TileShape(modifier: Modifier) = Column(modifier) {
    Box(Modifier.fillMaxWidth().aspectRatio(1.7f).onPane())
    Box(Modifier.heightIn(min = 44.dp).padding(start = 4.dp, end = 4.dp, top = 6.dp), Alignment.CenterStart) { Skeleton(112.dp) }
}

/** A project as its map shows it, from afar: opening it comes closer to the same picture. Under it its name and its dot, and words only when there is something to say. */
@Composable
private fun ProjectTile(project: ProjectSummary, modifier: Modifier, delete: () -> Unit) {
    val home = LocalHome.current
    val note = remember(project) { ProjectNote.of(project) }
    val touch = remember { MutableInteractionSource() }
    val pressed by touch.collectIsPressedAsState()
    val give by animateFloatAsState(if (pressed) 0.985f else 1f, Motion.press(), label = "press")
    var asks by remember { mutableStateOf(false) }
    val favorite = project.favorite == true
    val star = if (favorite) "Remove from Favorites" else "Add to Favorites"
    val open = { home.route.openProject(project.id) }
    fun toggle() { home.saving.launch { try { home.model.star(project.id) } catch (e: CancellationException) { throw e } catch (e: Exception) { home.toasts.fail(e) } } }
    Box(modifier) {
        Column(Modifier.fillMaxWidth()) {
            ProjectMap(
                project.preview.orEmpty(), project.connections.orEmpty(),
                Modifier.fillMaxWidth().aspectRatio(1.7f).graphicsLayer { scaleX = give; scaleY = give }.card(Cards.project(project.id)).onPane()
                    .combinedClickable(touch, null, role = Role.Button, onLongClickLabel = "Show Menu", onLongClick = { asks = true }, onClick = open)
                    .semantics { contentDescription = "${project.name}, ${note.whole}" }.testTag("project-${project.name}"),
            )
            Foot(project, note, star, ::toggle, Modifier.heightIn(min = 44.dp).combinedClickable(null, null, onLongClick = { asks = true }, onClick = open).padding(start = 4.dp, end = 4.dp, top = 6.dp).clearAndSetSemantics { })
        }
        MenuPopup(asks, { asks = false }) {
            MenuItem("Open", onClick = open)
            MenuItem(star, onClick = ::toggle)
            MenuItem("Settings") { home.route.openProject(project.id, at = ProjectPlace.Settings) }
            if (home.session.owns(project)) MenuItem("Delete Project…", danger = true, onClick = delete)
        }
    }
}

/** The name has the room, and the word leaves first. */
@Composable
private fun Foot(project: ProjectSummary, note: ProjectNote, star: String, toggle: () -> Unit, modifier: Modifier) {
    val away = LocalAway.current
    val words = note.text?.takeIf { !away }
    Layout({
        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            ProjectLogo(project.logo, 20.dp)
            Text(project.name, Step.Lead, Semibold, Inks.Fg, Modifier.weight(1f, fill = false), lines = 1)
            if (project.favorite == true) Box(Modifier.size(24.dp).clip(CircleShape).combinedClickable(onClickLabel = star, onClick = toggle), Alignment.Center) { Star() }
        }
        Dot(note.tone, note.busy)
        if (words != null) Text(words, Step.Caption, ink = note.tone.ink, lines = 1)
    }, modifier.fillMaxWidth()) { all, room ->
        val loose = room.copy(minWidth = 0, minHeight = 0)
        val gap = 8.dp.roundToPx()
        val dot = all[1].measure(loose)
        val free = room.maxWidth - dot.width - gap
        val name = all[0].maxIntrinsicWidth(room.maxHeight)
        val said = all.getOrNull(2)?.takeIf { name + gap + it.maxIntrinsicWidth(room.maxHeight) <= free }?.measure(loose)
        val front = all[0].measure(loose.copy(maxWidth = (free - (said?.let { it.width + gap } ?: 0)).coerceAtLeast(0)))
        val height = maxOf(front.height, dot.height, said?.height ?: 0, room.minHeight)
        layout(room.maxWidth, height) {
            front.placeRelative(0, (height - front.height) / 2)
            dot.placeRelative(room.maxWidth - dot.width, (height - dot.height) / 2)
            said?.let { it.placeRelative(room.maxWidth - dot.width - gap - it.width, (height - it.height) / 2) }
        }
    }
}

/** Filled, as everything that is on. */
@Composable
private fun Star() {
    val ink = Inks.Fg.color
    val path = remember { Icons.Star.path() }
    Canvas(Modifier.size(14.dp)) { scale(size.width / 24, Offset.Zero) { drawPath(path, ink); drawPath(path, ink, style = Stroke(2f)) } }
}

/** An empty installation, or an empty workspace of someone with projects elsewhere: the first thing can be added right here. */
@Composable
fun FirstApp(workspace: String?) {
    val home = LocalHome.current
    val wide = LocalWide.current
    val adds = mayAddTo(null, home)
    Column(Modifier.fillMaxWidth().padding(vertical = if (adds) 0.dp else if (wide) 160.dp else 120.dp), Arrangement.spacedBy(if (wide) 32.dp else 24.dp), Alignment.CenterHorizontally) {
        Text(
            workspace?.let { "Nothing in $it yet" } ?: if (adds) "Put your first app online" else "No projects yet",
            if (wide) Step.Display else Step.Heading, Semibold, Inks.Fg, align = TextAlign.Center, header = true,
        )
        if (adds) Box(Modifier.widthIn(max = 640.dp).fillMaxWidth().height(ADD_HEIGHT).onPane(Corner.Dialog)) { AddSurface(null) }
    }
}
