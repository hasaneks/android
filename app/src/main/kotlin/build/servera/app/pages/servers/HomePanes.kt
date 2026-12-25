package build.servera.app.pages.servers

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Row
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import build.servera.core.Tone
import build.servera.core.servers.ServerNode
import build.servera.core.servers.SystemHome
import build.servera.design.Button
import build.servera.design.CopyButton
import build.servera.design.Dialog
import build.servera.design.DialogSize
import build.servera.design.Dot
import build.servera.design.Inks
import build.servera.design.LocalDismiss
import build.servera.design.LocalWide
import build.servera.design.Pane
import build.servera.design.PaneRow
import build.servera.design.QuestionFrame
import build.servera.design.Scale
import build.servera.design.Step
import build.servera.design.Text
import build.servera.design.WorkButton

// What Servera itself has to do with a server (web/src/features/nodes/MoveHome.tsx). What is decided about it is in SystemHome.kt.

/** Visitors reach Servera through the server it was on, until its address has moved too. */
@Composable
fun ComesThrough(node: ServerNode, home: SystemHome) {
    val address = home.address?.takeIf { node.id == home.nodeId } ?: return
    val stuck = !address.problem.isNullOrEmpty()
    Pane { PaneRow("Visitors still come in through ${address.through}", address.note, whole = true, lead = { Dot(if (stuck) Tone.Warning else Tone.Neutral, busy = !stuck) }) }
}

/** What still leads to a server that Servera moved away from, or that was emptied, and Servera's old copy there. */
@Composable
fun FormerHome(node: ServerNode, home: SystemHome, servers: ServersModel, emptied: Boolean) {
    val names = servers.names[node.id]
    val wide = LocalWide.current
    var dropping by remember { mutableStateOf(false) }
    if ((home.wasOn(node.id) || emptied) && names != null && (names.names.isNotEmpty() || !names.unread.isNullOrEmpty())) {
        val to = names.to?.ifEmpty { null }
        val other = names.toName?.takeIf { names.own }
        Pane("Names That Lead Here", action = when {
            other != null -> { { WorkButton("Point to $other", scale = Scale.Small) { servers.pointNames(node) } } }
            to != null && names.names.isNotEmpty() -> { {
                Row(horizontalArrangement = Arrangement.Start, verticalAlignment = Alignment.CenterVertically) {
                    Text(if (wide) "Point them to $to" else to, Step.Caption, ink = Inks.FgMuted, tabular = true, lines = 1)
                    CopyButton(to, "Copy $to")
                }
            } }
            else -> null
        }) {
            // On a phone what a record says has no room beside it.
            for (name in names.names) PaneRow(name.record, listOfNotNull(name.purpose, name.says.takeIf { !wide }).joinToString(" · ").ifEmpty { null }, value = name.says.takeIf { wide }, whole = true)
            for (record in names.unread.orEmpty()) PaneRow(record, "Could not be looked up", whole = true)
        }
    }
    if (home.hasCopyOn(node.id)) Pane {
        PaneRow("Servera’s copy from before the move", whole = true) { Button("Delete…", scale = Scale.Small, enabled = node.online) { dropping = true } }
    }
    if (dropping) Dialog({ dropping = false }, DialogSize.Medium) {
        val dismiss = LocalDismiss.current
        QuestionFrame("Delete the Copy on ${node.name}?", "Delete", "It is everything Servera had here when it moved to ${home.name}. After that the way back is a move back.") {
            servers.deleteHomeCopy(node)
            dismiss()
        }
    }
}
