package build.servera.app.pages.project

import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.tween
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.requiredSize
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicText
import androidx.compose.foundation.text.TextAutoSize
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.draw.drawWithCache
import androidx.compose.ui.draw.dropShadow
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.StrokeJoin
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.drawscope.scale
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.shadow.Shadow
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.DpOffset
import androidx.compose.ui.unit.TextUnit
import androidx.compose.ui.unit.dp
import build.servera.core.map.CardFace
import build.servera.core.map.MapDistance
import build.servera.core.map.MapLayout
import build.servera.core.map.RingPhase
import build.servera.design.Corner
import build.servera.design.Icon
import build.servera.design.Icons
import build.servera.design.Ink
import build.servera.design.Inks
import build.servera.design.LocalAway
import build.servera.design.LocalDark
import build.servera.design.Motion
import build.servera.design.MotionTokens
import build.servera.design.ServiceIcon
import build.servera.design.TABULAR
import build.servera.design.dot
import build.servera.design.now
import build.servera.design.stillMotion
import java.time.Duration
import java.time.Instant
import kotlin.math.max
import kotlin.math.min

/**
 * The sizes on a card that is seen at a scale, in the card's own units: the map is what scales it. Its text
 * never gets smaller than can be read: from afar it grows on the card instead, and in the end it is all there is.
 */
class CardSizes(val scale: Float) {
    private val z = min(1f, scale)
    val distance = MapDistance.at(scale)
    val name = if (distance <= MapDistance.Names) 11 / scale else 16 * max(1f, 0.8125f / z)
    val line = 13 * max(1f, 0.923f / z)
    /** Small letters stand apart by themselves. The dashboard makes large ones small, and more of them fit. */
    val tracking = -0.1f * (max(1f, 0.923f / z) - 1)
    val logo = min(2.1f, max(1f, 0.6f / z))
    val state = min(2.4f, max(1f, 0.8f / z))
    /** Rims and rings, which would vanish if they shrank with the rest. */
    val rim = max(1f, 0.8f / z)
}

val CardFace.Line.Tone.ink: Ink get() = when (this) {
    CardFace.Line.Tone.Work, CardFace.Line.Tone.Warning -> Inks.Warning
    CardFace.Line.Tone.Done -> Inks.Fg
    CardFace.Line.Tone.Danger -> Inks.Danger
    CardFace.Line.Tone.Change -> Inks.Change
    CardFace.Line.Tone.Quiet -> Inks.FgMuted
}

/**
 * A service on the map (docs/design.md, "The map"): what it is, the one thing to know about it now, and a dot.
 * The rest is inside, one press closer. The disk it keeps hangs under its card. It is only looked at: the map
 * knows where its cards are, and takes every press itself.
 */
@Composable
fun ServiceCard(face: CardFace, scale: Float, pressed: Boolean, held: Boolean, hovered: Boolean, watched: Boolean, card: Modifier, disk: Modifier) {
    val sizes = remember(scale) { CardSizes(scale) }
    val away = LocalAway.current
    val give by animateFloatAsState(if (pressed && !held) 0.985f else 1f, Motion.press(), label = "press")
    val phase = face.phase
    Box {
        face.disk?.let { DiskStrip(it, sizes, disk) }
        val loud = sizes.distance <= MapDistance.Far && face.trouble && !away
        val rim = if (loud) (if (face.line?.tone == CardFace.Line.Tone.Danger) Inks.Failed else Inks.Work) else if (held || hovered) Inks.BorderStrong else Inks.Border
        Box(card.graphicsLayer { scaleX = give; scaleY = give }.requiredSize(MapLayout.CARD_WIDTH.dp, MapLayout.CARD_HEIGHT.dp).mapGround(sizes.rim, if (held) 2 else if (hovered) 1 else 0, rim)) {
            CardWords(face, sizes)
            // The ring asks for motion: without it the words say the same.
            if (phase != null && watched && !away && !stillMotion) DeployRing(phase, sizes.rim, Modifier.fillMaxSize())
        }
    }
}

