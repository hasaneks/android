package build.servera.app.pages.add

import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.requiredSize
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clipToBounds
import androidx.compose.ui.graphics.TransformOrigin
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.layout.Layout
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.isTraversalGroup
import androidx.compose.ui.semantics.onClick
import androidx.compose.ui.semantics.role
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.Constraints
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import build.servera.app.pages.project.CardSizes
import build.servera.app.pages.project.MapCards
import build.servera.app.pages.project.MapDots
import build.servera.app.pages.project.MapEye
import build.servera.app.pages.project.MapHands
import build.servera.app.pages.project.MapLines
import build.servera.app.pages.project.MapText
import build.servera.app.pages.project.Spot
import build.servera.app.pages.project.mapGround
import build.servera.app.pages.project.mapHandling
import build.servera.core.Connection
import build.servera.core.add.ComposeService
import build.servera.core.map.MapDistance
import build.servera.core.map.MapLayout
import build.servera.core.map.Room
import build.servera.design.Corner
import build.servera.design.Icon
import build.servera.design.Icons
import build.servera.design.Inks
import build.servera.design.Motion
import build.servera.design.Semibold
import build.servera.design.ServiceIcon
import build.servera.design.stillMotion
import java.util.UUID

/** The mark of a planned service (ServiceIcon): a managed database shows what it is, all else its image. */
@Composable
fun PlannedIcon(service: ComposeService, size: Dp) {
    val known = service.database.takeIf { service.managed }
    ServiceIcon(if (service.isBucket) "bucket" else if (service.managed) "database" else "app", known, known, if (service.build != null) "repo" else if (service.image.isEmpty()) null else "image", null, service.image, size)
}

/** The map knows its cards by an id; a planned service has only its name yet. */
private class PlanNames {
    private val known = HashMap<String, UUID>()
    fun id(name: String): UUID = known.getOrPut(name, UUID::randomUUID)
    fun name(id: UUID): String? = known.entries.firstOrNull { it.value == id }?.key
}

/**
 * The project a Compose file becomes, before any of it exists: the map's own dots, lines and eye (ServiceMap),
 * with cards that say what each service will be. `room` is what the bar and the pill cover.
 */
@Composable
fun PlanMap(services: List<ComposeService>, positions: Map<String, List<Double>>, room: Room, enabled: Boolean, modifier: Modifier = Modifier, open: (String) -> Unit) {
    val density = LocalDensity.current.density
    val still = stillMotion
    val scope = rememberCoroutineScope()
    val names = remember { PlanNames() }
    val hands = remember { MapHands(MapEye(), MapCards()) }
    val (eye, cards) = hands.eye to hands.cards
    val items = remember(services, positions) {
        services.map { s -> positions[s.name].orEmpty().let { at -> MapLayout.Item(names.id(s.name), at.getOrNull(0)?.toFloat() ?: 0f, at.getOrNull(1)?.toFloat() ?: 0f, !s.volumes.isNullOrEmpty()) } }
    }
    val lines = remember(services) { services.flatMap { s -> s.uses.orEmpty().map { Connection(names.id(s.name), names.id(it)) } } }

    DisposableEffect(hands) { hands.shows(scope); onDispose { eye.hold() } }
    DisposableEffect(room) { eye.see(eye.width, eye.height, room); onDispose { } }
    DisposableEffect(items, still) {
        eye.still = still
        hands.open = { id -> names.name(id)?.let(open) }
        hands.openDisk = hands.open
        val was = cards.items
        cards.read(items, if (still || was.isEmpty()) 0f else 0.52f)
        eye.bounds = cards.bounds
        // Everything again when other services stand on the map, never for a keystroke.
        if (was.map { it.id } != items.map { it.id }) eye.showAll(if (was.isEmpty()) 0f else 0.28f)
        onDispose { }
    }

    Box(
        modifier.fillMaxSize().clipToBounds().onSizeChanged { eye.see(it.width / density, it.height / density, room) }.semantics { isTraversalGroup = true; contentDescription = "Services" }
            .then(if (enabled) Modifier.mapHandling(hands) else Modifier),
    ) {
        MapDots(eye, Modifier.fillMaxSize())
        Layout({
            MapLines(lines, cards, eye.detail)
            for (service in services) key(service.name) { cards.spots[names.id(service.name)]?.let { PlannedPlace(service, it, hands) { open(service.name) } } }
        }, Modifier.graphicsLayer {
            val camera = eye.camera
            transformOrigin = TransformOrigin(0f, 0f)
            translationX = camera.x * density
            translationY = camera.y * density
            scaleX = camera.scale
            scaleY = camera.scale
            alpha = if (eye.ready) 1f else 0f
        }) { all, _ ->
            val placed = all.map { it.measure(Constraints()) }
            layout(0, 0) { placed.forEach { it.place(0, 0) } }
        }
    }
}

