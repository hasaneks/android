package build.servera.design

import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.LinearEasing
import androidx.compose.animation.core.RepeatMode
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.rememberInfiniteTransition
import androidx.compose.animation.core.tween
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.interaction.collectIsHoveredAsState
import androidx.compose.foundation.interaction.collectIsPressedAsState
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.compositionLocalOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.rotate
import androidx.compose.ui.draw.scale
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size as Area
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.PathMeasure
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.StrokeJoin
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.stateDescription
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch

/** One filled button to a page at most, the rest a step from the ground. */
enum class Kind { Primary, Secondary, Ghost, Danger, Destructive }
enum class Scale { Small, Regular, Tall }

/** Buttons at the foot of a sheet on a phone take its whole width. */
val LocalFills = compositionLocalOf { false }
/** What a button began goes on when the page it was on is gone: the installation's own scope. */
val LocalWork = staticCompositionLocalOf<CoroutineScope?> { null }

/** A double click's second press is not for what comes next. */
const val DOUBLE_CLICK = 500L

/** The design's button: round. */
@Composable
fun Button(
    title: String, kind: Kind = Kind.Secondary, scale: Scale = Scale.Regular, icon: Icons? = null, fill: Boolean = false, enabled: Boolean = true,
    modifier: Modifier = Modifier, /** It opens a menu. */ opens: Boolean = false, onClick: () -> Unit,
) = Pill(kind, scale, fill, enabled, false, modifier, onClick) {
    if (icon != null) Icon(icon, if (scale == Scale.Tall) 20.dp else 16.dp)
    Text(title, lines = if (scale == Scale.Tall && largeType) 3 else 1)
    if (opens) Icon(Icons.ChevronDown, 14.dp)
}

@Composable
internal fun Pill(
    kind: Kind, scale: Scale, fill: Boolean, enabled: Boolean, working: Boolean, modifier: Modifier, onClick: () -> Unit, label: @Composable () -> Unit,
) {
    val touch = remember { MutableInteractionSource() }
    val pressed by touch.collectIsPressedAsState()
    val hovered by touch.collectIsHoveredAsState()
    val main = kind == Kind.Primary || kind == Kind.Danger
    // A main button that cannot be pressed goes quiet; while it works it keeps its colour.
    val quiet = !enabled && !working && main
    val ink = when {
        quiet -> Inks.FgSubtle.color
        kind == Kind.Primary -> Inks.AccentFg.color
        kind == Kind.Secondary -> Inks.Fg.color
        kind == Kind.Ghost -> if (hovered || pressed) Inks.Fg.color else Inks.FgMuted.color
        kind == Kind.Danger -> Color.White
        else -> Inks.Danger.color
    }
    val over = hovered || pressed
    val ground = when {
        quiet -> Inks.Surface3.color
        kind == Kind.Primary -> if (over) Inks.AccentHover.color else Inks.Accent.color
        kind == Kind.Secondary -> if (over) Inks.Surface3.color else Inks.Surface2.color
        kind == Kind.Ghost -> if (over) Inks.Surface2.color else Color.Transparent
        kind == Kind.Danger -> Inks.DangerFill.color
        else -> if (over) Inks.DangerSoft.color else Inks.Surface2.color
    }
    val shown by animateColorAsState(ground, Motion.press(), label = "ground")
    val size by animateFloatAsState(if (pressed && kind != Kind.Ghost) 0.98f else 1f, Motion.press(), label = "press")
    val height = when (scale) { Scale.Small -> Size.Small; Scale.Regular -> Size.Button; Scale.Tall -> Size.Tall }
    // A small one still takes a finger.
    Box(
        modifier.then(if (fill) Modifier.fillMaxWidth() else Modifier)
            .clickable(touch, null, enabled && !working, role = Role.Button, onClick = onClick)
            .heightIn(min = if (scale == Scale.Tall) Size.Tall else Size.Target),
        contentAlignment = Alignment.Center,
    ) {
        Row(
            Modifier.scale(size).alpha(if (!enabled && !working && !main) 0.5f else 1f).then(if (fill) Modifier.fillMaxWidth() else Modifier)
                .clip(CircleShape).background(shown).heightIn(min = height)
                .padding(horizontal = when (scale) { Scale.Small -> 14.dp; Scale.Regular -> 16.dp; Scale.Tall -> 20.dp }, vertical = 4.dp),
            Arrangement.spacedBy(if (scale == Scale.Small) 6.dp else 8.dp, Alignment.CenterHorizontally), Alignment.CenterVertically,
        ) {
            CompositionLocalProvider(
                LocalInk provides ink,
                LocalStep provides ((when (scale) { Scale.Small -> Step.Caption; Scale.Regular -> Step.Body; Scale.Tall -> Step.Lead }) to Medium), content = label,
            )
        }
    }
}

