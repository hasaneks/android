package build.servera.app.pages.add

import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.animateContentSize
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.stateDescription
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.LinkAnnotation
import androidx.compose.ui.text.SpanStyle
import androidx.compose.ui.text.TextLinkStyles
import androidx.compose.ui.text.buildAnnotatedString
import androidx.compose.ui.text.style.TextDecoration
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.text.withLink
import androidx.compose.ui.unit.dp
import build.servera.app.frame.KeepsSmall
import build.servera.app.frame.WhileSeen
import build.servera.app.frame.browse
import build.servera.app.model.LocalHome
import build.servera.app.model.ProjectModel
import build.servera.core.CanvasService
import build.servera.core.Format
import build.servera.core.Installation
import build.servera.core.ServicePlace
import build.servera.core.Tone
import build.servera.core.add.ImportWords
import build.servera.core.add.Migration
import build.servera.core.add.Move
import build.servera.core.add.MoveEnvironment
import build.servera.core.add.MoveSource
import build.servera.design.Button
import build.servera.design.CancelButton
import build.servera.design.Corner
import build.servera.design.Dialog
import build.servera.design.DialogFrame
import build.servera.design.DialogSize
import build.servera.design.DrawnCheck
import build.servera.design.Icon
import build.servera.design.Icons
import build.servera.design.Inks
import build.servera.design.Kind
import build.servera.design.LocalDismiss
import build.servera.design.LocalToasts
import build.servera.design.LocalWide
import build.servera.design.Medium
import build.servera.design.MenuButton
import build.servera.design.MenuItem
import build.servera.design.MenuPopup
import build.servera.design.Motion
import build.servera.design.QuestionFrame
import build.servera.design.Regular
import build.servera.design.RowMenu
import build.servera.design.Scale
import build.servera.design.Semibold
import build.servera.design.Size
import build.servera.design.Step
import build.servera.design.Text
import build.servera.design.WorkButton
import build.servera.design.breathing
import build.servera.design.glass
import build.servera.design.largeType
import build.servera.design.now
import build.servera.design.pressRow
import java.time.Duration
import java.time.Instant
import java.util.UUID


/** What is under way in the environment in view. */
private class Moving(val follow: MoveFollow, val migration: Migration, val move: Move)

@Composable
private fun moving(follow: MoveFollow): Moving? {
    val migration = follow.migration?.takeIf { it.finishedAt == null } ?: return null
    val from = migration.from ?: return null
    val env = migration.environments.firstOrNull { it.environmentId == follow.project.environmentID } ?: return null
    val services = follow.project.services ?: return null
    val switches = follow.dokploy.switches == true
    // A command is waited for only so long.
    val out = env.command != null && env.commandOut(now(Duration.ofSeconds(10)))
    return remember(migration, env, services, switches, out) { Move.read(env, services, from, switches)?.let { Moving(follow, migration, it) } }
}

/**
 * "Moving from Railway", or from Dokploy (docs/design.md, "The map"): a pill over the top of the map that says how far the
 * environment in view is, and opens to the steps; on a phone they are a sheet. It is there until the move is
 * finished.
 */
@Composable
fun MovingPanel(project: ProjectModel, modifier: Modifier = Modifier) {
    val home = LocalHome.current
    val follow = remember(project) { MoveFollow.of(project) }
    WhileSeen(follow) { follow.run(home.live) }
    DisposableEffect(follow) { onDispose { follow.asking = null } }
    val now = moving(follow)
    // What it says while it leaves.
    var last by remember { mutableStateOf(now) }
    if (now != null) last = now
    AnimatedVisibility(now != null, modifier, fadeIn(Motion.panel()), fadeOut(Motion.leave())) { last?.let { if (LocalWide.current) MovingCard(it) else MovingPill(it) } }
}

