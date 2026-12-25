package build.servera.app.pages.search

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.interaction.collectIsPressedAsState
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyListState
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.draw.clip
import androidx.compose.ui.focus.FocusManager
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.input.key.KeyEventType
import androidx.compose.ui.input.key.key
import androidx.compose.ui.input.key.onPreviewKeyEvent
import androidx.compose.ui.input.key.type
import androidx.compose.ui.input.pointer.PointerEventType
import androidx.compose.ui.input.pointer.PointerType
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.platform.LocalSoftwareKeyboardController
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.selected
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.KeyboardCapitalization
import androidx.compose.ui.unit.dp
import build.servera.app.frame.ProjectLogo
import build.servera.app.frame.browse
import build.servera.app.model.AppModel
import build.servera.app.model.FrameDialog
import build.servera.app.model.InstallationHome
import build.servera.app.model.LocalApp
import build.servera.app.model.LocalHome
import build.servera.app.model.Saving
import build.servera.app.pages.add.aboveKeyboard
import build.servera.app.pages.project.MapLook
import build.servera.app.pages.project.arrangeMap
import build.servera.app.pages.project.deployChanges
import build.servera.app.pages.service.perform
import build.servera.core.Format
import build.servera.core.HomePlace
import build.servera.core.search.SearchDeed
import build.servera.core.search.SearchDeed.Plain
import build.servera.core.search.SearchIcon
import build.servera.core.search.SearchIcon.Sign
import build.servera.core.search.SearchIndex
import build.servera.core.search.SearchLine
import build.servera.core.search.SearchVisit
import build.servera.design.Corner
import build.servera.design.Dialog
import build.servera.design.FloatLayer
import build.servera.design.Hairline
import build.servera.design.Icon
import build.servera.design.IconButton
import build.servera.design.Icons
import build.servera.design.Inks
import build.servera.design.LocalDismiss
import build.servera.design.LocalWide
import build.servera.design.ServiceIcon
import build.servera.design.Size
import build.servera.design.Step
import build.servera.design.Text
import build.servera.design.largeType
import build.servera.design.type
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch

private val ROW = 50.dp
private val FIELD = 64.dp

/**
 * Search (docs/design.md, "Search"): every project, service, volume, server, page and setting, and what can be
 * done to them. One field and one list, the first row ready. Over a wide page it floats near the top and is as
 * high whatever is typed; on a phone it is a sheet of its own. What was chosen is done once it is gone.
 */
@Composable
fun SearchLayer(close: () -> Unit) {
    val home = LocalHome.current
    val app = LocalApp.current
    val context = LocalContext.current
    val focus = LocalFocusManager.current
    val search = remember(home) { SearchModel(home, app) }
    fun follow(lead: SearchLine.Lead) = when (lead) {
        is SearchLine.Lead.To -> home.route.go(lead.place)
        is SearchLine.Lead.Out -> context.browse(lead.url)
        is SearchLine.Lead.Does -> { home.saving.launch { try { act(lead.deed, home, app, focus) } catch (e: CancellationException) { throw e } catch (e: Exception) { home.toasts.fail(e) } }; Unit }
    }
    if (LocalWide.current) BoxWithConstraints(Modifier.fillMaxSize()) {
        // Nine rows, the line under the field and the space at the end.
        val full = FIELD + 1.dp + ROW * SearchModel.ROWS + 18.dp
        val top = minOf(maxHeight * 0.14f, maxOf(16.dp, maxHeight - full - 16.dp))
        FloatLayer(close, dims = true, modifier = Modifier.padding(top = top, start = 16.dp, end = 16.dp, bottom = 16.dp).width((maxWidth - 32.dp).coerceIn(320.dp, 640.dp)).height(minOf(full, maxOf(200.dp, maxHeight - top - 16.dp)))) {
            SearchContent(search, close) { close(); follow(it) }
        }
    } else {
        // What opens a dialog waits until the sheet is gone; a page changes under it.
        var waits by remember { mutableStateOf<SearchLine.Lead?>(null) }
        Dialog({ close(); waits?.let(::follow) }, scrolls = false) {
            val dismiss = LocalDismiss.current
            Box(Modifier.fillMaxHeight()) { SearchContent(search, dismiss) { lead -> if (lead is SearchLine.Lead.To) follow(lead) else waits = lead; dismiss() } }
        }
    }
}

