package build.servera.app.entrance

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.runtime.withFrameNanos
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.drawscope.clipPath
import androidx.compose.ui.graphics.drawscope.drawIntoCanvas
import androidx.compose.ui.graphics.drawscope.scale
import androidx.compose.ui.graphics.drawscope.translate
import androidx.compose.ui.graphics.nativeCanvas
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.lifecycle.repeatOnLifecycle
import build.servera.design.Inks
import build.servera.design.LocalDark
import build.servera.design.MarkShapes
import build.servera.design.stillMotion
import kotlin.math.PI
import kotlin.math.cos
import kotlin.math.hypot
import kotlin.math.max
import kotlin.math.min
import kotlin.math.round
import kotlin.math.sin
import kotlin.math.sqrt

/** Seconds since it first showed; it stands still for someone who asked for less motion. */
@Composable
private fun rememberTime(still: Boolean, runs: Boolean): () -> Float {
    var time by remember { mutableFloatStateOf(0f) }
    val owner = LocalLifecycleOwner.current
    LaunchedEffect(still, runs) {
        if (still || !runs) return@LaunchedEffect
        // Behind another app no picture is drawn, and the clock stands.
        owner.repeatOnLifecycle(Lifecycle.State.RESUMED) {
            var last = withFrameNanos { it }
            while (true) withFrameNanos { time += ((it - last) / 1e9f).coerceAtMost(0.1f); last = it }
        }
    }
    return { time }
}

/**
 * The picture of the first screen: a point of light becomes a ring, the field stands up behind it, and in its
 * hollow the mark is cast, dot by dot, and opens. After that it only breathes. `room` is where the mark may
 * stand and `words` where the words do, in dp.
 */
@Composable
fun WelcomePicture(room: Rect, words: Rect, covered: Boolean) {
    val dark = LocalDark.current
    val still = stillMotion
    val time = rememberTime(still, !covered)
    val painter = remember { DotPainter() }
    val ground = Inks.Bg.color
    Canvas(Modifier.fillMaxSize()) {
        if (room.width <= 0 || words.width <= 0) return@Canvas
        val w = size.width / density
        val h = size.height / density
        val t = if (still) 60f else time()
        fun snap(v: Float, middle: Float) = round((v - middle) / Seats.FIELD) * Seats.FIELD + middle
        val x = snap(room.center.x, w / 2)
        val y = snap(room.center.y, h / 2)
        val open = min(min(room.width * 0.38f, room.height * 0.45f), 210f)
        val radius = max(6f, round(open * 0.80f / Seats.BODY) * Seats.BODY + Seats.BODY / 2)
        val breath = if (still) 0f else sin(t * 2 * PI.toFloat() * 13 / 60) * 2.5f * Ease.smooth(Ease.seg(t, 3f, 5f))
        val hollow = open * Ease.outLong(Ease.seg(t, 0.6f, 1.8f))
        val beside = words.left > room.center.x
        val rings = if (t in 0.55f..2.3f) { val s = t - 0.55f; listOf(Ring(x, y, 12 + 620 * s * (1 - 0.16f * s / 1.6f), 0.5f * Ease.smooth(max(0f, 1 - s / 1.6f)) * min(1f, s * 9))) } else emptyList()
        val field = Field(
            x, y, max(0f, hollow + breath), rest = 0.075f, sun = -2.2f + if (still) 0f else 0.2f * sin(t * 0.31f), top = if (h > w) 1f else 0f,
            front = if (t < 2.4f) max((hypot(w, h) + 200) * Ease.inOut(Ease.seg(t, 0.45f, 2.3f)) + 120 * Ease.seg(t, 0.45f, 0.65f), hollow + 160 * Ease.seg(t, 0.55f, 0.85f)) else 1e5f,
            point = if (t < 2.4f) 8 * Ease.out(Ease.seg(t, 0.1f, 0.45f)) * (1 - Ease.smooth(Ease.seg(t, 0.5f, 0.8f))) else 0f, rings = rings,
            // The field ends where the words begin: above them, or beside them.
            calm = listOf(Calm(if (beside) words.left - 20 else 0f, if (beside) 0f else words.top + 6, w, h, 90f), Calm(0f, h - 40, w, h + 40, 60f)),
        )
        var body: Body? = null
        var drift: Drift? = null
        var cut = 0f
        if (t > 0.9f) {
            val load = Ease.smooth(Ease.seg(t, 0.95f, 2.5f))
            val settle = Ease.inOut(Ease.seg(t, 3.0f, 4.2f))
            cut = Ease.inOut(Ease.seg(t, 3.3f, 4.6f))
            val turn = -2 + max(0f, t - 2.4f) * 0.36f
            val around = if (still) -0.9f else turn - 0.75f * sin(turn)
            val el = Ease.mix(-0.5f - 0.24f * (1 - cos(around)), -0.55f, 0.4f * settle)
            body = Body(x, y, radius, load, Ease.inOut(Ease.seg(t, 2.3f, 3.5f)), if (dark) 0.27f else 0.31f, 0.55f * settle, sin(around) * cos(el), sin(el), cos(around) * cos(el), cut)
            // The dots come from no farther than the words, which rise while they arrive.
            if (t < 2.6f) drift = Drift(
                max(8f, sqrt(load) * radius * 1.03f), max(open + 40, hypot(max(0f, words.left - x), max(0f, words.top - y))), 20 + t,
                Ease.seg(t, 0.95f, 1.5f) * 1.02f, Ease.seg(load, 0.93f, 1f) * 1.1f - 0.05f, 1 - Ease.seg(t, 2.4f, 2.6f), open,
            )
        }
        drawIntoCanvas { painter.draw(it.nativeCanvas, w, h, density, dark, if (still) 6f else t + 30, 1f, field, drift, body) }
        // The S opens from its middle to the whole width of the road.
        if (cut > 0) translate(x * density, y * density) {
            scale(radius * density / 12.4f, pivot = Offset.Zero) {
                translate(-16f, -16f) {
                    clipPath(MarkShapes.road) { drawPath(MarkShapes.centre, ground, style = Stroke(Ease.mix(0.2f, 7.4f, cut))) }
                }
            }
        }
    }
}

/** The field around the camera's lens: a ring goes out when the code is read. In dp. */
@Composable
fun LensPicture(lens: Rect, below: Float, answered: Boolean) {
    val dark = LocalDark.current
    val still = stillMotion
    val time = rememberTime(still, true)
    val at = remember { floatArrayOf(-1f) }
    val painter = remember { DotPainter() }
    Canvas(Modifier.fillMaxSize()) {
        val w = size.width / density
        val h = size.height / density
        val t = time()
        if (answered && at[0] < 0) at[0] = t
        val s = t - at[0]
        val rings = if (at[0] >= 0 && !still && s < 1.2f) listOf(Ring(lens.center.x, lens.center.y, lens.width / 2 - 20 + 760 * s, 1.1f * Ease.smooth(1 - s / 1.2f) * min(1f, s * 12))) else emptyList()
        val field = Field(lens.center.x, lens.center.y, lens.width / 2 + 3, sun = -2.2f + if (still) 0f else 0.2f * sin(t * 0.31f), top = if (h > w) 1f else 0f, rings = rings, calm = listOf(Calm(0f, below, w, h, 70f)))
        drawIntoCanvas { painter.draw(it.nativeCanvas, w, h, density, dark, if (still) 6f else t + 30, 1f, field, null, null) }
    }
}