/** Closed, it wears the mark of the step it is at. */
@Composable
private fun MovingTitle(move: Move, marked: Boolean) = Row(Modifier.semantics(mergeDescendants = true) {}, Arrangement.spacedBy(10.dp), Alignment.CenterVertically) {
    if (marked) move.tone?.let { StepMark(Move.State.Now, it) }
    Text("Moving from ${move.from.title}", Step.Body, Semibold, Inks.Fg, lines = 1)
    Text("${move.done} of ${move.steps.size}", Step.Body, ink = Inks.FgMuted, tabular = true, lines = 1)
}

@Composable
private fun MovingCard(m: Moving) {
    val follow = m.follow
    val turn by animateFloatAsState(if (follow.open) 180f else 0f, Motion.panel(), label = "chevron")
    val fold = Modifier.clickable(null, null, role = Role.Button) { follow.open = !follow.open }
    // Clear of the pill of changes at the foot of the map.
    Column(Modifier.padding(top = 8.dp, bottom = 96.dp).glass(RoundedCornerShape(Corner.Card.dp)).animateContentSize(Motion.panel()).then(if (follow.open) Modifier.width(340.dp) else Modifier)) {
        Row(Modifier.heightIn(min = 40.dp), verticalAlignment = Alignment.CenterVertically) {
            Box(fold.semantics { stateDescription = if (follow.open) "Open" else "Closed" }.testTag("moving").then(if (follow.open) Modifier.weight(1f) else Modifier).heightIn(min = 40.dp).padding(start = 16.dp), Alignment.CenterStart) { MovingTitle(m.move, !follow.open) }
            if (follow.open) MoveMenu(m)
            Box(fold.clearAndSetSemantics {}.heightIn(min = 40.dp).padding(start = 8.dp, end = 14.dp), Alignment.Center) { Icon(Icons.ChevronDown, 16.dp, Inks.FgMuted, Modifier.graphicsLayer { rotationZ = turn }) }
        }
        if (follow.open) Box(Modifier.verticalScroll(rememberScrollState()).padding(start = 16.dp, end = 16.dp, top = 2.dp, bottom = 14.dp)) { MoveSteps(m) {} }
    }
    MoveQuestions(m)
}

/** On a phone the steps are a sheet of their own. */
@Composable
private fun MovingPill(m: Moving) {
    var shown by remember { mutableStateOf(false) }
    KeepsSmall(1.2f) {
        Row(Modifier.glass(CircleShape).clickable(role = Role.Button) { shown = true }.testTag("moving").heightIn(min = Size.Target).padding(start = 16.dp, end = 12.dp), Arrangement.spacedBy(8.dp), Alignment.CenterVertically) {
            MovingTitle(m.move, true)
            Icon(Icons.ChevronRight, 16.dp, Inks.FgMuted)
        }
    }
    if (shown) Dialog({ shown = false }) {
        val dismiss = LocalDismiss.current
        // Read anew: a sheet outlasts what it was opened with.
        val now = moving(m.follow)
        LaunchedEffect(now == null) { if (now == null) dismiss() }
        if (now != null) DialogFrame("Moving from ${now.move.from.title}", "${now.move.done} of ${now.move.steps.size}") {
            Box(Modifier.align(Alignment.End)) { MoveMenu(now) }
            MoveSteps(now, dismiss)
            MoveQuestions(now)
        }
    }
}

