package build.servera.design

import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.CubicBezierEasing
import androidx.compose.animation.core.tween
import androidx.compose.foundation.Canvas
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.PathMeasure
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.drawscope.clipPath
import androidx.compose.ui.graphics.drawscope.scale
import androidx.compose.ui.graphics.drawscope.translate
import androidx.compose.ui.graphics.vector.PathParser
import kotlinx.coroutines.delay

/** How the mark is drawn: open, opening once, or opening and closing for as long as it shows. */
enum class MarkMotion { Still, Open, Loop }

/** The mark's shapes in a 32-unit box, whose middle 26 units show. */
object MarkShapes {
    const val BOX = 26f
    const val ORIGIN = 3f
    val halves: List<Path> by lazy { MarkPaths.halves.map { PathParser().parsePathString(it).toPath() } }
    val road: Path by lazy { PathParser().parsePathString(MarkPaths.ROAD).toPath() }
    val centre: Path by lazy { PathParser().parsePathString(MarkPaths.CENTRE).toPath() }
    val circle: Path by lazy { Path().apply { addOval(Rect(Offset(16f, 16f), 12.4f)) } }
}

private val opening = CubicBezierEasing(0.65f, 0f, 0.35f, 1f)

/** The Servera mark: a circle split by an S-shaped road, in the colour of the words around it. */
@Composable
fun Mark(modifier: Modifier = Modifier, motion: MarkMotion = MarkMotion.Still) {
    val color = LocalInk.current
    val moves = motion != MarkMotion.Still && !stillMotion
    val start = remember { Animatable(0f) }
    val end = remember { Animatable(1f) }
    if (moves) LaunchedEffect(motion) {
        start.snapTo(0f); end.snapTo(1f)
        if (motion == MarkMotion.Open) { delay(250); start.animateTo(1f, tween(1100, easing = opening)); return@LaunchedEffect }
        while (true) {
            start.snapTo(0f); end.snapTo(1f)
            delay(190); start.animateTo(1f, tween(910, easing = opening))
            delay(190); start.snapTo(0f); end.snapTo(0f); end.animateTo(1f, tween(910, easing = opening))
            delay(200)
        }
    }
    val covered = remember { Path() }
    Canvas(modifier) {
        scale(size.minDimension / MarkShapes.BOX, pivot = Offset.Zero) {
            translate(-MarkShapes.ORIGIN, -MarkShapes.ORIGIN) {
                for (half in MarkShapes.halves) drawPath(half, color)
                if (moves && end.value > start.value) clipPath(MarkShapes.road) {
                    clipPath(MarkShapes.circle) {
                        val measure = PathMeasure().apply { setPath(MarkShapes.centre, false) }
                        covered.reset()
                        measure.getSegment(measure.length * start.value, measure.length * end.value, covered, true)
                        drawPath(covered, color, style = Stroke(6.8f))
                    }
                }
            }
        }
    }
}
