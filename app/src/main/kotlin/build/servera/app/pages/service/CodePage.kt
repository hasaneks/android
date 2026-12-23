package build.servera.app.pages.service

import androidx.activity.compose.BackHandler
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.EnterTransition
import androidx.compose.animation.ExitTransition
import androidx.compose.animation.animateContentSize
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.slideInVertically
import androidx.compose.animation.slideOutVertically
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.ime
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.SideEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.input.key.KeyEventType
import androidx.compose.ui.input.key.isCtrlPressed
import androidx.compose.ui.input.key.isMetaPressed
import androidx.compose.ui.input.key.key
import androidx.compose.ui.input.key.onPreviewKeyEvent
import androidx.compose.ui.input.key.type
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.onClick
import androidx.compose.ui.semantics.role
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.SpanStyle
import androidx.compose.ui.text.buildAnnotatedString
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.text.withStyle
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.max
import androidx.compose.ui.unit.min
import build.servera.app.entrance.Field
import build.servera.app.frame.browse
import build.servera.app.model.LocalHome
import build.servera.app.model.OwnerCheck
import build.servera.app.model.ProjectModel
import build.servera.app.model.client
import build.servera.app.pages.code.CodeHandle
import build.servera.app.pages.code.FnDesk
import build.servera.app.pages.code.FnEditor
import build.servera.core.APIError
import build.servera.core.CanvasService
import build.servera.core.Deployment
import build.servera.core.DeploymentStatus
import build.servera.core.Format
import build.servera.core.Tone
import build.servera.core.Words
import build.servera.core.attempt
import build.servera.core.code.CodeFolder
import build.servera.core.code.CodePlace
import build.servera.core.code.DiffLine
import build.servera.core.code.FnCode
import build.servera.core.code.FnEdit
import build.servera.core.code.FnFile
import build.servera.core.code.FnRules
import build.servera.core.code.FnVariables
import build.servera.core.code.saveCode
import build.servera.core.said
import build.servera.core.service.going
import build.servera.core.service.problem
import build.servera.core.service.reason
import build.servera.core.service.runningSince
import build.servera.core.service.stopwatch
import build.servera.core.words
import build.servera.design.Button
import build.servera.design.CancelButton
import build.servera.design.Dialog
import build.servera.design.DialogButton
import build.servera.design.DialogFrame
import build.servera.design.DialogSize
import build.servera.design.Dot
import build.servera.design.DrawnCheck
import build.servera.design.EmptyState
import build.servera.design.Field
import build.servera.design.FormField
import build.servera.design.Ground
import build.servera.design.Hairline
import build.servera.design.Inks
import build.servera.design.Kind
import build.servera.design.LocalDismiss
import build.servera.design.LocalPageInsets
import build.servera.design.LocalWide
import build.servera.design.MainButton
import build.servera.design.Medium
import build.servera.design.MenuItem
import build.servera.design.Motion
import build.servera.design.On
import build.servera.design.Page
import build.servera.design.PageError
import build.servera.design.Regular
import build.servera.design.Scale
import build.servera.design.Size
import build.servera.design.Skeleton
import build.servera.design.Step
import build.servera.design.Text
import build.servera.design.WorkButton
import build.servera.design.glass
import build.servera.design.now
import build.servera.design.path
import build.servera.design.stillMotion
import java.time.Duration
import java.util.UUID
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch

/**
 * The code of a function (ADR 0067): an editor that fills the page. What is written waits in the pill at the
 * foot until it is deployed; Test sends the function a request, beside its code.
 */
@Composable
fun CodePage(project: ProjectModel, item: CanvasService) {
    var code by remember(item.id, project.environmentID) { mutableStateOf<FnCode?>(null) }
    var failure by remember(item.id, project.environmentID) { mutableStateOf<String?>(null) }
    val load: suspend () -> Unit = {
        try { code = project.client.get("/services/${item.id}/code", project.query); failure = null
        } catch (e: CancellationException) { throw e } catch (e: Exception) { if (code == null) failure = e.words }
    }
    LaunchedEffect(item.id, project.environmentID, item.deployment?.id) { load() }
    val stored = code
    val error = failure
    if (stored == null && error != null) return Page { PageError(error, "The code could not be read", load) }
    Box(Modifier.fillMaxSize().background(Inks.Bg.color).padding(top = LocalPageInsets.current.calculateTopPadding())) {
        if (stored == null) CodeWaiting() else CodeDesk(project, item, FnDesk.of(LocalHome.current, item.id, project.environmentID), stored) { code = it }
    }
}

