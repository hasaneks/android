package build.servera.app.pages.add

import android.content.ClipboardManager
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.core.animateDpAsState
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalWindowInfo
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.compose.LifecycleEventEffect
import build.servera.app.model.InstallationHome
import build.servera.app.model.LocalHome
import build.servera.app.pages.code.CodeField
import build.servera.app.pages.code.CodeHandle
import build.servera.app.pages.code.CodeKey
import build.servera.app.pages.project.Waiting
import build.servera.core.Format
import build.servera.core.ProjectPlace
import build.servera.core.SettingsPane
import build.servera.core.add.ComposeMaker
import build.servera.core.add.ComposeRemark
import build.servera.core.add.ComposeValues
import build.servera.core.code.CodeGrammar
import build.servera.core.map.Room
import build.servera.design.Button
import build.servera.design.Clipboard
import build.servera.design.Dialog
import build.servera.design.DialogSize
import build.servera.design.Inks
import build.servera.design.Kind
import build.servera.design.LocalPageInsets
import build.servera.design.LocalWide
import build.servera.design.Motion
import build.servera.design.PaneColumn
import build.servera.design.Scale
import build.servera.design.Segmented
import build.servera.design.Semibold
import build.servera.design.Size
import build.servera.design.Step
import build.servera.design.Text
import build.servera.design.WorkButton
import build.servera.design.glass
import java.util.UUID
import kotlinx.coroutines.delay

private const val ASIDE = "compose aside"
private val CORNER = RoundedCornerShape(22.dp)

/**
 * A Docker Compose file, and beside it the project it becomes, or the services `into` gets. The file is pasted,
 * chosen, or fetched when it is only a link. A phone shows one of the two.
 */
@Composable
fun ComposeImportPage(into: UUID?) {
    val home = LocalHome.current
    val route = home.route
    // One that waited while its person looked something up in Settings goes on, unless another file was handed over.
    val work = remember(home, into) {
        val handed = route.compose
        val aside = (home.kept.remove(ASIDE) as? ComposeImport)?.takeIf { it.into == into }
        if (handed != null) route.work.remove("compose import")
        route.work("compose import") { if (handed == null && aside != null) aside else ComposeImport(home.client, home.scope, into, handed.orEmpty()) }
    }
    val page = remember(work) { ComposePage(home, work) }
    val context = LocalContext.current
    var returned by remember { mutableIntStateOf(0) }
    val file = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { uri ->
        if (uri != null) work.fetch(context.applicationContext, uri) { file -> file.onSuccess { work.replace(it); page.map = true }.onFailure { home.toasts.fail(it) } }
    }
    LaunchedEffect(Unit) { route.compose = null }
    LaunchedEffect(work.request, returned) { work.read(again = work.missesImage) }
    LifecycleEventEffect(Lifecycle.Event.ON_RESUME) { if (work.missesImage) returned++ }
    // The map comes first, unless the file has to be mended.
    LaunchedEffect(work.problem != null) { if (work.problem != null) page.map = false }
    // A file in hand is kept nowhere else.
    DisposableEffect(work.isEmpty) { route.escape = if (work.isEmpty) null else { {} }; onDispose { route.escape = null } }

    // Phones have no kind of their own for YAML.
    val choose = { file.launch(arrayOf("*/*")) }
    Box(Modifier.fillMaxSize().background(Inks.Bg.color).imePadding()) { if (LocalWide.current) Wide(page, choose) else Narrow(page, choose) }
    page.opened?.let { name -> Dialog({ page.opened = null }, DialogSize.Large) { PlannedServiceDialog(work, name, page::lookUpSources) } }
}

/** What the page shows of the work, and what its buttons do. */
private class ComposePage(val home: InstallationHome, val work: ComposeImport) {
    var map by mutableStateOf(!work.isEmpty)
    var opened by mutableStateOf<String?>(null)
    /** The variable whose field is to have the keyboard. */
    var wanted by mutableStateOf<Wanted?>(null)
    val hand = CodeHandle()
    val mayImport: Boolean get() = home.session.user == null || home.session.role != "viewer"

    fun leave() = home.route.farther()

    suspend fun lead(line: Int) {
        map = false
        // The editor is there once the file shows.
        delay(80)
        hand.go(line, 1)
    }

    /** A private image gets its registry in Settings, and the file waits meanwhile. */
    fun lookUpSources() {
        home.kept[ASIDE] = work
        opened = null
        home.route.openSettings(SettingsPane.Sources)
    }