/** The ground of a card, its hairline and its shadow. `lift`: it lies there, the pointer is on it, or a hand has it. */
@Composable
fun Modifier.mapGround(line: Float, lift: Int, rim: Ink): Modifier {
    val dark = LocalDark.current
    val edge = rim.color
    val ground = Inks.Surface.color
    val (blur, y, spread) = when (lift) { 2 -> Triple(48, 24, 16); 1 -> Triple(36, 16, 14); else -> Triple(24, 8, 12) }
    return dropShadow(RoundedCornerShape(Corner.Card.dp), Shadow(blur.dp, Color.Black.copy(alpha = if (dark) 0.8f else 0.2f), (-spread).dp, DpOffset(0.dp, y.dp))).drawBehind {
        val out = line.dp.toPx()
        val corner = Corner.Card.dp.toPx()
        drawRoundRect(edge, Offset(-out, -out), Size(size.width + 2 * out, size.height + 2 * out), CornerRadius(corner + out))
        drawRoundRect(ground, cornerRadius = CornerRadius(corner))
    }
}

/** Words on a card are part of a picture that the fingers make larger: the reader's type size does not count twice. */
@Composable
fun MapText(text: String, size: Float, ink: Ink, modifier: Modifier = Modifier, weight: FontWeight = FontWeight.Normal, lines: Int = 1, tracking: Float = 0f, middle: Boolean = false, least: Float? = null) {
    val density = LocalDensity.current
    fun units(v: Float): TextUnit = with(density) { v.dp.toSp() }
    val style = TextStyle(ink.color, units(size), weight, letterSpacing = units(tracking * size), textAlign = if (middle) TextAlign.Center else TextAlign.Start, fontFeatureSettings = TABULAR)
    BasicText(text, modifier, style, overflow = TextOverflow.Ellipsis, maxLines = lines,
        autoSize = least?.let { TextAutoSize.StepBased(units(size * it), units(size), units(size * 0.05f)) })
}

/** What a card says. */
@Composable
private fun CardWords(face: CardFace, sizes: CardSizes) {
    val distance = sizes.distance
    val pulse = face.pulse.takeIf { distance >= MapDistance.Middle }
    val shade = Inks.Fg.color.copy(alpha = 0.07f)
    val side = when (distance) { MapDistance.Away -> 0.dp to 0.dp; MapDistance.Names -> 12.dp to 12.dp; else -> 18.dp to 16.dp }
    Row(
        Modifier.fillMaxSize().clip(RoundedCornerShape(Corner.Card.dp)).drawWithCache {
            val shape = pulse?.let { pulsePath(it, size, 16.dp.toPx()) }
            onDrawBehind { if (shape != null) drawPath(shape, shade) }
        }.padding(start = side.first, end = side.second),
        if (distance == MapDistance.Away) Arrangement.Center else Arrangement.spacedBy(14.dp), Alignment.CenterVertically,
    ) {
        if (distance != MapDistance.Names) Box(Modifier.requiredSize(32.dp * sizes.logo).graphicsLayer { alpha = if (face.off) 0.45f else 1f }, Alignment.Center) {
            val m = face.mark
            ServiceIcon(m.kind, m.template, m.icon, m.source, m.repo, m.image, 28.dp * sizes.logo)
        }
        val line = face.line
        if (distance != MapDistance.Away) Column(Modifier.weight(1f), horizontalAlignment = if (distance == MapDistance.Names) Alignment.CenterHorizontally else Alignment.Start) {
            // From afar, where the line is gone, the name says that something waits.
            val ink = if (distance < MapDistance.Middle && line?.tone == CardFace.Line.Tone.Change) Inks.Change else if (face.off) Inks.FgMuted else Inks.Fg
            MapText(face.name, sizes.name, ink, weight = FontWeight.SemiBold, lines = nameLines(face, sizes), tracking = -0.01f, middle = distance == MapDistance.Names,
                least = if (distance == MapDistance.Far) 0.85f else null)
            if (line != null && distance >= MapDistance.Middle) Row(Modifier.padding(top = (0.25f * sizes.line).dp)) {
                MapText(line.text, sizes.line, line.tone.ink, Modifier.weight(1f, fill = false), lines = if (distance == MapDistance.Near && face.trouble) 2 else 1, tracking = sizes.tracking)
                line.since?.let { MapText(" · ${elapsed(it)}", sizes.line, line.tone.ink) }
            }
        }
        if (distance >= MapDistance.Middle || distance == MapDistance.Far && (face.phase != null || face.word.tone != build.servera.core.Tone.Success)) StateMark(face, sizes.state)
    }
}

/** A long name takes a second line wherever nothing else needs its room. */
private fun nameLines(face: CardFace, sizes: CardSizes): Int = when (sizes.distance) {
    MapDistance.Near -> if (face.trouble) 1 else 2
    MapDistance.Middle -> if (face.line == null) 2 else 1
    // One word is not cut in two for want of a few letters: it gets a little smaller.
    MapDistance.Far -> if (sizes.scale >= 0.42f && face.name.any { it in " -_." }) 2 else 1
    MapDistance.Names, MapDistance.Away -> 1
}

