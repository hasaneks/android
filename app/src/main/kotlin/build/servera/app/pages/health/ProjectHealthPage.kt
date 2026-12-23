package build.servera.app.pages.health

import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.expandVertically
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.shrinkVertically
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.hoverable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.interaction.collectIsHoveredAsState
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import build.servera.app.frame.KeepsSmall
import build.servera.app.frame.WhileSeen
import build.servera.app.model.LocalHome
import build.servera.app.model.LocalPlace
import build.servera.app.model.ProjectModel
import build.servera.app.pages.logs.openLogsOf
import build.servera.core.CanvasService
import build.servera.core.Format
import build.servera.core.Look
import build.servera.core.Tone
import build.servera.core.health.HealthAnswer
import build.servera.core.health.HealthAsk
import build.servera.core.health.HealthBlock
import build.servera.core.health.HealthFailure
import build.servera.design.ActionRow
import build.servera.design.Button
import build.servera.design.ChartClock
import build.servera.design.Chevron
import build.servera.design.EmptyState
import build.servera.design.Icon
import build.servera.design.Icons
import build.servera.design.Inks
import build.servera.design.Kind
import build.servera.design.LocalChartClock
import build.servera.design.LocalWide
import build.servera.design.Medium
import build.servera.design.MenuButton
import build.servera.design.MenuItem
import build.servera.design.Motion
import build.servera.design.Page
import build.servera.design.PageError
import build.servera.design.PageWidth
import build.servera.design.Pane
import build.servera.design.PaneRow
import build.servera.design.Scale
import build.servera.design.Series
import build.servera.design.Size
import build.servera.design.Skeleton
import build.servera.design.Step
import build.servera.design.Text
import build.servera.design.WorkButton
import build.servera.design.largeType
import build.servera.design.onPane
import build.servera.design.pagePadding
import build.servera.design.pressRow

/** How an environment does over time: it draws itself, and is always live. */
@Composable
fun ProjectHealthPage(project: ProjectModel) {
    val home = LocalHome.current
    val failure = project.failure
    val environment = project.environmentID
    when {
        failure != null && project.services == null -> Middle { PageError(failure) { project.load() } }
        project.services?.isEmpty() == true -> Middle {
            EmptyState("Nothing runs here yet", action = if (home.session.role == "viewer") null else { { Button("Add a Service") { home.route.add() } } })
        }
        environment != null -> key(environment) { Health(project) }
    }
}

@Composable
private fun Middle(content: @Composable () -> Unit) = Box(Modifier.fillMaxSize().padding(pagePadding()), Alignment.Center) { content() }

private const val UNREAD = "The charts could not be read"

