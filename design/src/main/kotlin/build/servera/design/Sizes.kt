package build.servera.design

import androidx.compose.animation.core.FiniteAnimationSpec
import androidx.compose.animation.core.tween
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp

object Size {
    val Bar = 56.dp
    val Button = 38.dp
    val Field = 50.dp
    val Tall = 50.dp
    val Target = 44.dp
    val Small = 32.dp
    val Row = 52.dp
    val Icon = 18.dp
    /** From here on a page is a laptop's. */
    val Wide = 700.dp
    val Roomy = 1100.dp
}

enum class PageWidth(val width: Dp?) { Column(656.dp), Frame(912.dp), Broad(1056.dp), Full(null) }

object Motion {
    fun <T> press(): FiniteAnimationSpec<T> = tween(MotionTokens.PressTime, easing = MotionTokens.EaseOutSoft)
    fun <T> surface(): FiniteAnimationSpec<T> = tween(MotionTokens.SurfaceTime, easing = MotionTokens.EaseOutSoft)
    fun <T> panel(): FiniteAnimationSpec<T> = tween(MotionTokens.PanelTime, easing = MotionTokens.EaseOutSoft)
    fun <T> travel(): FiniteAnimationSpec<T> = tween(MotionTokens.TravelTime, easing = MotionTokens.EaseOutSoft)
    fun <T> leave(): FiniteAnimationSpec<T> = tween(MotionTokens.PressTime, easing = MotionTokens.EaseInSoft)
}

/** The reader turned animations off: nothing breathes or turns by itself. */
val stillMotion: Boolean
    @Composable get() {
        val resolver = LocalContext.current.contentResolver
        return remember(resolver) { android.provider.Settings.Global.getFloat(resolver, android.provider.Settings.Global.ANIMATOR_DURATION_SCALE, 1f) == 0f }
    }

internal fun Motion.panelF() = tween<Float>(MotionTokens.PanelTime, easing = MotionTokens.EaseOutSoft)
internal fun Motion.panelI() = tween<androidx.compose.ui.unit.IntOffset>(MotionTokens.PanelTime, easing = MotionTokens.EaseOutSoft)
internal fun Motion.leaveF() = tween<Float>(140, easing = MotionTokens.EaseInSoft)
