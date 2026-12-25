package build.servera.app.pages.add

import android.net.Uri
import androidx.activity.compose.BackHandler
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.animation.core.Animatable
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.ime
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.layout.positionInWindow
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.lifecycle.repeatOnLifecycle
import build.servera.app.frame.browse
import build.servera.app.frame.mayAdd
import build.servera.app.model.InstallationHome
import build.servera.app.model.LocalHome
import build.servera.app.model.ProjectModel
import build.servera.core.Place
import build.servera.core.add.AddTemplate
import build.servera.core.folder.FolderPlace
import build.servera.design.Clipboard
import build.servera.design.Dialog
import build.servera.design.DialogSize
import build.servera.design.Icon
import build.servera.design.IconButton
import build.servera.design.Icons
import build.servera.design.Inks
import build.servera.design.LocalDark
import build.servera.design.LocalWide
import build.servera.design.Motion
import build.servera.design.Semibold
import build.servera.design.Step
import build.servera.design.TemplateMark
import build.servera.design.Text
import build.servera.design.largeType
import build.servera.design.stillMotion
import kotlin.math.roundToInt
import kotlinx.coroutines.launch

/** The header, and twelve rows. */
val ADD_HEIGHT = 600.dp
private val HEADER = 64.dp

/** Everyone but a viewer adds things. */
fun mayAddTo(project: ProjectModel?, home: InstallationHome): Boolean = mayAdd(Place(project = project?.id), home.session, home.model)

/**
 * Add, wherever it stands (docs/design.md, "Add"): the field, and under it a list that keeps its size from the
 * first question to the last. What it stands on is its host's. `start` is the step it opens on, by the name of
 * its choice; `page` is on for the page of a new project, under which the one of an empty workspace still
 * stands; `done` hears that something was made, or that the work went on elsewhere; `leave` is the way out with
 * nothing left to go back from.
 */
@Composable
fun AddSurface(project: ProjectModel?, start: String = "", modifier: Modifier = Modifier, page: Boolean = false, done: () -> Unit = {}, leave: () -> Unit = {}) {
    val home = LocalHome.current
    if (!mayAddTo(project, home)) return Box(modifier.fillMaxWidth().padding(horizontal = 24.dp, vertical = 40.dp), Alignment.Center) {
        Text(if (project == null) "You can look at this workspace, but not add to it" else "You can look at this project, but not add to it", Step.Lead, ink = Inks.FgMuted, align = TextAlign.Center)
    }
    val route = home.route
    val context = LocalContext.current
    // A phone that is folded or turned makes the page anew: what was begun goes on there.
    val place = if (page) "add page" else if (route.adding != null) overPlace(project) else "add in ${project?.id}"
    val finished = rememberUpdatedState(done)
    val add = remember(home, place) { route.work(place) { AddModel(project, home).apply { begin(start) } } }
    add.done = { route.work.remove(place); finished.value() }
    add.browse = context::browse
    add.copy = { Clipboard.copy(context, it) }
    AddQuestions(add, leave, modifier)
}

@Composable
private fun AddQuestions(add: AddModel, leave: () -> Unit, modifier: Modifier) {
    val view = add.view
    val wide = LocalWide.current
    val still = stillMotion
    LaunchedEffect(add, add.workspace?.id, add.admin) { add.run() }
    LaunchedEffect(add) { launch { add.home.model.askFolders() }; if (add.admin) launch { add.home.model.askDokploy() } }
    LaunchedEffect(view.items.firstOrNull()?.id) { add.answerEarly() }
    val owner = LocalLifecycleOwner.current
    LaunchedEffect(add, owner) { owner.repeatOnLifecycle(Lifecycle.State.RESUMED) { add.returned() } }
    AddChoosers(add)
    if (add.naming) Dialog({ add.naming = false }, DialogSize.Small) { NameProjectDialog(add) }
    Dialog(add.asking, { add.asking = null }) { AskedValuesDialog(add, it) }
    Dialog(add.deleting, { add.deleting = null }, DialogSize.Small) { template ->
        DeleteTemplateDialog(template) { add.workspace?.let { add.shelf.delete(template, it.id) }; add.deleting = null }
    }
    // The system's way back goes one question back before it leaves.
    BackHandler(!add.isFirst || !add.isEmpty) { add.back() }

    // The largest type gets a phone's whole height.
    Column(modifier.fillMaxWidth().then(if (!wide && largeType) Modifier else Modifier.heightIn(max = ADD_HEIGHT)).fillMaxHeight()) {
        if (view.agent) AgentEdge()
        Row(Modifier.fillMaxWidth().height(HEADER).padding(start = 20.dp, end = 16.dp), Arrangement.spacedBy(14.dp), Alignment.CenterVertically) {
            Box(Modifier.size(20.dp), Alignment.Center) { if (add.isFirst) Icon(Icons.Plus, 20.dp, Inks.FgSubtle) else IconButton(Icons.ChevronLeft, "Back", 20.dp) { add.back() } }
            AddField(add, view, leave, Modifier.weight(1f))
            if (add.isEmpty) AddPaste(add.frame.step) { add.paste(it) }
            if (view.call) MethodMenu(add)
        }
        // The keyboard covers its foot, and it keeps its place.
        Box(Modifier.weight(1f).aboveKeyboard()) {
            key(add.frame.id) {
                val coming = remember { Animatable(if (add.backwards == null) 1f else 0f) }
                LaunchedEffect(Unit) { coming.animateTo(1f, Motion.surface()) }
                val from = if (add.backwards == true) 1.015f else 0.985f
                Column(Modifier.fillMaxSize().graphicsLayer { alpha = coming.value; if (!still) { scaleX = from + (1 - from) * coming.value; scaleY = scaleX } }) {
                    view.note?.let { Text(it.text, Step.Body, ink = if (it.bad) Inks.Danger else Inks.FgMuted, modifier = Modifier.padding(start = 54.dp, end = 20.dp, top = 2.dp, bottom = 10.dp)) }
                    val beside = wide && view.templates != null
                    Row(Modifier.fillMaxWidth().weight(1f)) {
                        // Beside the card of the row in view it takes a little less than half.
                        AddList(add, view, beside, if (beside) Modifier.width(294.dp).fillMaxHeight() else Modifier.fillMaxSize())
                        if (beside) view.templates?.firstOrNull { it.key == add.current(view)?.id }?.let { AddTemplateCard(it) }
                    }
                }
            }
        }
    }
}