/** What else can be done with the move, whichever step it is at. */
@Composable
private fun MoveMenu(m: Moving) {
    val rights = MoveRights(LocalHome.current.session)
    val context = LocalContext.current
    val (follow, move) = m.follow to m.move
    val acting = move.env.cutover?.acts == true
    val now = move.current.id
    val last = move.steps.firstOrNull { it.id == Move.Kind.Switch }
    val railway = move.from == MoveSource.Railway
    // The step waits on for records that are changed by hand.
    val switched = move.env.cutover?.state == "switched" || last?.state == Move.State.Done
    val switches = rights.switches && move.domains.isNotEmpty() && move.startedEmpty.isEmpty() && last?.state == Move.State.Later
    // The step has no button while something runs, though its command may have been broken off.
    val broken = rights.manages && !railway && !acting && move.data.any { it.state == "running" }
    val copies = rights.manages && !acting && !switched && move.data.isNotEmpty() && (now != Move.Kind.Data || !railway && move.data.any { it.state == "done" })
    if (now == Move.Kind.Finish && !copies) return
    RowMenu {
        if (switches) MenuItem("Switch Now…") { follow.asking = MoveFollow.Question.Switch }
        if (broken) MenuItem("New Command…") { follow.asking = MoveFollow.Question.Missing }
        if (copies) MenuItem(if (move.data.any { it.state != "none" }) "Copy the Data Again…" else "Copy the Data First…") { follow.asking = if (railway) MoveFollow.Question.Copy else MoveFollow.Question.All }
        val there = m.migration.address
        if (now != Move.Kind.Finish && there != null) MenuItem("Open on ${move.from.title}") { context.browse(there) }
        if (rights.manages && !acting && now != Move.Kind.Finish) MenuItem("Finish…") { follow.asking = MoveFollow.Question.Finish }
    }
}

// The questions

@Composable
private fun MoveQuestions(m: Moving) {
    val asking = m.follow.asking ?: return
    Dialog({ m.follow.asking = null }, if (asking in setOf(MoveFollow.Question.Switch, MoveFollow.Question.Command, MoveFollow.Question.Missing, MoveFollow.Question.All)) DialogSize.Large else DialogSize.Small) {
        when (asking) {
            MoveFollow.Question.Switch -> SwitchDialog(m.follow, if (m.migration.environments.size > 1) m.follow.project.environment?.name else null, m.move.env)
            MoveFollow.Question.Command -> SwitchCommandDialog(m.follow, m.move.env.environmentId)
            MoveFollow.Question.Copy -> CopyQuestion(m)
            MoveFollow.Question.Missing, MoveFollow.Question.All -> MoveCommandDialog(m.follow, m.move, asking == MoveFollow.Question.All)
            MoveFollow.Question.Back -> MoveBackQuestion(m)
            MoveFollow.Question.Finish -> FinishQuestion(m)
        }
    }
}

@Composable
private fun CopyQuestion(m: Moving) = TokenQuestionFrame(
    if (m.move.data.any { it.state != "none" }) "Copy the Data Again?" else "Copy the Data?",
    "Replaces what is in ${ImportWords.names(m.move.data.map { it.name }, 5)} here. A backup is taken first.", "Copy", !m.migration.hasToken,
) { m.follow.copy(token = it) }

@Composable
private fun MoveBackQuestion(m: Moving) {
    val co = m.move.env.cutover
    val from = m.move.from.title
    val paused = !co?.stopped.isNullOrEmpty()
    val there = co?.domains.orEmpty().filter { it.switched }.mapNotNull { it.hostname }
    val hand = co?.domains.orEmpty().filter { it.mode == "manual" }.mapNotNull { it.hostname }
    val first = if (there.isEmpty()) "Starts the apps on $from again." else "Points ${ImportWords.names(there)} back to $from${if (paused) " and starts the apps there again" else ""}."
    val last = if (hand.isEmpty()) "" else " The ${if (hand.size > 1) "records" else "record"} of ${ImportWords.names(hand)} ${if (hand.size > 1) "are" else "is"} yours to change back."
    val saved = if (paused && m.move.from == MoveSource.Dokploy) " Apps with several replicas or Swarm settings start with the settings saved there, also those never deployed." else ""
    TokenQuestionFrame("Move Back to $from?", "$first$saved What was written here since the switch stays here.$last", "Move Back", paused && !m.migration.hasToken, m.move.from) { m.follow.moveBack(it) }
}

