package build.servera.app.pages.servers

import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.key
import build.servera.app.frame.NotHere
import build.servera.app.model.LocalHome
import build.servera.core.HomePlace
import build.servera.design.Button
import build.servera.design.EmptyState
import build.servera.design.Page
import java.util.UUID

/** One server, at its own address. */
@Composable
fun ServerPage(server: UUID) {
    val home = LocalHome.current
    val route = home.route
    val servers = ServersModel.of(home)
    ServersGate(servers) { list ->
        val node = list.firstOrNull { it.id == server }
        if (node == null) NotHere({ it.copy(server = null) }) {
            Page { EmptyState("This server is not here", "It may have been removed.", action = { Button("Show Servers") { route.home(HomePlace.Servers) } }) }
        } else {
            LaunchedEffect(node.name) { route.names[server] = node.name }
            // The only one is what Servers shows: the way back leads home, not to itself.
            LaunchedEffect(list.size) { if (list.size == 1 && route.place.server == server) route.settle { it.copy(server = null) } }
            key(server) { ServerView(node, servers, servers.told(home.model.needs), pushed = true) }
        }
    }
}