@Composable
private fun PlannedPlace(service: ComposeService, spot: Spot, hands: MapHands, open: () -> Unit) {
    val pressed by remember(spot) { derivedStateOf { hands.cards.pressed == spot.id } }
    val hovered by remember(spot) { derivedStateOf { hands.cards.hovered == spot.id } }
    val comes = remember { Animatable(if (hands.eye.ready && !hands.eye.still) 0f else 1f) }
    LaunchedEffect(Unit) { comes.animateTo(1f, Motion.panel()) }
    Box(Modifier.graphicsLayer {
        translationX = spot.at.x * density
        translationY = spot.at.y * density
        val s = 0.92f + 0.08f * comes.value
        scaleX = s; scaleY = s
        alpha = comes.value.coerceIn(0f, 1f)
    }) { PlannedCard(service, hands.eye.detail, pressed, hovered, open) }
}

/** A service that is not there yet, as its card will look (ServiceCard). It is only looked at: the map takes every press. */
@Composable
private fun PlannedCard(service: ComposeService, scale: Float, pressed: Boolean, hovered: Boolean, open: () -> Unit) {
    val sizes = remember(scale) { CardSizes(scale) }
    val give by animateFloatAsState(if (pressed) 0.985f else 1f, Motion.press(), label = "press")
    val distance = sizes.distance
    val line = service.line
    val volumes = service.volumes.orEmpty()
    val reached = if (service.build != null) null else when (service.public) { "domain" -> Icons.Globe to "Gets a domain"; "tcp" -> Icons.EthernetPort to "Gets a TCP proxy"; else -> null }
    Box(Modifier.testTag("planned-${service.name}").clearAndSetSemantics {
        contentDescription = listOfNotNull(service.shownName, line.text, reached?.second).joinToString(", ")
        role = Role.Button
        onClick { open(); true }
    }) {
        volumes.firstOrNull()?.let { first ->
            val corner = Corner.Card.dp
            Box(Modifier.offset(y = MapLayout.CARD_HEIGHT.dp - corner).requiredSize(MapLayout.CARD_WIDTH.dp, (MapLayout.WITH_VOLUME - MapLayout.CARD_HEIGHT).dp + corner)
                .background(Inks.Surface2.color, RoundedCornerShape(bottomStart = corner, bottomEnd = corner)).padding(start = 20.dp, end = 20.dp, top = corner), Alignment.CenterStart) {
                if (distance >= MapDistance.Middle) Row(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalAlignment = Alignment.CenterVertically) {
                    Icon(Icons.HardDrive, 14.dp, Inks.FgMuted)
                    MapText(if (volumes.size > 1) "${first.path}  +${volumes.size - 1}" else first.path, sizes.line, Inks.FgMuted)
                }
            }
        }
        val rim = if (distance <= MapDistance.Far && line.warns) Inks.Work else if (hovered) Inks.BorderStrong else Inks.Border
        Row(
            Modifier.graphicsLayer { scaleX = give; scaleY = give }.requiredSize(MapLayout.CARD_WIDTH.dp, MapLayout.CARD_HEIGHT.dp).mapGround(sizes.rim, if (hovered) 1 else 0, rim)
                .padding(start = if (distance == MapDistance.Away) 0.dp else if (distance == MapDistance.Names) 12.dp else 18.dp, end = if (distance == MapDistance.Away) 0.dp else if (distance == MapDistance.Names) 12.dp else 16.dp),
            if (distance == MapDistance.Away) Arrangement.Center else Arrangement.spacedBy(14.dp), Alignment.CenterVertically,
        ) {
            if (distance != MapDistance.Names) Box(Modifier.size(32.dp * sizes.logo), Alignment.Center) { PlannedIcon(service, 28.dp * sizes.logo) }
            if (distance != MapDistance.Away) Column(Modifier.weight(1f), horizontalAlignment = if (distance == MapDistance.Names) Alignment.CenterHorizontally else Alignment.Start) {
                MapText(service.shownName, sizes.name, Inks.Fg, weight = Semibold, tracking = -0.01f)
                if (distance >= MapDistance.Middle) MapText(line.text, sizes.line, if (line.warns) Inks.Warning else Inks.FgMuted, Modifier.padding(top = (0.25f * sizes.line).dp), lines = if (distance == MapDistance.Near && line.warns) 2 else 1, tracking = sizes.tracking)
            }
            if (reached != null && distance >= MapDistance.Middle) Icon(reached.first, 16.dp * sizes.state, Inks.FgSubtle)
        }
    }
}
