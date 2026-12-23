package build.servera.core.map

import kotlin.math.abs
import kotlin.math.max
import kotlin.math.min
import kotlin.math.pow

/** What the bars cover at each side of the map. */
data class Room(val left: Float = 0f, val top: Float = 0f, val right: Float = 0f, val bottom: Float = 0f)

/** Where the map looks: the point on the screen where its world begins, and how large it is drawn. */
data class MapCamera(val x: Float = 0f, val y: Float = 0f, val scale: Float = 1f) {
    fun world(p: Point) = Point((p.x - x) / scale, (p.y - y) / scale)
    fun screen(b: Box) = Box(x + b.x * scale, y + b.y * scale, b.width * scale, b.height * scale)
    fun moved(dx: Float, dy: Float) = copy(x = x + dx, y = y + dy)

    /** The same view at another scale, about a point of the screen that stays where it is. */
    fun zoomed(to: Float, about: Point): MapCamera {
        val scale = to.coerceIn(LEAST, MOST)
        val w = world(about)
        return MapCamera(about.x - w.x * scale, about.y - w.y * scale, scale)
    }

    /**
     * On the way to another view. What stays in place while the scale changes stays in place all the way, so
     * coming closer goes straight at what is looked at.
     */
    fun towards(to: MapCamera, t: Float): MapCamera {
        if (abs(to.scale / scale - 1) <= 0.02f) return MapCamera(x + (to.x - x) * t, y + (to.y - y) * t, scale + (to.scale - scale) * t)
        val now = scale * (to.scale / scale).pow(t)
        val share = (now - scale) / (to.scale - scale)
        return MapCamera(x + (to.x - x) * share, y + (to.y - y) * share, now)
    }

    companion object {
        const val LEAST = 0.1f
        const val MOST = 1.75f

        /** All of `bounds` in the middle of what the bars leave free, never larger than `largest`. */
        fun fitting(bounds: Box, width: Float, height: Float, room: Room, largest: Float = 1f): MapCamera {
            val free = Box(room.left, room.top, max(width - room.left - room.right, 1f), max(height - room.top - room.bottom, 1f))
            if (bounds.width <= 0 || bounds.height <= 0) return MapCamera(free.midX, free.midY)
            val scale = min(max(min(free.width / bounds.width, free.height / bounds.height), LEAST), largest)
            return MapCamera(free.midX - bounds.midX * scale, free.midY - bounds.midY * scale, scale)
        }
    }
}

/** How near the map is, and with it how much a card says (docs/design.md, "The map"). */
enum class MapDistance {
    Away, Names, Far, Middle, Near;

    companion object {
        /** From here on a card is smaller than a finger. */
        const val FINGER = 0.3f

        fun at(scale: Float) = when {
            scale >= 0.8f -> Near
            scale >= 0.55f -> Middle
            scale >= FINGER -> Far
            scale >= 0.22f -> Names
            else -> Away
        }
    }
}