/** The shape of code, where the code will stand. */
@Composable
private fun CodeWaiting() {
    val wide = LocalWide.current
    Column(Modifier.fillMaxSize().padding(start = if (wide) 60.dp else 38.dp, top = 68.dp).clearAndSetSemantics { contentDescription = "Loading" }, Arrangement.spacedBy(13.dp)) {
        for ((from, width) in listOf(0 to 224, 0 to 96, 16 to 288, 32 to 192, 32 to 320, 48 to 256, 32 to 40, 32 to 224, 16 to 40)) Skeleton((width * if (wide) 1f else 0.8f).dp, 9.dp, modifier = Modifier.padding(start = from.dp))
    }
}

private sealed interface Naming {
    data object New : Naming
    data class Rename(val file: FnFile) : Naming
}

@Composable
private fun CodeDesk(project: ProjectModel, item: CanvasService, desk: FnDesk, code: FnCode, saved: (FnCode) -> Unit) {
    val home = LocalHome.current
    val route = home.route
    val toasts = home.toasts
    val context = LocalContext.current
    val wide = LocalWide.current
    var names by remember(item.id) { mutableStateOf(emptyList<String>()) }
    var naming by remember { mutableStateOf<Naming?>(null) }
    var comparing by remember { mutableStateOf(false) }
    var saving by remember { mutableStateOf(false) }
    var finding by remember { mutableStateOf(false) }
    /** A line of the log was followed to this place, or a file was just added: its editor goes there as it shows. */
    var going by remember { mutableStateOf<CodePlace?>(null) }
    /** The deployment on its way, or the last one that was, and whether its end was news long enough. */
    var followed by remember(item.id) { mutableStateOf<UUID?>(null) }
    var over by remember(item.id) { mutableStateOf<UUID?>(null) }

    // A folder of a repository is read here and changed there.
    val fromRepo = !code.repo.isNullOrEmpty()
    val deploys = home.session.deploys(project)
    val mayWrite = deploys && !fromRepo
    // Only a function that answers requests can be sent one; a cron or a worker runs on its own.
    val answers = deploys && item.config?.deploy?.cronSchedule.isNullOrEmpty() && item.config?.source?.mode != "worker"

    LaunchedEffect(code) { desk.draft = desk.draft.following(code) }
    LaunchedEffect(item.id) { attempt { project.client.get<FnVariables>("/services/${item.id}/variables", project.query) }?.let { names = it.names } }

    val draft = desk.draft
    val files = remember(draft, code) { draft.files(code.files) }
    val changed = remember(draft, code) { draft.changed(code.files) }
    val clashes = remember(draft, code) { draft.clashes(code) }
    val shown = files.firstOrNull { it.path == desk.open } ?: files.firstOrNull()

    val flying = item.next ?: item.deployment?.takeIf { it.inProgress }
    LaunchedEffect(flying?.id) { flying?.id?.let { followed = it } }
    val stream = remember(followed) { followed?.let { DeploymentStream(project.client, it) } }
    LaunchedEffect(stream) { stream?.open() }
    val flight = if (followed != null && followed == over) null else stream?.deployment?.takeIf { it.id == followed } ?: flying
    LaunchedEffect(flight?.id, flight?.status) { if (flight?.status == DeploymentStatus.Active) { delay(2600); over = flight.id } }
    // The pill speaks of what was written since.
    LaunchedEffect(flight?.id, flight?.status) { flight?.reason?.takeIf { changed.isNotEmpty() }?.let { toasts.fail(it) } }

    fun put(path: String, edit: FnEdit) { desk.draft = desk.draft.with(path, edit).settled(code.files) }
    fun show(path: String) { desk.open = path; going = CodePlace(path, 1, 1) }
    fun remove(file: FnFile) {
        val before = desk.draft.edits[file.path]
        put(file.path, FnEdit.Removed)
        toasts.show("${file.path} removed", Tone.Neutral, action = "Put Back") { desk.draft = desk.draft.with(file.path, before ?: FnEdit.Text(file.content)).settled(code.files) }
    }
    fun discard() {
        val dropped = desk.draft.edits
        desk.draft = desk.draft.copy(edits = emptyMap())
        toasts.show("Changes discarded", Tone.Neutral, action = "Put Back") { desk.draft = desk.draft.copy(edits = dropped) }
    }

    /**
     * Saves what was written into the code as it is by then. Not when somebody else saved one of its files
     * meanwhile: then the pill says so.
     */
    suspend fun save(): Boolean {
        var now = code
        while (desk.draft.changed(now.files).isNotEmpty()) {
            try {
                now = project.client.saveCode(desk.draft.files(now.files), now.bundle, item.id, project.query)
                // What was typed in the meantime is not in it, and waits for the next.
                desk.draft = desk.draft.copy(base = now).settled(now.files)
                saved(now)
                break
            } catch (e: APIError) {
                if (e.status != 412) throw e
                now = project.client.get("/services/${item.id}/code", project.query)
                saved(now)
                if (desk.draft.clashes(now).isNotEmpty()) return false
            }
        }
        return true
    }
    fun run() {
        if (clashes.isNotEmpty()) { comparing = true; return }
        if (!mayWrite || saving || changed.isEmpty() && item.deployment != null) return
        saving = true
        // It goes on when its page is left: what was saved is to be deployed too.
        home.scope.launch {
            try {
                if (OwnerCheck.confirm("Deploy ${item.service.name}") && save()) followed = project.begin(item).id
            } catch (e: CancellationException) { throw e } catch (e: Exception) { toasts.fail(e) } finally { saving = false }
        }
    }

    val waits = when {
        changed.isNotEmpty() -> "${Format.plural(changed.size, "file")} changed"
        mayWrite && item.deployment == null && flight == null && files.isNotEmpty() -> "Not deployed yet"
        else -> null
    }
    OwnFoot(flight != null || saving || waits != null)

    val paths = remember(files) { files.map { it.path } }
    val go: (CodePlace) -> Unit = { going = it; desk.open = it.path; if (!wide) desk.testing = false }
    val folder = remember(code) { CodeFolder(code) }

    @Composable fun editor(modifier: Modifier) {
        val handle = remember(shown?.path) { CodeHandle() }
        // More names than a line holds stand in a column beside the code.
        val column = wide && files.size > 5
        LaunchedEffect(handle, going) {
            val place = going?.takeIf { it.path == shown?.path } ?: return@LaunchedEffect
            // On a phone the test leaves first, and takes the keyboard with it.
            delay(if (wide) 60 else 450)
            if (mayWrite || place.line > 1) handle.go(place.line, place.column)
            going = null
        }
        Row(modifier.fillMaxSize()) {
            if (column) CodeColumn(files, shown?.path, changed) { desk.open = it }
            Column(Modifier.weight(1f).imePadding()) {
                Row(Modifier.fillMaxWidth().height(60.dp).padding(end = if (wide) 20.dp else 13.dp), Arrangement.spacedBy(8.dp), Alignment.CenterVertically) {
                    if (column) Spacer(Modifier.weight(1f)) else CodeNames(files, shown?.path, changed, Modifier.weight(1f)) { desk.open = it }
                    if (fromRepo && wide) {
                        val url = folder.url
                        Text(folder.label, Step.Body, ink = Inks.FgMuted, lines = 1, overflow = TextOverflow.MiddleEllipsis, modifier = Modifier.widthIn(max = 320.dp).padding(end = 8.dp).then(if (url == null) Modifier else Modifier.clickable(role = Role.Button) { context.browse(url) }))
                    }
                    if (files.isNotEmpty()) {
                        if (answers && (item.deployment != null || flight != null) && (!desk.testing || !wide)) Button("Test", modifier = Modifier.testTag("code-test")) { handle.blur(); desk.testing = true }
                        MoreButton("code-menu") {
                            if (mayWrite) MenuItem("Add File…") { handle.blur(); naming = Naming.New }
                            MenuItem("Search") { finding = true }
                            folder.url?.takeIf { fromRepo }?.let { url -> MenuItem("Open Repository") { context.browse(url) } }
                            if (mayWrite && shown != null && shown.path != FnRules.entry(files)) {
                                MenuItem("Rename ${shown.name}…") { handle.blur(); naming = Naming.Rename(shown) }
                                Hairline(Modifier.padding(vertical = 4.dp))
                                MenuItem("Remove ${shown.name}", danger = true) { remove(shown) }
                            }
                        }
                    }
                }
                if (shown != null) key(shown.path) {
                    FnEditor(
                        shown.path, shown.content, { put(shown.path, FnEdit.Text(it)) }, readOnly = !mayWrite, names, handle, finding, { finding = false },
                        foot = LocalPageInsets.current.calculateBottomPadding() + 88.dp, Modifier.weight(1f).padding(start = if (wide && !column) 22.dp else 0.dp),
                    )
                } else Box(Modifier.weight(1f).fillMaxWidth(), Alignment.Center) {
                    if (fromRepo) EmptyState("Its files show here once it is deployed", action = if (!deploys || flight != null) null else { { WorkButton("Deploy", Kind.Primary) { project.act(DeployAct.Latest, null, item)?.let { followed = it.id } } } })
                    else EmptyState("No files yet", action = if (!mayWrite) null else { { Button("Add File", Kind.Primary) { naming = Naming.New } } })
                }
            }
        }
    }

    BoxWithConstraints(Modifier.fillMaxSize()) {
        val beside = maxWidth >= 1024.dp
        val side = (maxWidth * 0.34f).coerceIn(380.dp, 560.dp)
        val testing = desk.testing && answers
        @Composable fun test(covers: Boolean, modifier: Modifier = Modifier) = CodeTest(project, item, desk, flight, changed.isNotEmpty(), paths, covers, go, modifier) { desk.testing = false }
        Row(Modifier.fillMaxSize().onPreviewKeyEvent { press ->
            // As editors have it: Ctrl or ⌘ with F searches, with S it deploys.
            if (press.type != KeyEventType.KeyDown || !press.isCtrlPressed && !press.isMetaPressed) return@onPreviewKeyEvent false
            when (press.key) {
                Key.F -> { finding = true; true }
                Key.S -> { if (waits != null || clashes.isNotEmpty()) run(); true }
                else -> false
            }
        }) {
            editor(Modifier.weight(1f))
            AnimatedVisibility(testing && beside, enter = fadeIn(Motion.surface()), exit = fadeOut(Motion.leave())) { test(false, Modifier.width(side).padding(top = 12.dp, end = 16.dp, bottom = 16.dp + LocalPageInsets.current.calculateBottomPadding())) }
        }
        // A narrow window has no room for both.
        AnimatedVisibility(testing && wide && !beside, enter = fadeIn(Motion.surface()), exit = fadeOut(Motion.leave())) {
            BackHandler { desk.testing = false }
            test(true, Modifier.fillMaxSize().background(Inks.Bg.color).imePadding().padding(bottom = LocalPageInsets.current.calculateBottomPadding()))
        }
        if (testing && !wide) Dialog({ desk.testing = false }, scrolls = false) { test(true, Modifier.fillMaxHeight(0.92f)) }
        val typing = WindowInsets.ime.getBottom(LocalDensity.current) > 0
        // Over the keyboard its row of keys comes first; the pill is there again when the keyboard goes.
        if (!typing || wide) CodePill(
            waits, changed.size, clashes.isNotEmpty(), flight, saving, compare = { comparing = true }, deploy = ::run, discard = ::discard, log = { flight?.let { route.openDeployment(it.id) } },
            Modifier.align(Alignment.BottomCenter).imePadding().padding(bottom = LocalPageInsets.current.calculateBottomPadding() + if (wide) 24.dp else 12.dp),
        )
    }

    if (comparing && clashes.isNotEmpty()) Dialog({ comparing = false }, DialogSize.Extra) {
        TheirsDialog(clashes, code.files, files) { theirs ->
            val kept = if (theirs) desk.draft.copy(edits = desk.draft.edits - clashes.toSet()) else desk.draft
            desk.draft = kept.copy(base = code).following(code)
            comparing = false
        }
    }
    Dialog(naming, { naming = null }, DialogSize.Small) { it ->
        when (it) {
            Naming.New -> CodeName("Add File", null, paths) { path -> put(path, FnEdit.Text("")); show(path) }
            is Naming.Rename -> CodeName("Rename ${it.file.name}", it.file.path, paths) { path -> put(it.file.path, FnEdit.Removed); put(path, FnEdit.Text(it.file.content)); show(path) }
        }
    }
}

