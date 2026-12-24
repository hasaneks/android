package build.servera.app.entrance

import android.graphics.Canvas
import android.graphics.Paint
import android.graphics.RectF
import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.ceil
import kotlin.math.cos
import kotlin.math.exp
import kotlin.math.floor
import kotlin.math.hypot
import kotlin.math.ln
import kotlin.math.max
import kotlin.math.min
import kotlin.math.pow
import kotlin.math.sin
import kotlin.math.sqrt

// The field of the entrance (docs/design.md, "The entrance"), after EntranceField.metal. Every dot is a point
// that never leaves a square lattice by more than a part of its pitch. Distances are points (dp) from the
// view's top left; each frame is worked out from the time alone.

object Ease {
    fun seg(t: Float, a: Float, b: Float) = ((t - a) / (b - a)).coerceIn(0f, 1f)
    fun mix(a: Float, b: Float, t: Float) = a + (b - a) * t
    fun smooth(x: Float) = x * x * (3 - 2 * x)
    fun out(x: Float) = 1 - (1 - x).pow(4)
    fun outLong(x: Float) = 1 - (1 - x).pow(5)
    fun inOut(x: Float) = if (x < 0.5f) 4 * x * x * x else 1 - (-2 * x + 2).pow(3) / 2
}

private fun sat(x: Float) = x.coerceIn(0f, 1f)
private fun step(a: Float, b: Float, x: Float) = Ease.smooth(sat((x - a) / (b - a)))
private fun fract(x: Float) = x - floor(x)

class Ring(val x: Float, val y: Float, val radius: Float, val strength: Float)
/** Words stand here: the field goes quiet under them, `far` points around. */
class Calm(val left: Float, val top: Float, val right: Float, val bottom: Float, val far: Float)

class Field(
    val x: Float, val y: Float, val radius: Float,
    /** How loud it is far from the hollow, and on its rim. */
    val rest: Float = 0.082f, val rim: Float = 0.52f,
    /** Where the light on the rim comes from, in radians. */
    val sun: Float = -2.2f,
    /** How much it fades under the clock. */
    val top: Float = 0f,
    /** How far the first light has come, and the size of the point it starts from. */
    val front: Float = 1e5f, val point: Float = 0f,
    val rings: List<Ring> = emptyList(), val calm: List<Calm> = emptyList(),
)

class Body(
    val x: Float, val y: Float, val radius: Float,
    /** 0 to 1 each: how full it is, and lit as a ball. */
    val load: Float, val wake: Float, val flat: Float, val coin: Float,
    val lx: Float, val ly: Float, val lz: Float,
    /** How far the S is open. */
    val open: Float,
)

class Drift(val core: Float, val far: Float, val flow: Float, val into: Float, val out: Float, val dim: Float, val twist: Float)

/** Where every dot sits: five numbers each, the last one its own chance. */
internal object Seats {
    const val FIELD = 6f
    const val BODY = 4f
    private val bayer = floatArrayOf(0f, 8f, 2f, 10f, 12f, 4f, 14f, 6f, 3f, 11f, 1f, 9f, 15f, 7f, 13f, 5f)
    /** An even order that never makes a pattern the eye finds. */
    private fun order(x: Int, y: Int) = (bayer[(y and 3) * 4 + (x and 3)] + 0.5f) / 16

    /** The same chance every time: the entrance looks the same on every phone. */
    private class Chance(var seed: Long) {
        fun next(): Float { seed = seed * 16807 % 2147483647; return (seed / 2147483647.0).toFloat() }
        fun bell() = (next() + next() + next() - 1.5f) / 1.5f
    }

    fun field(w: Float, h: Float): FloatArray {
        val ox = (w / 2) % FIELD
        val oy = (h / 2) % FIELD
        val columns = ceil((w + FIELD) / FIELD).toInt()
        val rows = ceil((h + FIELD) / FIELD).toInt()
        val chance = Chance(7)
        val out = FloatArray(columns * rows * 3)
        var i = 0
        for (y in 0 until rows) for (x in 0 until columns) { out[i++] = x * FIELD + ox; out[i++] = y * FIELD + oy; order(x + 4, y + 4); out[i++] = chance.next(); }
        return out
    }

    private class Seat(val u: Float, val v: Float, val order: Float, val key: Float) { var rank = 0f }