@Composable
private fun FinishQuestion(m: Moving) {
    val dismiss = LocalDismiss.current
    val toasts = LocalToasts.current
    val from = m.move.from.title
    val elsewhere = m.move.domains.filter { !it.here }.map { it.domain.hostname }
    val first = if (elsewhere.isEmpty()) "" else "Visitors of ${ImportWords.names(elsewhere)} still go to $from. "
    QuestionFrame(
        "Finish the Move?", "Finish", danger = false,
        text = "${first}These steps${if (m.move.env.cutover?.canMoveBack == true) " and Move Back" else ""} go away${if (m.move.from == MoveSource.Railway) ", and Servera forgets the Railway token" else ""}. ${m.migration.name} stays on $from until you remove it.",
    ) {
        m.follow.finish()
        dismiss()
        toasts?.show("The move from $from is finished")
    }
}

/** A question that needs the token again when the kept one is gone. */
@Composable
private fun TokenQuestionFrame(title: String, text: String, action: String, asks: Boolean, from: MoveSource = MoveSource.Railway, perform: suspend (String?) -> Unit) {
    var token by remember { mutableStateOf("") }
    val dismiss = LocalDismiss.current
    DialogFrame(title, text, actions = listOf({ CancelButton() }, {
        WorkButton(action, Kind.Primary, if (LocalWide.current) Scale.Regular else Scale.Tall, fill = !LocalWide.current, enabled = !asks || token.isNotBlank()) { perform(token.said); dismiss() }
    }), content = if (asks) ({ MoveTokenField(token, from.tokenNote, focusesFirst = true, from = from) { token = it } }) else null)
}

// The steps

@Composable
private fun MoveSteps(m: Moving, leave: () -> Unit) {
    val wide = LocalWide.current
    val large = largeType
    val route = LocalHome.current.route
    // The height of one line; a finger's is a little more.
    val line = if (wide) 32.dp else 40.dp
    // On a phone the sheet goes first.
    fun open(service: UUID, networking: Boolean = false) {
        leave()
        if (networking) route.openService(service, ServicePlace.Settings, "networking") else route.openService(service)
    }
    Column(Modifier.fillMaxWidth()) {
        for (step in m.move.steps) key(step.id) {
            val now = step.state == Move.State.Now
            Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                Box(Modifier.size(16.dp, line), Alignment.Center) { StepMark(step.state, m.move.tone.takeIf { now }) }
                Column(Modifier.weight(1f)) {
                    @Composable fun title(modifier: Modifier) = Text(step.title, Step.Body, if (now) Medium else Regular, if (now) Inks.Fg else Inks.FgMuted, modifier, lines = if (large) Int.MAX_VALUE else 1)
                    @Composable fun result() {
                        val co = m.move.env.cutover
                        val since = co?.startedAt
                        if (step.id == Move.Kind.Switch && now && co?.state == "running" && since != null) Elapsed(since) else step.result?.let { StepResult(it) }
                    }
                    if (large) Column(Modifier.heightIn(min = line), Arrangement.Center) { title(Modifier); result() }
                    else Row(Modifier.fillMaxWidth().heightIn(min = line), Arrangement.spacedBy(16.dp), Alignment.CenterVertically) { title(Modifier.weight(1f)); result() }
                    if (now) Column(Modifier.fillMaxWidth().padding(bottom = 12.dp)) {
                        when (step.id) {
                            Move.Kind.Bring -> {}
                            Move.Kind.Data -> DataStep(m) { open(it) }
                            Move.Kind.Services -> HealthStep(m) { open(it) }
                            Move.Kind.Switch -> SwitchStep(m) { open(it, networking = true) }
                            Move.Kind.Finish -> FinishStep(m) { open(it, networking = true) }
                        }
                    }
                }
            }
        }
    }
}

