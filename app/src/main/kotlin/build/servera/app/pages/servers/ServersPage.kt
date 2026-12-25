package build.servera.app.pages.servers

import androidx.compose.animation.animateColorAsState
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.RowScope
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import build.servera.app.frame.WhileSeen
import build.servera.app.model.LocalHome
import build.servera.core.Tone
import build.servera.core.servers.ServerMeasure
import build.servera.core.servers.ServerNode
import build.servera.core.servers.ServerStanding
import build.servera.core.servers.ServerTrouble
import build.servera.core.servers.ServersTold
import build.servera.core.servers.inOrder
import build.servera.core.servers.tone
import build.servera.design.ActionRow
import build.servera.design.Button
import build.servera.design.Chevron
import build.servera.design.Corner
import build.servera.design.Dialog
import build.servera.design.DialogSize
import build.servera.design.Dot
import build.servera.design.EmptyState
import build.servera.design.Groups
import build.servera.design.Icons
import build.servera.design.Ink
import build.servera.design.Inks
import build.servera.design.Kind
import build.servera.design.LocalWide
import build.servera.design.Medium
import build.servera.design.Motion
import build.servera.design.Page
import build.servera.design.PageError
import build.servera.design.Pane
import build.servera.design.Size
import build.servera.design.Skeleton
import build.servera.design.SkeletonRows
import build.servera.design.Step
import build.servera.design.Text
import build.servera.design.ink
import build.servera.design.largeType
import build.servera.design.onPane
import build.servera.design.pagePadding
import build.servera.design.pressRow
import kotlinx.coroutines.delay
import java.util.UUID

/** Every server of the installation. With one, it is that server's page at once. */
@Composable
fun ServersPage() {
    val home = LocalHome.current
    val servers = ServersModel.of(home)
    var adding by remember { mutableStateOf(false) }
    ServersGate(servers) { list ->
        val told = servers.told(home.model.needs)
        when (list.size) {
            0 -> Page { EmptyState("No servers yet", "Your projects run on them.", action = { Button("Add Server", Kind.Primary) { adding = true } }) }
            1 -> key(list[0].id) { ServerView(list[0], servers, told, add = { adding = true }) }
            else -> Fleet(list.inOrder(told), told) { adding = true }
        }
    }
    if (adding) Dialog({ adding = false }, DialogSize.Large) { AddServerDialog() }
}

/**
 * What a page of servers shows before there are any to show: to whom they are not shown, on their way, and when
 * they could not be read. It keeps them current while it is in view.
 */
@Composable
internal fun ServersGate(servers: ServersModel, content: @Composable (List<ServerNode>) -> Unit) {
    val home = LocalHome.current
    if (home.session.user != null && !home.session.isAdmin) {
        return Box(Modifier.fillMaxSize().padding(pagePadding()), Alignment.Center) { EmptyState("Only administrators can open this") }
    }
    WhileSeen(servers) { servers.run() }
    // How the installation is reached may be another way once Servera has moved.
    val reach = servers.home?.reach
    var was by remember { mutableStateOf(reach) }
    LaunchedEffect(reach) { if (was != null && was != reach) home.session.load(); was = reach }
    val list = servers.list
    val failure = servers.failure
    when {
        // The list of what needs someone is waited for once, so that nothing moves when it comes.
        list != null && (home.model.needs != null || home.model.needsUnanswered) -> content(list)
        list == null && failure != null -> Page { PageError(failure) { servers.load() } }
        else -> ServersShape(list?.size ?: servers.lastCount)
    }
}

/** What the last visit saw, on its way: one server's page, or as many rows. */
@Composable
private fun ServersShape(count: Int) = Page {
    if (count != 1) SkeletonRows(count.coerceIn(1, 12)) else Groups(Modifier.semantics { contentDescription = "Loading" }) {
        Skeleton(200.dp, 36.dp, Corner.Control.dp)
        Box(Modifier.fillMaxWidth().height(108.dp).onPane())
        SkeletonRows(5, marks = true)
    }
}

// The list

