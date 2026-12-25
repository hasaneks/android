package build.servera.app.pages.servers

import android.content.Context
import android.content.Intent
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.text.selection.SelectionContainer
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import build.servera.app.frame.WhileSeen
import build.servera.app.model.LocalHome
import build.servera.core.Format
import build.servera.core.ServicePlace
import build.servera.core.SettingsPane
import build.servera.core.Tone
import build.servera.core.servers.DialsOut
import build.servera.core.servers.NodeNames
import build.servera.core.servers.ServerJoin
import build.servera.core.servers.ServerMoved
import build.servera.core.servers.ServerNode
import build.servera.core.servers.ServerUse
import build.servera.core.servers.entering
import build.servera.design.CodeBlock
import build.servera.design.CopyButton
import build.servera.design.DialogButton
import build.servera.design.DialogFrame
import build.servera.design.Dot
import build.servera.design.Hairline
import build.servera.design.Inks
import build.servera.design.LocalDismiss
import build.servera.design.MainButton
import build.servera.design.MenuItem
import build.servera.design.MenuSection
import build.servera.design.Pane
import build.servera.design.PaneRow
import build.servera.design.QuestionFrame
import build.servera.design.RedLine
import build.servera.design.Step
import build.servera.design.Text
import build.servera.design.breaking
import kotlinx.coroutines.delay

/** What a server's menu, or a problem on its page, opens. */
enum class ServerQuestion { Details, Move, Home, EndBuilds, Remove, Command }

/** What can be done with a server, behind ⋯. */
@Composable
fun ServerMenuItems(
    node: ServerNode,
    /** What it is there for, or could be. */
    uses: List<ServerUse>,
    /** One of them can take its services now. */
    canMove: Boolean,
    /** Servera itself can move to it. */
    canBeHome: Boolean,
    /** There is a newer Servera for it. */
    behind: Boolean, ask: (ServerQuestion) -> Unit,
    /** Offered where there is no list to add one to. */
    add: (() -> Unit)?, free: () -> Unit, use: (ServerUse) -> Unit,
) {
    val route = LocalHome.current.route
    @Composable fun command() = MenuItem("New Join Command…") { ask(ServerQuestion.Command) }
    if (!node.joining) {
        MenuSection(first = true) {
            MenuItem("Details") { ask(ServerQuestion.Details) }
            MenuItem("Free Up Space", enabled = node.online, onClick = free)
            if (behind) MenuItem("Update…") { route.openSettings(SettingsPane.Updates) }
        }
        if (uses.isNotEmpty() || canMove || !node.leads) MenuSection {
            for (it in uses) MenuItem(it.label) { use(it) }
            if (canMove) MenuItem("Move Services…") { ask(ServerQuestion.Move) }
            if (canBeHome) MenuItem("Move Servera Here…") { ask(ServerQuestion.Home) }
            if (!node.leads) command()
        }
    } else if (!node.leads) MenuSection(first = true) { command() }
    if (add != null) MenuSection { MenuItem("Add Server…", onClick = add) }
    if (!node.leads) MenuSection { MenuItem("Remove…", danger = true) { ask(ServerQuestion.Remove) } }
}

// Details

private class Fact(val name: String, val value: String, val copies: Boolean = false, val wrong: Boolean = false)

private fun facts(node: ServerNode): List<Fact> = buildList {
    val c = node.capacity
    fun add(name: String, value: String?, copies: Boolean = false, wrong: Boolean = false) { if (!value.isNullOrEmpty()) add(Fact(name, value, copies, wrong)) }
    fun together(vararg parts: String?) = parts.filter { !it.isNullOrEmpty() }.joinToString(" · ")
    add("Private address", node.meshAddress, copies = true)
    add("System", together(c?.os, c?.arch))
    c?.cpus?.let { if (it > 0) add("Size", together(Format.cores(it), c.memoryBytes?.let(Format::bytes), c.diskBytes?.let(Format::bytes))) }
    add("Servera", together(node.version, if (node.leads) "runs this dashboard" else null))
    add("Docker", c?.docker)
    add("Joined", node.createdAt?.let { Format.dateTime(it, false) })
    for (fact in c?.storage?.facts().orEmpty()) add(fact.name, fact.says, wrong = fact.wrong)
}

/** What a server is: what somebody looks up now and then, so it is not on its page. */
@Composable
fun ServerDetails(node: ServerNode) = DialogFrame(node.name) {
    remember(node) { facts(node) }.forEachIndexed { i, fact ->
        if (i > 0) Hairline()
        Row(Modifier.fillMaxWidth().heightIn(min = 44.dp).padding(vertical = if (fact.copies) 0.dp else 12.dp), Arrangement.spacedBy(24.dp), Alignment.CenterVertically) {
            Text(fact.name, Step.Body, ink = Inks.FgMuted)
            SelectionContainer(Modifier.weight(1f)) {
                Text(fact.value, Step.Body, ink = if (fact.wrong) Inks.Danger else Inks.Fg, tabular = true, align = TextAlign.End, modifier = Modifier.fillMaxWidth())
            }
            if (fact.copies) Box(Modifier.offset(x = 8.dp)) { CopyButton(fact.value, "Copy ${fact.value}") }
        }
    }
}