// The names

/** One file is a name; a few stand in a line. */
@Composable
private fun CodeNames(files: List<FnFile>, open: String?, changed: Set<String>, modifier: Modifier, choose: (String) -> Unit) {
    val wide = LocalWide.current
    if (files.size < 2) return Text(files.firstOrNull()?.path.orEmpty(), Step.Body, Medium, Inks.Fg, modifier.padding(start = if (wide) 60.dp else 20.dp), lines = 1, header = true)
    val list = remember(files) { files.sortedBy { it.folder } }
    val state = rememberLazyListState()
    LaunchedEffect(open, list) {
        val at = list.indexOfFirst { it.path == open }
        val seen = state.layoutInfo.visibleItemsInfo.find { it.index == at }
        if (at >= 0 && (seen == null || seen.offset < 0 || seen.offset + seen.size > state.layoutInfo.viewportEndOffset)) state.animateScrollToItem(at)
    }
    LazyRow(modifier, state, PaddingValues(start = if (wide) 46.dp else 6.dp, end = 12.dp), horizontalArrangement = Arrangement.spacedBy(2.dp)) {
        items(list, { it.path }) { NamePill(it, true, it.path == open, it.path in changed) { choose(it.path) } }
    }
}

/** Many files, by their folders. */
@Composable
private fun CodeColumn(files: List<FnFile>, open: String?, changed: Set<String>, choose: (String) -> Unit) {
    val folders = remember(files) { files.groupBy { it.folder }.toSortedMap() }
    Column(Modifier.width(232.dp).fillMaxHeight().verticalScroll(rememberScrollState()).padding(start = 20.dp, end = 12.dp, top = 12.dp, bottom = 24.dp), Arrangement.spacedBy(16.dp)) {
        for ((folder, inside) in folders) Column(verticalArrangement = Arrangement.spacedBy(2.dp)) {
            if (folder.isNotEmpty()) Text(folder, Step.Caption, ink = Inks.FgSubtle, lines = 1, modifier = Modifier.padding(horizontal = 14.dp).padding(bottom = 4.dp))
            for (file in inside) NamePill(file, false, file.path == open, file.path in changed) { choose(file.path) }
        }
    }
}

