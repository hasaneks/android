package build.servera.design

import androidx.compose.foundation.background
import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.darkColorScheme
import androidx.compose.material3.lightColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.Immutable
import androidx.compose.runtime.ReadOnlyComposable
import androidx.compose.runtime.compositionLocalOf
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.ui.Modifier
import androidx.compose.ui.composed
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.dropShadow
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.RectangleShape
import androidx.compose.ui.graphics.Shape
import androidx.compose.ui.graphics.shadow.Shadow
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.DpOffset
import androidx.compose.ui.unit.dp
import androidx.compose.foundation.border
import androidx.compose.foundation.shape.RoundedCornerShape
import build.servera.core.Tone

/** A colour of the design, as `0xRRGGBB` and how much of it covers. */
@Immutable
data class Shade(val rgb: Int, val alpha: Float = 1f) {
    val color: Color get() = Color(rgb or (0xFF shl 24)).copy(alpha = alpha)
}

/** What something stands on: a colour is a step from its ground, so it depends on it. */
enum class Ground {
    Page, Pane, Over, OverPane;

    /** The same with a pane on it. */
    val withPane: Ground get() = if (this == Over || this == OverPane) OverPane else Pane
}

/** A colour, light and dark, on each ground it is another on. */
@Immutable
class Ink(
    private val page: Pair<Shade, Shade>, private val pane: Pair<Shade, Shade>? = null,
    private val over: Pair<Shade, Shade>? = null, private val overPane: Pair<Shade, Shade>? = null,
) {
    fun on(ground: Ground, dark: Boolean): Color {
        val pair = when (ground) {
            Ground.Page -> page
            Ground.Pane -> pane ?: page
            Ground.Over -> over ?: page
            Ground.OverPane -> overPane ?: pane ?: over ?: page
        }
        return (if (dark) pair.second else pair.first).color
    }

    /** As it is where it is used. */
    val color: Color @Composable @ReadOnlyComposable get() = on(LocalGround.current, LocalDark.current)
}

@Immutable
class Depth(val light: List<Layer>, val dark: List<Layer>) {
    @Immutable data class Layer(val x: Float, val y: Float, val blur: Float, val spread: Float, val shade: Shade)
}

val LocalGround = compositionLocalOf { Ground.Page }
val LocalDark = staticCompositionLocalOf { false }
/** The colour of words and icons that have none of their own. */
val LocalInk = compositionLocalOf { Color.Black }
/** Nobody answers: what was read before says nothing about how things are now, so it is grey and stands still. */
val LocalAway = compositionLocalOf { false }
/** A laptop's or a tablet's page: the bar has its words in the middle, and panes stand beside each other. */
val LocalWide = compositionLocalOf { false }
/** A wide page with little room: the bar says less, so that all of it stays there. */
val LocalTight = compositionLocalOf { false }

@Composable
fun ServeraTheme(dark: Boolean = isSystemInDarkTheme(), content: @Composable () -> Unit) {
    fun Ink.now(ground: Ground = Ground.Page) = on(ground, dark)
    val base = if (dark) darkColorScheme() else lightColorScheme()
    // Material draws only what is the system's: the caret, the handles of a selection, a sheet.
    val scheme = base.copy(
        primary = Inks.Fg.now(), onPrimary = Inks.Bg.now(), background = Inks.Bg.now(), onBackground = Inks.Fg.now(),
        surface = Inks.Surface.now(Ground.Over), onSurface = Inks.Fg.now(), onSurfaceVariant = Inks.FgMuted.now(),
        surfaceContainer = Inks.Surface.now(Ground.Over), surfaceContainerLow = Inks.Surface.now(Ground.Over), surfaceTint = Color.Transparent,
        secondaryContainer = Inks.Surface2.now(), onSecondaryContainer = Inks.Fg.now(), error = Inks.Danger.now(), outline = Inks.BorderStrong.now(),
    )
    MaterialTheme(colorScheme = scheme) {
        CompositionLocalProvider(LocalDark provides dark, LocalGround provides Ground.Page, LocalInk provides Inks.Fg.now(), content = content)
    }
}

/** What stands on another ground: its colours move a step with it. */
@Composable
fun On(ground: Ground, content: @Composable () -> Unit) {
    CompositionLocalProvider(LocalGround provides ground, LocalInk provides Inks.Fg.on(ground, LocalDark.current), content = content)
}

/** The words and icons inside in this colour. */
@Composable
fun Tinted(ink: Ink, content: @Composable () -> Unit) = CompositionLocalProvider(LocalInk provides ink.color, content = content)

@Composable
fun Modifier.ground(ink: Ink, shape: Shape = RectangleShape): Modifier = background(ink.color, shape)

/** The design's shadow under an opaque shape with these corners. */
fun Modifier.depth(depth: Depth, shape: Shape): Modifier = composed {
    var out = this
    for (layer in if (LocalDark.current) depth.dark else depth.light) {
        // Without a blur it is a hairline round the shape.
        out = if (layer.blur == 0f) out.border(layer.spread.dp, layer.shade.color, shape)
        else out.dropShadow(shape, Shadow(radius = layer.blur.dp, spread = layer.spread.dp, color = layer.shade.color, offset = DpOffset(layer.x.dp, layer.y.dp)))
    }
    out
}

/** A pane's ground: grey, softly round, without a line. Stand its content in [On] the ground's `withPane`. */
@Composable
fun Modifier.onPane(radius: Float = Corner.Card): Modifier = clip(RoundedCornerShape(radius.dp)).background(Inks.Pane.color)

/** What floats over a page that scrolls under it: the pill of places, the pill of changes. */
@Composable
fun Modifier.glass(shape: Shape): Modifier =
    dropShadow(shape, Shadow(radius = 24.dp, color = Color.Black.copy(alpha = 0.18f), offset = DpOffset(0.dp, 8.dp)))
        .background(Inks.Surface.on(Ground.Over, LocalDark.current).copy(alpha = 0.96f), shape)
        .border(1.dp, Inks.BorderStrong.color, shape)

/** The colour of a word that says it. */
val Tone.ink: Ink get() = when (this) {
    Tone.Success -> Inks.Success
    Tone.Warning -> Inks.Warning
    Tone.Danger -> Inks.Danger
    Tone.Neutral -> Inks.FgMuted
    Tone.Change -> Inks.Change
}
val Tone.dot: Ink get() = if (this == Tone.Neutral) Inks.FgSubtle else ink
