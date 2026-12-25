package build.servera.app.pages.backups

import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.animateDpAsState
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.snap
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.detectVerticalDragGestures
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.wrapContentHeight
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.selection.selectableGroup
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.runtime.snapshotFlow
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawWithContent
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.BlendMode
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.CompositingStrategy
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.graphics.TransformOrigin
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.input.key.KeyEventType
import androidx.compose.ui.input.key.key
import androidx.compose.ui.input.key.onPreviewKeyEvent
import androidx.compose.ui.input.key.type
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.layout
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.CustomAccessibilityAction
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.customActions
import androidx.compose.ui.semantics.selected
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.stateDescription
import androidx.compose.ui.text.SpanStyle
import androidx.compose.ui.text.TextRange
import androidx.compose.ui.text.buildAnnotatedString
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.input.TextFieldValue
import androidx.compose.ui.text.withStyle
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.min
import build.servera.core.Format
import build.servera.core.backups.BackupReach
import build.servera.core.backups.BackupTime
import build.servera.core.backups.Clocks
import build.servera.core.backups.DeployedAround
import build.servera.core.backups.KeptBackup
import build.servera.core.backups.MomentEvent
import build.servera.core.backups.MomentSpan
import build.servera.core.backups.MomentTimeline
import build.servera.core.backups.at
import build.servera.core.backups.firstMoment
import build.servera.core.backups.moment
import build.servera.core.held
import build.servera.core.words
import build.servera.design.CancelButton
import build.servera.design.Choice
import build.servera.design.Corner
import build.servera.design.DialogFrame
import build.servera.design.DigitKeys
import build.servera.design.Digits
import build.servera.design.Inks
import build.servera.design.Kind
import build.servera.design.LocalDismiss
import build.servera.design.LocalReturns
import build.servera.design.LocalWide
import build.servera.design.Medium
import build.servera.design.Motion
import build.servera.design.PickerButton
import build.servera.design.Semibold
import build.servera.design.Size
import build.servera.design.Skeleton
import build.servera.design.Step
import build.servera.design.Text
import build.servera.design.WorkButton
import build.servera.design.fieldGround
import build.servera.design.now
import build.servera.design.stillMotion
import build.servera.design.type
import java.time.Duration
import java.time.Instant
import java.time.ZoneId
import java.time.temporal.ChronoUnit
import kotlin.math.roundToInt
import kotlinx.coroutines.flow.first

/**
 * Restore, for a database that can go back to any second: a moment is chosen, by its time or by what happened
 * around it, and becomes a new database. The moment of a backup can also go over this one. `first` is the
 * backup that was picked in the list.
 */