// Builds, move, remove

/** It is the last build server, and services are set to use one, as far as is known. */
@Composable
fun ServerEndBuilds(node: ServerNode, servers: ServersModel) {
    val dismiss = LocalDismiss.current
    // What it asked with stands until it has closed: by then the server builds no longer.
    val lost = remember { node.buildsLost(servers.list.orEmpty(), servers.contents[node.id]) }
    QuestionFrame("Stop Using ${node.name} as Build Server?", "Stop", lost, danger = false) { servers.build(node, false); dismiss() }
}

/**
 * Everything on a server moves to another one, its data with it. Off one that is away only what keeps none, and so at
 * an installation from before the data could go along.
 */
@Composable
fun ServerMove(node: ServerNode, servers: ServersModel) = if (node.online && servers.movesHome != false) ServerEmpty(node, servers) else ServerLeave(node, servers)

/** Moves what can move by itself, then names what stays: services whose data is on it. */
@Composable
private fun ServerLeave(node: ServerNode, servers: ServersModel) {
    val dismiss = LocalDismiss.current
    var moved by remember { mutableStateOf<ServerMoved?>(null) }
    val done = moved
    if (done == null) return QuestionFrame(
        "Move Services From ${node.name}?", "Move",
        "They are deployed on your other servers, and it takes no new ones. Services with a volume stay: ${if (node.online) "you move those one by one, with their data." else "their data is on it."}", danger = false,
    ) { moved = servers.moveAway(node) }
    val count = done.moved.size
    val stays = done.needsVolumeMove.isNotEmpty()
    DialogFrame(
        if (count > 0) "${Format.plural(count, "service")} ${if (count == 1) "is" else "are"} moving" else if (stays) "Nothing could move by itself" else "Nothing runs on it",
        if (!stays) "Nothing new starts here until you let it."
        else if (node.online) "These keep data here. Move them one by one: the data is copied first."
        else "These keep data here. Bring it back, or restore their latest backup on another server.",
        actions = listOf({ MainButton("Done", leaves = true) { dismiss() } }),
        content = if (!stays) null else { { Pane { Staying(node, servers, done.needsVolumeMove) } } },
    )
}

/** Each leads to where it is moved. */
@Composable
private fun Staying(node: ServerNode, servers: ServersModel, names: List<String>) {
    val route = LocalHome.current.route
    val dismiss = LocalDismiss.current
    // One name can be a service of several projects, and one service can keep several volumes.
    val once = servers.contents[node.id]?.volumes.orEmpty().filter { it.serviceId != null && it.serviceName.orEmpty() in names }.distinctBy { it.serviceId to it.environmentId }
    for (volume in once) TextRow(volume.serviceName ?: volume.name, volume.projectName, onClick = {
        dismiss()
        route.go { it.entering(volume.projectId, volume.environmentId).copy(service = volume.serviceId, servicePlace = ServicePlace.Settings, section = "scale") }
    })
    for (name in (names.toSet() - once.mapNotNull { it.serviceName }.toSet()).sorted()) PaneRow(name)
}

@Composable
fun ServerRemove(node: ServerNode, servers: ServersModel, canMove: Boolean, removed: () -> Unit) {
    val dismiss = LocalDismiss.current
    var moving by remember { mutableStateOf(false) }
    val contents = servers.contents[node.id]
    val services = contents?.services?.size ?: node.services ?: 0
    val volumes = contents?.volumes?.size ?: node.volumes ?: 0
    if (moving) return ServerMove(node, servers)
    // A name that leads to a server stops with it. What goes is known first, and what leads there was asked for.
    val looks = !node.joining && !node.leads
    if (looks) LaunchedEffect(node.id) { servers.loadNames(node.id) }
    val asked = !looks || node.id in servers.namesAsked
    val names = servers.names[node.id]
    val lost = listOfNotNull(contents?.let { node.buildsLost(servers.list.orEmpty(), it) }) + if (looks && asked) listOfNotNull(names?.warning, NodeNames.doubt(names)) else emptyList()
    if (services + volumes == 0) return QuestionFrame(
        "Remove ${node.name}?", "Remove",
        if (node.joining) "Its join command stops working." else "It leaves this Servera. ${contents?.lost ?: "To have it back, add it again."}", ready = asked && (node.joining || contents != null),
        more = if (lost.isEmpty()) null else { { for (line in lost) RedLine(line.breaking) } },
    ) { servers.remove(node) { dismiss(); removed() } }
    val holds = listOfNotNull(if (services > 0) Format.plural(services, "service") else null, if (volumes > 0) Format.plural(volumes, "volume") else null).joinToString(" and ")
    val one = services + volumes == 1
    // Data is copied off a server that answers, never off one that is away.
    val stuck = !node.online && volumes > 0
    val movable = canMove && !stuck
    val them = if (one) "it" else "them"
    val first = if (stuck) "Data is moved only while the server is online: bring it back, or delete what keeps data on it."
    else if (movable) "Move $them to another server first." else "No other server can take $them now."
    DialogFrame("${node.name} Is Still in Use", "$holds ${if (one) "is" else "are"} on it. $first", actions = listOfNotNull(
        { DialogButton(if (movable) "Cancel" else "Close", leaves = true) { dismiss() } },
        if (movable) { { MainButton("Move Services…") { moving = true } } } else null,
    ))
}