/** Leaves free as much of its foot as the keyboard covers: less than the keyboard is high where it ends above the foot of the window. */
@Composable
fun Modifier.aboveKeyboard(): Modifier {
    val keyboard = WindowInsets.ime.getBottom(LocalDensity.current)
    val window = LocalView.current.rootView
    var below by remember { mutableIntStateOf(0) }
    return onGloballyPositioned { below = (window.height - it.positionInWindow().y - it.size.height).roundToInt().coerceAtLeast(0) }
        .padding(bottom = with(LocalDensity.current) { (keyboard - below).coerceAtLeast(0).toDp() })
}

/** The phone's own choosers of a file and a folder. */
@Composable
private fun AddChoosers(add: AddModel) {
    val context = LocalContext.current
    fun chosen(uri: Uri?, tree: Boolean) {
        if (uri == null) return
        val place = add.project?.let { FolderPlace(it.id, it.environmentID) } ?: FolderPlace(workspace = add.workspace?.id)
        add.done()
        FolderWork.of(add.home).open(context.applicationContext, uri, tree, place)
    }
    val file = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { uri -> if (uri != null) add.chose { context.applicationContext.smallText(uri) } }
    val folder = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocumentTree()) { chosen(it, tree = true) }
    val archive = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { chosen(it, tree = false) }
    LaunchedEffect(add.choosing) {
        when (add.choosing) {
            // Phones have no kind of their own for YAML.
            AddModel.Choosing.ComposeFile -> file.launch(arrayOf("*/*"))
            AddModel.Choosing.Folder -> folder.launch(null)
            AddModel.Choosing.Archive -> archive.launch(archives)
            null -> {}
        }
        add.choosing = null
    }
}

/** The template in view: what it is for, its licence and where it comes from. */
@Composable
private fun AddTemplateCard(template: AddTemplate) {
    val context = LocalContext.current
    key(template.key) {
        Column(Modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(start = 20.dp, end = 20.dp, top = 12.dp, bottom = 24.dp)) {
            TemplateMark(template.icon, 56.dp)
            Text(template.name, Step.Title, Semibold, Inks.Fg, Modifier.padding(top = 20.dp))
            Text(template.description, Step.Body, ink = Inks.FgMuted, modifier = Modifier.padding(top = 6.dp))
            Column(Modifier.padding(top = 16.dp), Arrangement.spacedBy(4.dp)) {
                template.saved?.takeIf { it.description.isNotEmpty() }?.let { Text(it.parts, Step.Caption, ink = Inks.FgSubtle) }
                template.license?.let { Text(it, Step.Caption, ink = Inks.FgSubtle) }
                template.website?.let { site -> Text(short(site), Step.Caption, ink = Inks.FgSubtle, modifier = Modifier.clickable { context.browse(site) }) }
            }
        }
    }
}

private fun short(address: String) = address.removePrefix("https://").removePrefix("http://").removePrefix("www.").removeSuffix("/")

/** The edge of what works with an agent. */
@Composable
private fun AgentEdge() {
    val colors = if (LocalDark.current) listOf(0xFF9D8CFF, 0xFFD99BFF, 0xFF5FD4E6) else listOf(0xFF7C5CFF, 0xFFC86BFA, 0xFF22B8CF)
    Box(Modifier.fillMaxWidth().padding(horizontal = 18.dp).height(1.dp).background(Brush.horizontalGradient(listOf(Color.Transparent) + colors.map { Color(it) } + Color.Transparent)))
}
