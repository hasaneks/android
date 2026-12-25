package build.servera.app.pages.settings.extensions

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.width
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import build.servera.app.frame.WhileSeen
import build.servera.app.model.LocalHome
import build.servera.app.pages.settings.ReadsAgain
import build.servera.app.pages.settings.dashboard
import build.servera.app.pages.settings.rememberOpener
import build.servera.core.Tone
import build.servera.core.Unread
import build.servera.core.extensions.InstalledExtension
import build.servera.core.extensions.extensions
import build.servera.design.ActionRow
import build.servera.design.Chevron
import build.servera.design.Dot
import build.servera.design.EmptyRow
import build.servera.design.EmptyState
import build.servera.design.Icons
import build.servera.design.Inks
import build.servera.design.Icon
import build.servera.design.Loaded
import build.servera.design.Pane
import build.servera.design.PaneRow
import build.servera.design.SkeletonRows
import kotlinx.coroutines.CancellationException

/** What was read of them, so that the way back does not wait for it. */
private class Known {
    var list by mutableStateOf<List<InstalledExtension>?>(null)
    var failure by mutableStateOf<String?>(null)
}

/** The extensions of the installation (the server's ADR 0129). Installing, updating and removing one is the dashboard's. */
@Composable
fun ExtensionsPane() {
    val home = LocalHome.current
    if (home.session.knowsExtensions == false) return EmptyState("Extensions need a newer Servera", "Update this installation in Settings, Updates.")
    val open = rememberOpener()
    val known = home.keep("extensions") { Known() }
    suspend fun load() {
        try {
            val now = home.client.extensions()
            known.list = now
            now.forEach(home.route::names)
            known.failure = null
        } catch (e: CancellationException) { throw e } catch (e: Exception) { known.failure = Unread.why(e) }
    }
    WhileSeen(home) { while (true) { load(); home.live.wait(15) } }
    ReadsAgain { load() }
    Loaded(known.list, known.failure, ::load, waiting = { SkeletonRows(3, marks = true) }) { list ->
        Pane {
            for (ext in list) key(ext.id) {
                val fine = ext.tone == Tone.Success
                // What is not right is said in place of what it does.
                PaneRow(
                    ext.name, note = if (fine) ext.about.ifEmpty { null } else ext.label, value = if (fine) ext.label else null, chevron = ext.standing.reviewed,
                    lead = { Mark { Dot(ext.tone, ext.busy) } }, onClick = { home.route.openExtension(ext.id) },
                    trail = if (ext.standing.reviewed) null else ({ Row(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalAlignment = Alignment.CenterVertically) { StandingMark(false, 18.dp, says = true); Chevron() } }),
                )
            }
            if (list.isEmpty()) EmptyRow("Nothing installed yet")
            ActionRow("Add in Dashboard", Icons.Plus, end = { Leaves() }) { open(home.dashboard("extensions")) }
        }
    }
}

/** A dot in the width of the mark that a list's last row has, so that all their words begin at one place. */
@Composable
internal fun Mark(content: @Composable () -> Unit) = Box(Modifier.width(20.dp), Alignment.Center) { content() }

/** Says that a row leads out of the app, into the browser. */
@Composable
internal fun Leaves() = Icon(Icons.ArrowUpRight, 16.dp, Inks.FgSubtle, label = "Opens in the browser")
