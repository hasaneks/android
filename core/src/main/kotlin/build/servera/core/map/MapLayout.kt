package build.servera.core.map

import build.servera.core.CanvasService
import build.servera.core.ServicePreview
import java.util.UUID
import kotlin.math.abs
import kotlin.math.hypot
import kotlin.math.max
import kotlin.math.min
import kotlin.math.roundToInt

/** A place on the map, in the world's units: this module knows no toolkit that draws. */
data class Point(val x: Float, val y: Float) {
    companion object { val Zero = Point(0f, 0f) }
}

data class Box(val x: Float, val y: Float, val width: Float, val height: Float) {
    val right get() = x + width
    val bottom get() = y + height
    val midX get() = x + width / 2
    val midY get() = y + height / 2
    val origin get() = Point(x, y)

    operator fun contains(p: Point) = p.x >= x && p.x < right && p.y >= y && p.y < bottom
    operator fun contains(b: Box) = b.x >= x && b.right <= right && b.y >= y && b.bottom <= bottom
    fun union(b: Box): Box {
        val left = min(x, b.x)
        val top = min(y, b.y)
        return Box(left, top, max(right, b.right) - left, max(bottom, b.bottom) - top)
    }

    companion object { val Zero = Box(0f, 0f, 0f, 0f) }
}

/**
 * Where a project's cards stand, the same as in the dashboard (canvasLayout.ts): on the map itself and on
 * the small one a project's card shows.
 */
object MapLayout {
    const val CARD_WIDTH = 280f
    const val CARD_HEIGHT = 80f
    /** A card with its volume under it. */
    const val WITH_VOLUME = 113f
    /** The dots of the map; cards move from one to the next. */
    const val DOT = 20f
    private const val ACROSS = 360f
    private const val DOWN = 180f

    data class Item(val id: UUID, val x: Float, val y: Float, val volume: Boolean) {
        constructor(item: CanvasService) : this(item.id, item.service.canvasX?.toFloat() ?: 0f, item.service.canvasY?.toFloat() ?: 0f, !item.volumes.isNullOrEmpty())
        constructor(preview: ServicePreview) : this(preview.id, preview.canvasX?.toFloat() ?: 0f, preview.canvasY?.toFloat() ?: 0f, preview.volume == true)

        val at get() = Point(x, y)
        val height get() = if (volume) WITH_VOLUME else CARD_HEIGHT
    }

    /**
     * Services that were never placed share a spot (a project made by a script puts them all at the same
     * one): they are spread on a grid, on the screen only, until someone moves a card.
     */
    fun positions(items: List<Item>): Map<UUID, Point> {
        fun spot(p: Point) = p.x.roundToInt() to p.y.roundToInt()
        val taken = HashSet<Pair<Int, Int>>()
        var slot = 0
        return apart(items.map { item ->
            var p = item.at
            if (spot(p) in taken) do {
                p = Point(slot % 4 * ACROSS, slot / 4 * DOWN)
                slot += 1
            } while (spot(p) in taken)
            taken += spot(p)
            item.id to p
        })
    }

    /** Whether two cards, whatever hangs under them, would have less than a dot between them. */
    private fun collide(a: Point, b: Point) = abs(a.x - b.x) < CARD_WIDTH + DOT && abs(a.y - b.y) < WITH_VOLUME + DOT

    /** Cards placed by hand when they were narrower can overlap now: the lower one moves down. */
    private fun apart(placed: List<Pair<UUID, Point>>): Map<UUID, Point> {
        val done = ArrayList<Point>(placed.size)
        return placed.sortedWith(compareBy({ it.second.y }, { it.second.x })).associate { (id, at) ->
            var p = at
            var tries = 0
            while (tries < 50 && done.any { collide(it, p) }) {
                p = p.copy(y = p.y + DOT)
                tries += 1
            }
            done += p
            id to p
        }
    }

    /** Where a card that was let go comes to rest: there, or in the nearest free place beside what is there already. */
    fun resting(at: Point, others: Collection<Point>): Point {
        val near = others.filter { abs(it.x - at.x) < 3 * ACROSS && abs(it.y - at.y) < 3 * DOWN }
        if (near.none { collide(it, at) }) return at
        var best = at
        var least = Float.POSITIVE_INFINITY
        var x = -ACROSS
        while (x <= ACROSS) {
            var y = -DOWN
            while (y <= DOWN) {
                val away = hypot(x, y)
                val p = Point(at.x + x, at.y + y)
                if (away < least && near.none { collide(it, p) }) { best = p; least = away }
                y += DOT
            }
            x += DOT
        }
        return best
    }