@Composable
private fun Fleet(list: List<ServerNode>, told: ServersTold, add: () -> Unit) {
    // Those that were waited for while the list was open, and the one that has just joined.
    val waiting = remember { HashSet<UUID>() }
    var fresh by remember { mutableStateOf<UUID?>(null) }
    LaunchedEffect(list) {
        for (node in list) if (node.joining) waiting += node.id else if (node.online && waiting.remove(node.id)) fresh = node.id
    }
    LaunchedEffect(fresh) { if (fresh != null) { delay(2000); fresh = null } }
    val wide = LocalWide.current
    Page {
        Pane {
            // Over the meters, wherever the rows have them.
            if (!largeType) Row(
                Modifier.fillMaxWidth().clearAndSetSemantics { }.heightIn(min = 36.dp).padding(start = if (wide) 20.dp else 44.dp, end = 48.dp),
                Arrangement.End, Alignment.CenterVertically,
            ) { Columns(wide, if (wide) Modifier else Modifier.weight(1f)) { Text(it.label, Step.Caption, ink = Inks.FgSubtle) } }
            for (node in list) key(node.id) { FleetRow(node, node.standing(told), remember(node, told) { node.troubles(told) }, node.id == fresh) }
            ActionRow("Add Server", Icons.Plus, onClick = add)
        }
    }
}

/** A name and three meters; a word only when it is not simply online. */
@Composable
private fun FleetRow(node: ServerNode, now: ServerStanding, found: List<ServerTrouble>, fresh: Boolean) {
    val route = LocalHome.current.route
    val wide = LocalWide.current
    // Work under way moves its dot; only trouble colours the words.
    val ink = if (!now.busy && (now.tone == Tone.Danger || now.tone == Tone.Warning)) now.tone.ink else Inks.FgMuted
    val lit by animateColorAsState(Inks.Surface2.color.copy(alpha = if (fresh) 1f else 0f), Motion.panel(), label = "fresh")
    Row(
        Modifier.fillMaxWidth().background(lit).pressRow { route.openServer(node.id) }.semantics(mergeDescendants = true) { }.heightIn(min = Size.Row).padding(horizontal = 20.dp, vertical = 10.dp),
        Arrangement.spacedBy(16.dp), Alignment.CenterVertically,
    ) {
        Dot(now.tone, busy = now.busy, label = if (now.word == null) "Online" else null)
        Column(Modifier.weight(1f), Arrangement.spacedBy(2.dp)) {
            Text(node.name, Step.Body, Medium, Inks.Fg, lines = if (wide) 1 else 2)
            now.word?.let { if (now.answers || !wide) Text(it, Step.Caption, ink = ink) }
            if (!wide && now.answers) Figures(node, found, Modifier.padding(top = 4.dp))
        }
        if (wide) { if (now.answers) Figures(node, found) else now.word?.let { Text(it, Step.Body, ink = ink) } }
        Chevron()
    }
}

/** How full a server is, three times: at the end of a row, or under its name on a phone. */
@Composable
private fun Figures(node: ServerNode, found: List<ServerTrouble>, modifier: Modifier = Modifier) {
    @Composable fun ink(measure: ServerMeasure): Ink = found.tone(measure)?.ink ?: Inks.FgMuted
    // Very large type has no room for columns: each figure says what it is of.
    if (largeType) Column(modifier, Arrangement.spacedBy(2.dp)) {
        for (measure in ServerMeasure.entries) Text("${measure.label} ${ServerMeasure.share(node.usage(measure))}", Step.Caption, ink = ink(measure), tabular = true)
    } else Columns(LocalWide.current, modifier) { measure ->
        val said = ServerMeasure.share(node.usage(measure))
        Row(Modifier.clearAndSetSemantics { contentDescription = "${measure.label} $said" }, Arrangement.spacedBy(8.dp), Alignment.CenterVertically) {
            Meter(node.usage(measure), found.tone(measure), 4.dp, Modifier.weight(1f))
            Text(said, Step.Caption, ink = ink(measure), tabular = true, lines = 1, align = TextAlign.End, modifier = Modifier.widthIn(min = 36.dp))
        }
    }
}

@Composable
private fun Columns(wide: Boolean, modifier: Modifier = Modifier, column: @Composable RowScope.(ServerMeasure) -> Unit) =
    Row(modifier, Arrangement.spacedBy(if (wide) 24.dp else 14.dp)) {
        for (measure in ServerMeasure.entries) Row(if (wide) Modifier.width(100.dp) else Modifier.weight(1f)) { column(measure) }
    }