@Composable
fun MomentDialog(subject: BackupSubject, reach: BackupReach, list: List<KeptBackup>, first: KeptBackup?, keeper: BackupKeeper, beside: (Instant) -> Unit, over: (KeptBackup) -> Unit) {
    val dismiss = LocalDismiss.current
    val wide = LocalWide.current
    /** Over the database itself, where the moment is one of a backup. */
    var replacing by remember { mutableStateOf(false) }
    // What is said beside it stays true while the dialog is open.
    val now = now(Duration.ofSeconds(5))
    val opened = remember { MomentSpan(reach.from ?: Instant.now(), reach.to ?: Instant.now()) }
    var chosen by remember { mutableStateOf(first?.moment) }
    /** What stands in the field while it is written, and is not a moment's own time yet. */
    var typed by remember { mutableStateOf<String?>(null) }
    /** Restore was pressed with a time that is none: its field gets the keyboard. */
    var asked by remember { mutableIntStateOf(0) }
    LaunchedEffect(Unit) { if (keeper.deployed == null) keeper.loadDeployed() }

    val deployed = keeper.deployed
    val span = remember(reach.from, reach.to, now) { MomentSpan(reach.from ?: opened.from, reach.to ?: now) }
    val around = remember(deployed, list, span) { (deployed ?: DeployedAround()).happenings(list, span) }
    // Until one is chosen, it is the one before the last change, as soon as that is known.
    val moment = chosen ?: around.firstMoment(opened)
    val timeline = remember(around, span) { MomentTimeline(around, span, deployed?.since, now, ends = reach.to != null) }
    val until = reach.to
    val wrong = when {
        typed?.let { Clocks.parse(it) == null } == true -> "Write a time like 14:02 or 14:02:11"
        moment < span.from -> "The first moment is ${BackupTime.inSentence(span.from, now, seconds = true)}"
        moment > span.to -> if (until == null) "This is still to come" else "The last moment is ${BackupTime.inSentence(span.to, now, seconds = true)}"
        else -> null
    }
    val name = subject.name
    val backup = if (subject.running) list.at(moment) else null
    val replaces = replacing && backup != null
    fun choose(to: Instant) { typed = null; chosen = span.clamp(to) }

    DialogFrame("Restore $name", actions = listOf({ CancelButton() }, {
        WorkButton("Restore", if (replaces) Kind.Danger else Kind.Primary, modifier = Modifier.testTag("restore-moment")) {
            if (wrong != null) { asked++; return@WorkButton }
            if (!confirmsRestore(name)) return@WorkButton
            dismiss()
            if (replaces) over(backup) else beside(moment)
        }
    })) {
        val zone = ZoneId.systemDefault()
        @Composable fun fields(day: Modifier) = Row(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalAlignment = Alignment.CenterVertically) {
            MomentField(typed ?: Format.time(moment), wrong != null, asked, Modifier.width(if (wide) 112.dp else 128.dp * LocalDensity.current.fontScale.coerceIn(1f, 1.55f)), write = { text ->
                if (text != Format.time(moment)) { typed = text; Clocks.moment(moment.atZone(zone).toLocalDate(), text)?.let { chosen = it } }
            }, step = { unit, by -> choose(moment.atZone(zone).plus(by, unit).toInstant()) }, left = { if (wrong == null) typed = null })
            PickerButton(
                "Day", moment.atZone(zone).toLocalDate(), span.days.map { it to Format.dayLabel(it.atTime(12, 0).atZone(zone).toInstant(), now) }, asField = true, modifier = day,
            ) { choose(Clocks.moment(it, Format.time(moment)) ?: moment) }
        }
        @Composable fun says(modifier: Modifier = Modifier) = Text(wrong ?: Format.ago(moment, now), Step.Body, ink = if (wrong == null) Inks.FgMuted else Inks.Danger, tabular = true, modifier = modifier)
        Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
            if (wide) Row(horizontalArrangement = Arrangement.spacedBy(16.dp), verticalAlignment = Alignment.CenterVertically) { fields(Modifier.width(148.dp)); says(Modifier.weight(1f)) }
            else Column(verticalArrangement = Arrangement.spacedBy(8.dp)) { fields(Modifier.weight(1f)); says() }
            // The rail measures in lines of one height: text grows as far as those have room. It goes to the dialog's edges.
            val density = LocalDensity.current
            CompositionLocalProvider(LocalDensity provides Density(density.density, minOf(density.fontScale, 1.25f))) {
                Box(Modifier.height(RAIL).layout { measurable, constraints ->
                    val width = constraints.maxWidth + 48.dp.roundToPx()
                    val placed = measurable.measure(constraints.copy(minWidth = width, maxWidth = width))
                    layout(constraints.maxWidth, placed.height) { placed.place(-24.dp.roundToPx(), 0) }
                }) { if (deployed == null) MomentWaiting() else MomentRail(timeline, moment, span, ::choose) }
            }
            Column(Modifier.selectableGroup(), Arrangement.spacedBy(8.dp)) {
                Choice("Into a new database", !replaces, "$name itself is not changed.") { replacing = false }
                Choice("Over $name", replaces, if (!subject.running) "Only while it runs." else if (backup == null) "Only from a backup." else subject.outlives, enabled = backup != null) { replacing = true }
            }
        }
    }
}

