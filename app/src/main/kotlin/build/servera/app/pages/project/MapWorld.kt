package build.servera.app.pages.project

import android.graphics.Matrix
import androidx.compose.animation.core.LinearEasing
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.rememberInfiniteTransition
import androidx.compose.animation.core.tween
import androidx.compose.foundation.layout.Spacer
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.drawWithCache
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Canvas
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.ImageShader
import androidx.compose.ui.graphics.Paint
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.PathEffect
import androidx.compose.ui.graphics.ShaderBrush
import androidx.compose.ui.graphics.TileMode
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.unit.dp
import build.servera.core.Connection
import build.servera.core.map.MapLayout
import build.servera.core.map.MapLine
import build.servera.core.map.Point
import build.servera.design.Ink
import build.servera.design.Inks
import build.servera.design.Shade
import build.servera.design.stillMotion
import java.util.UUID
import kotlin.math.hypot
import kotlin.math.max
import kotlin.math.min
import kotlin.math.roundToInt

/** The dots cards stand on. They are for near: from afar the cards stand on nothing but the page. */
@Composable
fun MapDots(eye: MapEye, modifier: Modifier = Modifier) {
    val ink = Inks.CanvasDot.color
    Spacer(modifier.drawWithCache {
        // One dot, repeated by the graphics chip: however many there are, they cost the same.
        val gap = MapLayout.DOT.dp.toPx()
        val side = gap.roundToInt()
        val tile = ImageBitmap(side, side)
        Canvas(tile).drawCircle(Offset(side / 2f, side / 2f), 0.75f.dp.toPx(), Paint().apply { color = ink; isAntiAlias = true })
        val shader = ImageShader(tile, TileMode.Repeated, TileMode.Repeated)
        val brush = ShaderBrush(shader)
        val place = Matrix()
        onDrawBehind {
            val camera = eye.camera
            val strength = (2.5f * camera.scale - 1).coerceIn(0f, 1f)
            if (strength > 0) {
                val size = gap * camera.scale
                place.setScale(size / side, size / side)
                // The middle of a tile stands on a corner of the grid.
                place.postTranslate(camera.x * density - size / 2, camera.y * density - size / 2)
                shader.setLocalMatrix(place)
                drawRect(brush, alpha = strength)
            }
        }
    })
}

/** 30% of the text on the page, as a colour of its own: lines that run together stay as light as one. */
private val quietLine = Ink(Pair(Shade(0xB3B3B3), Shade(0x4C4C4D)))

/**
 * Who uses whom: dashed lines with right angles, each ending in an arrow at the service it uses. They are
 * quiet, and those of the card that is pointed at are lit and run. Where the cards are is read while drawing,
 * so that one that is carried takes its lines along without anything being composed.
 */
@Composable
fun MapLines(connections: List<Connection>, cards: MapCards, scale: Float) {
    val thick = max(1f, 0.8f / min(1f, scale))
    val quiet = quietLine.color
    val lit = Inks.Fg.color
    fun ways(of: (Connection) -> Boolean) = connections.filter(of).mapNotNull { line ->
        cards.box(line.from)?.let { from -> cards.box(line.to)?.let { MapLine.between(from, it, 4f) } }
    }
    fun touches(line: Connection, id: UUID?) = line.from == id || line.to == id
    Spacer(Modifier.drawWithCache {
        val on = cards.lit
        val drawn = Drawn(ways { !touches(it, on) }, thick, density)
        onDrawBehind { drawn.draw(this, quiet, 1.25f * thick, 0f) }
    })
    if (cards.lit != null) LitLines(thick, lit) { ways { touches(it, cards.lit) } }
}

@Composable
private fun LitLines(thick: Float, ink: Color, ways: () -> List<MapLine>) {
    val runs = if (stillMotion) null else rememberInfiniteTransition(label = "lines").animateFloat(0f, 1f, infiniteRepeatable(tween(800, easing = LinearEasing)), "phase")
    Spacer(Modifier.drawWithCache {
        val drawn = Drawn(ways(), thick, density)
        onDrawBehind { drawn.draw(this, ink, 1.5f * thick, runs?.value ?: 0f) }
    })
}

private class Drawn(ways: List<MapLine>, private val thick: Float, private val density: Float) {
    private val lines = Path()
    private val arrows = Path()
    private val dash = 5 * thick * density

    init {
        for (way in ways) {
            // From its end: there the dashes stand still while the other card moves.
            lines.round(way.corners(MapLine.ARROW).asReversed(), 12f, density)
            way.arrow(thick).forEachIndexed { i, p -> if (i == 0) arrows.moveTo(p.x * density, p.y * density) else arrows.lineTo(p.x * density, p.y * density) }
            arrows.close()
        }
    }

    fun draw(on: DrawScope, ink: Color, width: Float, phase: Float) = with(on) {
        drawPath(lines, ink, style = Stroke(width * density, pathEffect = PathEffect.dashPathEffect(floatArrayOf(dash, dash), phase * 2 * dash)))
        drawPath(arrows, ink)
    }
}

/** A line through points, round at its corners, from the world's units into pixels. */
fun Path.round(points: List<Point>, radius: Float, density: Float) = points.forEachIndexed { i, p ->
    if (i == 0) return@forEachIndexed moveTo(p.x * density, p.y * density)
    val next = points.getOrNull(i + 1) ?: return@forEachIndexed lineTo(p.x * density, p.y * density)
    val before = points[i - 1]
    val a = hypot(before.x - p.x, before.y - p.y)
    val b = hypot(next.x - p.x, next.y - p.y)
    val r = min(radius, min(a, b) / 2)
    if (r <= 0) return@forEachIndexed
    lineTo((p.x + (before.x - p.x) * r / a) * density, (p.y + (before.y - p.y) * r / a) * density)
    quadraticTo(p.x * density, p.y * density, (p.x + (next.x - p.x) * r / b) * density, (p.y + (next.y - p.y) * r / b) * density)
}