/**
 * A button that does its work itself: it shows that it is working, answers in place when it is done
 * ("Saved"), and says what went wrong in a toast.
 */
@Composable
fun WorkButton(
    title: String, kind: Kind = Kind.Secondary, scale: Scale = Scale.Regular, icon: Icons? = null, fill: Boolean = false, done: String? = null,
    /** What it began goes on at the server. */
    goesOn: Boolean = false,
    enabled: Boolean = true, modifier: Modifier = Modifier, action: suspend () -> Unit,
) {
    var pressed by remember { mutableStateOf(false) }
    var finished by remember { mutableStateOf(false) }
    val working = pressed || goesOn
    val latest by rememberUpdatedState(action)
    val toasts = LocalToasts.current
    val wants = LocalWants.current
    val fills = LocalFills.current
    val haptics = LocalHapticFeedback.current
    val own = rememberCoroutineScope()
    val scope = LocalWork.current ?: own
    val main = kind == Kind.Primary || kind == Kind.Danger

    val press: () -> Unit = press@{
        if (main && wants?.isMissing() == true) return@press
        if (working || finished) return@press
        pressed = true
        // What went wrong before is being tried again.
        toasts?.forgetFailures()
        val at = System.nanoTime()
        scope.launch {
            try {
                latest()
                // A server beside one answers within a double click, whose second press is not for the next work.
                val rest = DOUBLE_CLICK - (System.nanoTime() - at) / 1_000_000
                if (rest > 0) delay(rest)
                pressed = false
                if (done != null) {
                    finished = true
                    haptics.performHapticFeedback(HapticFeedbackType.Confirm)
                    delay(1600)
                    finished = false
                }
            } catch (e: CancellationException) {
                pressed = false
            } catch (e: Exception) {
                pressed = false
                toasts?.fail(e)
            }
        }
    }
    val returns = LocalReturns.current
    if (main && returns != null) {
        val now by rememberUpdatedState(press)
        val may by rememberUpdatedState(enabled)
        LaunchedEffect(returns) { returns.pressed.collect { if (may) now() } }
    }
    Pill(kind, if (fills) Scale.Tall else scale, fill || fills, enabled, working, modifier.semantics { if (working) stateDescription = "Working" }, press) {
        // Its words keep their room, so nothing beside it moves.
        val words by animateFloatAsState(if (working) 0f else 1f, if (working) tween(MotionTokens.PressTime, 200) else tween(0), label = "words")
        Box(contentAlignment = Alignment.Center) {
            Row(Modifier.alpha(words), Arrangement.spacedBy(if (scale == Scale.Small) 6.dp else 8.dp), Alignment.CenterVertically) {
                if (finished) DrawnCheck(14.dp) else if (icon != null) Icon(icon, 16.dp)
                Text(if (finished) done ?: title else title, lines = 1)
            }
            if (working) Spinner(14.dp, Modifier.alpha(1 - words))
        }
    }
}

/** A round button with one mark. */
@Composable
fun IconButton(
    icon: Icons, label: String, size: Dp = Size.Icon, filled: Boolean = false, enabled: Boolean = true, ink: Ink? = null, modifier: Modifier = Modifier, onClick: () -> Unit,
) = Round(label, filled, enabled, modifier.size(if (filled) Size.Button else Size.Target), onClick) {
    Icon(icon, size, ink ?: if (filled) Inks.Fg else Inks.FgMuted)
}