@Composable
private fun Health(project: ProjectModel) {
    val home = LocalHome.current
    val route = home.route
    val wide = LocalWide.current
    val model = remember { HealthModel(project.client, project.id, project.query) }
    val board = remember { HealthBoard(project.client, project.id, project.query, home.scope, home.toasts) }
    val clock = remember { ChartClock() }
    var chosen by remember { mutableStateOf(emptyList<String>()) }
    var editing by remember { mutableStateOf(false) }
    /** The block that was just added. */
    var wanted by remember { mutableStateOf<String?>(null) }
    val asked = LocalPlace.current.asked.from?.dropLast(1)?.toIntOrNull()
    val hours = HealthModel.ranges.firstOrNull { it.first == asked }?.first ?: 1
    val services = project.services.orEmpty()
    val ids = remember(services) { services.map { it.id } }
    val domains = services.any { !it.domains.isNullOrEmpty() }
    val view = remember(services, hours, chosen) { HealthView(services, hours, chosen) }
    val blocks = if (project.services == null) null else board.blocks
    val asks = blocks?.map(HealthAsk::of)?.toSet()

    LaunchedEffect(domains) { board.domains = domains }
    LaunchedEffect(board) { board.load() }
    WhileSeen(asks, hours, ids, domains) { if (asks != null) model.run(asks, hours, ids, domains) }

    val failure = board.failure
    if (failure != null) return Middle { PageError(failure, UNREAD) { board.load() } }
    val trouble = model.trouble
    @Composable fun legend(modifier: Modifier = Modifier) {
        val names = if (view.several) drawn(services, view, model, blocks.orEmpty()) else emptyList()
        if (names.isNotEmpty()) HealthLegend(names, chosen, { chosen = it }, clock, view, modifier)
    }
    CompositionLocalProvider(LocalChartClock provides clock) {
        Page(PageWidth.Broad) {
            Column(verticalArrangement = Arrangement.spacedBy(20.dp)) {
                // The names stand right above the charts, so under what went wrong.
                val named = !trouble.isWrong && model.ready
                @Composable fun range() = Range(hours) { h -> route.settle { it.asking(it.asked.copy(from = if (h == 1) null else "${h}h")) } }
                @Composable fun edit() { if (home.session.role != "viewer") Button("Edit", enabled = blocks != null) { editing = true } }
                when {
                    editing && blocks != null -> EditBar(board, blocks, { wanted = it }) { editing = false }
                    wide -> Row(horizontalArrangement = Arrangement.spacedBy(24.dp)) {
                        Box(Modifier.weight(1f).heightIn(min = 36.dp), Alignment.CenterStart) { if (named) legend() }
                        Row(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalAlignment = Alignment.CenterVertically) { range(); edit() }
                    }
                    else -> Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
                        KeepsSmall(1.35f) { Row(Modifier.fillMaxWidth(), Arrangement.SpaceBetween, Alignment.CenterVertically) { range(); edit() } }
                        if (named) legend()
                    }
                }
                if (!model.ready || blocks == null) Waiting() else Column {
                    Aside(editing) {
                        Trouble(model, hours) { model.readTrouble(hours, ids, domains) }
                        if (trouble.isWrong) legend(Modifier.padding(bottom = 12.dp))
                    }
                    // The charts it chose itself stand only where they have something to draw; those a person put there stay.
                    val shown = if (editing || board.isArranged) blocks else blocks.filter { !isEmpty(view, model, it) }
                    val why = model.whyUnread(asks.orEmpty().toList())
                    when {
                        why != null && !editing -> PageError(why, UNREAD) { model.again(asks.orEmpty().toList(), hours) }
                        shown.isEmpty() && !editing -> Box(Modifier.fillMaxWidth().heightIn(min = 160.dp), Alignment.Center) { Text("Nothing measured in this range", Step.Body, ink = Inks.FgMuted) }
                        else -> HealthBoardView(shown, view, model, board, editing, remember(services) { services.map { "${it.id}" to it.service.name } }, wanted) { wanted = null }
                    }
                    Aside(editing, Modifier.padding(top = 40.dp)) { HealthActivityList(project) }
                }
            }
        }
    }
}

/** A chart that was read and has nothing to draw. */
private fun isEmpty(view: HealthView, model: HealthModel, block: HealthBlock): Boolean {
    val answer = model.shown[HealthAsk.of(block)]?.answer as? HealthAnswer.Series ?: return false
    return view.drawn(answer, block.metric ?: return false).isEmpty()
}

/** The services that have a line in one of the charts. */
private fun drawn(services: List<CanvasService>, view: HealthView, model: HealthModel, blocks: List<HealthBlock>): List<CanvasService> {
    val seen = blocks.flatMapTo(HashSet()) { block ->
        val answer = model.shown[HealthAsk.of(block)]?.answer as? HealthAnswer.Series
        val metric = block.metric
        if (answer == null || metric == null) emptyList() else view.drawn(answer, metric).mapNotNull { it.of }
    }
    return services.filter { "${it.id}" in seen }
}

/** What is not arranged steps back while the rest is. */
@Composable
private fun Aside(on: Boolean, modifier: Modifier = Modifier, content: @Composable () -> Unit) = Box(modifier.alpha(if (on) 0.4f else 1f)) {
    Column(if (on) Modifier.clearAndSetSemantics { } else Modifier) { content() }
    if (on) Box(Modifier.matchParentSize().clickable(null, null) { })
}

