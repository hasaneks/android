package build.servera.app.pages.project

import androidx.compose.runtime.Stable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.runtime.withFrameNanos
import build.servera.core.map.Box
import build.servera.core.map.MapCamera
import build.servera.core.map.MapDistance
import build.servera.core.map.Point
import build.servera.core.map.Room
import build.servera.design.MotionTokens
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlin.math.abs
import kotlin.math.exp
import kotlin.math.hypot
import kotlin.math.ln
import kotlin.math.max
import kotlin.math.min

/** Calls back before each frame for as long as something moves. */
class FrameClock {
    /** Where the map shows; without one nothing moves by itself. */
    var scope: CoroutineScope? = null
    private var job: Job? = null
    val runs: Boolean get() = job?.isActive == true

    /** `step` is given the seconds since it began, and says whether there is more to come. */
    fun run(step: (Float) -> Boolean) {
        job?.cancel()
        job = scope?.launch {
            var from = 0L
            do {
                val more = withFrameNanos { now ->
                    if (from == 0L) from = now
                    step((now - from) / 1_000_000_000f)
                }
            } while (more)
        }
    }

    fun stop() { job?.cancel(); job = null }
}

/**
 * The eye on the map, in dp. It moves frame by frame rather than by an animation, so a hand can take over at
 * any moment from exactly what is seen.
 *
 * The cards are laid out once, at their own size, and only the layer they lie in is moved and scaled: text in a
 * scaled layer is drawn anew at the size it has there, so it stays sharp and nothing is laid out for a frame.
 */
@Stable
class MapEye {
    var camera by mutableStateOf(MapCamera())
        private set
    /**
     * The scale the cards draw their words for: from afar these grow on the card. It follows in steps, and from
     * near nothing on a card depends on it, so that it stands still there.
     */
    var detail by mutableFloatStateOf(PLAIN)
        private set
    /** It has been pointed at something: before that there is nothing to show. */
    var ready by mutableStateOf(false)
        private set

    /** Less motion was asked for: it is there at once. */
    var still = false
    var width = 0f
        private set
    var height = 0f
        private set
    var room = Room()
        private set
    /** What there is to see, in the world's units. */
    var bounds = Box.Zero

    /** Where the last fit put it: while it is still there, nobody has looked around. */
    private var fitted: MapCamera? = null
    private var goal: MapCamera? = null
    private val clock = FrameClock()
    private var resting: Job? = null
    private var refitting: Job? = null
    private val untouched: Boolean get() = fitted != null && fitted == (goal ?: camera)

    /** The map shows from here on, moved by the frames of this scope. What was under way when it last left has arrived. */
    fun shows(scope: CoroutineScope) {
        clock.scope = scope
        goal?.let { set(it, free = true); goal = null }
        rest()
    }

    // The window

    /**
     * The window's size, and what its bars cover. A turned phone, or a window a fifth larger or smaller, shows
     * everything again; a smaller change does while nobody has looked around.
     */
    fun see(width: Float, height: Float, room: Room) {
        if (width <= 0 || height <= 0) return
        val was = Triple(this.width, this.height, this.room)
        this.width = width; this.height = height; this.room = room
        if (!ready) { showAll(0f); ready = true; return }
        if (was == Triple(width, height, room)) return
        if (untouched) { showAll(0f); return }
        // What was in the middle stays there.
        set(camera.moved((width - was.first) / 2, (height - was.second) / 2))
        if (abs(width / was.first - 1) <= 0.2f && abs(height / was.second - 1) <= 0.2f) return
        refitting?.cancel()
        refitting = clock.scope?.launch { delay(150); showAll(0.28f) }
    }

    // Looking

    fun showAll(seconds: Float) {
        val target = MapCamera.fitting(bounds, width, height, room)
        fitted = target
        glide(target, seconds)
    }

    /** One card, near enough to read. */
    fun approach(box: Box, seconds: Float) = glide(MapCamera.fitting(box, width, height, room, largest = 0.8f), seconds)

    /** Moves just so far that a card is seen whole. */
    fun bring(box: Box, seconds: Float) {
        if (width <= 0) return
        val seen = camera.screen(box)
        fun shift(low: Float, high: Float, from: Float, to: Float) = if (low < from || high - low > to - from) from - low else if (high > to) to - high else 0f
        val dx = shift(seen.x, seen.right, 16f, width - 16)
        val dy = shift(seen.y, seen.bottom, room.top - 16, height - room.bottom + 12)
        if (dx != 0f || dy != 0f) glide(camera.moved(dx, dy), seconds)
    }

    fun isSeen(box: Box): Boolean = camera.screen(box) in Box(0f, 0f, width, height)
    fun zoom(to: Float, about: Point, seconds: Float) = glide(camera.zoomed(to, about), seconds)

    // By hand

    /** A finger on the glass: whatever moves stops there. */
    fun hold() {
        if (!clock.runs) return
        clock.stop()
        goal = null
        rest()
    }

    fun pan(dx: Float, dy: Float) { hold(); set(camera.moved(dx, dy)) }
    fun pinch(by: Float, about: Point) { hold(); set(camera.zoomed(camera.scale * by, about)) }

    /** Let go in motion: it runs on and slows down as a page does. */
    fun fling(x: Float, y: Float) {
        val speed = hypot(x, y)
        if (still || speed <= 60) return
        val from = camera
        clock.run { t ->
            val left = exp(-t / SLOWING)
            val next = from.moved(x * SLOWING * (1 - left), y * SLOWING * (1 - left))
            set(next)
            // What stops at the edge of everything has nowhere to go on to.
            speed * left > 8 && camera == next
        }
    }

    // Moving

    private fun glide(target: MapCamera, seconds: Float) {
        if (seconds <= 0 || still || !ready || camera == target) {
            clock.stop()
            goal = null
            set(target, free = true)
            rest()
            return
        }
        val from = camera
        goal = target
        clock.run { t ->
            val share = min(t / seconds, 1f)
            set(if (share >= 1) target else from.towards(target, MotionTokens.EaseOutSoft.transform(share)), free = true)
            if (share >= 1) { goal = null; rest() }
            share < 1
        }
    }

    /** `free` for a move that knows where it goes; a hand cannot push everything out of the window. */
    private fun set(to: MapCamera, free: Boolean = false) {
        var next = to
        if (!free && bounds.width > 0) {
            val seen = next.screen(bounds)
            next = next.moved(
                max(0f, EDGE - seen.right) - max(0f, seen.x - (width - EDGE)),
                max(0f, room.top + 8 - seen.bottom) - max(0f, seen.y - (height - room.bottom - 8)),
            )
        }
        if (next == camera) return
        val scaled = next.scale != camera.scale
        camera = next
        if (!scaled) return
        val wanted = min(next.scale, PLAIN)
        if (abs(ln(wanted / detail)) > 0.1f || MapDistance.at(wanted) != MapDistance.at(detail)) detail = wanted
        resting?.cancel()
        resting = clock.scope?.launch { delay(90); rest() }
    }

    private fun rest() {
        resting?.cancel()
        detail = min(camera.scale, PLAIN)
    }

    private companion object {
        /** From here on every part of a card has its own size. */
        const val PLAIN = 0.925f
        const val SLOWING = 0.5f
        /** How much of everything always stays in the window. */
        const val EDGE = 72f
    }
}
