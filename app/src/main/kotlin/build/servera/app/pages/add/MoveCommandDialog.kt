package build.servera.app.pages.add

import androidx.compose.foundation.layout.padding
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import build.servera.app.pages.servers.share
import build.servera.core.add.ImportWords
import build.servera.core.add.Move
import build.servera.core.add.MoveCommand
import build.servera.design.CancelButton
import build.servera.design.CodeBlock
import build.servera.design.DialogButton
import build.servera.design.DialogFrame
import build.servera.design.Kind
import build.servera.design.LocalDismiss
import build.servera.design.LocalWide
import build.servera.design.PageError
import build.servera.design.Scale
import build.servera.design.SkeletonRows
import build.servera.design.Step
import build.servera.design.WorkButton
import build.servera.design.now
import java.time.Duration
import java.util.UUID

private const val RUN_THIS = "Run This on Dokploy’s Server"
private const val NEWER = "A newer command took the place of this one."

/** Kept as it was asked for: what is copied meanwhile changes neither the list nor the command. */
private class Made(val command: MoveCommand, val list: List<Move.Copying>)

/**
 * Copies from Dokploy (the server's ADR 0123): its databases are not open to the internet, so a person runs a command
 * on its server, which sends them here. How far it is stands in the steps of the move. The command is here while the
 * dialog is, and nowhere else.
 */
@Composable
fun MoveCommandDialog(follow: MoveFollow, move: Move, all: Boolean) {
    var made by remember { mutableStateOf<Made?>(null) }
    val time = now(Duration.ofSeconds(10))
    val out = move.env.commandOut(time)
    val shown = made
    val list = shown?.list ?: if (all) move.data else move.missing
    val names = ImportWords.names(list.map { it.name }, 5)
    val newer = shown != null && move.env.replaces(shown.command.expiresAt)
    if (shown != null && !newer && (time <= shown.command.expiresAt || out)) DialogFrame(RUN_THIS, "It sends $names here. It works once, within the hour.", actions = commandActions(shown.command)) {
        CodeBlock(shown.command.command, "Command", secret = true)
    }
    else DialogFrame(
        if (shown == null) "Copy the Data from Dokploy?" else RUN_THIS,
        if (shown == null) "Replaces what is in $names here. A backup is taken first. Nothing changes on Dokploy, and what is written there after the copy stays there.${if (out) " The command made earlier stops working." else ""}"
        else if (newer) NEWER else "This command is too old by now.",
        actions = listOf({ CancelButton() }, {
            MakeButton(if (shown == null) "Make the Command" else "Make a New Command") { made = Made(follow.command(list.map { it.service }.distinct()), list) }
        }),
    )
}

@Composable
private fun MakeButton(label: String, make: suspend () -> Unit) = WorkButton(label, Kind.Primary, if (LocalWide.current) Scale.Regular else Scale.Tall, fill = !LocalWide.current) { make() }

/**
 * The command a switch waits for (the server's ADR 0125): it is run once, and the rest goes by itself. It can be shown
 * again for as long as the switch waits, and closes with that.
 */
@Composable
fun SwitchCommandDialog(follow: MoveFollow, environment: UUID) {
    val dismiss = LocalDismiss.current
    // Read anew: a dialog may be opened before the move it is about has gone on.
    val env = follow.migration?.environments?.firstOrNull { it.environmentId == environment }
    val waits = env?.cutover?.waitsForCommand == true
    // Once it runs, or the switch has ended, there is nothing left to show.
    LaunchedEffect(waits) { if (waits) env?.let(follow::showSwitchCommand) else dismiss() }
    // What it says while it leaves.
    var last by remember { mutableStateOf(env) }
    if (waits) last = env
    val shown = last ?: return
    val one = follow.commands[environment]
    val newer = follow.commands.hasNewer(shown)
    val says = "${if (shown.cutover?.pause == true) "The apps there stop and the data comes here" else "It sends the data here"}. It works once, within the hour."
    if (newer) DialogFrame(RUN_THIS, NEWER, actions = listOf({ CancelButton() }, { MakeButton("Make a New Command") { follow.makeSwitchCommand(shown) } }))
    else DialogFrame(RUN_THIS, if (one?.again == true) "$says The command made earlier stops working." else says, actions = commandActions(one?.made)) {
        MoveOthers(shown.cutover?.others.orEmpty(), Modifier.padding(bottom = 16.dp), Step.Body)
        val (made, failure) = one?.made to one?.failure
        if (made != null) CodeBlock(made.command, "Command", secret = true) else if (failure != null) PageError(failure) { follow.makeSwitchCommand(shown) } else SkeletonRows(1)
    }
}

/** What is done with a command that is shown; null while it is on its way. */
@Composable
private fun commandActions(command: MoveCommand?): List<@Composable () -> Unit> {
    val context = LocalContext.current
    val dismiss = LocalDismiss.current
    return listOfNotNull(command?.let { { DialogButton("Share Command") { context.share(it.command) } } }, { DialogButton("Done", leaves = true) { dismiss() } })
}
