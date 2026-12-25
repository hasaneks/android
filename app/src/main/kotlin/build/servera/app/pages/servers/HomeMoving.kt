package build.servera.app.pages.servers

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.unit.dp
import build.servera.app.model.LocalHome
import build.servera.app.pages.settings.IdentityFields
import build.servera.app.pages.settings.rememberProof
import build.servera.app.pages.settings.updates.StepRow
import build.servera.core.Tone
import build.servera.core.said
import build.servera.core.servers.HomeCheck
import build.servera.core.servers.HomeMove
import build.servera.core.servers.ServerNode
import build.servera.core.servers.SystemHome
import build.servera.core.settings.Identity
import build.servera.design.Button
import build.servera.design.CancelButton
import build.servera.design.DialogFrame
import build.servera.design.Dot
import build.servera.design.Inks
import build.servera.design.Kind
import build.servera.design.LinkedText
import build.servera.design.LocalAway
import build.servera.design.LocalDismiss
import build.servera.design.Pane
import build.servera.design.PaneRow
import build.servera.design.QuestionFrame
import build.servera.design.RedLine
import build.servera.design.Scale
import build.servera.design.SkeletonRows
import build.servera.design.Step
import build.servera.design.WorkButton
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.launch

// Servera itself on its way from one server to another (ADR 0115), as the dashboard shows it (web/src/features/nodes/MoveHome.tsx).

/** Asks whether Servera moves to this server, or says what keeps it from that. */
@Composable
fun MoveHomeQuestion(node: ServerNode, servers: ServersModel) = CompositionLocalProvider(LocalAway provides false) {
    val home = LocalHome.current
    val dismiss = LocalDismiss.current
    val proof = rememberProof()
    var identity by remember { mutableStateOf(Identity()) }
    var check by remember { mutableStateOf<HomeCheck?>(null) }
    // Why it could not be looked at, or the old copy not be deleted.
    var failure by remember { mutableStateOf<String?>(null) }
    suspend fun look() {
        try {
            // Whether it asks for a code, and whom it opens to, is of now too.
            check = coroutineScope { launch { home.session.load() }; launch { servers.loadHome() }; servers.checkHome(node) }
            failure = null
        } catch (e: CancellationException) { throw e } catch (e: Exception) { failure = e.said }
    }
    LaunchedEffect(node.id) { look() }
    val known = check
    if (known?.clear == true) {
        val opens = servers.home?.opens(home.session.door)
        QuestionFrame("Move Servera to ${node.name}?", "Move", known.question, danger = false, more = {
            Column(verticalArrangement = Arrangement.spacedBy(20.dp)) {
                if (opens != null) LinkedText("Your apps and the dashboard then open to everyone at **$opens**. The dashboard asks for a sign-in.", Step.Body, Inks.FgMuted)
                IdentityFields(identity, code = home.session.user?.twoStep == true) { identity = it }
            }
        }) {
            // A code counts once.
            try { proof.run(identity.password) { servers.moveHome(node, identity) } } catch (e: Exception) { identity = identity.copy(code = ""); throw e }
            dismiss()
        }
    } else DialogFrame(if (known == null) "Move Servera to ${node.name}?" else "Servera Cannot Move to ${node.name} Yet", actions = listOfNotNull(
        { CancelButton() },
        if (known?.copyThere == true) { {
            WorkButton("Delete Old Copy", Kind.Danger) {
                try { servers.deleteHomeCopy(node); look() } catch (e: CancellationException) { throw e } catch (e: Exception) { failure = e.said }
            }
        } } else if (known != null || failure != null) { { WorkButton("Check Again", Kind.Primary) { look() } } } else null,
    )) {
        Column(verticalArrangement = Arrangement.spacedBy(16.dp)) {
            if (known != null) Pane { for (problem in known.problems.orEmpty()) PaneRow(problem, whole = true, lead = { Dot(Tone.Warning) }) }
            else if (failure == null) SkeletonRows(2)
            RedLine(failure)
        }
    }
}

/** The move on the pages of the two servers it is about, until it has come through. */
@Composable
fun HomeMoveRows(
    node: ServerNode, home: SystemHome, servers: ServersModel,
    /** The move this page saw under way: it ticks off its last step before it leaves. */
    saw: String?, again: () -> Unit,
    // That nobody answers is part of it: what is known of the move is no less true.
) = CompositionLocalProvider(LocalAway provides false) {
    val route = LocalHome.current.route
    val move = home.move?.takeIf { node.id == it.toId || node.id == it.fromId }
    when {
        move == null -> ComesThrough(node, home)
        move.failedLately() && home.nodeId != move.toId ->
            if (node.id == move.toId) Pane {
                PaneRow("Servera did not move here, and runs on ${move.fromName}", move.error, whole = true, lead = { Dot(Tone.Danger) }) { Button("Try Again", scale = Scale.Small, onClick = again) }
            } else {
                Pane { PaneRow("Servera did not move to ${move.toName}", move.error, whole = true, lead = { Dot(Tone.Danger) }, onClick = { route.openServer(move.toId) }) }
                ComesThrough(node, home)
            }
        // Its steps say how far it is; what is left of the address comes after.
        move.runs || move.state == "done" && saw == move.attempt -> Steps(node, move, servers)
        else -> ComesThrough(node, home)
    }
}

@Composable
private fun Steps(node: ServerNode, move: HomeMove, servers: ServersModel) {
    val route = LocalHome.current.route
    Pane(if (move.runs) "Moving Servera to ${move.toName}" else "Servera Runs on ${move.toName}", action = if (!move.cancellable || servers.homeAway) null else {
        { WorkButton("Cancel", scale = Scale.Small) { servers.cancelHomeMove() } }
    }) {
        for (step in move.steps(servers.homeAway)) StepRow(step.name, step.stage, step.value, step.note, null)
        if (!move.runs && node.id != move.fromId) PaneRow("What is left on ${move.fromName}", onClick = { route.openServer(move.fromId) })
    }
}
