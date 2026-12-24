package build.servera.app.pages.home

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.draw.drawWithCache
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.PathEffect
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.text.rememberTextMeasurer
import androidx.compose.ui.unit.dp
import build.servera.app.pages.project.MapText
import build.servera.app.pages.project.round
import build.servera.core.Connection
import build.servera.core.ServicePreview
import build.servera.core.Tone
import build.servera.core.Words
import build.servera.core.map.MapLayout
import build.servera.core.map.MapLine
import build.servera.core.map.Point
import build.servera.core.word
import build.servera.core.map.Box as Place
import build.servera.design.Corner
import build.servera.design.Hairline
import build.servera.design.Icon
import build.servera.design.Icons
import build.servera.design.Inks
import build.servera.design.LocalAway
import build.servera.design.Medium
import build.servera.design.ServiceIcon
import build.servera.design.Step
import build.servera.design.type
import kotlin.math.ceil
import kotlin.math.max
import kotlin.math.min
import kotlin.math.round

/**
 * A project seen from afar: its services where they stand on its map, and the lines between them. Opening the
 * project comes closer to the same picture (docs/design.md, "Projects").
 */
@Composable
fun ProjectMap(services: List<ServicePreview>, connections: List<Connection>, modifier: Modifier = Modifier) {
    BoxWithConstraints(modifier.clearAndSetSemantics { }, Alignment.Center) {
        if (services.isEmpty()) {
            // Nothing yet: the place the first service will take.
            val ground = Inks.Bg.color
            val edge = Inks.BorderStrong.color
            Box(Modifier.size(116.dp, 50.dp).drawBehind {
                val corner = CornerRadius(Corner.Control.dp.toPx())
                drawRoundRect(ground, cornerRadius = corner)
                drawRoundRect(edge, cornerRadius = corner, style = Stroke(1.dp.toPx(), pathEffect = PathEffect.dashPathEffect(floatArrayOf(4.dp.toPx(), 4.dp.toPx()))))
            }, Alignment.Center) { Icon(Icons.Plus, 16.dp, Inks.FgSubtle) }
            return@BoxWithConstraints
        }
        val width = maxWidth.value
        val height = maxHeight.value
        val picture = remember(services, connections, width, height) { Picture(services, connections, width, height) }
        val ink = Inks.Edge.color
        Box(Modifier.fillMaxSize()) {
            Spacer(Modifier.fillMaxSize().drawWithCache {
                val path = Path().apply { for (line in picture.lines) round(line.corners(), 4f, density) }
                val stroke = Stroke(1.dp.toPx(), pathEffect = PathEffect.dashPathEffect(floatArrayOf(3.dp.toPx(), 3.dp.toPx())))
                onDrawBehind { drawPath(path, ink, style = stroke) }
            })
            for ((service, box) in picture.nodes) MapNode(service, box)
        }
    }
}

/** The map made small: the canvas's own geometry, then scaled, so a line leaves a card where it does there, and everything on whole points, so small cards stay sharp. */
private class Picture(services: List<ServicePreview>, connections: List<Connection>, width: Float, height: Float) {
    private val boxes = services.map(MapLayout::Item).let { MapLayout.boxes(it, MapLayout.positions(it)) }
    private val all = MapLayout.bounds(boxes.values)
    // One service does not fill the card: 0.4 is the largest a card gets.
    private val scale = minOf((width - room(width) * 2) / all.width, (height - room(height) * 2) / all.height, 0.4f)
    private val dx = (width - all.width * scale) / 2
    private val dy = (height - all.height * scale) / 2
    private fun room(side: Float) = min(24f, side * 0.12f)
    private fun x(v: Float) = round(dx + (v - all.x) * scale)
    private fun y(v: Float) = round(dy + (v - all.y) * scale)

    val nodes: List<Pair<ServicePreview, Place>> = services.mapNotNull { s -> boxes[s.id]?.let { s to Place(x(it.x), y(it.y), round(it.width * scale), round(it.height * scale)) } }
    val lines: List<MapLine> = connections.mapNotNull { c ->
        val from = boxes[c.from] ?: return@mapNotNull null
        val to = boxes[c.to] ?: return@mapNotNull null
        val line = MapLine.between(from, to, 0f)
        MapLine(Point(x(line.from.x) + 0.5f, y(line.from.y) + 0.5f), Point(x(line.to.x) + 0.5f, y(line.to.y) + 0.5f), line.across, (if (line.across) x(line.bend) else y(line.bend)) + 0.5f)
    }
}

/** The largest and the smallest a name is written. */
private val sizes = listOf(11f, 9.5f)

/**
 * One service on a small map: its mark, its name where there is room for all of it ("postg…" says less than
 * the mark alone), and an edge in a colour only when it is down or on its way.
 */
@Composable
private fun MapNode(service: ServicePreview, box: Place) {
    val away = LocalAway.current
    val word = service.word
    val off = word == Words.service("none") || word == Words.service("stopped")
    // The part above the volume, where the map has the name; type and mark shrink with the card.
    val face = if (service.volume == true) round(box.height * MapLayout.CARD_HEIGHT / MapLayout.WITH_VOLUME) else box.height
    val beside = minOf(16f, max(12f, box.width * 0.15f), face * 0.68f)
    val measurer = rememberTextMeasurer()
    val density = LocalDensity.current
    // Below that even the shortest name crowds its mark, and would be the only one on its map.
    val size = if (box.width < 46) null else remember(service.name, box, density) {
        sizes.firstOrNull { size ->
            val style = type(Step.Caption, Medium).copy(fontSize = with(density) { size.dp.toSp() })
            box.width >= beside + size / 2 + ceil(measurer.measure(service.name, style, maxLines = 1).size.width / density.density) + 10
        }
    }
    val mark = if (size == null) minOf(20f, box.width * 0.6f, face * 0.68f) else beside
    val shape = RoundedCornerShape(min(9f, box.height * 0.24f).coerceAtLeast(5f).dp)
    val edge = if (away) Inks.BorderStrong.color else if (word.tone == Tone.Danger) Inks.Danger.color.copy(alpha = 0.65f) else if (word.busy) Inks.Warning.color.copy(alpha = 0.65f) else Inks.BorderStrong.color
    Column(
        Modifier.offset(box.x.dp, box.y.dp).size(box.width.dp, box.height.dp)
            .graphicsLayer { shadowElevation = 2.dp.toPx(); this.shape = shape; ambientShadowColor = Color.Black.copy(alpha = 0.4f); spotShadowColor = Color.Black.copy(alpha = 0.4f) }
            .clip(shape).background(Inks.Surface.color).border(1.dp, edge, shape),
    ) {
        Row(Modifier.fillMaxWidth().height(face.dp), Arrangement.spacedBy(((size ?: 0f) / 2).dp, Alignment.CenterHorizontally), Alignment.CenterVertically) {
            ServiceIcon(service, mark.dp, Modifier.graphicsLayer { alpha = if (off) 0.5f else 1f })
            if (size != null) MapText(service.name, size, if (off) Inks.FgSubtle else Inks.Fg, weight = Medium)
        }
        if (service.volume == true) Box(Modifier.fillMaxWidth().weight(1f).background(Inks.Surface2.color)) { Hairline() }
    }
}