    /** A disc of dots, taken from its middle outward. */
    fun body(r: Float): FloatArray {
        val n = ceil(r / BODY).toInt() + 1
        val chance = Chance(11)
        val seats = ArrayList<Seat>()
        for (y in -n..n) for (x in -n..n) {
            val d = hypot(x.toFloat(), y.toFloat()) * BODY
            if (d >= r + BODY * 0.7f) continue
            val b = order(x + 128, y + 128)
            val q = d / r
            seats += Seat(x * BODY / r, y * BODY / r, b, q * q + 0.15f * (b - 0.5f) + 0.06f * chance.next())
        }
        seats.sortedBy { it.key }.forEachIndexed { i, s -> s.rank = i.toFloat() / seats.size }
        val out = FloatArray(seats.size * 6)
        var i = 0
        for (s in seats) { out[i++] = s.u; out[i++] = s.v; out[i++] = s.rank; out[i++] = s.order; out[i++] = chance.next(); out[i++] = grain(s.u, s.v) }
        return out
    }

    /** What drifts in: when, how far beside its stream, which of the two, how large. */
    fun drift(): FloatArray {
        val chance = Chance(17)
        val out = FloatArray(1700 * 5)
        for (i in 0 until 1700) { out[i * 5] = chance.next(); out[i * 5 + 1] = chance.bell(); out[i * 5 + 2] = (i and 1).toFloat(); out[i * 5 + 3] = chance.next(); out[i * 5 + 4] = chance.next() }
        return out
    }

    private fun hash(x: Float, y: Float) = fract(sin(x * 127.1f + y * 311.7f) * 43758.547f)
    private fun noise(x: Float, y: Float): Float {
        val ix = floor(x); val iy = floor(y)
        val fx = Ease.smooth(x - ix); val fy = Ease.smooth(y - iy)
        return Ease.mix(Ease.mix(hash(ix, iy), hash(ix + 1, iy), fx), Ease.mix(hash(ix, iy + 1), hash(ix + 1, iy + 1), fx), fy)
    }
    /** At rest the body is one even tone with a little grain, which stands still. */
    private fun grain(u: Float, v: Float) = noise((0.80f * u - 0.60f * v) * 6 + 3, (0.60f * u + 0.80f * v) * 6 + 3) * 0.6f + noise((0.88f * u + 0.47f * v) * 15 + 9, (-0.47f * u + 0.88f * v) * 15 + 9) * 0.4f
}

/**
 * Draws the dots of one view. They are sorted into a few strengths, and each strength is one call to the
 * graphics chip: some ten thousand squares a frame are nothing to it that way.
 */
internal class DotPainter {
    private companion object { const val STRENGTHS = 16; const val SIZES = 14 }
    private var field = FloatArray(0)
    private var fieldW = 0f
    private var fieldH = 0f
    private var body = FloatArray(0)
    private var bodyRadius = 0f
    private val drift by lazy { Seats.drift() }
    private val bins = Array(STRENGTHS * SIZES) { FloatArray(256) }
    private val counts = IntArray(STRENGTHS * SIZES)
    private val paint = Paint().apply { strokeCap = Paint.Cap.SQUARE }
    private val biggest = 8f

    private fun put(x: Float, y: Float, size: Float, alpha: Float) {
        if (size <= 0.05f || alpha <= 0.01f) return
        // A square smaller than a pixel is a fainter one: its strength stands for its size.
        val s = (size / biggest * SIZES).toInt().coerceIn(0, SIZES - 1)
        val drawn = (s + 0.5f) * biggest / SIZES
        val a = (alpha * (size / drawn).pow(2)).coerceIn(0f, 1f)
        val bin = s * STRENGTHS + (a * STRENGTHS).toInt().coerceIn(0, STRENGTHS - 1)
        val n = counts[bin]
        if (n + 2 > bins[bin].size) bins[bin] = bins[bin].copyOf(bins[bin].size * 2)
        bins[bin][n] = x
        bins[bin][n + 1] = y
        counts[bin] = n + 2
    }