@Composable
private fun NamePill(file: FnFile, folder: Boolean, on: Boolean, changed: Boolean, choose: () -> Unit) = Row(
    (if (folder) Modifier else Modifier.fillMaxWidth()).height(Size.Target).padding(vertical = 4.dp).clip(CircleShape).then(if (on) Modifier.background(Inks.Surface2.color) else Modifier)
        .selectable(on, role = Role.Tab, onClick = choose).testTag("code-file-${file.path}").padding(horizontal = 14.dp),
    Arrangement.spacedBy(8.dp), Alignment.CenterVertically,
) {
    val subtle = Inks.FgSubtle.color
    Text(buildAnnotatedString {
        if (folder && file.folder.isNotEmpty()) withStyle(SpanStyle(subtle, fontWeight = Regular)) { append("${file.folder}/") }
        append(file.name)
    }, Step.Body, Medium, if (on) Inks.Fg else Inks.FgMuted, if (folder) Modifier else Modifier.weight(1f), lines = 1)
    if (changed) Dot(Tone.Change, label = "Changed")
}

/** Names a file: a new one, or one that is there. */
@Composable
private fun CodeName(title: String, from: String?, taken: List<String>, name: (String) -> Unit) {
    val dismiss = LocalDismiss.current
    var text by remember { mutableStateOf(from.orEmpty()) }
    val path = FnRules.clean(text)
    val problem = if (path.isEmpty() || path == from) null else FnRules.problem(path, taken.filter { it != from })
    // While a name is typed it may end with the / of its folder.
    val typing = path.endsWith("/") && FnRules.problem(path.dropLast(1), emptyList()) == null
    val ready = path.isNotEmpty() && path != from && problem == null
    val go = { if (ready) { name(path); dismiss() } }
    DialogFrame(title, actions = listOf({ CancelButton() }, { MainButton(if (from == null) "Add File" else "Rename", enabled = ready, onClick = go) })) {
        FormField("Name", error = if (typing) null else problem) {
            Field("Name", text, { text = it }, "lib/db.ts", mono = true, wrong = problem != null && !typing, focusesFirst = true, modifier = Modifier.testTag("file-name"), submit = go)
        }
    }
}