/** Remembers what is opened, for Search to begin with; and going anywhere else puts away what floats over a wide page. */
@Composable
fun NotesVisits() {
    val home = LocalHome.current
    val wide = LocalWide.current
    val route = home.route
    val place = route.place
    LaunchedEffect(place, home.model.projects == null) {
        val opening = home.model.project(place.project)?.let(SearchIndex::opening)?.id
        // Until the projects are known nobody can say which environment is the usual one.
        if (place.project == null || opening != null) SearchVisit.of(place, opening)?.let { Visits.note(it, home.installation.id) }
    }
    val first = remember(home) { arrayOf(place) }
    LaunchedEffect(place) {
        if (first[0] != place && wide) { route.searching = false; route.showingState = false }
        first[0] = place
    }
}

@Composable
private fun SearchContent(search: SearchModel, leave: () -> Unit, choose: (SearchLine.Lead) -> Unit) {
    val home = LocalHome.current
    val list = rememberLazyListState()
    val found = search.found
    LaunchedEffect(search) { search.readServers() }
    LaunchedEffect(found.ask) { search.read(found.ask) }
    fun take(line: SearchLine) {
        if (line.leads == SearchLine.Lead.Does(Plain.Again)) home.scope.launch { home.model.load() } else choose(line.leads)
    }
    // What is chosen is read ahead, so that it is there when it is opened.
    val ahead = search.current?.target?.project
    LaunchedEffect(ahead) {
        if (ahead == null || ahead == home.route.place.project || home.model.project(ahead) == null) return@LaunchedEffect
        delay(150)
        home.model.open(ahead).let { if (it.services == null) it.load() }
    }
    Column(Modifier.fillMaxSize()) {
        SearchField(search, leave) { search.current?.let(::take) }
        Hairline(Modifier.alpha(if (list.canScrollBackward) 1f else 0f))
        // The sheet of a phone stands on the keyboard by itself.
        Rows(search, list, Modifier.weight(1f).then(if (LocalWide.current) Modifier.aboveKeyboard() else Modifier), ::take)
    }
}

@Composable
private fun SearchField(search: SearchModel, leave: () -> Unit, go: () -> Unit) {
    val focus = remember { FocusRequester() }
    val keyboard = LocalSoftwareKeyboardController.current
    LaunchedEffect(Unit) { runCatching { focus.requestFocus() }; keyboard?.show() }
    fun step(by: Int, round: Boolean = true): Boolean { search.step(by, round); return true }
    Row(Modifier.fillMaxWidth().padding(top = if (largeType) 12.dp else 0.dp).heightIn(min = FIELD).padding(start = 20.dp, end = if (LocalWide.current) 20.dp else 8.dp), Arrangement.spacedBy(14.dp), Alignment.CenterVertically) {
        Icon(Icons.Search, 20.dp, Inks.FgSubtle)
        Box(Modifier.weight(1f), Alignment.CenterStart) {
            if (search.text.isEmpty()) Text("Search", Step.Title, ink = Inks.FgSubtle, lines = 1)
            BasicTextField(
                search.text, search::write,
                Modifier.fillMaxWidth().focusRequester(focus).testTag("search-field").semantics { contentDescription = "Search" }.onPreviewKeyEvent { event ->
                    if (event.type != KeyEventType.KeyDown) return@onPreviewKeyEvent false
                    when (event.key) {
                        Key.DirectionUp -> step(-1)
                        Key.DirectionDown -> step(1)
                        Key.PageUp -> step(-SearchModel.ROWS, round = false)
                        Key.PageDown -> step(SearchModel.ROWS, round = false)
                        Key.Escape -> { leave(); true }
                        else -> false
                    }
                },
                textStyle = type(Step.Title, color = Inks.Fg.color), singleLine = true, cursorBrush = SolidColor(Inks.Fg.color),
                // With nothing to open yet, one goes on typing.
                keyboardOptions = KeyboardOptions(KeyboardCapitalization.None, autoCorrectEnabled = false, imeAction = ImeAction.Go), keyboardActions = KeyboardActions(onGo = { go() }),
            )
        }
        if (!LocalWide.current) IconButton(Icons.X, "Close", 20.dp) { leave() }
    }
}

