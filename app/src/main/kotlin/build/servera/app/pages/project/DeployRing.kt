package build.servera.app.pages.project

import android.graphics.Matrix
import android.graphics.PathMeasure
import android.graphics.SweepGradient
import androidx.compose.animation.core.CubicBezierEasing
import androidx.compose.animation.core.FastOutSlowInEasing
import androidx.compose.foundation.layout.Spacer
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.Stable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateMapOf
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.runtime.withFrameNanos
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.drawWithCache
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.ShaderBrush
import androidx.compose.ui.graphics.StrokeJoin
import androidx.compose.ui.graphics.asAndroidPath
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.toArgb
import androidx.compose.ui.unit.dp
import build.servera.core.CanvasService
import build.servera.core.map.DeployMoment
import build.servera.core.map.RingPhase
import build.servera.design.Corner
import build.servera.design.Inks
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import java.util.UUID
import kotlin.math.PI
import kotlin.math.atan2
import kotlin.math.floor
import kotlin.math.min
import kotlin.math.pow

/** The deploys of a map's services, from one reading of the server to the next. */
@Stable
class DeployMoments {
    private val moments = mutableStateMapOf<UUID, DeployMoment>()
    private val ends = HashMap<UUID, Job>()

    /** What a card shows with this reading, before `read` has kept it: it never shows a moment between. */
    fun phase(item: CanvasService, seen: Boolean): RingPhase? = DeployMoment.next(moments[item.id], item, seen)?.phase

    /** `seen`: an end that comes while nobody looks waits until somebody does. */
    fun read(services: List<CanvasService>, seen: Boolean, scope: CoroutineScope) {
        for (item in services) {
            val was = moments[item.id]
            val now = DeployMoment.next(was, item, seen)
            // One whose map had gone before its end came is let go by this one.
            if (now != was || now != null && now.phase != RingPhase.Work && ends[item.id]?.isActive != true) set(item.id, now, scope)
        }
        for (id in moments.keys.toList()) if (services.none { it.id == id }) set(id, null, scope)
    }

    private fun set(service: UUID, moment: DeployMoment?, scope: CoroutineScope) {
        ends.remove(service)?.cancel()
        if (moment == null) moments -= service else moments[service] = moment
        if (moment == null || moment.phase == RingPhase.Work) return
        ends[service] = scope.launch {
            delay(moment.phase.lasts)
            ends -= service
            set(service, moment.after, scope)
        }
    }
}

/** A light that ran round the card's edge: where it is and how the ring ends, as a phase and the seconds in it make them. */
@Stable
private class RingLight {
    /** Where the light's head is, in laps from the card's upper left, with the clock. */
    var head by mutableFloatStateOf(START)
    var light by mutableFloatStateOf(0f)
    /** How far the green has closed. */
    var closed by mutableFloatStateOf(0f)
    var all by mutableFloatStateOf(1f)
    /** A light travelled here: without one there is no way to end. */
    var ran = false

    /** Whether there is more to come. */
    fun step(phase: RingPhase, t: Float, at: Float): Boolean {
        fun share(from: Float, over: Float) = ((t - from) / over).coerceIn(0f, 1f)
        when (phase) {
            RingPhase.Work -> { ran = true; light = 1f; closed = 0f; all = share(0f, 0.32f); head = START + t / LAP }
            RingPhase.Live -> {
                light = if (ran) 1 - share(0f, 0.26f) else 0f
                // It leaves as fast as the light travelled, and arrives gently.
                closed = closing.transform(share(0f, 0.72f))
                all = 1 - FastOutSlowInEasing.transform(share(1.8f, 0.7f))
                return t < 2.5f
            }
            RingPhase.Held, RingPhase.Failed -> {
                // It comes to rest where it is.
                val s = share(0f, 0.36f)
                head = at + 0.36f / LAP / 2 * (1 - (1 - s) * (1 - s))
                light = if (ran) 1f else 0f
                all = 1 - FastOutSlowInEasing.transform(share(4.2f, 0.6f))
                return t < 4.8f
            }
            // One that closed has left already.
            RingPhase.Gone -> { all = min(all, 1 - share(0f, 0.3f)); return t < 0.3f }
        }
        return true
    }

    companion object {
        const val LAP = 2.8f
        const val TAIL = 0.3f
        /** Where on its way the light begins. */
        const val START = 0.42f
        private val closing = CubicBezierEasing(0.45f, 0.14f, 0.2f, 1f)
    }
}

