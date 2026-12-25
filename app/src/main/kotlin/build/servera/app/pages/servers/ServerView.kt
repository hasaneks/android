package build.servera.app.pages.servers

import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.animateContentSize
import androidx.compose.animation.expandVertically
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.shrinkVertically
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.IntrinsicSize
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.onClick
import androidx.compose.ui.semantics.role
import androidx.compose.ui.semantics.selected
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.stateDescription
import androidx.compose.ui.unit.dp
import build.servera.app.frame.WhileSeen
import build.servera.app.model.LocalHome
import build.servera.core.Format
import build.servera.core.HomePlace
import build.servera.core.Place
import build.servera.core.SettingsPane
import build.servera.core.Tone
import build.servera.core.servers.ServerContents
import build.servera.core.servers.ServerJoin
import build.servera.core.servers.ServerMeasure
import build.servera.core.servers.ServerNode
import build.servera.core.servers.ServerStanding
import build.servera.core.servers.ServerTaker
import build.servera.core.servers.ServerTrouble
import build.servera.core.servers.ServerUse
import build.servera.core.servers.ServersTold
import build.servera.core.servers.canBeHome
import build.servera.core.servers.emptied
import build.servera.core.servers.tone
import build.servera.core.service.stopwatch
import build.servera.design.ActionRow
import build.servera.design.Button
import build.servera.design.Clipboard
import build.servera.design.Dialog
import build.servera.design.DialogSize
import build.servera.design.Dot
import build.servera.design.EmptyRow
import build.servera.design.Groups
import build.servera.design.Icon
import build.servera.design.IconButton
import build.servera.design.Icons
import build.servera.design.Inks
import build.servera.design.Kind
import build.servera.design.LocalWide
import build.servera.design.MenuButton
import build.servera.design.Motion
import build.servera.design.Page
import build.servera.design.Pane
import build.servera.design.PaneColumn
import build.servera.design.PaneRow
import build.servera.design.Scale
import build.servera.design.Semibold
import build.servera.design.ServiceIcon
import build.servera.design.Size
import build.servera.design.SkeletonRows
import build.servera.design.Step
import build.servera.design.Text
import build.servera.design.WorkButton
import build.servera.design.ink
import build.servera.design.largeType
import build.servera.design.pressRow
import build.servera.design.type
import java.time.Instant
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch

/**
 * A server: its name and address, how full it is, and what runs on it. Choosing a meter shows how it went, and
 * who takes it.
 */