/** The time, to the second. An arrow key changes the part of it the caret stands in. */
@Composable
private fun MomentField(text: String, wrong: Boolean, asked: Int, modifier: Modifier, write: (String) -> Unit, step: (ChronoUnit, Long) -> Unit, left: () -> Unit) {
    var focused by remember { mutableStateOf(false) }
    val focus = remember { FocusRequester() }
    val returns = LocalReturns.current
    var value by remember { mutableStateOf(TextFieldValue(text)) }
    // A moment chosen elsewhere is written here; what is marked stays marked.
    val shown = if (value.text == text) value else value.copy(text, TextRange(value.selection.start.coerceAtMost(text.length), value.selection.end.coerceAtMost(text.length)))
    LaunchedEffect(asked) { if (asked > 0) focus.requestFocus() }
    DigitKeys(Digits.Time) { BasicTextField(
        shown, { value = it; if (it.text != text) write(it.text) },
        modifier.focusRequester(focus).testTag("moment-time").semantics { contentDescription = "Time" }
            .onFocusChanged { if (focused && !it.isFocused) left(); focused = it.isFocused }
            .onPreviewKeyEvent { press ->
                if (press.key != Key.DirectionUp && press.key != Key.DirectionDown) return@onPreviewKeyEvent false
                if (press.type == KeyEventType.KeyDown) {
                    val at = shown.selection.min
                    step(if (at <= 2) ChronoUnit.HOURS else if (at <= 5) ChronoUnit.MINUTES else ChronoUnit.SECONDS, if (press.key == Key.DirectionUp) 1 else -1)
                    val start = if (at <= 2) 0 else if (at <= 5) 3 else 6
                    if (text.length >= start + 2) value = shown.copy(selection = TextRange(start, start + 2))
                }
                true
            },
        textStyle = type(Step.Body, color = Inks.Fg.color).copy(fontFeatureSettings = "tnum"), singleLine = true, cursorBrush = SolidColor(Inks.Fg.color),
        keyboardOptions = KeyboardOptions(autoCorrectEnabled = false, keyboardType = KeyboardType.Text, imeAction = ImeAction.Done), keyboardActions = KeyboardActions { returns?.press() },
        decorationBox = { inner -> Box(Modifier.fieldGround(focused, wrong).heightIn(min = Size.Field).padding(horizontal = 14.dp), Alignment.CenterStart) { inner() } },
    ) }
}

private val RAIL = 320.dp
private val LINE = 46.dp
/** The place of the moment among the lines: they part for it. */
private val CUT = 36.dp
private val PAD = 16.dp

/**
 * What happened to the database, newest first, parted at the chosen moment. What stands above it came later,
 * and is not in what is restored. The moment itself can be taken and moved through the lines.
 */