/**
 * A deploy on its card: an amber light travels round the edge at one speed. When it is live, green runs on from
 * the light's head once around until the ring is closed; when it fails the light comes to rest where it is, in
 * red, and in its own amber when it is held back. `thick`: how much wider the line is from afar.
 */
@Composable
fun DeployRing(phase: RingPhase, thick: Float, modifier: Modifier = Modifier) {
    val light = remember { RingLight() }
    LaunchedEffect(phase) {
        val at = light.head
        var from = 0L
        do {
            val more = withFrameNanos { now -> if (from == 0L) from = now; light.step(phase, (now - from) / 1e9f, at) }
        } while (more)
    }
    val amber = Inks.Work.color
    val red = Inks.Failed.color
    val green = Inks.Live.color
    Spacer(modifier.drawWithCache {
        val edge = Edge(size, 1.dp.toPx(), (Corner.Card + 1).dp.toPx())
        val stroke = Stroke(2.dp.toPx() * thick, join = StrokeJoin.Round)
        val part = Path()
        onDrawBehind {
            if (light.light > 0) drawPath(edge.path, edge.light(light.head, if (phase == RingPhase.Failed) red else amber), light.light * light.all, stroke)
            if (light.closed > 0) {
                part.rewind()
                edge.part(light.head, light.closed, part)
                drawPath(part, green, light.all, stroke)
            }
        }
    })
}

/** The card's edge, a hair outside it, drawn with the clock from its upper left. */
private class Edge(size: Size, out: Float, corner: Float) {
    private val middle = Offset(size.width / 2, size.height / 2)
    val path = Path().apply {
        val box = Rect(-out, -out, size.width + out, size.height + out)
        val d = Size(corner * 2, corner * 2)
        moveTo(box.left + corner, box.top)
        arcTo(Rect(Offset(box.right - d.width, box.top), d), -90f, 90f, false)
        arcTo(Rect(Offset(box.right - d.width, box.bottom - d.height), d), 0f, 90f, false)
        arcTo(Rect(Offset(box.left, box.bottom - d.height), d), 90f, 90f, false)
        arcTo(Rect(Offset(box.left, box.top), d), 180f, 90f, false)
        close()
    }
    private val measure = PathMeasure(path.asAndroidPath(), false)
    /** The angle from the card's middle, in turns, at each step of the way. */
    private val angles = FloatArray(STEPS + 1).also { all ->
        val at = FloatArray(2)
        for (i in 0..STEPS) {
            measure.getPosTan(measure.length * i / STEPS, at, null)
            all[i] = turns(atan2(at[1] - middle.y, at[0] - middle.x) / (2 * PI).toFloat())
        }
    }
    private val turned = Matrix()
    private val colors = IntArray(MARKS + 2)
    private val places = FloatArray(MARKS + 2)

    private fun turns(v: Float) = v - floor(v)
    private fun angle(way: Float): Float {
        val at = turns(way) * STEPS
        val i = at.toInt().coerceAtMost(STEPS - 1)
        return turns(angles[i] + turns(angles[i + 1] - angles[i]) * (at - i))
    }

    /**
     * A line cannot fade along its length, so the colour sweeps round the card's middle: soft at the head, and
     * trailing off behind it. Where on the edge a share of the way is, the angles say.
     */
    fun light(head: Float, ink: Color): ShaderBrush {
        val first = angle(head)
        for (i in 0..MARKS) {
            // From the tail's end to the head.
            val behind = RingLight.TAIL * (1 - i.toFloat() / MARKS).let { it * it }
            val strength = min(behind / 0.014f, (1 - behind / RingLight.TAIL).coerceAtLeast(0f).pow(1.67f)).coerceIn(0f, 1f) * 0.96f
            places[i + 1] = if (i == MARKS) 1f else 1 - turns(first - angle(head - behind))
            colors[i + 1] = ink.copy(alpha = strength).toArgb()
        }
        colors[0] = ink.copy(alpha = 0f).toArgb()
        turned.setRotate(first * 360, middle.x, middle.y)
        return ShaderBrush(SweepGradient(middle.x, middle.y, colors, places).apply { setLocalMatrix(turned) })
    }

    /** So much of the way with the clock, from a share of it. */
    fun part(from: Float, share: Float, into: Path) {
        val start = turns(from) * measure.length
        val end = start + share * measure.length
        measure.getSegment(start, min(end, measure.length), into.asAndroidPath(), true)
        if (end > measure.length) measure.getSegment(0f, end - measure.length, into.asAndroidPath(), true)
    }

    private companion object { const val STEPS = 160; const val MARKS = 20 }
}