@Composable
fun ServerView(
    node: ServerNode, servers: ServersModel, told: ServersTold,
    /** It was opened from the list, so on a phone the bar has its name. */
    pushed: Boolean = false,
    /**
     * Asks for another server, where this is the only one. The page asks, not this view: with two servers it is a
     * list, and the command to join with, shown once, must stay.
     */
    add: (() -> Unit)? = null,
) {
    val home = LocalHome.current
    val wide = LocalWide.current
    // The meter whose day is open, and what the list under it is sorted by: until one is chosen it follows the trouble.
    var chosen by remember { mutableStateOf<ServerMeasure?>(null) }
    var by by remember { mutableStateOf<ServerMeasure?>(null) }
    var asking by remember { mutableStateOf<ServerQuestion?>(null) }
    var freeing by remember { mutableStateOf(false) }
    // What it just freed, said for a moment.
    var freed by remember { mutableStateOf<Double?>(null) }
    val others = servers.list.orEmpty().filter { it.id != node.id }
    val canMove = others.any { it.takesWork }
    val now = node.standing(told)

    fun free() {
        if (freeing) return
        // The answer stands with what takes the disk.
        if (chosen != null) chosen = ServerMeasure.Disk
        by = ServerMeasure.Disk
        freeing = true
        // Not the page's own work: who leaves meanwhile does not stop half of it.
        home.saving.launch {
            try { freed = servers.freeSpace(node) } catch (e: CancellationException) { throw e } catch (e: Exception) { home.toasts.fail(e) }
            freeing = false
            if (freed != null) { delay(8000); freed = null }
        }
    }

    fun use(use: ServerUse) {
        if (use == ServerUse.EndBuilds(asks = true)) { asking = ServerQuestion.EndBuilds; return }
        home.saving.launch {
            try {
                when (use) { ServerUse.Open -> servers.take(node, true); ServerUse.Close -> servers.take(node, false); ServerUse.Build -> servers.build(node, true); is ServerUse.EndBuilds -> servers.build(node, false) }
            } catch (e: CancellationException) { throw e } catch (e: Exception) { home.toasts.fail(e) }
        }
    }

    if (!node.joining) WhileSeen(node.id) { while (true) { servers.loadContents(node.id); delay(if (servers.contents[node.id]?.emptying?.runs == true) 4000 else 10_000) } }

    // The move of Servera itself that was seen under way here.
    var saw by remember { mutableStateOf<String?>(null) }
    val move = servers.home?.move
    LaunchedEffect(move) { if (move?.runs == true) saw = move.attempt }
    // Part of the address, so that the dialog a server joins with can lead to it.
    val route = home.route
    LaunchedEffect(route.place.section) {
        if (route.place.section != Place.MOVE_HOME || route.place.server != node.id) return@LaunchedEffect
        route.settle { it.copy(section = null) }
        if (!node.joining) asking = ServerQuestion.Home
    }
    // The names that lead to it are looked up one by one, so they are asked for only where they are shown.
    val emptied = node.emptied(servers.contents[node.id])
    val showsNames = servers.home?.wasOn(node.id) == true || emptied != null
    if (showsNames) WhileSeen(node.id to "names") { while (true) { servers.loadNames(node.id); delay(30_000) } }

    Page {
        Groups {
            Head(node, now, wide || !pushed, if (wide && pushed && others.isNotEmpty()) { { home.route.farther() } } else null) {
                ServerMenuItems(
                    node, node.uses(others.isNotEmpty(), node.buildsLost(others, servers.contents[node.id])), canMove, node.canBeHome(servers.home), servers.behind(node), ask = { asking = it }, add = add?.takeIf { others.isEmpty() }, free = ::free,
                    use = ::use,
                )
            }
            if (node.joining) Joining(node, servers) else {
                val wrong = if (node.online) remember(node, told) { node.troubles(told) } else emptyList()
                val ofDisk = wrong.any { it.ofDisk }
                val contents = servers.contents[node.id]
                val away = !node.online && !now.busy
                // Data is all there is to show of one that is away when nothing else is on it, or when Servera itself
                // was restarted since and only its volumes are known.
                val onlyData = away && contents != null && contents.services.isEmpty() && contents.volumes.isNotEmpty()
                servers.home?.let { HomeMoveRows(node, it, servers, saw) { asking = ServerQuestion.Home } }
                contents?.emptying?.let { EmptyingRows(node, it, contents.volumes, servers) }
                if (emptied != null) EmptiedRow(node, emptied, servers.names[node.id], servers.home) { asking = ServerQuestion.Remove }
                Wrong(node, servers.list.orEmpty(), now, contents, wrong, wide || !pushed, canMove, emptied != null || contents?.emptying?.runs == true, freeing, ::free, { asking = ServerQuestion.Move }) { servers.take(node, true) }
                if (!away) Meters(node, servers, now.answers, wrong, chosen) { chosen = it; by = it }
                if (!away && node.builds && contents != null) Building(contents)
                Takers(
                    node, contents, servers.contentsFailure[node.id], away, by ?: if (ofDisk || onlyData) ServerMeasure.Disk else ServerMeasure.Memory,
                    freeing, freed, if (ofDisk || !node.online) null else ::free,
                ) { servers.loadContents(node.id) }
                servers.home?.let { FormerHome(node, it, servers, emptied != null) }
            }
        }
    }
    Dialog(asking, { asking = null }, if (asking == ServerQuestion.Command) DialogSize.Large else DialogSize.Medium) {
        when (it) {
            ServerQuestion.Details -> ServerDetails(node)
            ServerQuestion.Move -> ServerMove(node, servers)
            ServerQuestion.Home -> MoveHomeQuestion(node, servers)
            ServerQuestion.EndBuilds -> ServerEndBuilds(node, servers)
            ServerQuestion.Remove -> ServerRemove(node, servers, canMove) { home.route.home(HomePlace.Servers) }
            ServerQuestion.Command -> ServerNewCommand(node, servers)
        }
    }
}

// Its name

