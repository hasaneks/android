package build.servera.app.pages.approve

import androidx.compose.animation.core.Animatable
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.asPaddingValues
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawing
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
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
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.layout.Layout
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.paneTitle
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.Constraints
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import androidx.compose.ui.window.DialogWindowProvider
import androidx.core.view.WindowCompat
import build.servera.app.frame.WhileSeen
import build.servera.app.model.LocalHome
import build.servera.app.model.OwnerCheck
import build.servera.app.push.PushNotices
import build.servera.core.APIError
import build.servera.core.Unread
import build.servera.core.approve.Approval
import build.servera.core.approve.answer
import build.servera.core.approve.approval
import build.servera.core.approve.approvals
import build.servera.core.attempt
import build.servera.design.Button
import build.servera.design.DrawnCheck
import build.servera.design.Ink
import build.servera.design.Inks
import build.servera.design.Kind
import build.servera.design.LocalDark
import build.servera.design.LocalWide
import build.servera.design.Mark
import build.servera.design.MarkMotion
import build.servera.design.Motion
import build.servera.design.Regular
import build.servera.design.Scale
import build.servera.design.Semibold
import build.servera.design.Step
import build.servera.design.Text
import build.servera.design.WorkButton
import build.servera.design.largeType
import build.servera.design.now
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.delay
import java.time.Duration
import java.util.UUID

/**
 * What an agent or a script wants to do, what the server knows about it, and the two answers (ADR 0108). It lies
 * over whatever is open, a dialog with something half typed too.
 */
@Composable
fun ApproveDialog(question: UUID, close: () -> Unit) = Dialog(close, DialogProperties(usePlatformDefaultWidth = false, decorFitsSystemWindows = false, dismissOnClickOutside = false)) {
    val dark = LocalDark.current
    val view = LocalView.current
    // A window of its own: the bars' signs have to stand out from its ground.
    SideEffect {
        val window = (view.parent as? DialogWindowProvider)?.window ?: return@SideEffect
        window.setDimAmount(0f)
        WindowCompat.getInsetsController(window, view).run { isAppearanceLightStatusBars = !dark; isAppearanceLightNavigationBars = !dark }
    }
    var at by remember(question) { mutableStateOf(question) }
    key(at) { Question(at) { next -> if (next == null) close() else at = next } }
}

/** It could not be read. `gone`: there is none, or it is not theirs to see. */
private class Unanswered(val why: String, val gone: Boolean)
/** Why the last answer did not count. `away`: Servera was not reached, which the next look at the question ends. */
private class Trouble(val why: String, val away: Boolean)

@Composable
private fun Question(id: UUID, go: (UUID?) -> Unit) {
    val home = LocalHome.current
    val client = home.client
    val haptics = LocalHapticFeedback.current
    var question by remember { mutableStateOf<Approval?>(null) }
    var unread by remember { mutableStateOf<Unanswered?>(null) }
    // The answer that is on its way.
    var answering by remember { mutableStateOf<Boolean?>(null) }
    // It was given on this page.
    var here by remember { mutableStateOf(false) }
    var trouble by remember { mutableStateOf<Trouble?>(null) }
    // The next question they can answer, once it is known whether there is one.
    var looked by remember { mutableStateOf(false) }
    var next by remember { mutableStateOf<UUID?>(null) }

    suspend fun load() {
        try {
            val fresh = client.approval(id)
            // An answer given meanwhile knows more.
            if (answering != null) return
            if (trouble?.away == true) trouble = null
            unread = null
            question = fresh
        } catch (e: CancellationException) { throw e } catch (e: Exception) {
            // What was read stands; an answer that does not arrive says so itself.
            if (question == null) unread = Unanswered(Approval.trouble(e), (e as? APIError)?.status == 404)
        }
    }

    /** One press is one answer. */
    suspend fun say(allow: Boolean, asked: Approval) {
        if (answering != null) return
        answering = allow
        trouble = null
        try {
            if (allow && !OwnerCheck.confirm(asked.reason, asked = true)) return
            try {
                question = client.answer(id, allow)
                here = true
            } catch (e: CancellationException) { throw e } catch (e: Exception) {
                // Someone else answered first, its time was over, or it was used: show that.
                attempt { client.approval(id) }?.let { question = it }
                trouble = Trouble(Approval.trouble(e), Unread.isAway(e))
            }
            home.model.loadNeeds()
        } finally { answering = null }
    }

    // It can be answered on another device, run out or be used while this page is open.
    WhileSeen(id) {
        while (true) {
            if (answering == null) load()
            if (question?.let { it.state != Approval.State.Waiting && !it.canTakeBack } == true || unread?.gone == true) break
            delay(3000)
        }
    }
    val waits = question?.let { it.state == Approval.State.Waiting }
    LaunchedEffect(waits) {
        if (waits != false) return@LaunchedEffect
        PushNotices.clear(home.installation.id, id)
        next = attempt { client.approvals() }?.firstOrNull { it.state == Approval.State.Waiting && it.canAnswer && it.id != id }?.id
        looked = true
    }
    LaunchedEffect(here) { if (here) haptics.performHapticFeedback(HapticFeedbackType.Confirm) }

    @Composable fun Answer(title: String, allow: Boolean, asked: Approval, modifier: Modifier) = WorkButton(
        title, scale = Scale.Tall, fill = true, goesOn = answering == allow, enabled = answering == null || answering == allow, modifier = modifier,
    ) { say(allow, asked) }
    @Composable fun Done(modifier: Modifier = Modifier) = Button("Done", scale = Scale.Tall, fill = true, modifier = modifier) { go(null) }
    // The question stays in the list.
    @Composable fun NotNow() = Button("Not Now", Kind.Ghost, modifier = Modifier.padding(top = 12.dp)) { go(null) }

    val asked = question
    val failed = unread
    Hung(loading = asked == null && failed == null, name = asked?.title ?: "Approval") {
        when {
            asked == null && failed == null -> Late { NotNow() }
            asked == null -> if (failed?.gone == true) {
                Head("Nothing to Allow", "There is no such question, or it is not yours to see.")
                Gap(32); Done()
            } else {
                Head("No Answer", failed?.why)
                Gap(32); WorkButton("Try Again", scale = Scale.Tall, fill = true) { load() }
                NotNow()
            }
            asked.state == Approval.State.Waiting -> {
                Head(asked.title)
                Gap(32)
                Column(verticalArrangement = Arrangement.spacedBy(8.dp)) { for (fact in asked.facts) Centred(fact, Step.Body, Inks.FgMuted) }
                if (asked.facts.isNotEmpty()) Gap(32)
                if (asked.canAnswer) {
                    Two({ Answer("Don’t Allow", false, asked, it) }, { Answer(asked.allowLabel, true, asked, it) })
                    NotNow()
                } else Done()
                Gap(16)
                val why = trouble
                if (why != null) Refused(why.why) else {
                    val now = now(Duration.ofMinutes(1), asked.createdAt)
                    Column(verticalArrangement = Arrangement.spacedBy(2.dp)) { for (line in asked.askedLines(maxOf(now, asked.createdAt))) Centred(line, Step.Caption, Inks.FgMuted) }
                }
            }
            else -> {
                Head(asked.title, asked.outcome(here))
                if (asked.state == Approval.State.Allowed) { Gap(32); DrawnCheck(40.dp, Inks.Success) }
                if (looked) {
                    val then = next
                    Gap(32)
                    val last: @Composable (Modifier) -> Unit = { m -> if (then != null) Button("Next Question", scale = Scale.Tall, fill = true, modifier = m) { go(then) } else Done(m) }
                    if (asked.canTakeBack) Two({ Answer("Take Back", false, asked, it) }, last) else last(Modifier)
                    if (then != null) NotNow()
                }
                val why = trouble
                if (asked.canTakeBack && why != null) { Gap(16); Refused(why.why) }
            }
        }
    }
}

