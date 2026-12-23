package build.servera.app.pages.terminal

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.ime
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.SideEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.min
import build.servera.app.model.LocalHome
import build.servera.app.model.ProjectModel
import build.servera.app.model.client
import build.servera.app.pages.service.OwnFoot
import build.servera.app.pages.service.actions
import build.servera.app.pages.service.perform
import build.servera.core.APIClient
import build.servera.core.CanvasService
import build.servera.core.NodeSummary
import build.servera.core.attempt
import build.servera.core.service.ServiceAction
import build.servera.core.terminal.TermEnd
import build.servera.core.terminal.TermMode
import build.servera.core.terminal.TermState
import build.servera.design.EmptyState
import build.servera.design.Ground
import build.servera.design.Icon
import build.servera.design.IconButton
import build.servera.design.Icons
import build.servera.design.Inks
import build.servera.design.Kind
import build.servera.design.LocalPageInsets
import build.servera.design.LocalTight
import build.servera.design.LocalWide
import build.servera.design.Medium
import build.servera.design.MenuButton
import build.servera.design.MenuItem
import build.servera.design.On
import build.servera.design.Scale
import build.servera.design.Segmented
import build.servera.design.Semibold
import build.servera.design.Size
import build.servera.design.Step
import build.servera.design.Text
import build.servera.design.WorkButton
import build.servera.design.glass
import java.util.UUID

/** A shell in the service's running container, or a database's own client: only the terminal, as large as the window. */
@Composable
fun TerminalPage(project: ProjectModel, item: CanvasService) {
    val home = LocalHome.current
    val wide = LocalWide.current
    val context = LocalContext.current
    // Leaving the project closes them (frame/Frames.kt).
    val sessions = home.keep("terminals") { TermSessions() }
    /** A database's own client, by the name it is typed with. */
    val client = if (item.service.kind != "database") null else when (item.service.template) {
        "postgres" -> "psql"
        "mysql" -> "mysql"
        "mariadb" -> "mariadb"
        "valkey" -> "valkey-cli"
        "redis" -> "redis-cli"
        "mongo" -> "mongosh"
        else -> "Client"
    }
    val running = item.deployment?.takeIf { item.condition.now in setOf("online", "down", "unknown") }
    val mode = sessions.modes[item.id] ?: if (client == null) TermMode.Shell else TermMode.Db
    val count = item.replicas.orEmpty().size
    // A replica that went away when the service scaled down: back to the first one.
    val replica = sessions.replicas[item.id]?.takeIf { it < maxOf(count, 1) } ?: 0
    val may = home.session.deploys(project)
    val deployment = running?.id ?: sessions.opened(item.id)?.deployment
    val environment = project.environmentID
    val opens = may && deployment != null
    val insets = LocalPageInsets.current
    // The bar has the way back there already, and stands over this corner.
    val tight = LocalTight.current
    val typing = WindowInsets.ime.getBottom(LocalDensity.current) > 0
    OwnFoot(true)

    @Composable fun choices() {
        if (client != null) Segmented("What to open", mode, listOf(TermMode.Db to client, TermMode.Shell to "Shell")) { sessions.modes[item.id] = it }
        if (count > 1) TerminalReplicas(item, project.client, replica) { sessions.replicas[item.id] = it }
    }
    Column(Modifier.fillMaxSize().background(Inks.Bg.color).padding(top = insets.calculateTopPadding(), bottom = if (typing) 0.dp else insets.calculateBottomPadding()).imePadding()) {
        if (wide) Row(Modifier.fillMaxWidth().padding(start = if (tight) 60.dp else 14.dp, end = 24.dp, top = 12.dp, bottom = 12.dp).heightIn(min = Size.Button), Arrangement.spacedBy(6.dp), Alignment.CenterVertically) {
            if (!tight) IconButton(Icons.ChevronLeft, "Back") { home.route.farther() }
            Text("Terminal", Step.Subtitle, Semibold, Inks.Fg, Modifier.weight(1f), header = true)
            if (opens) choices()
        } else if (opens && (client != null || count > 1)) Row(Modifier.padding(horizontal = 16.dp, vertical = 8.dp), Arrangement.spacedBy(12.dp), Alignment.CenterVertically) { choices() }
        Box(Modifier.weight(1f).fillMaxWidth(), Alignment.Center) {
            if (!may) EmptyState("Viewers cannot open this")
            else if (environment != null && deployment != null) {
                val key = TermSession.Key(item.id, environment, mode, replica)
                TerminalStage(remember(sessions, key) { sessions.session(project.client, key, deployment, context) }, item.service.name, running?.id)
            } else TerminalOff(project, item)
        }
    }
}