@Composable
private fun Head(node: ServerNode, now: ServerStanding, named: Boolean, back: (() -> Unit)?, menu: @Composable () -> Unit) {
    // What stands beside its name is in the middle of its first line.
    val line = with(LocalDensity.current) { type(Step.Heading).lineHeight.toDp() }
    Row(Modifier.fillMaxWidth(), Arrangement.spacedBy(14.dp)) {
        if (back != null) Box(Modifier.height(line).offset(x = (-10).dp), Alignment.Center) { IconButton(Icons.ChevronLeft, "All Servers", onClick = back) }
        Box(Modifier.height(line), Alignment.Center) { Dot(now.tone, busy = now.busy, size = 12.dp, label = now.word ?: "Online") }
        // Beside the name where there is room, else under it.
        FlowRow(Modifier.weight(1f), Arrangement.spacedBy(12.dp), Arrangement.spacedBy(2.dp), itemVerticalAlignment = Alignment.CenterVertically) {
            // The bar of a phone has the name of a page that was opened; the page then says how it is.
            Text(if (named) node.name else if (now.answers && !now.busy) "Online" else now.word ?: "Online", Step.Heading, Semibold, Inks.Fg, header = true)
            val address = node.publicAddress
            val place = node.whereabouts
            val word = now.word
            if (now.busy && word != null) { if (named) Text(word, Step.Lead, ink = Inks.FgMuted) }
            else if (address != null) CopiedText(address)
            else if (place != null) Text(place, Step.Lead, ink = Inks.FgMuted)
        }
        Box(Modifier.height(line), Alignment.Center) {
            MenuButton("More for ${node.name}", menu = { menu() }) {
                Box(Modifier.size(Size.Button).background(Inks.Surface2.color, CircleShape), Alignment.Center) { Icon(Icons.Ellipsis, ink = Inks.Fg) }
            }
        }
    }
}

/** Words that are copied when they are pressed, and say so. */
@Composable
private fun CopiedText(text: String) {
    val context = LocalContext.current
    val haptics = LocalHapticFeedback.current
    var copies by remember { mutableIntStateOf(0) }
    var said by remember { mutableStateOf(false) }
    LaunchedEffect(copies) { if (copies > 0) { said = true; delay(1600); said = false } }
    Text(
        if (said) "Copied" else text, Step.Lead, ink = Inks.FgMuted, tabular = true, lines = 1,
        modifier = Modifier.clickable(null, null, role = Role.Button) { Clipboard.copy(context, text); copies++; haptics.performHapticFeedback(HapticFeedbackType.Confirm) }
            .semantics { contentDescription = if (said) "Copied" else "Copy $text" },
    )
}

// What is wrong

/** What is wrong, worst first, each with the button that mends it. Most servers have none of it. */
@Composable
private fun Wrong(
    node: ServerNode, servers: List<ServerNode>, now: ServerStanding, contents: ServerContents?, found: List<ServerTrouble>,
    /** The page's head says its name, so how it is stands here. */
    named: Boolean,
    /** There is a server that can take its services. */
    canMove: Boolean,
    /** It is being emptied, or was: that it takes no new services goes without saying. */
    leaving: Boolean, freeing: Boolean, free: () -> Unit, move: () -> Unit, take: suspend () -> Unit,
) {
    val route = LocalHome.current.route
    val away = !node.online && !now.busy
    val paused = node.online && !node.schedulable && !node.builds && !leaving
    val meanwhile = node.meanwhile(contents, canMove, servers)
    // What can move leaves a server with a public address by itself.
    val waits = canMove && node.behindRouter && contents?.services?.isNotEmpty() == true
    if (!(away && (named || meanwhile != null) || paused || found.isNotEmpty())) return
    val elsewhere: @Composable () -> Unit = { Button("Move Services…", scale = Scale.Small, onClick = move) }
    Pane {
        // Without its name its dot stands elsewhere already.
        if (away && named) PaneRow(now.word ?: "Offline", meanwhile, whole = true, lead = { Dot(Tone.Danger) }, trail = elsewhere.takeIf { waits })
        else if (away) PaneRow(meanwhile ?: "Offline", whole = true, trail = elsewhere.takeIf { waits })
        for (trouble in found) key(trouble.title, trouble.detail) {
            PaneRow(trouble.title, trouble.detail, whole = true, lead = { Dot(trouble.tone) }, trail = when (trouble.kind) {
                ServerTrouble.Kind.Disk, ServerTrouble.Kind.DiskSoon -> { { FreeButton(node, freeing, free) } }
                ServerTrouble.Kind.Version -> { { Button("Update…", scale = Scale.Small) { route.openSettings(SettingsPane.Updates) } } }
                ServerTrouble.Kind.FailingDisk, ServerTrouble.Kind.Raid -> elsewhere.takeIf { canMove }
                ServerTrouble.Kind.Mesh, ServerTrouble.Kind.Memory, ServerTrouble.Kind.Builds -> null
            })
        }
        if (paused) PaneRow("Takes no new services", whole = true, lead = { Dot(Tone.Neutral) }, trail = { WorkButton("Take New Services", scale = Scale.Small, action = take) })
    }
}