@Composable
private fun Rows(search: SearchModel, list: LazyListState, modifier: Modifier, choose: (SearchLine) -> Unit) {
    val wide = LocalWide.current
    val found = search.found
    val lines = found.lines
    // The chosen row shows: on a phone only once something is typed, for the key that opens it.
    val shows = wide || search.typed
    LaunchedEffect(search.stepped) {
        val at = lines.indexOfFirst { it.id == search.current?.id }
        if (search.stepped == 0 || at < 0) return@LaunchedEffect
        val seen = list.layoutInfo.visibleItemsInfo.firstOrNull { it.index == at }
        if (seen == null || seen.offset < 0) list.scrollToItem(at)
        else if (seen.offset + seen.size > list.layoutInfo.viewportEndOffset) list.scrollToItem(at, seen.size - list.layoutInfo.viewportSize.height)
    }
    LaunchedEffect(lines.firstOrNull()?.id) { list.scrollToItem(0) }
    Box(modifier.fillMaxWidth()) {
        LazyColumn(Modifier.fillMaxSize().semantics { contentDescription = "Results" }, list, PaddingValues(start = 8.dp, end = 8.dp, bottom = 8.dp)) {
            items(lines, { it.id }) { line ->
                Column(Modifier.pointerInput(line.id) { awaitEachGesture { val event = awaitPointerEvent(); if (event.type == PointerEventType.Move && event.changes.any { it.type == PointerType.Mouse && !it.pressed }) search.point(line.id) } }) {
                    if (line.id == found.doings) Hairline(Modifier.padding(horizontal = 10.dp, vertical = 4.dp))
                    SearchRow(line, shows && search.current?.id == line.id) { choose(line) }
                }
            }
        }
        // On a phone it stands under what was typed, where the first row was.
        if (lines.isEmpty() && !search.waiting) Text(
            "Nothing found", Step.Body, ink = Inks.FgMuted, modifier = if (wide) Modifier.align(Alignment.Center) else Modifier.align(Alignment.TopStart).padding(start = 54.dp, top = 14.dp, end = 20.dp),
        )
    }
}

@Composable
private fun SearchRow(line: SearchLine, lit: Boolean, choose: () -> Unit) {
    val press = remember { MutableInteractionSource() }
    val pressed by press.collectIsPressedAsState()
    val ink = if (line.danger) Inks.Danger else Inks.Fg
    Row(
        Modifier.fillMaxWidth().clip(RoundedCornerShape(Corner.Menu.dp)).then(if (lit || pressed) Modifier.background(Inks.Surface2.color) else Modifier).clickable(press, null, role = Role.Button, onClick = choose)
            .semantics(mergeDescendants = true) { selected = lit }.testTag("found-${line.name}").heightIn(min = ROW).padding(horizontal = 10.dp, vertical = 6.dp),
        Arrangement.spacedBy(12.dp), Alignment.CenterVertically,
    ) {
        Box(Modifier.size(24.dp), Alignment.Center) {
            when (val icon = line.icon) {
                is Sign -> Icon(icon.picture, Size.Icon, if (line.danger) Inks.Danger else Inks.FgMuted)
                is SearchIcon.Logo -> ProjectLogo(icon.address, 20.dp)
                is SearchIcon.Service -> ServiceIcon(icon.service, 20.dp)
            }
        }
        val place = line.place
        if (largeType) Column(Modifier.weight(1f)) {
            Text(line.name, Step.Lead, ink = ink, lines = 2)
            if (place != null) Text(place, Step.Body, ink = Inks.FgSubtle, lines = 1)
        } else Row(Modifier.weight(1f), Arrangement.spacedBy(8.dp)) {
            // The name is what is read: where it is takes what the name leaves.
            Text(line.name, Step.Lead, ink = ink, lines = 1, modifier = Modifier.alignByBaseline())
            if (place != null) Text(place, Step.Body, ink = Inks.FgSubtle, lines = 1, modifier = Modifier.weight(1f).alignByBaseline())
        }
        if (line.on) Icon(Icons.Check, 16.dp, Inks.FgMuted, label = "Current")
    }
}