// Two people

/** A file somebody else saved while it was changed here: theirs and yours, line by line, and which one stays. */
@Composable
private fun TheirsDialog(paths: List<String>, theirs: List<FnFile>, mine: List<FnFile>, choose: (theirs: Boolean) -> Unit) {
    fun text(files: List<FnFile>, path: String) = files.firstOrNull { it.path == path }?.content.orEmpty()
    DialogFrame("Changed Meanwhile", "Somebody saved this code while you wrote. Red is theirs, green is yours.", actions = listOf(
        { DialogButton("Use Theirs", leaves = true) { choose(true) } }, { DialogButton("Keep Mine", Kind.Primary) { choose(false) } },
    )) {
        Column(verticalArrangement = Arrangement.spacedBy(20.dp)) {
            for (path in paths) Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                Text(path, Step.Body, Medium, Inks.Fg)
                val lines = remember(path, theirs, mine) { DiffLine.between(text(theirs, path), text(mine, path)) }
                Column { for (line in lines) DiffRow(line) }
            }
        }
    }
}

@Composable
private fun DiffRow(line: DiffLine) {
    val ink = when (line.kind) { DiffLine.Kind.Theirs -> Inks.Danger; DiffLine.Kind.Mine -> Inks.Success; DiffLine.Kind.Gap -> Inks.FgSubtle; DiffLine.Kind.Same -> Inks.Fg }
    val ground = when (line.kind) { DiffLine.Kind.Theirs -> Inks.DangerSoft; DiffLine.Kind.Mine -> Inks.SuccessSoft; else -> null }
    val said = when (line.kind) { DiffLine.Kind.Theirs -> "Theirs: "; DiffLine.Kind.Mine -> "Yours: "; else -> "" }
    Row(
        Modifier.fillMaxWidth().then(if (ground == null) Modifier else Modifier.background(ground.color)).padding(horizontal = 8.dp, vertical = 2.dp).clearAndSetSemantics { contentDescription = said + line.text },
        Arrangement.spacedBy(8.dp),
    ) {
        Text(when (line.kind) { DiffLine.Kind.Theirs -> "−"; DiffLine.Kind.Mine -> "+"; else -> " " }, Step.Caption, ink = ink, mono = true)
        Text(line.text.ifEmpty { " " }, Step.Caption, ink = ink, mono = true)
    }
}