/** What the charts cover, said and changed as in the logs. */
@Composable
private fun Range(hours: Int, change: (Int) -> Unit) {
    val name = HealthModel.ranges.first { it.first == hours }.second
    MenuButton("Range, $name", menu = { for ((value, label) in HealthModel.ranges) MenuItem(label, checked = value == hours) { change(value) } }) { Pillow(name, Icons.ChevronDown) }
}

/** A button's look, for what opens a menu. */
@Composable
private fun Pillow(title: String, after: Icons? = null, before: Icons? = null) = Row(
    Modifier.background(Inks.Surface2.color, CircleShape).heightIn(min = Size.Button).padding(start = 16.dp, end = if (after == null) 16.dp else 12.dp),
    Arrangement.spacedBy(6.dp), Alignment.CenterVertically,
) {
    if (before != null) Icon(before, 16.dp, Inks.Fg)
    Text(title, Step.Body, Medium, Inks.Fg, lines = 1)
    if (after != null) Icon(after, 16.dp, Inks.FgMuted)
}

@Composable
private fun EditBar(board: HealthBoard, blocks: List<HealthBlock>, added: (String) -> Unit, done: () -> Unit) = KeepsSmall(1.35f) {
    Row(Modifier.fillMaxWidth().heightIn(min = Size.Button), Arrangement.spacedBy(8.dp, Alignment.End), Alignment.CenterVertically) {
        // There is nothing to bring back while they stand.
        if (board.isArranged) Button("Default Charts") { board.reset() }
        MenuButton("Add", enabled = blocks.size < 50, menu = { for (kind in HealthBlock.kinds) MenuItem(HealthBlock.inMenu(HealthBlock.name(kind))) { added(board.add(kind)) } }) { Pillow("Add", before = Icons.Plus) }
        Button("Done", Kind.Primary, onClick = done)
    }
}

/** The charts on their way, in the places they will stand. */
@Composable
private fun Waiting() = Box(Modifier.clearAndSetSemantics { contentDescription = "Loading" }) {
    BlockGrid(List(4) { 700.dp }) { repeat(4) { Box(Modifier.height(276.dp).onPane()) { Skeleton(96.dp, 12.dp, modifier = Modifier.padding(20.dp)) } } }
}

/** The services in the page's charts, once for all of them. Pointing at one lights its lines; pressing it shows it alone, and the next ones with it. */
@Composable
private fun HealthLegend(services: List<CanvasService>, chosen: List<String>, choose: (List<String>) -> Unit, clock: ChartClock, view: HealthView, modifier: Modifier) {
    // Closer together where five of them hardly share a line.
    val side = if (LocalWide.current) 12.dp else 8.dp
    fun toggle(id: String) = choose(if (id in chosen) chosen - id else chosen + id)
    // When there are many, those that have a colour are named and a menu has them all.
    val full = services.size > Series.colored + 1
    val shown = if (full) services.filter { view.isColored("${it.id}") || "${it.id}" in chosen } else services
    FlowRow(modifier.offset(x = -side).fillMaxWidth().semantics { contentDescription = "Services" }, verticalArrangement = Arrangement.spacedBy(2.dp), itemVerticalAlignment = Alignment.CenterVertically) {
        for (item in shown) key(item.id) {
            val id = "${item.id}"
            val on = id in chosen
            val touch = remember { MutableInteractionSource() }
            val hovered by touch.collectIsHoveredAsState()
            LaunchedEffect(hovered) { if (hovered) clock.line = id else if (clock.line == id) clock.line = null }
            Row(
                Modifier.hoverable(touch).then(if (on) Modifier.background(Inks.Surface2.color, CircleShape) else Modifier).selectable(on, touch, null) { toggle(id) }.heightIn(min = 36.dp).padding(horizontal = side),
                Arrangement.spacedBy(8.dp), Alignment.CenterVertically,
            ) {
                Box(Modifier.size(12.dp, 2.dp).alpha(if (chosen.isEmpty() || on) 1f else 0.3f).background(Series("", "", view.slot(id), values = emptyList()).color, CircleShape))
                Text(item.service.name, Step.Caption, Medium, if (on) Inks.Fg else Inks.FgMuted, lines = 1, modifier = Modifier.widthIn(max = 192.dp))
            }
        }
        if (full) MenuButton("${services.size - shown.size} More", menu = { for (item in services) Ticked(item.service.name, "${item.id}" in chosen) { toggle("${item.id}") } }) {
            Row(Modifier.heightIn(min = 36.dp).padding(horizontal = side), Arrangement.spacedBy(4.dp), Alignment.CenterVertically) {
                Text("${services.size - shown.size} More", Step.Caption, Medium, Inks.FgMuted)
                Icon(Icons.ChevronDown, 16.dp, Inks.FgMuted)
            }
        }
    }
}