@Composable private fun Quiet(text: AnnotatedString, modifier: Modifier = Modifier) = Text(text, Step.Caption, ink = Inks.FgMuted, modifier = modifier)
@Composable private fun Quiet(text: String, modifier: Modifier = Modifier) = Quiet(AnnotatedString(text), modifier)
@Composable private fun Actions(content: @Composable () -> Unit) = FlowRow(Modifier.padding(top = 10.dp), Arrangement.spacedBy(8.dp), Arrangement.spacedBy(8.dp)) { content() }

@Composable
private fun ColumnScope.DataStep(m: Moving, open: (UUID) -> Unit) {
    val move = m.move
    val rights = MoveRights(LocalHome.current.session)
    val failed = move.data.filter { it.state == "failed" }
    val running = move.data.any { it.state == "running" }
    // Of many, those that are here already need one line together.
    val here = move.data.count { it.state == "done" }
    val together = move.data.size > 5 && here > 1
    val waiting = move.waiting && !running && failed.isEmpty()
    if (move.from == MoveSource.Railway || move.data.any { it.state != "none" }) {
        for (d in move.data) if (!together || d.state != "done") key(d.id) {
            StepPart(d.state, d.name, if (d.state == "failed") d.error ?: "It could not be copied" else null, d.since.takeIf { d.state == "running" }, Modifier.pressRow { open(d.service) })
        }
        if (together) StepPart("done", "$here copied")
    } else if (!waiting) Quiet(ImportWords.names(move.data.map { it.name }, 4))
    if (waiting) Quiet("Waiting for the command on Dokploy’s server")
    if (rights.manages && !running) Actions {
        if (move.from == MoveSource.Dokploy) return@Actions Button(if (waiting) "New Command…" else if (failed.isEmpty()) "Copy…" else "Try Again…", if (waiting) Kind.Secondary else Kind.Primary, Scale.Small) {
            m.follow.asking = MoveFollow.Question.Missing
        }
        val label = if (failed.isEmpty()) "Copy the Data" else "Try Again"
        // Nothing of it is here yet, so there is nothing to warn of; only a missing token is asked for.
        if (m.migration.hasToken) WorkButton(label, Kind.Primary, Scale.Small) { m.follow.copy(failed.map { it.service }.distinct()) }
        else Button(label, Kind.Primary, Scale.Small) { m.follow.asking = MoveFollow.Question.Copy }
    }
}

@Composable
private fun HealthStep(m: Moving, open: (UUID) -> Unit) {
    val move = m.move
    val problems = move.problems
    if (problems.isEmpty()) return Quiet("${move.well} of ${move.all} online")
    // As a sentence, each name a way to its service.
    val said = if (problems.size > 4) problems.take(3) else problems
    Quiet(sentence(said.map { it.service.name to { open(it.id) } }, problems.size - said.size) + AnnotatedString(" ${if (problems.size > 1) "are" else "is"} not online"))
    // An app may need its data to start.
    if (MoveRights(LocalHome.current.session).manages && move.from == MoveSource.Dokploy && move.data.isNotEmpty() && move.data.all { it.state == "none" })
        Actions { Button("Copy the Data First…", scale = Scale.Small) { m.follow.asking = MoveFollow.Question.All } }
}