private val Sign.picture: Icons get() = when (this) {
    Sign.Project -> Icons.FolderKanban
    Sign.Environment -> Icons.Layers
    Sign.Preview -> Icons.GitPullRequest
    Sign.Volume -> Icons.HardDrive
    Sign.Server -> Icons.Server
    Sign.Overview -> Icons.Gauge
    Sign.Code -> Icons.Code
    Sign.Data -> Icons.Table2
    Sign.Deployments -> Icons.History
    Sign.Backups -> Icons.DatabaseBackup
    Sign.Logs -> Icons.ScrollText
    Sign.Variables -> Icons.Braces
    Sign.Settings -> Icons.Settings
    Sign.Map -> Icons.Network
    Sign.Health -> Icons.ChartNoAxesColumn
    Sign.Add -> Icons.Plus
    Sign.Light -> Icons.Sun
    Sign.Dark -> Icons.Moon
    Sign.Automatic -> Icons.Monitor
    Sign.Workspace -> Icons.Building2
    Sign.Installation -> Icons.Laptop
    Sign.Guides -> Icons.BookOpen
    Sign.Support -> Icons.LifeBuoy
    Sign.Deleted, Sign.Delete -> Icons.Trash2
    Sign.SignOut -> Icons.LogOut
    Sign.Cancel -> Icons.X
    Sign.Play -> Icons.Play
    Sign.Deploy -> Icons.Upload
    Sign.Redeploy -> Icons.RotateCw
    Sign.Terminal -> Icons.Terminal
    Sign.Stop -> Icons.Square
    Sign.Out -> Icons.ArrowUpRight
    Sign.Everything -> Icons.Maximize
    Sign.Changes -> Icons.FileDiff
    Sign.Arrange -> Icons.LayoutDashboard
    Sign.Sync -> Icons.ArrowDownToLine
}

// Doing what a line says

private suspend fun act(deed: SearchDeed, home: InstallationHome, app: AppModel, focus: FocusManager) {
    val route = home.route
    val project = route.place.project?.let(home.model::open)
    when (deed) {
        is SearchDeed.Service -> home.model.open(deed.at.project).let { at -> at.item(deed.at.service)?.let { at.perform(deed.action, it, route, home.toasts) } }
        is SearchDeed.Deploy -> if (project != null) {
            val said = project.deployChanges(deed.services, null, focus)
            said.problems.forEach(home.toasts::fail)
            if (said.started) home.toasts.show("Deploying ${deed.services.singleOrNull()?.let { project.item(it)?.service?.name ?: "1 service" } ?: Format.plural(deed.services.size - said.problems.size, "service")}")
        }
        is SearchDeed.Appearance -> app.look(deed.id)
        is SearchDeed.Workspace -> { home.session.workspaceID = deed.id; route.home() }
        is SearchDeed.Installation -> app.select(deed.id)
        // The list has what was being typed too: Deploy takes it along. Who went on to another project meanwhile is not asked there.
        Plain.Review -> { val here = route.place.project; Saving.done(home.installation.id, focus); if (route.place.project == here) route.dialog = FrameDialog.Review }
        Plain.Add -> route.add()
        Plain.Arrange -> if (project != null) arrangeMap(home, project)
        Plain.Everything -> project?.let { MapLook.of(it).refit++ }
        Plain.NewEnvironment -> route.dialog = FrameDialog.NewEnvironment
        Plain.Sync -> route.dialog = FrameDialog.Sync
        Plain.NewWorkspace -> route.dialog = FrameDialog.NewWorkspace
        Plain.AddServer -> { route.home(HomePlace.Servers); route.dialog = FrameDialog.AddServer }
        Plain.Deleted -> route.dialog = FrameDialog.Deleted
        Plain.Connect -> route.dialog = FrameDialog.Connect
        Plain.SignOut -> route.dialog = FrameDialog.SignOut
        Plain.Again -> home.model.load()
    }
}