    private fun flush(canvas: Canvas, ink: Int, density: Float, shown: Float) {
        for (bin in bins.indices) {
            val n = counts[bin]
            if (n == 0) continue
            paint.color = ink
            paint.alpha = (((bin % STRENGTHS) + 0.5f) / STRENGTHS * 255 * shown).toInt().coerceIn(0, 255)
            paint.strokeWidth = (bin / STRENGTHS + 0.5f) * biggest / SIZES
            canvas.drawPoints(bins[bin], 0, n, paint)
            counts[bin] = 0
        }
    }

    fun draw(canvas: Canvas, w: Float, h: Float, density: Float, dark: Boolean, time: Float, shown: Float, f: Field, d: Drift?, b: Body?) {
        if (w != fieldW || h != fieldH) { field = Seats.field(w, h); fieldW = w; fieldH = h }
        val ink = if (dark) 0xFFF5F5F7.toInt() else 0xFF1D1D1F.toInt()
        canvas.save()
        canvas.scale(density, density)
        field(f, dark, time)
        if (d != null && b != null) drift(d, b, time)
        flush(canvas, ink, density, shown)
        if (b != null) {
            if (b.radius != bodyRadius) { body = Seats.body(b.radius); bodyRadius = b.radius }
            body(b, dark)
            canvas.save()
            // Once it is whole its outline is a circle, not a staircase.
            if (b.load >= 1f) canvas.clipPath(android.graphics.Path().apply { addCircle(b.x, b.y, b.radius, android.graphics.Path.Direction.CW) })
            flush(canvas, ink, density, shown)
            canvas.restore()
        }
        canvas.restore()
    }

    private fun field(u: Field, dark: Boolean, time: Float) {
        val open = sat(u.radius / 70)
        val a = 15 * open
        val fx = cos(u.sun)
        val fy = sin(u.sun)
        var i = 0
        while (i < field.size) {
            var x = field[i]; var y = field[i + 1]; val chance = field[i + 2]
            i += 3
            val vx = x - u.x; val vy = y - u.y
            val r = sqrt(vx * vx + vy * vy) + 0.001f
            if (r > u.front) continue
            val gx = vx / r; val gy = vy / r
            val dist = r - u.radius
            // Dots make room by stepping back a little and by thinning; nothing piles up.
            val out = dist + a
            val q = out - a + a * exp(-max(out, 0f) / 58)
            x += gx * (q - dist); y += gy * (q - dist)
            val keep = if (u.radius < 0.5f) 1f else step(0f, 9f, out)
            if (keep <= 0f && u.point <= 0f) continue
            val sw = 0.5f + 0.5f * sin(x * 0.0052f + time * 0.31f + sin(y * 0.0041f - time * 0.17f) * 1.7f) * sin(y * 0.0063f - time * 0.23f + x * 0.0021f)
            var tone = u.rest * (0.25f + 1.5f * sw * sw) * Ease.mix(1f, 0.5f, step(120f, 620f, q))
            // Light on a raised lip: the outer slope faces out, the inner one falls into the hollow.
            val nl = gx * fx + gy * fy
            val qq = max(q, 0f)
            val lit = nl * ((1 - exp(-qq / 16)) * exp(-qq / 82) * 1.25f - exp(-qq / 15) * 0.95f)
            tone += u.rim * open * ((if (dark) max(lit, 0f) else max(-lit, 0f)) + 0.10f * exp(-qq / 46) + 0.10f * max(if (dark) nl else -nl, 0f) * exp(-qq / 240))
            for (c in u.calm) {
                val ox = max(max(c.left - x, x - c.right), 0f); val oy = max(max(c.top - y, y - c.bottom), 0f)
                tone *= step(0f, c.far, sqrt(ox * ox + oy * oy))
            }
            if (u.front < 1e5f) tone *= 1 - step(u.front - 150, u.front, r)
            var px = 0f; var py = 0f
            for (ring in u.rings) {
                if (ring.strength <= 0.001f) continue
                val ox = x - ring.x; val oy = y - ring.y
                val l = sqrt(ox * ox + oy * oy) + 0.001f
                val z = (l - ring.radius) / (30 + ring.radius * 0.07f)
                val k = exp(-z * z) * ring.strength
                tone += k * 0.36f
                px += ox / l * k * 4; py += oy / l * k * 4
            }
            tone *= Ease.mix(1f, step(26f, 120f, y), u.top)
            x += px; y += py
            tone += (chance - 0.5f) * 0.05f * sat(tone * 8)
            if (u.point > 0 && abs(vx) < Seats.FIELD / 2 && abs(vy) < Seats.FIELD / 2) { put(u.x, u.y, u.point, 1f); continue }
            put(x, y, Seats.FIELD * sqrt(min(sat(tone), 0.56f)) * Ease.mix(0.5f, 1f, keep), Ease.mix(0.62f, 1f, sat(tone * 3)) * keep)
        }
    }