@Composable
private fun MomentRail(timeline: MomentTimeline, moment: Instant, span: MomentSpan, choose: (Instant) -> Unit) {
    val density = LocalDensity.current
    val still = stillMotion
    val haptics = LocalHapticFeedback.current
    val scroll = rememberScrollState()
    /** Where the hand holds the moment, in pixels, while it does. */
    var held by remember { mutableStateOf<Float?>(null) }
    var settled by remember { mutableStateOf(false) }
    val line = with(density) { LINE.toPx() }
    val cut = with(density) { CUT.toPx() }
    val pad = with(density) { PAD.toPx() }
    val after = timeline.after(moment)
    val y = pad + after * line
    val spot = remember { Animatable(y) }
    LaunchedEffect(after) { if (held != null) haptics.performHapticFeedback(HapticFeedbackType.SegmentTick) }
    LaunchedEffect(y, held == null) { if (held == null) { if (still || !settled) spot.snapTo(y) else spot.animateTo(y, Motion.panel()) } }
    // Brings the moment into view when it stands outside of it.
    LaunchedEffect(y, held == null) {
        val height = with(density) { RAIL.toPx() }
        if (held == null && (!settled || y < scroll.value + line || y + cut > scroll.value + height - line)) {
            val to = maxOf(0f, y + cut / 2 - height / 2).roundToInt()
            if (settled && !still) scroll.animateScrollTo(to, Motion.panel()) else { snapshotFlow { scroll.maxValue }.first { it != Int.MAX_VALUE }; scroll.scrollTo(to) }
        }
        settled = true
    }
    val now by rememberUpdatedState(Triple(timeline, y, choose))
    Box(
        Modifier.fillMaxSize().semantics { contentDescription = "What happened, newest first" }.graphicsLayer { compositingStrategy = CompositingStrategy.Offscreen }.drawWithContent {
            drawContent()
            drawRect(Brush.verticalGradient(listOf(Color.Transparent, Color.Black), 0f, 16.dp.toPx()), size = size.copy(height = 16.dp.toPx()), blendMode = BlendMode.DstIn)
            val from = size.height - 32.dp.toPx()
            drawRect(Brush.verticalGradient(listOf(Color.Black, Color.Transparent), from, size.height), Offset(0f, from), size.copy(height = 32.dp.toPx()), blendMode = BlendMode.DstIn)
        }.onPreviewKeyEvent { press ->
            val moments = timeline.lines.mapNotNull { it.moment }
            val next = when (press.key) {
                Key.DirectionDown -> moments.firstOrNull { it < moment }
                Key.DirectionUp -> moments.lastOrNull { it > moment }
                Key.MoveHome -> moments.firstOrNull()
                Key.MoveEnd -> moments.lastOrNull()
                else -> return@onPreviewKeyEvent false
            }
            if (press.type == KeyEventType.KeyDown && next != null) choose(next)
            true
        }.verticalScroll(scroll),
    ) {
        Box(Modifier.fillMaxWidth().height(PAD * 2 + CUT + LINE * timeline.lines.size)) {
            Column(Modifier.padding(top = PAD)) {
                timeline.lines.forEachIndexed { i, l -> key(l.id) {
                    val lost = i < after
                    val shift by animateDpAsState(if (lost) 0.dp else CUT, if (still) snap() else Motion.panel(), label = "parts")
                    MomentRow(l, l.moment == moment, lost, opens = i == 0 || !timeline.lines[i - 1].told, closes = i == timeline.lines.lastIndex || !timeline.lines[i + 1].told, Modifier.offset { IntOffset(0, shift.roundToPx()) }, choose)
                } }
            }
            val grown by animateFloatAsState(if (held == null) 1f else 1.12f, Motion.press(), label = "held")
            Row(
                Modifier.offset { IntOffset(0, (held ?: spot.value).roundToInt()) }.fillMaxWidth().height(CUT).padding(start = 16.dp, end = 24.dp).testTag("moment-marker")
                    .clearAndSetSemantics {
                        contentDescription = "The moment"
                        stateDescription = "${Format.dayLabel(moment)}, ${Format.time(moment)}"
                        customActions = listOf(
                            CustomAccessibilityAction("A minute later") { choose(moment.plusSeconds(60)); true },
                            CustomAccessibilityAction("A minute earlier") { choose(moment.minusSeconds(60)); true },
                        )
                    },
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Box(
                    // Taken by its time alone: beside it, the rail scrolls.
                    Modifier.pointerInput(span) {
                        detectVerticalDragGestures(onDragStart = { held = now.second }, onDragEnd = { held = null }, onDragCancel = { held = null }) { change, by ->
                            change.consume()
                            val lines = now.first
                            val top = ((held ?: now.second) + by).coerceIn(pad + line, pad + lines.lines.size * line)
                            held = top
                            now.third(lines.moment(((top - pad) / line).toDouble(), span))
                        }
                    }.graphicsLayer { scaleX = grown; scaleY = grown; transformOrigin = TransformOrigin(0f, 0.5f) }
                        .fillMaxHeight(), Alignment.Center,
                ) {
                    Text(Format.time(moment), Step.Caption, Semibold, Inks.AccentFg, Modifier.background(Inks.Accent.color, CircleShape).height(24.dp).wrapContentHeight().padding(horizontal = 9.dp), tabular = true, lines = 1)
                }
                Box(Modifier.weight(1f).height(2.dp).background(Inks.Accent.color, RoundedCornerShape(topEnd = 1.dp, bottomEnd = 1.dp)))
            }
        }
    }
}

