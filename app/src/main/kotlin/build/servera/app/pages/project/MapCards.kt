package build.servera.app.pages.project

import androidx.compose.runtime.Stable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import build.servera.app.frame.Cards
import build.servera.core.map.Box
import build.servera.core.map.MapLayout
import build.servera.core.map.Point
import build.servera.design.MotionTokens
import java.util.UUID
import kotlin.math.min
import kotlin.math.roundToInt

/** Where one card is seen, in the world's units. Each has its own, so that one that moves draws no other. */
@Stable
class Spot(val id: UUID, at: Point) { var at by mutableStateOf(at) }

/** The cards on the map: where each is seen, and what the hand is on. They move frame by frame, and the lines between them with them. */
@Stable
class MapCards {
    var spots by mutableStateOf(emptyMap<UUID, Spot>())
        private set
    var items by mutableStateOf(emptyList<MapLayout.Item>())
        private set
    var held by mutableStateOf<UUID?>(null)
        private set
    var pressed by mutableStateOf<UUID?>(null)
    /** The pointer of a mouse is on it. */
    var hovered by mutableStateOf<UUID?>(null)
    /** The one opened last: coming back, it is seen whole. */
    var last: UUID? = null

    /** The disk under each card that has one. */
    var disks = emptyMap<UUID, UUID>()

    /** Let go, and not yet read back from the server. */
    private var moved = emptyMap<UUID, Point>()
    /** Cards on their way to where they belong. Each has its own time: one that sets out does not stop another. */
    private val ways = HashMap<UUID, Way>()
    private class Way(val from: Point, val to: Point, val seconds: Float) { var start = Float.NaN }
    val clock = FrameClock()

    /** Whose lines are lit. */
    val lit: UUID? get() = held ?: hovered

    fun box(id: UUID): Box? {
        val at = spots[id]?.at ?: return null
        val item = items.firstOrNull { it.id == id } ?: return null
        return Box(at.x, at.y, MapLayout.CARD_WIDTH, item.height)
    }

    /** Where a card is or is on its way to. */
    fun goal(id: UUID): Box? = box(id)?.let { box -> ways[id]?.to?.let { box.copy(x = it.x, y = it.y) } ?: box }

    /** Where the card, or the disk, is that the window calls so (frame's Cards). */
    fun find(name: Any): Box? {
        for (id in spots.keys) {
            val box = box(id) ?: continue
            if (name == Cards.service(id)) return box.copy(height = MapLayout.CARD_HEIGHT)
            if (name == disks[id]?.let(Cards::volume)) return box.copy(y = box.y + MapLayout.CARD_HEIGHT, height = box.height - MapLayout.CARD_HEIGHT)
        }
        return null
    }

    /** All of them, where they come to rest. */
    val bounds: Box get() = MapLayout.bounds(items.mapNotNull { goal(it.id) })

    /** What is at a point of the world: a card, or the disk under one. */
    fun hit(p: Point): Hit? = items.asReversed().firstNotNullOfOrNull { item ->
        val at = spots[item.id]?.at ?: return@firstNotNullOfOrNull null
        if (p in Box(at.x, at.y, MapLayout.CARD_WIDTH, item.height)) Hit(item.id, p.y > at.y + MapLayout.CARD_HEIGHT) else null
    }

    data class Hit(val id: UUID, val disk: Boolean)

    /** What was under way when the map last left has arrived. */
    fun arrive() {
        for ((id, way) in ways) spots[id]?.at = way.to
        ways.clear()
        held = null; pressed = null; hovered = null
    }

    /** The services as they are now. Cards that stand somewhere else glide there; one in the hand stays in it. */
    fun read(next: List<MapLayout.Item>, seconds: Float) {
        val first = items.isEmpty() && spots.isEmpty()
        items = next
        moved = moved.filter { (id, at) -> next.any { it.id == id && it.at != at } }
        val at = MapLayout.positions(next.map { item -> moved[item.id]?.let { item.copy(x = it.x, y = it.y) } ?: item })
        ways.keys.retainAll(at.keys)
        if (held != null && held !in at) held = null
        if (hovered != null && hovered !in at) hovered = null
        if (at.keys != spots.keys) spots = at.mapValues { (id, p) -> spots[id] ?: Spot(id, p) }
        glide(at - setOfNotNull(held), if (first) 0f else seconds)
    }

    private fun glide(targets: Map<UUID, Point>, seconds: Float) {
        for ((id, to) in targets) {
            if (ways[id]?.to == to) continue
            ways -= id
            val spot = spots[id] ?: continue
            if (spot.at == to) continue
            if (seconds > 0) ways[id] = Way(spot.at, to, seconds) else spot.at = to
        }
        if (ways.isEmpty()) return
        // A new run counts from its own beginning: those already under way keep how far they are.
        for (way in ways.values) if (!way.start.isNaN()) way.start -= now
        now = 0f
        clock.run { t ->
            now = t
            val each = ways.iterator()
            while (each.hasNext()) {
                val (id, way) = each.next()
                if (way.start.isNaN()) way.start = t
                val share = min((t - way.start) / way.seconds, 1f)
                val s = MotionTokens.EaseOutSoft.transform(share)
                spots[id]?.at = if (share >= 1) way.to else Point(way.from.x + (way.to.x - way.from.x) * s, way.from.y + (way.to.y - way.from.y) * s)
                if (share >= 1) each.remove()
            }
            ways.isNotEmpty()
        }
    }
    private var now = 0f

    // In the hand

    fun lift(id: UUID) {
        held = id
        pressed = null
        ways -= id
    }

    /** Cards go from dot to dot, so they line up by themselves. */
    fun carry(p: Point) {
        val spot = held?.let(spots::get) ?: return
        fun dot(v: Float) = (v / MapLayout.DOT).roundToInt() * MapLayout.DOT
        val to = Point(dot(p.x), dot(p.y))
        if (spot.at != to) spot.at = to
    }

    /**
     * Lets the card go where it is, or beside what is there already. What has to be saved: it, and with it any
     * card that only the screen had spread out, so that none jumps once the pile is broken up.
     */
    fun drop(seconds: Float): Map<UUID, Point> {
        val id = held ?: return emptyMap()
        held = null
        val at = spots[id]?.at ?: return emptyMap()
        val others = items.filter { it.id != id }.mapNotNull { item -> goal(item.id)?.let { item.id to it.origin } }.toMap()
        val rest = MapLayout.resting(at, others.values)
        glide(mapOf(id to rest), seconds)
        val saves = (others + (id to rest)).filter { (each, p) -> items.first { it.id == each }.at != p }
        // It went nowhere: the others stay spread out on the screen only.
        if (id !in saves) return emptyMap()
        moved = moved + saves
        return saves
    }

    /** They could not be saved: they go back to where they were. */
    fun forget(ids: Set<UUID>) {
        moved = moved - ids
        read(items, 0.32f)
    }
}