    private fun drift(u: Drift, b: Body, time: Float) {
        var i = 0
        while (i < drift.size) {
            val f = fract(drift[i] + u.flow / 8.5f)
            val beside = drift[i + 1]; val which = drift[i + 2]; val large = drift[i + 3]; val chance = drift[i + 4]
            i += 5
            if (f > u.into) continue
            var rr = u.core + (u.far - u.core) * (1 - f).pow(1.12f)
            val near = step(0.62f, 1f, f)
            val wide = 9 + 0.085f * (rr - u.core) + 16 * near
            val a = -1.1f + which * PI.toFloat() + (if (rr < u.twist) 0.50f else -0.10f) * ln(rr / u.twist) + beside * wide / rr * 1.6f +
                (0.05f * sin(time * 0.23f + which * 2) + 0.02f * sin(time * 0.6f + chance * 30)) * (1 - near) - near * near * (0.35f + 0.8f * chance)
            rr += (chance - 0.5f) * 30 * (1 - near * 0.5f)
            val on = step(0f, 0.05f, f) * (1 - step(0.93f, 1f, f)) * step(u.out - 0.04f, u.out + 0.04f, f) * u.dim
            put(b.x + cos(a) * rr, b.y + sin(a) * rr, 1.3f + 2 * large * large, on * Ease.mix(0.55f, 1f, chance))
        }
    }

    private fun body(u: Body, dark: Boolean) {
        val air = 0.035f
        val sl = hypot(u.lx, u.ly).coerceAtLeast(0.001f)
        val sx = u.lx / sl; val sy = u.ly / sl
        var i = 0
        while (i < body.size) {
            val wx = body[i]; val wy = body[i + 1]; val rank = body[i + 2]; val order = body[i + 3]; val chance = body[i + 4]; val grain = body[i + 5]
            i += 6
            val landed = u.load * (1 + air) - rank
            val f = sat(landed / air)
            if (f <= 0) continue
            val r = sqrt(wx * wx + wy * wy)
            var qx = wx; var qy = wy
            if (f < 1) {
                val e = (1 - f) * (1 - f)
                val a = e * (0.5f + 0.5f * chance)
                val c = cos(a); val s = sin(a)
                qx = c * wx - s * wy; qy = s * wx + c * wy
                val far = e * (0.16f + 0.22f * chance) / max(r, 0.02f)
                qx += qx * far; qy += qy * far
            }
            val fresh = exp(-(landed - air) * 30) * (1 - step(0.96f, 1f, u.load))
            var tone = u.flat * (0.62f + 0.76f * grain) + 0.42f * max(fresh, 0f) * f
            if (u.wake > 0) {
                val nz = sqrt(max(0f, 1 - r * r))
                val lam = sat((wx * u.lx + wy * u.ly + nz * u.lz) * 1.06f + 0.03f)
                val edge = (1 - max(nz, 0.2f)).pow(3.2f)
                val lt = lam.pow(1.15f) * Ease.mix(1f, 0.80f + 0.40f * grain, if (dark) 1f else 0.35f)
                val globe = if (dark) 0.07f + 0.70f * lt + 0.07f * edge else max(0.075f, 0.68f - 0.58f * lt) + 0.10f * edge
                // For the cut it calms down to a coin: the same light, less ball.
                val side = wx * sx + wy * sy
                val coin = (if (dark) 0.30f + 0.18f * side else 0.34f - 0.16f * side) * (0.82f + 0.36f * grain)
                tone = Ease.mix(tone, Ease.mix(globe, coin, u.coin), u.wake)
            }
            tone += (order - 0.5f) * 0.07f * sat(tone * (1 - tone) * 4)
            put(u.x + qx * u.radius, u.y + qy * u.radius, Seats.BODY * sqrt(tone.coerceIn(0f, 0.80f)), if (f < 1) step(0f, 0.35f, f) else 1f)
        }
    }
}