@Composable
private fun SwitchStep(m: Moving, open: (UUID) -> Unit) {
    val home = LocalHome.current
    val rights = MoveRights(home.session)
    val move = m.move
    val co = move.env.cutover
    val left = move.leftByHand
    @Composable fun back(kind: Kind) = Button("Move Back…", kind, Scale.Small) { m.follow.asking = MoveFollow.Question.Back }
    if (co != null && co.acts) return ActingSwitch(m, co)
    if (left.isNotEmpty()) {
        Quiet("Change ${if (left.size > 1) "these records" else "this record"} at your DNS provider", Modifier.padding(bottom = 4.dp))
        for (d in left) key(d.id) {
            Row(Modifier.fillMaxWidth().pressRow { open(d.service) }.heightIn(min = if (LocalWide.current) 28.dp else 40.dp), Arrangement.spacedBy(8.dp), Alignment.CenterVertically) {
                Text(d.domain.hostname, Step.Caption, ink = Inks.Fg, lines = 1, overflow = TextOverflow.MiddleEllipsis, modifier = Modifier.weight(1f))
                Text(ImportWords.dns(d.domain.dns?.state, d.domain.dns?.provider), Step.Caption, ink = Inks.FgMuted, lines = 1)
                Icon(Icons.ChevronRight, 14.dp, Inks.FgSubtle)
            }
        }
        if (rights.switches && co?.canMoveBack == true) Actions { back(Kind.Secondary) }
        return
    }
    val failed = co?.state == "failed"
    val stuck = failed && co?.canMoveBack == true
    val empty = move.startedEmpty
    // Nothing to look into first after a Cancel: it goes on as before the switch.
    val wrong = failed && co?.isCancelled != true
    val goes = rights.switches && empty.isEmpty()
    val tries = move.domains.isNotEmpty() && !stuck && (move.from == MoveSource.Railway || !wrong)
    Quiet(switchSaid(co, move))
    if (empty.isNotEmpty()) Quiet(startedWithout(m.follow, empty, move.domains.isNotEmpty()), Modifier.padding(top = 6.dp))
    if (goes || tries) Actions {
        if (goes && stuck) back(Kind.Primary)
        else if (goes) Button(if (wrong) "Try Again…" else if (move.domains.isEmpty()) "Copy…" else "Switch…", Kind.Primary, Scale.Small) { m.follow.asking = MoveFollow.Question.Switch }
        if (tries) TryFirst(move, home.installation)
    }
    if (rights.manages && !rights.switches && empty.isEmpty()) Quiet("An administrator of this Servera can switch", Modifier.padding(top = 8.dp))
}

/** A switch, or Move Back, while it runs. */
@Composable
private fun ActingSwitch(m: Moving, co: MoveEnvironment.Cutover) = Column {
    val move = m.move
    val back = co.puttingBack
    val at = ImportWords.names(move.env.copyingNow, 2)
    // What a person cancelled did not go wrong.
    for (it in co.steps) StepPart(
        it.state, it.title, it.detail.takeIf { _ -> it.state == "failed" && !co.isCancelled }, value = at.takeIf { _ -> it.id == "copy" && it.state == "running" && !back }, calm = co.isCancelled,
    )
    if (co.state == "running" && !back) MoveOthers(co.others.orEmpty(), Modifier.padding(top = 6.dp))
    if (back && !co.stopped.isNullOrEmpty()) Quiet("Starting the apps on ${move.from.title} again", Modifier.padding(top = 6.dp))
    // Until the data is here it can still be broken off, with nothing changed.
    if (MoveRights(LocalHome.current.session).switches && !back && co.steps.any { it.id == "command" } && co.steps.any { it.id == "copy" && it.state != "done" }) Actions {
        if (co.steps.any { it.id == "command" && it.state == "running" })
            Button(if (m.follow.commands.makesNew(move.env)) "New Command…" else "Show the Command…", Kind.Primary, Scale.Small) { m.follow.asking = MoveFollow.Question.Command }
        WorkButton("Cancel", Kind.Secondary, Scale.Small, goesOn = co.startedAt != null && m.follow.cancelled == co.startedAt) { m.follow.cancelSwitch(move.env) }
    }
}

/** What writes on there while everything else has moved. */
@Composable
internal fun MoveOthers(names: List<String>, modifier: Modifier = Modifier, step: Step = Step.Caption) {
    val many = names.size > 1
    if (names.isNotEmpty()) Text("${ImportWords.names(names, 4)} ${if (many) "were" else "was"} not imported and ${if (many) "go" else "goes"} on running on Dokploy", step, ink = Inks.Warning, modifier = modifier)
}