/** One thing that happened, on the rail; or a day's name. `opens`, `closes`: the rail begins at it, or ends. */
@Composable
private fun MomentRow(line: MomentTimeline.Line, on: Boolean, lost: Boolean, opens: Boolean, closes: Boolean, modifier: Modifier, choose: (Instant) -> Unit) {
    val clock = 60.dp * LocalDensity.current.fontScale.coerceAtLeast(1f)
    @Composable fun told(at: Instant?, words: String, detail: String?, open: Boolean, quiet: Boolean = true) {
        val rail = Inks.BorderStrong.color
        val dot = (if (open || lost) Inks.FgSubtle else Inks.Fg).color
        val ground = Inks.Surface.color
        Row(
            modifier.fillMaxWidth().padding(horizontal = 16.dp).height(LINE).clip(RoundedCornerShape(Corner.Control.dp)).clickable(enabled = line.moment != null) { line.moment?.let(choose) }
                .semantics { selected = on }.padding(horizontal = 8.dp),
            Arrangement.spacedBy(12.dp), Alignment.CenterVertically,
        ) {
            // To the second, as the moment itself: one of the same minute then stands on the side it belongs to.
            Text(at?.let { Format.time(it) }.orEmpty(), Step.Caption, ink = if (lost) Inks.FgSubtle else Inks.FgMuted, tabular = true, lines = 1, modifier = Modifier.width(clock))
            Canvas(Modifier.width(16.dp).fillMaxHeight()) {
                val x = size.width / 2 - 0.5.dp.toPx()
                if (!opens) drawRect(rail, Offset(x, 0f), size.copy(1.dp.toPx(), size.height / 2))
                if (!closes) drawRect(rail, Offset(x, size.height / 2), size.copy(1.dp.toPx(), size.height / 2))
                drawCircle(ground, 8.dp.toPx())
                if (open) drawCircle(dot, 3.25.dp.toPx(), style = Stroke(1.5.dp.toPx())) else drawCircle(dot, 4.dp.toPx())
            }
            val beside = (if (lost) Inks.FgSubtle else Inks.FgMuted).color
            Text(buildAnnotatedString { append(words); if (detail != null) withStyle(SpanStyle(beside)) { append("  $detail") } }, Step.Body, ink = if (lost || quiet) Inks.FgSubtle else Inks.Fg, lines = 1, modifier = Modifier.weight(1f))
        }
    }
    when (val kind = line.kind) {
        is MomentTimeline.Kind.Day -> Text(kind.name, Step.Caption, Medium, Inks.FgMuted, modifier.fillMaxWidth().padding(horizontal = 24.dp).height(LINE).wrapContentHeight(), header = true)
        MomentTimeline.Kind.Gap -> Text("Deployments before this are not listed", Step.Caption, ink = Inks.FgSubtle, modifier = modifier.fillMaxWidth().padding(start = 24.dp + clock + 32.dp).height(LINE).wrapContentHeight())
        is MomentTimeline.Kind.End -> told(if (kind.now) null else line.at, if (kind.now) "Now" else "The last moment", null, open = true)
        MomentTimeline.Kind.Start -> told(line.at, "The first moment", null, open = true)
        is MomentTimeline.Kind.Happening -> kind.event.let { told(it.at, it.words, it.detail, open = it.kind == MomentEvent.Kind.Backup, quiet = false) }
    }
}

/** The lines on their way. */
@Composable
private fun MomentWaiting() = Column(Modifier.fillMaxSize().padding(horizontal = 24.dp).padding(top = 16.dp).clearAndSetSemantics { contentDescription = "Loading" }) {
    for (width in listOf(48, 96, 256, 48, 208, 144, 240)) Box(Modifier.height(40.dp).padding(start = if (width == 48) 0.dp else 92.dp), Alignment.CenterStart) { Skeleton(width.dp) }
}