    fun press() {
        if (work.problem != null || work.services.isEmpty() || !mayImport) return
        work.pressed.start {
            if (work.unanswered.isEmpty()) work.run(home.session.workspace?.id)?.let { return@start arrive(it) }
            val first = work.unanswered.firstOrNull()?.takeIf { work.problem == null } ?: return@start
            work.asked = true
            map = false
            wanted = Wanted(first.name, (wanted?.times ?: 0) + 1)
        }
    }

    private suspend fun arrive(made: ComposeMaker.Made) {
        val (route, model) = home.route to home.model
        // Someone who went on to something else meanwhile is not taken away from it.
        val here = route.place
        if (work.into == null) model.load() else model.open(made.project).loadServices()
        if (route.place != here) return
        route.escape = null
        if (work.into == null) route.arrive(made.project, made.environment, null)
        else route.go { p -> (if (p.project == made.project) p.leavingService() else p.leavingProject().copy(project = made.project)).copy(page = null, projectPlace = ProjectPlace.Services) }
    }
}

// The two shapes of the page

@Composable
private fun Wide(page: ComposePage, choose: () -> Unit) {
    val work = page.work
    val insets = LocalPageInsets.current
    BoxWithConstraints(Modifier.fillMaxSize()) {
        val top = insets.calculateTopPadding()
        val height = maxHeight - top - insets.calculateBottomPadding()
        val side = (maxWidth * 0.38f).coerceIn(340.dp, 560.dp)
        val air = maxWidth.value * 0.03f
        AnimatedVisibility(work.begun, Modifier.fillMaxSize().padding(start = side + 16.dp), fadeIn(Motion.travel()), fadeOut(Motion.travel())) {
            Box(Modifier.fillMaxSize()) {
                Becomes(page, Room(air, top.value + 24, air, insets.calculateBottomPadding().value + 96))
                Pill(page, Modifier.align(Alignment.BottomCenter).padding(bottom = insets.calculateBottomPadding() + 24.dp))
            }
        }
        // Until there is a file it is all the page asks for; it makes room for the map once it is read.
        @Composable fun moves(to: Dp) = animateDpAsState(to, Motion.travel(), label = "file").value
        val first = minOf(640.dp, maxWidth - 32.dp)
        Box(Modifier.offset(moves(if (work.begun) 16.dp else (maxWidth - first) / 2), top + moves(if (work.begun) 16.dp else 40.dp + height * 0.04f))
            .size(moves(if (work.begun) side else first), moves(if (work.begun) height - 32.dp else minOf(height * 0.6f, 400.dp)))) { FilePane(page, height, choose) }
    }
}

@Composable
private fun Narrow(page: ComposePage, choose: () -> Unit) {
    val work = page.work
    val insets = LocalPageInsets.current
    Column(Modifier.fillMaxSize().padding(top = insets.calculateTopPadding(), bottom = insets.calculateBottomPadding())) {
        ImportHead(page::leave) {
            if (!work.begun) Text("Compose File", Step.Subtitle, Semibold, Inks.Fg, header = true)
            else Segmented("Show", page.map, listOf(false to "File", true to "Map")) { page.wanted = null; page.map = it }
        }
        BoxWithConstraints(Modifier.weight(1f).fillMaxWidth()) {
            val height = maxHeight
            if (page.map && work.begun) Becomes(page, Room(0f, 24f, 0f, 24f)) else Box(Modifier.fillMaxSize().padding(start = 16.dp, end = 16.dp, bottom = 8.dp)) { FilePane(page, height, choose) }
        }
        Box(Modifier.fillMaxWidth().padding(top = 4.dp, bottom = 8.dp), Alignment.Center) {
            val problem = work.problem
            if (problem != null) Box(
                Modifier.padding(horizontal = 16.dp).glass(CORNER).heightIn(min = 44.dp)
                    .padding(start = 20.dp, end = if (problem.again) 6.dp else 20.dp, top = if (problem.again) 6.dp else 12.dp, bottom = if (problem.again) 6.dp else 12.dp), Alignment.Center,
            ) { Said(page, problem) } else Pill(page)
        }
    }
}

@Composable
private fun Pill(page: ComposePage, modifier: Modifier = Modifier) {
    val work = page.work
    if (work.services.isEmpty()) return
    ImportPill(
        work.into?.let { page.home.model.project(it)?.name } ?: work.projectName, "Import ${Format.plural(work.services.size, "Service")}", work.problem == null, work.pressed,
        work.name, if (work.into == null) ({ work.name = it }) else null, page.mayImport, modifier, page::press,
    )
}

// The file