/** How it is, as a dot. A deploy that went well leaves a check there for a moment. */
@Composable
private fun StateMark(face: CardFace, size: Float) {
    val still = stillMotion
    val away = LocalAway.current
    val live = face.phase == RingPhase.Live && !still
    val checks = !away && !still && (face.phase == RingPhase.Live || face.phase == RingPhase.Gone && face.word.tone == build.servera.core.Tone.Success)
    val ink = (if (away) Inks.FgSubtle else if (face.word.busy) Inks.Work else if (live) Inks.Live else face.word.tone.dot).color
    val dot by animateFloatAsState(if (live) 0f else 1f, if (live) tween(120, 560) else Motion.surface(), label = "dot")
    Box(Modifier.requiredSize(16.dp * size).drawBehind { drawCircle(ink, 4.dp.toPx() * size * dot) }) {
        if (checks) MapCheck(16.dp * size)
    }
}

/** The check, drawn as the ring closes. */
@Composable
private fun MapCheck(size: Dp) {
    val there = remember { Animatable(0f) }
    val drawn = remember { Animatable(0f) }
    LaunchedEffect(Unit) { there.animateTo(1f, tween(280, 620, MotionTokens.EaseSettle)) }
    LaunchedEffect(Unit) { drawn.animateTo(1f, tween(320, 640, MotionTokens.EaseOutSoft)) }
    val ink = Inks.Live.color
    Spacer(Modifier.size(size).drawWithCache {
        val s = this.size.width / 16
        val whole = Path().apply { moveTo(3.5f * s, 8.5f * s); lineTo(6.5f * s, 11.5f * s); lineTo(12.5f * s, 4.5f * s) }
        val measure = androidx.compose.ui.graphics.PathMeasure().apply { setPath(whole, false) }
        val part = Path()
        onDrawBehind {
            part.rewind()
            measure.getSegment(0f, measure.length * drawn.value, part, true)
            scale(0.6f + 0.4f * there.value) { drawPath(part, ink, there.value.coerceIn(0f, 1f), Stroke(this.size.width / 8, cap = StrokeCap.Round, join = StrokeJoin.Round)) }
        }
    })
}

/** The disk a service keeps, under its card. */
@Composable
private fun DiskStrip(disk: CardFace.Disk, sizes: CardSizes, modifier: Modifier) {
    val ground = Inks.Surface2.color
    Row(
        modifier.offset(y = MapLayout.CARD_HEIGHT.dp).requiredSize(MapLayout.CARD_WIDTH.dp, (MapLayout.WITH_VOLUME - MapLayout.CARD_HEIGHT).dp).drawBehind {
            // It begins under the card, whose corners would show the map beneath them.
            val under = Corner.Card.dp.toPx()
            drawRoundRect(ground, Offset(0f, -2 * under), Size(size.width, size.height + 2 * under), CornerRadius(under))
        }.padding(horizontal = 20.dp),
        Arrangement.spacedBy(8.dp), Alignment.CenterVertically,
    ) {
        if (sizes.distance >= MapDistance.Middle) {
            Icon(Icons.HardDrive, 14.dp, Inks.FgMuted)
            MapText(disk.name, sizes.line, Inks.FgMuted)
        }
    }
}

/** Minutes and seconds since a moment, counting: "1:42". */
@Composable
private fun elapsed(since: Instant): String {
    val s = max(0, Duration.between(since, now(Duration.ofSeconds(1), since)).seconds)
    return if (s < 3600) "%d:%02d".format(s / 60, s % 60) else "%d:%02d:%02d".format(s / 3600, s % 3600 / 60, s % 60)
}

/** The last hour of a service that answers requests: a pale shape along the foot of its card, to feel rather than to read. */
private fun pulsePath(values: List<Double>, size: Size, height: Float): Path? {
    if (values.size < 2) return null
    // Three minutes to a point.
    val smooth = values.indices.map { (values[max(0, it - 1)] + values[it] + values[min(values.size - 1, it + 1)]) / 3 }
    val peak = smooth.max().takeIf { it > 0 } ?: return null
    return Path().apply {
        moveTo(0f, size.height)
        smooth.forEachIndexed { i, y -> lineTo(size.width * i / (smooth.size - 1), size.height - (1 + (y / peak).toFloat() * 13) * height / 16) }
        lineTo(size.width, size.height)
        close()
    }
}