/** `running`: the deployment that runs now. */
@Composable
private fun TerminalStage(session: TermSession, name: String, running: UUID?) {
    val wide = LocalWide.current
    val haptics = LocalHapticFeedback.current
    val end = session.end
    val again = { val over = (session.state as? TermState.Over)?.end; if (running != null && over != null && !over.isFinal) session.restart(running) }
    SideEffect { session.again = again }
    LaunchedEffect(end) { if (end != null) haptics.performHapticFeedback(HapticFeedbackType.Reject) }
    val left = if (wide) 60.dp else 16.dp
    Box(Modifier.fillMaxSize()) {
        TerminalScreen(session, Modifier.fillMaxSize().padding(bottom = if (end == null) 0.dp else 72.dp), PaddingValues(start = left, end = if (wide) 12.dp else 8.dp, bottom = 12.dp))
        if (!session.printed && end == null) Text("Connecting…", Step.Caption, ink = Inks.FgMuted, mono = true, modifier = Modifier.padding(start = left).background(Inks.Bg.color).padding(bottom = 6.dp))
        if (end != null) TerminalOver(session, end, name, running, again, Modifier.align(Alignment.BottomCenter))
    }
}

/** Why it is over, and the way to start again. With nothing on the screen it stands in the middle. */
@Composable
private fun TerminalOver(session: TermSession, end: TermEnd, name: String, running: UUID?, again: () -> Unit, modifier: Modifier) {
    val line = end.line(name, running != null, running != null && running != session.deployment)
    val starts = running != null && !end.isFinal
    @Composable fun reconnect(scale: Scale) = WorkButton("Reconnect", Kind.Primary, scale, goesOn = session.state == TermState.Connecting, modifier = Modifier.testTag("terminal-reconnect")) { again() }
    if (!session.printed || end.isFinal) Box(Modifier.fillMaxSize().background(Inks.Bg.color), Alignment.Center) { EmptyState(line, action = if (starts) { { reconnect(Scale.Regular) } } else null) }
    else On(Ground.Over) {
        Row(
            modifier.padding(horizontal = 16.dp).padding(bottom = if (LocalWide.current) 24.dp else 12.dp).glass(CircleShape).heightIn(min = 48.dp).padding(start = 20.dp, end = if (starts) 6.dp else 20.dp).testTag("terminal-over")
                .semantics { liveRegion = LiveRegionMode.Polite },
            Arrangement.spacedBy(12.dp), Alignment.CenterVertically,
        ) {
            Text(line, Step.Body, Medium, Inks.Fg, Modifier.weight(1f, fill = false).padding(vertical = 6.dp), lines = 2)
            if (starts) reconnect(Scale.Small)
        }
    }
}

/** Which replica, with its server where they are on several. */
@Composable
private fun TerminalReplicas(item: CanvasService, client: APIClient, chosen: Int, choose: (Int) -> Unit) {
    val servers = item.deployment?.replicaNodes.orEmpty()
    val spread = servers.toSet().size > 1
    var nodes by remember { mutableStateOf(emptyList<NodeSummary>()) }
    LaunchedEffect(spread) { if (spread) nodes = attempt { client.get<List<NodeSummary>>("/nodes") }.orEmpty() }
    MenuButton("Replica ${chosen + 1}", menu = {
        for (i in item.replicas.orEmpty().indices) {
            val server = if (spread) servers.getOrNull(i)?.let { id -> nodes.firstOrNull { it.id == id }?.name } else null
            MenuItem("Replica ${i + 1}" + server?.let { " on $it" }.orEmpty(), checked = i == chosen) { choose(i) }
        }
    }) {
        Row(Modifier.heightIn(min = Size.Button).background(Inks.Surface2.color, CircleShape).padding(horizontal = 16.dp), Arrangement.spacedBy(6.dp), Alignment.CenterVertically) {
            Text("Replica ${chosen + 1}", Step.Body, Medium, Inks.Fg)
            Icon(Icons.ChevronDown, 14.dp, Inks.FgMuted)
        }
    }
}

/** No container runs: why, and the way to start one. The terminal opens once it runs. */
@Composable
private fun TerminalOff(project: ProjectModel, item: CanvasService) {
    val home = LocalHome.current
    val name = item.service.name
    val busy = item.next != null || item.deployment?.inProgress == true
    when (item.condition.now) {
        "idle" -> EmptyState("$name is idle", "A request starts it.")
        "scheduled" -> EmptyState("$name runs only at its times")
        else -> {
            val start = LocalHome.current.actions(project, item).firstOrNull { it in setOf(ServiceAction.Wake, ServiceAction.Deploy, ServiceAction.Redeploy, ServiceAction.Start) }
            EmptyState(if (item.condition.now == "asleep") "$name is asleep" else "$name is not running${if (busy) " yet" else ""}", action = if (start == null) null else { {
                WorkButton(start.label(item), Kind.Primary) { project.perform(start, item, home.route, home.toasts) }
            } })
        }
    }
}