@Composable
private fun FreeButton(node: ServerNode, working: Boolean, free: () -> Unit) = WorkButton("Free Up Space", scale = Scale.Small, goesOn = working, enabled = node.online) { free() }

// How full it is

/** The three meters; the one that is chosen opens its last day under them. */
@Composable
private fun Meters(node: ServerNode, servers: ServersModel, answers: Boolean, found: List<ServerTrouble>, chosen: ServerMeasure?, choose: (ServerMeasure?) -> Unit) {
    // What was open stays while it closes.
    var last by remember { mutableStateOf(ServerMeasure.Memory) }
    if (chosen != null) last = chosen
    PaneColumn(Modifier.fillMaxWidth().semantics { contentDescription = "Usage" }) {
        if (largeType) ServerMeasure.entries.forEachIndexed { i, measure ->
            if (i > 0) Box(Modifier.fillMaxWidth().height(1.dp).background(Inks.Border.color))
            MeterCell(node, measure, answers, found, chosen, Modifier.fillMaxWidth(), choose)
        } else Row(Modifier.height(IntrinsicSize.Min)) {
            ServerMeasure.entries.forEachIndexed { i, measure ->
                if (i > 0) Box(Modifier.width(1.dp).fillMaxHeight().background(Inks.Border.color))
                MeterCell(node, measure, answers, found, chosen, Modifier.weight(1f), choose)
            }
        }
        AnimatedVisibility(chosen != null, enter = fadeIn(Motion.panel()) + expandVertically(Motion.panel()), exit = fadeOut(Motion.leave()) + shrinkVertically(Motion.panel())) {
            ServerDay(node, servers.calls, last, answers)
        }
    }
}

@Composable
private fun MeterCell(node: ServerNode, measure: ServerMeasure, answers: Boolean, found: List<ServerTrouble>, chosen: ServerMeasure?, modifier: Modifier, choose: (ServerMeasure?) -> Unit) {
    val value = if (answers) node.usage(measure) else null
    val tone = found.tone(measure)
    val press = { choose(if (chosen == measure) null else measure) }
    Column(
        modifier.pressRow(onClick = press).clearAndSetSemantics {
            contentDescription = measure.label
            stateDescription = ServerMeasure.share(value)
            role = Role.Button
            selected = chosen == measure
            onClick { press(); true }
        }.alpha(if (chosen == null || chosen == measure) 1f else 0.5f).padding(start = 20.dp, end = 20.dp, top = 16.dp, bottom = 20.dp),
    ) {
        Text(measure.label, Step.Caption, ink = Inks.FgMuted, lines = 1)
        Text(ServerMeasure.share(value), Step.Heading, Semibold, tone?.ink ?: Inks.Fg, tabular = true, lines = 1)
        Meter(value, tone, 6.dp, Modifier.padding(top = 12.dp))
    }
}

// What it builds

/** What it builds now for the others, each leading to its deployment. */
@Composable
private fun Building(contents: ServerContents) {
    val route = LocalHome.current.route
    val building = contents.building.orEmpty()
    val now by produceState(Instant.now(), building.isEmpty()) { while (building.isNotEmpty()) { value = Instant.now(); delay(1000) } }
    Pane("Building") {
        for (it in building) key(it.deploymentId) {
            // Two builds of one service differ only in where it belongs: that stands on a line of its own.
            TextRow(it.serviceName, note = it.of, value = stopwatch(it.startedAt, now), onClick = { route.go(it::open) }, lead = {
                ServiceIcon(it.serviceKind, it.serviceTemplate, it.serviceIcon, it.sourceType, it.repo, it.image, 24.dp)
            })
        }
        if (building.isEmpty()) EmptyRow(contents.buildsNothing)
    }
}

