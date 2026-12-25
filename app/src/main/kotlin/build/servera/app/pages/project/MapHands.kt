package build.servera.app.pages.project

import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.gestures.calculateCentroid
import androidx.compose.foundation.gestures.calculatePan
import androidx.compose.foundation.gestures.calculateZoom
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.input.pointer.AwaitPointerEventScope
import androidx.compose.ui.input.pointer.PointerEvent
import androidx.compose.ui.input.pointer.PointerEventType
import androidx.compose.ui.input.pointer.PointerInputChange
import androidx.compose.ui.input.pointer.PointerInputScope
import androidx.compose.ui.input.pointer.PointerType
import androidx.compose.ui.input.pointer.changedToUp
import androidx.compose.ui.input.pointer.isCtrlPressed
import androidx.compose.ui.input.pointer.isSecondaryPressed
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.input.pointer.util.VelocityTracker
import androidx.compose.ui.unit.dp
import build.servera.core.map.MapDistance
import build.servera.core.map.MapLayout
import build.servera.core.map.Point
import kotlinx.coroutines.CoroutineScope
import java.util.UUID
import kotlin.math.exp
import kotlin.math.hypot
import kotlin.math.min

/**
 * What fingers do to the map. It knows where the cards are, so one place decides what a press means: nothing is
 * pressed twice, and a card that was carried does not open.
 */
class MapHands(val eye: MapEye, val cards: MapCards) {
    /** Whether this person may move cards. */
    var mayMove = false
    var open: (UUID) -> Unit = {}
    var openDisk: (UUID) -> Unit = {}
    /** The menu of a card, or with none the map's own, for the point it was asked at. */
    var menu: (UUID?, Point) -> Unit = { _, _ -> }
    /** A card was taken up, or let go somewhere else. */
    var bump: () -> Unit = {}
    /** Cards were put somewhere new. */
    var put: (Map<UUID, Point>) -> Unit = {}

    /** Where in the card it is held, and where on the glass the hand is. */
    private var grip: Point? = null
    private var hand = Point.Zero
    private val drift = FrameClock()

    /** The map shows from here on, moved by the frames of this scope. */
    fun shows(scope: CoroutineScope) {
        eye.shows(scope)
        cards.clock.scope = scope
        cards.arrive()
        drift.scope = scope
    }

    /** Cards that were moved elsewhere glide to their places. One that was added is brought into view. */
    fun changed(now: List<MapLayout.Item>) {
        val was = cards.items
        if (was == now) return
        cards.read(now, if (eye.still) 0f else 0.52f)
        eye.bounds = cards.bounds
        if (was.isEmpty()) { eye.showAll(0f); return }
        val new = now.map { it.id } - was.map { it.id }.toSet()
        if (new.any { id -> cards.goal(id)?.let { !eye.isSeen(it) } == true }) eye.showAll(0.44f)
    }

    /** Coming back from a page ends at a card that is seen whole. */
    fun back() {
        cards.last?.let(cards::goal)?.let { eye.bring(it, 0f) }
        cards.last = null
    }

    fun hit(p: Point) = cards.hit(eye.camera.world(p))

    /** A press that was neither a drag nor a hold. A card smaller than a finger is come nearer to first. */
    fun tap(p: Point) {
        val hit = hit(p) ?: return
        if (eye.camera.scale < MapDistance.FINGER) { cards.box(hit.id)?.let { eye.approach(it, 0.44f) }; return }
        if (hit.disk) openDisk(hit.id) else open(hit.id)
    }

    fun comeCloser(p: Point) = eye.zoom(eye.camera.scale * 1.6f, p, 0.32f)

    // Carrying a card

    fun lift(id: UUID, p: Point) {
        val box = cards.box(id) ?: return
        eye.hold()
        val w = eye.camera.world(p)
        grip = Point(w.x - box.x, w.y - box.y)
        hand = p
        cards.lift(id)
    }

    fun carry(p: Point) {
        hand = p
        follow()
        // At the window's edge the map comes along.
        if (speed() == Point.Zero || drift.runs) return
        var was = 0f
        drift.run { now ->
            val speed = speed()
            val t = min(now - was, 0.05f)
            was = now
            if (cards.held == null || speed == Point.Zero) false else { eye.pan(speed.x * t, speed.y * t); follow(); true }
        }
    }

    private fun follow() {
        val grip = grip ?: return
        val w = eye.camera.world(hand)
        cards.carry(Point(w.x - grip.x, w.y - grip.y))
    }

    private fun speed(): Point {
        fun pull(v: Float, low: Float, high: Float) = if (v < low + 40) min(1f, (low + 40 - v) / 40) * 600 else if (v > high - 40) -min(1f, (v - high + 40) / 40) * 600 else 0f
        return Point(pull(hand.x, 0f, eye.width), pull(hand.y, eye.room.top - 40, eye.height - eye.room.bottom + 40))
    }

    fun drop() {
        drift.stop()
        grip = null
        if (cards.held == null) return
        val saves = cards.drop(if (eye.still) 0f else 0.32f)
        if (saves.isNotEmpty()) put(saves)
    }
}

/**
 * One finger moves the map and lets it run on, two come closer about the point between them, and two taps on
 * the ground do too. A finger that rests on a card a moment has it, and takes it along; one that goes on
 * resting asks for its menu.
 */
fun Modifier.mapHandling(hands: MapHands): Modifier = pointerInput(hands) {
    var ground: Pair<Long, Point>? = null
    awaitEachGesture { ground = follow(hands, ground) }
}.pointerInput(hands) { pointer(hands) }