// The pill

private enum class Flight { Clash, Waits, Up, Live, Failed }

/**
 * What waits for a deploy, in the words and at the place it has everywhere. The pill that was pressed then says
 * how the deployment goes, and leaves when it is live. `clashes`: somebody else saved a file while it was
 * changed here.
 */
@Composable
private fun CodePill(
    waits: String?, changed: Int, clashes: Boolean, flight: Deployment?, saving: Boolean, compare: () -> Unit, deploy: () -> Unit, discard: () -> Unit, log: () -> Unit, modifier: Modifier,
) {
    /** It keeps its words until what it started is on its way. */
    var said by remember { mutableStateOf("") }
    if (waits != null && said != waits) SideEffect { said = waits }
    val kind = when {
        clashes -> Flight.Clash
        waits != null || saving -> Flight.Waits
        flight == null -> null
        flight.inProgress -> Flight.Up
        flight.status == DeploymentStatus.Active -> Flight.Live
        flight.problem != null -> Flight.Failed
        else -> null
    }
    val haptics = LocalHapticFeedback.current
    var before by remember { mutableStateOf(kind) }
    LaunchedEffect(kind) {
        if (kind != before) { if (kind == Flight.Live) haptics.performHapticFeedback(HapticFeedbackType.Confirm) else if (kind == Flight.Failed) haptics.performHapticFeedback(HapticFeedbackType.Reject) }
        before = kind
    }
    val toasts = LocalHome.current.toasts
    val id = remember { Any() }
    DisposableEffect(kind != null) { toasts.pill(id, kind != null); onDispose { toasts.pill(id, false) } }
    /** What it said last, while it leaves. */
    var last by remember { mutableStateOf(kind) }
    if (kind != null && last != kind) SideEffect { last = kind }
    val still = stillMotion
    AnimatedVisibility(
        kind != null, modifier.padding(horizontal = 16.dp), enter = fadeIn(Motion.panel()) + if (still) EnterTransition.None else slideInVertically(Motion.panel()) { it },
        exit = fadeOut(Motion.leave()) + if (still) ExitTransition.None else slideOutVertically(Motion.leave()) { it },
    ) {
        val now = kind ?: last ?: return@AnimatedVisibility
        On(Ground.Over) {
            Row(
                Modifier.glass(CircleShape).animateContentSize(Motion.panel()).heightIn(min = 48.dp).padding(start = 20.dp, end = if (now == Flight.Live) 12.dp else 6.dp, top = 2.dp, bottom = 2.dp).testTag("code-pill")
                    .semantics { liveRegion = LiveRegionMode.Polite },
                Arrangement.spacedBy(4.dp), Alignment.CenterVertically,
            ) {
                @Composable fun words(text: String, modifier: Modifier = Modifier) = Text(text, Step.Body, Medium, Inks.Fg, modifier.padding(horizontal = 8.dp), tabular = true, lines = 1)
                when (now) {
                    Flight.Clash -> { Dot(Tone.Warning); words("Changed meanwhile"); Button("Compare", Kind.Primary, Scale.Small, onClick = compare) }
                    Flight.Waits -> {
                        Dot(Tone.Change)
                        words(waits ?: said, Modifier.weight(1f, fill = false))
                        if (changed > 0 || saving && said.endsWith("changed")) Button("Discard", Kind.Ghost, Scale.Small, enabled = !saving, onClick = discard)
                        WorkButton("Deploy", Kind.Primary, Scale.Small, goesOn = saving, modifier = Modifier.testTag("code-deploy")) { deploy() }
                    }
                    Flight.Up -> {
                        Dot(Tone.Warning, busy = true)
                        val since = flight?.runningSince
                        val time = now(Duration.ofSeconds(1), since)
                        val plain = flight == null || flight.status in setOf(DeploymentStatus.Queued, DeploymentStatus.Building, DeploymentStatus.Deploying)
                        words(if (plain) "Deploying" else Words.deployment(flight.status.raw).label)
                        Text(stopwatch(since ?: time, time), Step.Body, ink = Inks.FgMuted, tabular = true, modifier = Modifier.padding(end = 8.dp))
                        Button("View Log", Kind.Ghost, Scale.Small, onClick = log)
                    }
                    Flight.Live -> { DrawnCheck(16.dp, Inks.Success); words("Live") }
                    Flight.Failed -> {
                        Dot(flight?.problem?.tone ?: Tone.Danger)
                        words(flight?.reason.orEmpty(), Modifier.weight(1f, fill = false))
                        Button("View Log", Kind.Ghost, Scale.Small, onClick = log)
                    }
                }
            }
        }
    }
}