/** As many as say what is wrong without pushing the charts away. */
private const val FIRST = 3

/** What went wrong, above the charts and only when something did: a service, what it said, and the way to it. */
@Composable
private fun Trouble(model: HealthModel, hours: Int, again: suspend () -> Unit) {
    var all by remember { mutableStateOf(false) }
    val trouble = model.trouble
    // What it said stays while it leaves.
    var said by remember { mutableStateOf(trouble) }
    if (trouble.isWrong) said = trouble
    AnimatedVisibility(trouble.isWrong, enter = fadeIn(Motion.panel()) + expandVertically(Motion.panel()), exit = fadeOut(Motion.leave()) + shrinkVertically(Motion.panel())) {
        val rest = said.failures.size - FIRST
        // Showing one more takes the room of saying so.
        val shown = if (all || rest == 1) said.failures else said.failures.take(FIRST)
        Pane(modifier = Modifier.padding(bottom = 12.dp).semantics { contentDescription = "Errors" }) {
            for (name in said.silent) PaneRow(name, "This server did not answer, its requests are missing here", Tone.Warning)
            for (failure in shown) key(failure.service) { FailureRow(failure, hours) }
            if (shown.size < said.failures.size) ActionRow("Show $rest More", Icons.ChevronDown) { all = true }
            if (said.unread) PaneRow("Errors cannot be read") { WorkButton("Try Again", scale = Scale.Small, action = again) }
        }
    }
}

@Composable
private fun FailureRow(f: HealthFailure, hours: Int) {
    val route = LocalHome.current.route
    val wide = LocalWide.current
    val large = largeType
    Row(
        Modifier.fillMaxWidth().pressRow { route.openLogsOf(f.service, if (f.words == null) Look(requests = "5xx") else Look(q = "@level:error", from = "${hours}h")) }
            .semantics(mergeDescendants = true) { }.heightIn(min = Size.Row).padding(horizontal = 20.dp, vertical = 10.dp),
        Arrangement.spacedBy(16.dp), Alignment.CenterVertically,
    ) {
        Column(Modifier.weight(1f), Arrangement.spacedBy(2.dp)) {
            @Composable fun name(modifier: Modifier) = Text(f.name, Step.Body, Medium, Inks.Fg, modifier, lines = 1)
            @Composable fun time() { if (!wide) Text(Format.ago(f.at), Step.Caption, ink = Inks.FgMuted, tabular = true, lines = 1) }
            // In the largest words the time stands under the name, which would leave its line.
            if (large) { name(Modifier); time() } else Row(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalAlignment = Alignment.CenterVertically) { name(Modifier.weight(1f, false)); time() }
            Text(listOfNotNull(f.requests, f.words).joinToString(" · "), Step.Caption, ink = Inks.Danger, lines = if (large) 4 else 2)
        }
        if (wide) Text(listOfNotNull(f.errors, Format.ago(f.at)).joinToString(" · "), Step.Body, ink = Inks.FgMuted, tabular = true, lines = 1)
        Chevron()
    }
}