/** Imported before its data could be copied. */
private fun startedWithout(follow: MoveFollow, services: List<CanvasService>, domains: Boolean = false) =
    "${ImportWords.names(services.map { it.service.name }, 4)} started without ${if (services.size > 1) "their" else "its"} data: " +
        if (follow.dokploy.switches == true) "import the project again, or copy it${if (domains) " and point the domains here" else ""} yourself" else "copy it yourself, or import the project again"

private fun switchSaid(co: MoveEnvironment.Cutover?, move: Move): String {
    val at = co?.finishedAt
    return if (co?.state == "failed") co.error ?: "The switch did not go through"
    else if (co?.state == "moved-back" && at != null) "Moved back ${Format.ago(at)}"
    else if (move.domains.isEmpty()) "So that nothing written on ${move.from.title} since is lost" else "Visitors still go to ${move.from.title}"
}

@Composable
private fun FinishStep(m: Moving, open: (UUID) -> Unit) {
    val context = LocalContext.current
    val rights = MoveRights(LocalHome.current.session)
    // The switch stands without Cloudflare's proxy, so a proxy that stayed off is told, not undone.
    val without = m.move.withoutProxy
    if (without.isNotEmpty()) Text(
        AnnotatedString("Cloudflare’s proxy could not be turned back on for ") + sentence(without.map { it.domain.hostname to { open(it.service) } }), Step.Caption, ink = Inks.Warning, modifier = Modifier.padding(bottom = 6.dp),
    )
    val empty = if (m.follow.dokploy.copies == false) emptyList() else m.move.startedEmpty
    if (empty.isNotEmpty()) Quiet(startedWithout(m.follow, empty), Modifier.padding(bottom = 8.dp))
    val co = m.move.env.cutover
    if (co?.state == "switched") MoveOthers(co.others.orEmpty(), Modifier.padding(bottom = 8.dp))
    val there = m.migration.address
    Quiet(AnnotatedString("${yours(m)}Once ${if (m.migration.environments.size > 1) "every environment" else "everything"} works here, remove ")
        + (if (there == null) AnnotatedString(m.migration.name) else sentence(listOf(m.migration.name to { context.browse(there) })))
        + AnnotatedString(" on ${m.move.from.title}${if (m.move.from == MoveSource.Railway) " so that it stops billing" else ""}"))
    if (rights.manages) Actions {
        Button("Finish…", Kind.Primary, Scale.Small) { m.follow.asking = MoveFollow.Question.Finish }
        if (rights.switches && m.move.env.cutover?.canMoveBack == true) Button("Move Back…", scale = Scale.Small) { m.follow.asking = MoveFollow.Question.Back }
    }
}

/** What a move from Dokploy leaves to the person where the installation cannot switch. */
private fun yours(m: Moving): String =
    if (m.move.from != MoveSource.Dokploy || m.follow.dokploy.switches == true) ""
    else if (m.follow.dokploy.copies == false) "Copy the data with a dump and point the domains here yourself. "
    else if (m.move.domains.isEmpty()) "" else "Point the domains here yourself. "

/** Names in a sentence, each leading to what it names. */
@Composable
private fun sentence(names: List<Pair<String, () -> Unit>>, more: Int = 0): AnnotatedString {
    val style = TextLinkStyles(SpanStyle(Inks.Fg.color, textDecoration = TextDecoration.Underline))
    return buildAnnotatedString {
        names.forEachIndexed { i, (name, go) ->
            if (i > 0) append(if (i == names.lastIndex && more == 0) " and " else ", ")
            withLink(LinkAnnotation.Clickable(name, style) { go() }) { append(name) }
        }
        if (more > 0) append(" and $more more")
    }
}

/** The services on the addresses they have here: their own domains still lead to where they come from. */
@Composable
private fun TryFirst(move: Move, installation: Installation) {
    val context = LocalContext.current
    val here = move.triable(installation)
    if (here.size == 1) Button("Try It First", scale = Scale.Small, icon = Icons.ArrowUpRight) { context.browse(here[0].url) }
    else if (here.isNotEmpty()) {
        var open by remember { mutableStateOf(false) }
        Box {
            Button("Try It First", scale = Scale.Small, icon = Icons.ChevronDown) { open = true }
            MenuPopup(open, { open = false }) { for (s in here) MenuItem(s.name) { context.browse(s.url) } }
        }
    }
}