@Composable
private fun FilePane(page: ComposePage, height: Dp, choose: () -> Unit) {
    val work = page.work
    val wide = LocalWide.current
    @Composable fun values() { if (work.variables.isNotEmpty()) ComposeValuesPane(work, page.wanted, maxOf(height * (if (wide) 0.6f else 0.45f), 120.dp), page::press) }
    Column(Modifier.fillMaxSize(), Arrangement.spacedBy(12.dp)) {
        if (!wide) values()
        PaneColumn(Modifier.weight(1f).fillMaxWidth()) {
            Box(Modifier.weight(1f).fillMaxWidth()) {
                CodeField(
                    work.content, { text ->
                        val whole = isWhole(work.content, text)
                        val empty = work.isEmpty
                        work.type(text, whole)
                        if (whole && empty) page.map = true
                    }, CodeGrammar.file("compose.yml"), "Compose file", Modifier.fillMaxSize(), handle = page.hand, small = true, fills = true,
                    inset = PaddingValues(start = if (work.isEmpty) 20.dp else 8.dp, end = 16.dp, top = 15.dp, bottom = 15.dp), lineNumbers = !work.isEmpty,
                    mark = work.problem?.line, colonOpens = true, onKey = { key -> (key == CodeKey.Run).also { if (it) page.press() } },
                )
                if (work.content.isEmpty()) Starts(page, choose)
            }
            for (remark in listOfNotNull(work.problem.takeIf { wide }) + work.remarks) {
                Box(Modifier.fillMaxWidth().heightIn(max = 1.dp).background(Inks.Border.color).size(1.dp))
                Box(Modifier.fillMaxWidth().heightIn(min = Size.Row).padding(horizontal = 20.dp, vertical = 10.dp), Alignment.CenterStart) { Said(page, remark) }
            }
        }
        if (wide) values()
    }
}

/** Whether a change of the text came in whole: a paste, not a letter. */
private fun isWhole(before: String, now: String): Boolean {
    val added = now.length - before.length
    return added > 1 && (pasted(before, now) != null || ComposeValues.link(now) != null)
}

/** What is to be said about the file, in one sentence: pressing it leads to the line. */
@Composable
private fun Said(page: ComposePage, remark: ComposeRemark) {
    val ink = if (remark == page.work.problem) Inks.Danger else Inks.FgMuted
    val line = remark.line
    if (remark.again) Row(horizontalArrangement = Arrangement.spacedBy(12.dp), verticalAlignment = Alignment.CenterVertically) {
        Text(remark.text, Step.Body, ink = ink, modifier = Modifier.weight(1f, fill = LocalWide.current))
        WorkButton("Try Again", scale = Scale.Small) { page.work.read(again = true) }
    } else if (line != null) {
        var asked by remember { mutableIntStateOf(0) }
        LaunchedEffect(asked) { if (asked > 0) page.lead(line) }
        Text(remark.text, Step.Body, ink = ink, modifier = Modifier.clickable(null, null, onClickLabel = "Shows the line", role = Role.Button) { asked++ }.testTag("remark"))
    } else Text(remark.text, Step.Body, ink = ink)
}

/** What is asked for, and the other ways to it, while there is no file. */
@Composable
private fun Starts(page: ComposePage, choose: () -> Unit) {
    val context = LocalContext.current
    val focused = LocalWindowInfo.current.isWindowFocused
    // Only the app in front may look, and only at what kind it is.
    val pastes = remember(focused) { focused && context.getSystemService(ClipboardManager::class.java).primaryClipDescription?.hasMimeType("text/*") == true }
    Column(Modifier.padding(start = 20.dp, end = 20.dp, top = 15.dp), Arrangement.spacedBy(16.dp)) {
        Text("Paste a Compose file, or a link to one", Step.Body, ink = Inks.FgMuted)
        FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            Button("Choose File…", onClick = choose)
            if (pastes) Button("Paste", Kind.Primary) { Clipboard.text(context)?.takeIf { it.isNotBlank() }?.let { page.work.replace(it); page.map = true } }
            Button("Try an Example", Kind.Ghost) { page.work.replace(ComposeImport.example); page.map = true }
        }
    }
}

// The map

@Composable
private fun Becomes(page: ComposePage, room: Room) {
    val work = page.work
    val trouble = work.problem != null
    val veil by animateFloatAsState(if (trouble) 0.6f else 0f, Motion.surface(), label = "veil")
    val ground = Inks.Bg.color
    Box(Modifier.fillMaxSize().semantics { contentDescription = "What the file becomes" }) {
        PlanMap(work.services, work.preview?.positions.orEmpty(), room, enabled = !trouble && page.opened == null) { page.opened = it }
        // A veil: seen through, a card would show the shadow it stands on.
        Box(Modifier.fillMaxSize().graphicsLayer { alpha = veil }.background(ground))
        if (work.reading && work.preview == null) Waiting(Modifier.align(Alignment.Center))
    }
}