// Joining

/** A new join command replaces the one before it: asked first, then shown once. */
@Composable
fun ServerNewCommand(node: ServerNode, servers: ServersModel) {
    var join by remember { mutableStateOf<ServerJoin?>(null) }
    val known = join
    if (known != null) ServerJoinFrame(known, servers, here = true)
    else QuestionFrame(
        "New Join Command for ${node.name}?", "Show",
        if (node.joining) "The one before it stops working." else "For when it was installed anew. What runs on it now loses its connection at once.", danger = false,
    ) { join = servers.newCommand(node) }
}

/** The command that makes a machine this server, shown once; then that it has arrived. */
@Composable
fun ServerJoinFrame(
    join: ServerJoin, servers: ServersModel,
    /** It is shown over its own page: there is nothing to open. */
    here: Boolean = false,
) {
    val route = LocalHome.current.route
    val dismiss = LocalDismiss.current
    val context = LocalContext.current
    val haptics = LocalHapticFeedback.current
    val joined = servers.list?.any { it.id == join.node.id && it.online } == true
    LaunchedEffect(joined) { if (joined) haptics.performHapticFeedback(HapticFeedbackType.Confirm) }
    WhileSeen(join) { while (true) { delay(3000); servers.load() } }
    // Joined to an installation on somebody's computer, it is there for Servera to move to.
    val session = LocalHome.current.session
    LaunchedEffect(Unit) { session.load() }
    // The next question is asked once this one is gone: a sheet takes a moment to leave, and would take it along.
    var goesOn by remember { mutableStateOf(false) }
    DisposableEffect(Unit) { onDispose { if (goesOn) route.openServer(join.node.id, asking = true) } }
    val home = servers.lead?.takeIf { DialsOut.fromComputer(session.door, it) && join.node.isPublic != false && servers.movesHome != false }
    if (joined) DialogFrame("${join.node.name} Joined", home?.let { "Servera itself still runs on ${it.name}. Move it here, then your projects, and ${it.name} can be switched off." }, isDone = true, actions = listOfNotNull(
        { DialogButton(if (home != null) "Not Now" else "Close", leaves = true) { dismiss() } },
        if (home != null) { { MainButton("Move Servera Here…") { goesOn = true; dismiss() } } } else if (here) null else { { MainButton("Open") { dismiss(); route.openServer(join.node.id) } } },
    )) else DialogFrame("Run This on ${join.node.name}", actions = listOf(
        { DialogButton("Share Command") { context.share(join.joinCommand) } },
        { DialogButton("Done", leaves = true) { dismiss() } },
    )) {
        Column(verticalArrangement = Arrangement.spacedBy(16.dp)) {
            ServerCommand(join)
            Row(Modifier.semantics(mergeDescendants = true) { }, Arrangement.spacedBy(10.dp), Alignment.CenterVertically) {
                Dot(Tone.Warning, busy = true)
                Text("Waiting for it to join", Step.Body, ink = Inks.FgMuted)
            }
        }
    }
}

/** One command to copy, and what it needs; whoever shows it sees the machine arrive. */
@Composable
fun ServerCommand(join: ServerJoin) = Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
    val door = LocalHome.current.session.door
    CodeBlock(join.joinCommand, "As root, on Ubuntu 24.04 or 26.04", secret = true)
    Text(
        (if (join.node.isPublic == false) "Its router needs nothing opened. What runs on it runs while it is on."
        else if (DialsOut.from(door)) "Its firewall has to let in UDP 51820, and TCP 80 and 443."
        else "UDP 51820 has to be open to your other servers, and TCP 80 and 443 to the internet.") + " The command is shown only now.",
        Step.Caption, ink = Inks.FgMuted,
    )
}

/** Hands words to another app. */
internal fun Context.share(text: String) =
    startActivity(Intent.createChooser(Intent(Intent.ACTION_SEND).setType("text/plain").putExtra(Intent.EXTRA_TEXT, text), null))
