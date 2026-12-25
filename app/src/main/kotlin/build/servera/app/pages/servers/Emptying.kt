package build.servera.app.pages.servers

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.unit.dp
import build.servera.app.model.LocalHome
import build.servera.core.ServicePlace
import build.servera.core.Tone
import build.servera.core.servers.NodeNames
import build.servera.core.servers.ServerContents
import build.servera.core.servers.ServerEmptying
import build.servera.core.servers.ServerNode
import build.servera.core.servers.SystemHome
import build.servera.core.servers.canGo
import build.servera.core.servers.entering
import build.servera.design.Button
import build.servera.design.Choice
import build.servera.design.Dot
import build.servera.design.LocalDismiss
import build.servera.design.Pane
import build.servera.design.PaneRow
import build.servera.design.QuestionFrame
import build.servera.design.Scale
import build.servera.design.WorkButton
import java.util.UUID

// Everything on a server moves to another one, its data with it (web/src/features/nodes/Emptying.tsx).

/** Where everything on a server goes, asked only when there is a choice. */
@Composable
fun ServerEmpty(node: ServerNode, servers: ServersModel) {
    val dismiss = LocalDismiss.current
    var chosen by remember { mutableStateOf<UUID?>(null) }
    // The one Servera runs on first: it is the one that stays.
    val takers = servers.list.orEmpty().filter { it.id != node.id && it.takesWork }.sortedBy { !it.leads }
    // One that was chosen and went away is waited for: another never takes its place unasked.
    val to = if (chosen == null) takers.firstOrNull() else takers.firstOrNull { it.id == chosen }
    QuestionFrame(
        if (takers.size == 1 && to != null) "Move Everything to ${to.name}?" else "Move Everything From ${node.name}?", "Move",
        "Services with data go one after the other, and each is away while its data is copied. Nothing new starts here.", danger = false, ready = to != null,
        more = if (takers.isEmpty() || takers.size == 1 && to != null) null else { {
            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) { for (server in takers) Choice(server.name, server.id == to?.id, badge = server.publicAddress) { chosen = server.id } }
        } },
    ) {
        // One of before moves only what keeps no data: that is another question, asked in its place.
        if (to != null && servers.empty(node, to)) dismiss()
    }
}

/** How far the move of everything is, and what could not move, each with why. */
@Composable
fun EmptyingRows(node: ServerNode, emptying: ServerEmptying, volumes: List<ServerContents.Volume>, servers: ServersModel) {
    val route = LocalHome.current.route
    val stayed = emptying.stayed(volumes)
    if (!emptying.runs && stayed.isEmpty()) return
    Pane {
        if (emptying.runs) PaneRow(emptying.title, emptying.detail?.ifEmpty { null }, whole = true, lead = { Dot(Tone.Warning, busy = true) }) {
            WorkButton("Stop", scale = Scale.Small) { servers.stopEmptying(node) }
        }
        for ((left, volume) in stayed) PaneRow("${left.name} stayed", left.why, whole = true, lead = { Dot(Tone.Warning) }, onClick = {
            route.go { it.entering(volume.projectId, volume.environmentId).copy(service = left.serviceId, servicePlace = ServicePlace.Settings, section = "scale") }
        })
    }
}

/** Everything on it was moved away. It can go once nothing leads there any more. */
@Composable
fun EmptiedRow(
    node: ServerNode, emptying: ServerEmptying,
    /** Null until they are known. */
    names: NodeNames?, home: SystemHome?, remove: () -> Unit,
) = Pane {
    PaneRow("Everything moved to ${emptying.toName}", names?.still, whole = true, lead = { Dot(Tone.Success) }, trail = if (!node.canGo(names, home)) null else {
        { Button("Remove ${node.name}…", scale = Scale.Small, onClick = remove) }
    })
}