/** Something that is pressed, on the ground a round button takes under a finger. */
@Composable
fun Round(
    label: String?, filled: Boolean = false, enabled: Boolean = true, modifier: Modifier = Modifier, onClick: () -> Unit,
    touch: MutableInteractionSource = remember { MutableInteractionSource() }, content: @Composable () -> Unit,
) {
    val pressed by touch.collectIsPressedAsState()
    val hovered by touch.collectIsHoveredAsState()
    val over = pressed || hovered
    val ground by animateColorAsState(
        if (filled) (if (over) Inks.Surface3 else Inks.Surface2).color else if (over) Inks.Surface2.color else Inks.Surface2.color.copy(alpha = 0f), Motion.press(), label = "ground",
    )
    val size by animateFloatAsState(if (pressed) 0.96f else 1f, Motion.press(), label = "press")
    Box(
        modifier.scale(size).alpha(if (enabled) 1f else 0.5f).clip(CircleShape).background(ground)
            .clickable(touch, null, enabled, role = Role.Button, onClick = onClick)
            .then(if (label != null) Modifier.semantics { contentDescription = label } else Modifier),
        contentAlignment = Alignment.Center,
    ) { content() }
}

/** A round button that steps something: held down it goes on, faster the longer it is held, until it is let go or can go no further. */
@Composable
fun StepButton(icon: Icons, label: String, size: Dp = 16.dp, enabled: Boolean = true, step: () -> Unit) {
    val touch = remember { MutableInteractionSource() }
    val pressed by touch.collectIsPressedAsState()
    val latest by rememberUpdatedState(step)
    // Letting go of it is a press too, which is not for another step.
    var went by remember { mutableStateOf(false) }
    LaunchedEffect(pressed) {
        // Also when it is let go of beside the button, or can go no further: no press comes then, and the next one counts.
        went = false
        if (!pressed) return@LaunchedEffect
        delay(400)
        went = true
        var pause = 150L
        while (true) { latest(); delay(pause); pause = (pause - 10).coerceAtLeast(50) }
    }
    Round(label, enabled = enabled, modifier = Modifier.size(Size.Target), onClick = { if (!went) step(); went = false }, touch = touch) { Icon(icon, size, Inks.FgMuted) }
}

/** Work under way, where a word would be too much. */
@Composable
fun Spinner(size: Dp = 16.dp, modifier: Modifier = Modifier) {
    val turn by rememberInfiniteTransition("spinner").animateFloat(0f, 360f, infiniteRepeatable(tween(800, easing = LinearEasing), RepeatMode.Restart), "turn")
    val color = LocalInk.current
    Canvas(modifier.size(size).rotate(turn).semantics { contentDescription = "Working" }) {
        val line = maxOf(1.5.dp.toPx(), this.size.width / 9)
        drawArc(color, 0f, 259f, false, Offset(line / 2, line / 2), Area(this.size.width - line, this.size.height - line), style = Stroke(line, cap = StrokeCap.Round))
    }
}

/** A check that draws itself: it is done. */
@Composable
fun DrawnCheck(size: Dp = 16.dp, ink: Ink? = null, modifier: Modifier = Modifier) {
    val drawn = remember { Animatable(0f) }
    LaunchedEffect(Unit) { drawn.animateTo(1f, tween(320, easing = MotionTokens.EaseOutSoft)) }
    val color = ink?.color ?: LocalInk.current
    Canvas(modifier.size(size)) {
        val s = this.size.width / 16
        val whole = Path().apply { moveTo(3.5f * s, 8.5f * s); lineTo(6.5f * s, 11.5f * s); lineTo(12.5f * s, 4.5f * s) }
        val measure = PathMeasure().apply { setPath(whole, false) }
        val part = Path()
        measure.getSegment(0f, measure.length * drawn.value, part, true)
        drawPath(part, color, style = Stroke(2 * s, cap = StrokeCap.Round, join = StrokeJoin.Round))
    }
}
