package build.servera.design

import androidx.compose.animation.core.FastOutSlowInEasing
import androidx.compose.animation.core.RepeatMode
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.rememberInfiniteTransition
import androidx.compose.animation.core.tween
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import build.servera.core.Tone
import build.servera.core.Unread
import kotlinx.coroutines.delay
import java.time.Duration
import java.time.Instant

/** What a place is for, and the first thing to do there. */
@Composable
fun EmptyState(title: String, text: String? = null, modifier: Modifier = Modifier, action: (@Composable () -> Unit)? = null) {
    Column(modifier.fillMaxWidth().padding(horizontal = 24.dp, vertical = 64.dp), horizontalAlignment = Alignment.CenterHorizontally) {
        Text(title, Step.Title, Semibold, Inks.Fg, align = TextAlign.Center, header = true)
        if (text != null) Text(text, Step.Body, ink = Inks.FgMuted, align = TextAlign.Center, modifier = Modifier.padding(top = 6.dp).widthIn(max = 384.dp))
        if (action != null) Row(Modifier.padding(top = 20.dp), Arrangement.spacedBy(8.dp)) { action() }
    }
}

/** A page, or a large part of one, that could not be read: what happened, and one way on. */
@Composable
fun PageError(message: String, title: String = "This could not be read", retry: suspend () -> Unit) {
    val all = Unread.saysAll(message)
    EmptyState(if (all) message else title, if (all) null else message) { WorkButton("Try Again", action = retry) }
}

/** A row in place of what could not be read, with its way to try again. */
@Composable
fun UnreadRow(title: String, why: String, retry: suspend () -> Unit) =
    PaneRow(title, note = why, tone = Tone.Danger, trail = { WorkButton("Try Again", scale = Scale.Small, action = retry) })

/** One bar where a word or a picture will be. */
@Composable
fun Skeleton(width: Dp? = null, height: Dp = 12.dp, radius: Dp = Corner.Xs.dp, modifier: Modifier = Modifier) {
    val dim = if (stillMotion) 0.7f else rememberInfiniteTransition("shimmer").animateFloat(0.55f, 1f, infiniteRepeatable(tween(800, easing = FastOutSlowInEasing), RepeatMode.Reverse), "shimmer").value
    Box(modifier.then(if (width == null) Modifier.fillMaxWidth() else Modifier.width(width)).height(height).alpha(dim).background(Inks.Surface3.color, RoundedCornerShape(minOf(radius, height / 2))))
}

/** Nothing shows for the first moment, so a quick answer does not flash. */
@Composable
fun AfterAMoment(modifier: Modifier = Modifier, content: @Composable () -> Unit) {
    var shown by remember { mutableStateOf(false) }
    LaunchedEffect(Unit) { delay(200); shown = true }
    val alpha by animateFloatAsState(if (shown) 1f else 0f, Motion.press(), label = "wait")
    Box(modifier.alpha(alpha)) { content() }
}

/** A pane on its way: as many rows as it is likely to have. */
@Composable
fun SkeletonRows(count: Int = 4, marks: Boolean = false) = AfterAMoment(Modifier.clearAndSetSemantics { contentDescription = "Loading" }) {
    Pane {
        repeat(count) { i ->
            Row(Modifier.height(Size.Row).padding(horizontal = 20.dp), Arrangement.spacedBy(16.dp), Alignment.CenterVertically) {
                if (marks) Skeleton(20.dp, 20.dp, 10.dp)
                Skeleton(listOf(160.dp, 224.dp, 128.dp, 192.dp)[i % 4])
            }
        }
    }
}

/** What a page shows while it is read, when it could not be, and when it is there. */
@Composable
fun <T : Any> Loaded(value: T?, failure: String? = null, retry: suspend () -> Unit, waiting: @Composable () -> Unit = { SkeletonRows() }, content: @Composable (T) -> Unit) {
    if (value != null) content(value) else if (failure != null) PageError(failure, retry = retry) else waiting()
}

/** The time now, for what counts or ages: read again every so often, and standing still while nobody can say that it goes on. */
@Composable
fun now(every: Duration, from: Instant? = null): Instant {
    var now by remember { mutableStateOf(Instant.now()) }
    val away = LocalAway.current
    LaunchedEffect(every, away, from) {
        while (!away) {
            now = Instant.now()
            // On the second of what it counts.
            val past = maxOf(0, Duration.between(from ?: now, now).toMillis()) % every.toMillis()
            delay(every.toMillis() - past + 10)
        }
    }
    return now
}
