package build.servera.app.pages.settings.extensions

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.StrokeJoin
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.drawscope.scale
import androidx.compose.ui.graphics.vector.PathParser
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import build.servera.core.Tone
import build.servera.core.extensions.InstalledExtension
import build.servera.design.Icon
import build.servera.design.Icons
import build.servera.design.Inks
import build.servera.design.Medium
import build.servera.design.MenuButton
import build.servera.design.Size
import build.servera.design.Step
import build.servera.design.Text
import build.servera.design.dot

// Lucide's badge, filled, with a check of its own.
private val badge by lazy { PathParser().parsePathString("M3.85 8.62a4 4 0 0 1 4.78-4.77 4 4 0 0 1 6.74 0 4 4 0 0 1 4.78 4.78 4 4 0 0 1 0 6.74 4 4 0 0 1-4.77 4.78 4 4 0 0 1-6.75 0 4 4 0 0 1-4.78-4.77 4 4 0 0 1 0-6.76z").toPath() }
private val check by lazy { PathParser().parsePathString("M8.5 12.2l2.3 2.3 4.7-4.7").toPath() }

/** The blue seal, or the amber sign. `says`: no word beside it says the same. */
@Composable
fun StandingMark(reviewed: Boolean, size: Dp, says: Boolean = false, modifier: Modifier = Modifier) {
    if (!reviewed) return Icon(Icons.TriangleAlert, size, Inks.Warning, modifier, label = if (says) "Not reviewed" else null)
    val blue = Tone.Change.dot.color
    val side = size * LocalDensity.current.fontScale.coerceIn(1f, 1.4f)
    Canvas((if (says) modifier.semantics { contentDescription = "Reviewed by Servera" } else modifier).size(side)) {
        scale(this.size.minDimension / 24f, pivot = Offset.Zero) {
            drawPath(badge, blue)
            drawPath(badge, blue, style = Stroke(2f, join = StrokeJoin.Round))
            drawPath(check, Color.White, style = Stroke(2.4f, cap = StrokeCap.Round, join = StrokeJoin.Round))
        }
    }
}

/** Whether Servera has read an extension's code, and at a press what that means. `name`: in a dialog, whose question it is stands before it. */
@Composable
fun StandingLine(standing: InstalledExtension.Standing, name: String? = null) {
    val quiet = if (standing.reviewed) Inks.FgSubtle else Inks.Warning
    MenuButton(listOfNotNull(name, standing.words, "what that means").joinToString(", "), menu = {
        Text(standing.means, Step.Body, ink = Inks.FgMuted, modifier = Modifier.padding(horizontal = 20.dp, vertical = 12.dp))
    }) {
        Row(Modifier.heightIn(min = Size.Target), Arrangement.spacedBy(8.dp), Alignment.CenterVertically) {
            StandingMark(standing.reviewed, 20.dp)
            if (name != null) Text(name, Step.Body, Medium, Inks.Fg, Modifier.weight(1f, fill = false), lines = 2)
            Text(standing.words, Step.Body, Medium, if (!standing.reviewed) Inks.Warning else if (name == null) Inks.Fg else Inks.FgMuted, lines = 1)
            Icon(Icons.Info, 16.dp, quiet)
        }
    }
}