    /** Row by row from the top, each from the left. Cards less than half a card apart stand in one row. */
    fun reading(places: Map<UUID, Point>): List<UUID> {
        val rows = ArrayList<MutableList<Map.Entry<UUID, Point>>>()
        for (place in places.entries.sortedWith(compareBy({ it.value.y }, { it.value.x }))) {
            val row = rows.lastOrNull()
            if (row != null && place.value.y - row.first().value.y < CARD_HEIGHT / 2) row += place else rows += mutableListOf(place)
        }
        return rows.flatMap { row -> row.sortedBy { it.value.x }.map { it.key } }
    }

    fun boxes(items: List<Item>, positions: Map<UUID, Point>): Map<UUID, Box> = buildMap {
        for (item in items) positions[item.id]?.let { put(item.id, Box(it.x, it.y, CARD_WIDTH, item.height)) }
    }

    fun bounds(boxes: Collection<Box>): Box = boxes.reduceOrNull(Box::union) ?: Box.Zero
}

/**
 * The way of a line between two cards (connectionPath.ts): from the sides that face each other, the ends
 * sliding toward one another, straight where the cards share enough of a side.
 */
data class MapLine(
    val from: Point,
    val to: Point,
    /** It leaves and enters at the sides, instead of above and below. */
    val across: Boolean,
    /** Where it bends: midway between the cards, so that lines from both sides run as one. */
    val bend: Float,
) {
    /** Which way it points where it ends. */
    val direction: Point get() = if (across) Point(if (to.x >= from.x) 1f else -1f, 0f) else Point(0f, if (to.y >= from.y) 1f else -1f)

    /** Its corners from start to end, `short` of its end by the arrow's length. */
    fun corners(short: Float = 0f): List<Point> {
        val end = Point(to.x - direction.x * short, to.y - direction.y * short)
        return when {
            across && abs(from.y - end.y) >= 0.5f -> listOf(from, Point(bend, from.y), Point(bend, end.y), end)
            !across && abs(from.x - end.x) >= 0.5f -> listOf(from, Point(from.x, bend), Point(end.x, bend), end)
            else -> listOf(from, end)
        }
    }

    /** The three corners of its arrow, the tip first. */
    fun arrow(size: Float = 1f): List<Point> {
        val d = direction
        val half = 4.5f * size
        val length = ARROW * size
        val base = Point(to.x - d.x * length, to.y - d.y * length)
        return listOf(to, Point(base.x - d.y * half, base.y + d.x * half), Point(base.x + d.y * half, base.y - d.x * half))
    }

    companion object {
        const val ARROW = 7f

        /** `gap`: room between a card and the start of its line; the arrow touches the card it points at. */
        fun between(s: Box, t: Box, gap: Float): MapLine {
            val hGap = abs(t.midX - s.midX) - (s.width + t.width) / 2
            val vGap = abs(t.midY - s.midY) - (s.height + t.height) / 2
            if (hGap >= vGap) {
                val right = t.midX >= s.midX
                val shared = middle(max(s.y, t.y), min(s.bottom, t.bottom))
                val to = Point(if (right) t.x else t.right, shared ?: slide(t.y, t.height, s.midY))
                return MapLine(Point(if (right) s.right + gap else s.x - gap, shared ?: slide(s.y, s.height, t.midY)), to, true, ((if (right) s.right else s.x) + to.x) / 2)
            }
            val below = t.midY >= s.midY
            val shared = middle(max(s.x, t.x), min(s.right, t.right))
            val to = Point(shared ?: slide(t.x, t.width, s.midX), if (below) t.y else t.bottom)
            return MapLine(Point(shared ?: slide(s.x, s.width, t.midX), if (below) s.bottom + gap else s.y - gap), to, false, ((if (below) s.bottom else s.y) + to.y) / 2)
        }

        private fun middle(from: Float, to: Float) = if (to - from >= 24) (from + to) / 2 else null

        /** As close to `toward` as the side allows, a quarter of the side away from its corners. */
        private fun slide(start: Float, length: Float, toward: Float): Float {
            val margin = min(max(length * 0.25f, 20f), length / 2)
            return min(max(toward, start + margin), start + length - margin)
        }
    }
}
