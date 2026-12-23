package build.servera.app.pages.variables

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.ime
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.key
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalWindowInfo
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.selected
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.SpanStyle
import androidx.compose.ui.text.buildAnnotatedString
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.text.withStyle
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.IntRect
import androidx.compose.ui.unit.IntSize
import androidx.compose.ui.unit.LayoutDirection
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.Popup
import androidx.compose.ui.window.PopupPositionProvider
import androidx.compose.ui.window.PopupProperties
import build.servera.core.variables.References
import build.servera.design.Corner
import build.servera.design.Depths
import build.servera.design.Ground
import build.servera.design.Icon
import build.servera.design.Icons
import build.servera.design.Inks
import build.servera.design.On
import build.servera.design.ServiceIcon
import build.servera.design.Step
import build.servera.design.Text
import build.servera.design.depth
import build.servera.design.largeType
import kotlin.math.roundToInt

private val row = 44.dp

/** Over everything there is, under the field or above it where the window ends. */
@Composable
internal fun FloatingOffers(typed: TypedText, place: Rect, field: Rect, lines: Boolean) {
    val density = LocalDensity.current
    val window = LocalWindowInfo.current.containerSize
    val foot = window.height - WindowInsets.ime.getBottom(density)
    val gap = with(density) { 6.dp.toPx() }
    val below = with(density) { (foot - place.bottom - gap).toDp() } - 8.dp
    val above = with(density) { (place.top - gap).toDp() } - 32.dp
    val wanted = minOf(row * typed.matches.size, row * 7.5f) + 12.dp
    val under = below >= minOf(wanted, 190.dp) || below >= above
    val height = wanted.coerceAtMost(if (under) below else above).coerceAtLeast(minOf(row * 2 + 12.dp, wanted))
    val width = with(density) { if (lines) 320.dp else maxOf(320.dp, minOf(place.width.toDp(), 440.dp)) }.coerceAtMost(with(density) { window.width.toDp() } - 16.dp)
    val at = with(density) {
        val edge = if (lines) field.right - 8.dp.toPx() else window.width.toFloat()
        val x = place.left.coerceAtMost(edge - width.toPx()).coerceAtLeast(8.dp.toPx())
        IntOffset(x.roundToInt(), (if (under) place.bottom + gap else place.top - gap - height.toPx()).roundToInt())
    }
    val provider = remember(at) {
        object : PopupPositionProvider {
            override fun calculatePosition(anchorBounds: IntRect, windowSize: IntSize, layoutDirection: LayoutDirection, popupContentSize: IntSize) = at
        }
    }
    val shape = RoundedCornerShape(Corner.Menu.dp)
    Popup(provider, properties = PopupProperties(focusable = false)) {
        On(Ground.Over) { OfferList(typed, Modifier.size(width, height).depth(Depths.Float, shape).background(Inks.Surface.color, shape).clip(shape)) }
    }
}

/** The variables a value can lead to, the likeliest first. `plain`: in a sheet it stands on the page itself, and the finger chooses. */
@Composable
fun OfferList(typed: TypedText, modifier: Modifier = Modifier, plain: Boolean = false) {
    val list = rememberLazyListState()
    val large = largeType
    LaunchedEffect(typed.active, typed.matches) {
        val seen = list.layoutInfo.visibleItemsInfo
        if (seen.isNotEmpty() && (typed.active <= seen.first().index || typed.active >= seen.last().index)) list.scrollToItem(typed.active)
    }
    LazyColumn(modifier.semantics { contentDescription = "Variables to reference" }, list, PaddingValues(if (plain) 0.dp else 6.dp)) {
        itemsIndexed(typed.matches, key = { _, it -> it.candidate.path }) { i, match ->
            val c = match.candidate
            val muted = Inks.FgMuted.color
            Row(
                Modifier.fillMaxWidth().clip(RoundedCornerShape((Corner.Control - 2).dp)).then(if (i == typed.active && !plain) Modifier.background(Inks.Surface3.color) else Modifier)
                    .clickable { typed.take(c) }.semantics(mergeDescendants = true) { contentDescription = c.path; selected = i == typed.active }.heightIn(min = row).padding(horizontal = 10.dp),
                Arrangement.spacedBy(10.dp), Alignment.CenterVertically,
            ) {
                ReferenceMark(typed.references?.byId(when (c.kind) { References.Candidate.Kind.Service -> c.service; References.Candidate.Kind.Shared -> null; else -> typed.service }))
                Text(
                    buildAnnotatedString { withStyle(SpanStyle(muted)) { append(c.scope) }; append("\u200B"); append(c.key.splits) }, Step.Caption, ink = Inks.Fg, mono = true,
                    lines = if (large) 3 else 1, overflow = if (large) TextOverflow.Ellipsis else TextOverflow.MiddleEllipsis,
                )
            }
        }
    }
}

/** A name that may break after an underscore. */
internal val String.splits: String get() = replace("_", "_\u200B")

/** Whose variable a reference leads to: the service's mark, or a globe for what all of them share. */
@Composable
fun ReferenceMark(service: References.Scope?, size: Dp = 16.dp) = Box(Modifier.size(size).clearAndSetSemantics {}) {
    if (service != null) ServiceIcon(service.kind, service.template, service.icon, service.sourceType, service.repo, null, size) else Icon(Icons.Globe, size, Inks.FgMuted)
}
