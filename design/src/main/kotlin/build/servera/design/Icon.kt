package build.servera.design

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.layout.size
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.StrokeJoin
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.drawscope.scale
import androidx.compose.ui.graphics.vector.PathParser
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.Dp

private val parsed = HashMap<Icons, Path>()

/** The outline on the 24-unit grid; each is parsed once, on the main thread. */
fun Icons.path(): Path = parsed.getOrPut(this) { PathParser().parsePathString(outline).toPath() }

private val named by lazy { Icons.entries.associateBy { it.raw } }
/** An icon by the name the API gives it. */
fun iconNamed(raw: String): Icons? = named[raw]

/** An icon of the design: lucide's, with a line of 1.75, growing a little with the reader's text size. */
@Composable
fun Icon(icon: Icons, size: Dp = Size.Icon, ink: Ink? = null, modifier: Modifier = Modifier, label: String? = null, stroke: Float = 1.75f, color: Color = Color.Unspecified) {
    val shown = if (color != Color.Unspecified) color else ink?.color ?: LocalInk.current
    val side = size * LocalDensity.current.fontScale.coerceIn(1f, 1.4f)
    Canvas((if (label == null) modifier else modifier.semantics { contentDescription = label }).size(side)) { draw(icon, shown, stroke) }
}

fun DrawScope.draw(icon: Icons, color: Color, stroke: Float = 1.75f) {
    scale(size.minDimension / 24f, pivot = androidx.compose.ui.geometry.Offset.Zero) {
        drawPath(icon.path(), color, style = Stroke(stroke, cap = StrokeCap.Round, join = StrokeJoin.Round))
    }
}