/** How a wait for the finger ended. */
private enum class Turn { Moved, Lifted, Rested, Gone }

private fun PointerInputScope.point(at: Offset) = Point(at.x / density, at.y / density)

private suspend fun AwaitPointerEventScope.follow(hands: MapHands, before: Pair<Long, Point>?): Pair<Long, Point>? {
    fun point(at: Offset) = Point(at.x / density, at.y / density)
    val down = awaitFirstDown()
    val start = point(down.position)
    // A finger that comes down stops whatever moves, and the card under it gives a little.
    hands.eye.hold()
    val hit = hands.hit(start)
    if (currentEvent.buttons.isSecondaryPressed) { down.consume(); hands.menu(hit?.id, start); rest(); return null }
    if (hit != null && !hit.disk) hands.cards.pressed = hit.id
    try {
        val lifts = hands.mayMove && hit != null && !hit.disk
        var turn = wait(if (lifts) HOLD else HOLD + ASK, down, 8.dp.toPx())
        if (turn == Turn.Rested && lifts) {
            hands.lift(hit!!.id, start)
            hands.bump()
            try {
                turn = wait(ASK, down, 6.dp.toPx())
                // A second finger is for the map: the card stays where it was.
                if (turn == Turn.Moved && currentEvent.changes.count { it.pressed } > 1) { hands.drop(); move(hands); return null }
                if (turn == Turn.Moved) {
                    while (true) {
                        val change = currentEvent.changes.firstOrNull { it.id == down.id }
                        if (change == null || !change.pressed) break
                        change.consume()
                        hands.carry(point(change.position))
                        awaitPointerEvent()
                    }
                    hands.drop()
                    hands.bump()
                    rest()
                    return null
                }
            } finally {
                // Its menu shows over it, or the gesture was taken away: the card goes back under it.
                hands.drop()
            }
        }
        return when (turn) {
            Turn.Gone -> null
            Turn.Rested -> { hands.menu(hit?.id, start); rest(); null }
            Turn.Moved -> { move(hands); null }
            Turn.Lifted -> {
                // A busy phone may hear of the rest and of its end at once: the finger's own times say which it was.
                if (currentEvent.changes.first().uptimeMillis - down.uptimeMillis >= HOLD + ASK) { hands.menu(hit?.id, start); return null }
                val twice = hit == null && before != null && down.uptimeMillis - before.first < viewConfiguration.doubleTapTimeoutMillis &&
                    hypot(before.second.x - start.x, before.second.y - start.y) < 40
                if (twice) hands.comeCloser(start) else hands.tap(start)
                if (hit == null && !twice) currentEvent.changes.first().uptimeMillis to start else null
            }
        }
    } finally {
        hands.cards.pressed = null
    }
}

/** Waits for the finger to move, to come up, or to have rested so long. */
private suspend fun AwaitPointerEventScope.wait(millis: Long, down: PointerInputChange, slop: Float): Turn = withTimeoutOrNull(millis) {
    var turn: Turn? = null
    while (turn == null) {
        val event = awaitPointerEvent()
        val change = event.changes.firstOrNull { it.id == down.id }
        turn = when {
            change == null || change.isConsumed -> Turn.Gone
            change.changedToUp() -> { change.consume(); Turn.Lifted }
            event.changes.count { it.pressed } > 1 || (change.position - down.position).getDistance() > slop -> Turn.Moved
            else -> null
        }
    }
    turn
} ?: Turn.Rested

/** The map goes with the fingers, however many there are, until the last one leaves. */
private suspend fun AwaitPointerEventScope.move(hands: MapHands) {
    hands.cards.pressed = null
    val speed = VelocityTracker()
    var way = Offset.Zero
    var event: PointerEvent = currentEvent
    while (event.changes.any { it.pressed }) {
        val pan = event.calculatePan()
        val zoom = event.calculateZoom()
        if (zoom != 1f) event.calculateCentroid(useCurrent = false).let { if (it != Offset.Unspecified) hands.eye.pinch(zoom, Point(it.x / density, it.y / density)) }
        if (pan != Offset.Zero) hands.eye.pan(pan.x / density, pan.y / density)
        way += pan
        speed.addPosition(event.changes.first().uptimeMillis, way)
        event.changes.forEach { it.consume() }
        event = awaitPointerEvent()
    }
    event.changes.forEach { it.consume() }
    val v = speed.calculateVelocity()
    hands.eye.fling(v.x / density, v.y / density)
}

/** The rest of a press that has had its answer. */
private suspend fun AwaitPointerEventScope.rest() {
    while (currentEvent.changes.any { it.pressed }) awaitPointerEvent().changes.forEach { it.consume() }
}

/** A mouse: its wheel moves the map, with Ctrl it comes closer, and the card under it lights its lines. */
private suspend fun PointerInputScope.pointer(hands: MapHands) = awaitPointerEventScope {
    while (true) {
        val event = awaitPointerEvent()
        val change = event.changes.firstOrNull() ?: continue
        when (event.type) {
            PointerEventType.Scroll -> {
                val by = change.scrollDelta
                if (event.keyboardModifiers.isCtrlPressed) hands.eye.pinch(exp(-by.y * 0.1f), point(change.position)) else hands.eye.pan(-by.x * 48, -by.y * 48)
                change.consume()
            }
            PointerEventType.Enter, PointerEventType.Move -> if (change.type == PointerType.Mouse) hands.cards.hovered = hands.hit(point(change.position))?.id
            PointerEventType.Exit -> hands.cards.hovered = null
        }
    }
}

private const val HOLD = 180L
private const val ASK = 330L
