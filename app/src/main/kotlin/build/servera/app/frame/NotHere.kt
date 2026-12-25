package build.servera.app.frame

import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import build.servera.app.model.LocalHome
import build.servera.core.Place
import build.servera.design.LocalWide

/**
 * Stands where a page says that something is not there. Whoever asked for it reads that; where the app only came back
 * to it, nobody did, and the nearest place that still is shows instead. `leave` takes just that thing out of the place.
 */
@Composable
fun NotHere(leave: (Place) -> Place, content: @Composable () -> Unit) {
    val route = LocalHome.current.route
    val wide = LocalWide.current
    if (route.cameBack) LaunchedEffect(route) { if (!wide) route.quietly = true; route.settle(leave) } else content()
}