// What runs on it

private const val FEW = 10

/** What takes the measure, the largest first, each leading to its service. */
@Composable
private fun Takers(
    node: ServerNode, contents: ServerContents?, failure: String?,
    /** It does not answer, and is not just restarting. */
    away: Boolean, measure: ServerMeasure, freeing: Boolean, freed: Double?,
    /** Offered here while it answers, unless a problem above offers it already. */
    free: (() -> Unit)?, retry: suspend () -> Unit,
) {
    val route = LocalHome.current.route
    var all by remember { mutableStateOf(false) }
    if (contents == null) {
        if (failure != null) Pane { PaneRow("What runs here", failure, Tone.Danger) { WorkButton("Try Again", scale = Scale.Small, action = retry) } }
        else {
            // As many as there will be, where they will be.
            val count = if (measure == ServerMeasure.Disk) (node.volumes ?: 0) + 1 else node.services ?: 0
            Box(Modifier.padding(top = if (count > 0) 42.dp else 0.dp)) { SkeletonRows(count.coerceIn(1, FEW), marks = count > 0) }
        }
        return
    }
    val list = remember(node, contents, measure) { if (contents.reported || measure == ServerMeasure.Disk) ServerTaker.of(node, contents, measure) else emptyList() }
    // Said above: nothing waits for it, or it is there to build.
    if (list.isEmpty() && contents.reported && (away || node.builds)) return
    val (rest, named) = list.partition { it.what == ServerTaker.What.Rest }
    // Old images are what goes first: the button stands with them, or with the rest where they are not told apart. It is always in view.
    val frees = if (measure != ServerMeasure.Disk) null else if (list.any { it.id == ServerTaker.IMAGES }) ServerTaker.IMAGES else "rest"
    val shown = if (all || named.size <= FEW + 1) named else named.filterIndexed { i, taker -> i < FEW || taker.id == frees }
    @Composable fun freeable(taker: ServerTaker) {
        val said = freed?.let { if (it > 0) "${Format.bytes(it)} freed" else "Nothing to free" } ?: taker.figure
        TextRow(taker.name, value = said, inLine = true, lead = { Mark(taker) }, trail = if (free == null) null else { { FreeButton(node, freeing, free) } })
    }
    Pane(if (list.isEmpty() || !node.online && measure != ServerMeasure.Disk) null else measure.label, Modifier.animateContentSize(Motion.panel())) {
        for (taker in shown) key(taker.id) {
            if (taker.id == frees) freeable(taker) else TextRow(taker.name, taker.of, taker.trouble?.first, taker.trouble?.second, taker.figure, inLine = true, onClick = taker.open?.let { open -> { route.go(open) } }, lead = { Mark(taker) })
        }
        if (shown.size < named.size) ActionRow("Show ${named.size - shown.size} More", Icons.ChevronDown) { all = true }
        for (taker in rest) if (taker.id == frees) freeable(taker) else TextRow(taker.name, value = taker.figure, inLine = true, lead = { Mark(taker) })
        if (list.isEmpty()) EmptyRow(if (contents.reported) "Nothing runs here" else "What runs here shows ${if (node.online) "in a moment" else "once it is back"}")
    }
}

@Composable
private fun Mark(taker: ServerTaker) {
    val s = taker.look
    if (s != null) ServiceIcon(s.kind, s.template, s.icon, s.sourceType, s.repo, s.image, 24.dp)
    else Box(Modifier.size(24.dp), Alignment.Center) {
        Icon(when (taker.what) { ServerTaker.What.Work -> Icons.Hammer; ServerTaker.What.Container -> Icons.Box; ServerTaker.What.Kept -> Icons.Package; ServerTaker.What.Rest -> Icons.Layers; else -> Icons.HardDrive }, ink = Inks.FgMuted)
    }
}

// One that has not joined

/** Its command was shown once, when it was added: a new one takes its place. */
@Composable
private fun Joining(node: ServerNode, servers: ServersModel) {
    var join by remember { mutableStateOf<ServerJoin?>(null) }
    val known = join
    if (known != null) ServerCommand(known)
    else Pane { EmptyRow("Its join command was shown once") { WorkButton("New Join Command", Kind.Primary, Scale.Small) { join = servers.newCommand(node) } } }
}