/** Done, where it stands, or still to come: a check or a dot. */
@Composable
private fun StepMark(state: Move.State, tone: Tone? = null, small: Boolean = false) {
    // The check draws itself for whoever saw it happen.
    val first = remember { state }
    if (state == Move.State.Done) { if (first != state) DrawnCheck(if (small) 14.dp else 16.dp, Inks.Success) else Icon(Icons.Check, if (small) 14.dp else 16.dp, Inks.Success) }
    else Box(Modifier.breathing(state == Move.State.Now && tone == Tone.Warning).size(if (small) 6.dp else 8.dp).background(
        (if (state == Move.State.Later) Inks.BorderStrong else when (tone) { Tone.Danger -> Inks.Danger; Tone.Warning -> Inks.Warning; else -> Inks.Fg }).color, CircleShape,
    ))
}

/** What came of a step, or when it was; the numbers behind it for whoever presses it. */
@Composable
private fun StepResult(result: Move.Result) {
    val said = result.text ?: result.at?.let(Format::ago) ?: return
    @Composable fun line() = Text(said, Step.Caption, ink = if (result.warns) Inks.Warning else Inks.FgMuted, lines = 1, overflow = TextOverflow.MiddleEllipsis)
    if (result.detail.isEmpty()) return line()
    MenuButton(said, menu = {
        Column(Modifier.padding(16.dp), Arrangement.spacedBy(6.dp)) {
            for (it in result.detail.take(10)) Text(it, Step.Caption, ink = Inks.Fg, tabular = true)
            if (result.detail.size > 10) Quiet("and ${result.detail.size - 10} more")
        }
    }) { line() }
}

/** One of several things a step is made of. `state`: none, pending, skipped, running, failed or done. `value`: what it is at right now. `calm`: it ended because somebody wanted that. */
@Composable
private fun StepPart(state: String, name: String, note: String? = null, since: Instant? = null, modifier: Modifier = Modifier, value: String? = null, calm: Boolean = false) {
    val at = when (state) { "done" -> Move.State.Done; "running", "failed" -> Move.State.Now; else -> Move.State.Later }
    val line = if (LocalWide.current) 28.dp else 34.dp
    Row(modifier.fillMaxWidth(), Arrangement.spacedBy(8.dp)) {
        Box(Modifier.size(16.dp, line), Alignment.Center) { StepMark(at, if (state == "failed" && !calm) Tone.Danger else Tone.Warning, small = true) }
        Column(Modifier.weight(1f)) {
            Row(Modifier.fillMaxWidth().heightIn(min = line), Arrangement.spacedBy(12.dp), Alignment.CenterVertically) {
                Text(name, Step.Caption, ink = if (at == Move.State.Later) Inks.FgMuted else Inks.Fg, lines = 1, modifier = Modifier.weight(1f))
                if (since != null) Elapsed(since)
                if (value != null) Text(value, Step.Caption, ink = Inks.FgMuted, lines = 1, overflow = TextOverflow.MiddleEllipsis)
            }
            if (note != null) Text(note, Step.Caption, ink = Inks.Danger, modifier = Modifier.padding(bottom = 6.dp))
        }
    }
}

/** Minutes and seconds since a moment, counting. */
@Composable
private fun Elapsed(since: Instant) {
    val s = maxOf(0, Duration.between(since, now(Duration.ofSeconds(1), since)).seconds)
    Text(if (s < 3600) "%d:%02d".format(s / 60, s % 60) else "%d:%02d:%02d".format(s / 3600, s % 3600 / 60, s % 60), Step.Caption, ink = Inks.FgMuted, tabular = true, lines = 1)
}