/** The page: hung by its top, so that the mark and the title stand at one place in every state. */
@Composable
private fun Hung(loading: Boolean, name: String, content: @Composable ColumnScope.() -> Unit) = BoxWithConstraints(Modifier.fillMaxSize().background(Inks.Bg.color).semantics { paneTitle = name }) {
    val bars = WindowInsets.safeDrawing.asPaddingValues()
    val above = bars.calculateTopPadding()
    val top = if (largeType) 24.dp else maxOf(24.dp, maxHeight / 2 - 190.dp - above)
    Column(
        Modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(top = above + top, bottom = bars.calculateBottomPadding() + 48.dp, start = 24.dp, end = 24.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
    ) {
        val mark: @Composable () -> Unit = { Mark(Modifier.size(36.dp), if (loading) MarkMotion.Loop else MarkMotion.Still) }
        if (loading) Late(mark) else mark()
        Column(Modifier.widthIn(max = 360.dp).fillMaxWidth(), horizontalAlignment = Alignment.CenterHorizontally, content = content)
    }
}

@Composable private fun Gap(height: Int) = Spacer(Modifier.height(height.dp))

/** Nothing shows for the first moment, so that a quick answer does not flash. */
@Composable
private fun Late(content: @Composable () -> Unit) {
    val shown = remember { Animatable(0f) }
    LaunchedEffect(Unit) { delay(900); shown.animateTo(1f, Motion.surface()) }
    Box(Modifier.alpha(shown.value)) { content() }
}

@Composable
private fun Head(title: String, line: String? = null) {
    Gap(24)
    val large = LocalWide.current && title.length <= 24
    Centred(title, if (large) Step.Display else Step.Heading, Inks.Fg, header = true)
    if (line != null) { Gap(12); Centred(line, Step.Lead, Inks.FgMuted) }
}

@Composable
private fun Refused(why: String) = Box(Modifier.semantics { liveRegion = LiveRegionMode.Assertive }) { Centred(why, Step.Caption, Inks.Danger) }

/** Two buttons of one width side by side, or under each other where the words are too large for that. */
@Composable
private fun Two(first: @Composable (Modifier) -> Unit, second: @Composable (Modifier) -> Unit) =
    if (largeType) Column(verticalArrangement = Arrangement.spacedBy(10.dp)) { first(Modifier); second(Modifier) }
    else Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) { first(Modifier.weight(1f)); second(Modifier.weight(1f)) }

/** Centred text whose lines are about as long as each other: as narrow as it can be without one more line. */
@Composable
private fun Centred(text: String, step: Step, ink: Ink, header: Boolean = false) = Layout(
    { Text(text, step, if (header) Semibold else Regular, ink, align = TextAlign.Center, header = header) }, Modifier.fillMaxWidth(),
) { parts, room ->
    val width = room.maxWidth
    val height = parts[0].minIntrinsicHeight(width)
    var least = width / 2
    var most = width
    while (most - least > 2) {
        val middle = (least + most) / 2
        if (parts[0].minIntrinsicHeight(middle) > height) least = middle else most = middle
    }
    val placed = parts[0].measure(Constraints(maxWidth = most))
    layout(width, placed.height) { placed.place((width - placed.width) / 2, 0) }
}
