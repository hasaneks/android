package build.servera.app.pages.project

import androidx.compose.animation.core.Animatable
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.absoluteOffset
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.size
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clipToBounds
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.graphics.TransformOrigin
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.drawscope.drawIntoCanvas
import androidx.compose.ui.graphics.Paint
import androidx.compose.ui.draw.drawWithContent
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.layout.Layout
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.layout.positionInWindow
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.CustomAccessibilityAction
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.customActions
import androidx.compose.ui.semantics.isTraversalGroup
import androidx.compose.ui.semantics.onClick
import androidx.compose.ui.semantics.onLongClick
import androidx.compose.ui.semantics.role
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.traversalIndex
import androidx.compose.ui.unit.Constraints
import androidx.compose.ui.unit.dp
import androidx.compose.ui.zIndex
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.lifecycle.compose.currentStateAsState
import build.servera.app.frame.Cards
import build.servera.app.frame.FindsCards
import build.servera.app.frame.LocalCards
import build.servera.app.frame.WhileSeen
import build.servera.app.model.InstallationHome
import build.servera.app.model.LocalHome
import build.servera.app.model.ProjectModel
import build.servera.app.pages.service.ServiceActionItems
import build.servera.app.pages.service.actions
import build.servera.core.CanvasService
import build.servera.core.attempt
import build.servera.core.map.Box as Place
import build.servera.core.map.CardFace
import build.servera.core.map.MapLayout
import build.servera.core.map.Point
import build.servera.core.map.Room
import build.servera.design.MenuPopup
import build.servera.design.Motion
import build.servera.design.stillMotion
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.serialization.Serializable
import java.util.UUID

/** Which menu is asked for: a card's, or with no card the map's own, where the finger was. */
private data class Asked(val card: UUID?, val at: Point)

/**
 * The project as a map (docs/design.md, "The map"): its services where they were put, and who uses whom. Dots,
 * lines and cards are one world under one eye (MapEye), moved by hand (MapHands). Pressing a card comes closer
 * to it. `room`: what the bar and the pills cover. `refit` counts up to show everything again.
 */
@Composable
fun ServiceMap(project: ProjectModel, services: List<CanvasService>, room: Room, mayChange: Boolean, refit: Int, modifier: Modifier = Modifier, ground: (@Composable ColumnScope.() -> Unit)?) {
    val home = LocalHome.current
    val density = LocalDensity.current.density
    val haptics = LocalHapticFeedback.current
    val still = stillMotion
    val scope = rememberCoroutineScope()
    val hands = remember(project.environmentID) { project.keep("map-${project.environmentID}") { MapHands(MapEye(), MapCards()) } }
    val eye = hands.eye
    val cards = hands.cards
    val seen = LocalLifecycleOwner.current.lifecycle.currentStateAsState().value.isAtLeast(Lifecycle.State.RESUMED)
    val now by rememberUpdatedState(services)
    val canAsk by rememberUpdatedState(ground != null)
    var asked by remember { mutableStateOf<Asked?>(null) }
    var pulses by remember { mutableStateOf(emptyMap<UUID, List<Double>>()) }
    val moments = remember { DeployMoments() }
    val window = remember { Origin() }
    val windowCards = LocalCards.current

    DisposableEffect(hands) {
        hands.shows(scope)
        onDispose { hands.shows(home.scope); hands.eye.hold() }
    }
    val finds = remember(hands, density) {
        { id: Any -> cards.find(id)?.let { box -> eye.camera.screen(box).let { Rect(Offset(it.x, it.y) * density + window.at, androidx.compose.ui.geometry.Size(it.width, it.height) * density) } } }
    }
    FindsCards(finds)

    val items = remember(services) { services.map(MapLayout::Item) }
    val disks = remember(services) { buildMap<UUID, UUID> { for (s in services) s.volumes?.firstOrNull()?.id?.let { put(s.id, it) } } }
    DisposableEffect(hands, items, still, mayChange, disks) {
        eye.still = still
        hands.mayMove = mayChange
        cards.disks = disks
        // The map goes when its page does: what it grew out of stays known for the way back.
        fun leave(id: Any, card: UUID) { cards.last = card; finds(id)?.let { windowCards?.put(id, it) } }
        hands.open = { id -> leave(Cards.service(id), id); home.route.openService(id) }
        hands.openDisk = { id -> disks[id]?.let { leave(Cards.volume(it), id); home.route.openVolume(it) } }
        hands.menu = { id, at -> if (if (id == null) canAsk else now.firstOrNull { it.id == id }?.let { home.actions(project, it).isNotEmpty() } == true) { asked = Asked(id, at); haptics.performHapticFeedback(HapticFeedbackType.LongPress) } }
        hands.bump = { haptics.performHapticFeedback(HapticFeedbackType.LongPress) }
        hands.put = { saves -> eye.bounds = cards.bounds; home.saving.launch { save(home, project, cards, saves); eye.bounds = cards.bounds } }
        hands.changed(items)
        onDispose { }
    }
    DisposableEffect(room) { eye.see(eye.width, eye.height, room); onDispose { } }
    LaunchedEffect(refit) { if (refit > 0) { cards.read(items, if (still) 0f else 0.52f); eye.bounds = cards.bounds; eye.showAll(0.44f) } }
    DisposableEffect(services, seen) { moments.read(services, seen, scope); onDispose { } }
    WhileSeen(project, project.environmentID) { while (true) { readPulses(project)?.let { if (it != pulses) pulses = it }; delay(30_000) } }

    val known = remember { HashMap<UUID, CardFace>() }
    // One that says the same is the same: its card is not composed again.
    val faces = services.map { item ->
        val face = CardFace.of(item, moments.phase(item, seen), pulses[item.id])
        known[item.id]?.takeIf { it == face } ?: face.also { known[item.id] = it }
    }

    Box(
        modifier.fillMaxSize().clipToBounds().testTag("map")
            .onGloballyPositioned { window.at = it.positionInWindow() }
            .onSizeChanged { eye.see(it.width / density, it.height / density, room); hands.back() }
            .semantics {
                isTraversalGroup = true
                contentDescription = "Services"
                if (services.isNotEmpty()) customActions = listOf(CustomAccessibilityAction("Show Everything") { eye.showAll(0.28f); true })
            }
            .mapHandling(hands),
    ) {
        MapDots(eye, Modifier.fillMaxSize())
        World(Modifier.graphicsLayer {
            val camera = eye.camera
            transformOrigin = TransformOrigin(0f, 0f)
            translationX = camera.x * density
            translationY = camera.y * density
            scaleX = camera.scale
            scaleY = camera.scale
            alpha = if (eye.ready) 1f else 0f
        }) {
            MapLines(project.connections, cards, eye.detail)
            val order = remember(cards.spots) { MapLayout.reading(cards.spots.mapValues { it.value.at }).withIndex().associate { it.value to it.index } }
            for (face in faces) key(face.id) { cards.spots[face.id]?.let { MapCard(face, it, hands, seen, (order[face.id] ?: 0).toFloat(), home.actions(project, services.first { s -> s.id == face.id }).isNotEmpty()) } }
        }
        MapMenu(asked, eye, cards, { asked = null }) { id ->
            if (id == null) ground?.invoke(this) else services.firstOrNull { it.id == id }?.let { ServiceActionItems(project, it) }
        }
    }
}

/** Where the map is in its window. It changes with every frame of a page that comes closer, and draws nothing. */
private class Origin { var at = Offset.Zero }

/** Everything in it is as large as it wants and begins at the same corner; the layer of each says where it is. */
@Composable
private fun World(modifier: Modifier, content: @Composable () -> Unit) = Layout(content, modifier) { all, _ ->
    val placed = all.map { it.measure(Constraints()) }
    layout(0, 0) { placed.forEach { it.place(0, 0) } }
}

/** One card in its place. Where it is, is read by its layer alone: a card that is carried composes nothing. */
@Composable
private fun MapCard(face: CardFace, spot: Spot, hands: MapHands, seen: Boolean, order: Float, asks: Boolean) {
    val cards = hands.cards
    val held by remember(spot) { derivedStateOf { cards.held == spot.id } }
    val pressed by remember(spot) { derivedStateOf { cards.pressed == spot.id } }
    val hovered by remember(spot) { derivedStateOf { cards.hovered == spot.id } }
    // One that is added settles into its place; those the map opens with are there.
    val comes = remember { Animatable(if (hands.eye.ready && !hands.eye.still) 0f else 1f) }
    LaunchedEffect(Unit) { comes.animateTo(1f, Motion.panel()) }
    val lift = remember { Animatable(1f) }
    LaunchedEffect(held) { lift.animateTo(if (held && !hands.eye.still) 1.02f else 1f, Motion.surface()) }
    fun point() = cards.box(spot.id)?.let { hands.eye.camera.screen(it) }?.let { Point(it.midX, it.midY) } ?: Point.Zero
    Box(Modifier.zIndex(if (held) 2f else 1f).graphicsLayer {
        translationX = spot.at.x * density
        translationY = spot.at.y * density
        val s = lift.value * (0.92f + 0.08f * comes.value)
        scaleX = s; scaleY = s
    }.fadesWhole { comes.value }) {
        ServiceCard(
            face, hands.eye.detail, pressed, held, hovered, seen,
            card = Modifier.testTag("card-${face.name}").clearAndSetSemantics {
                contentDescription = face.spoken
                role = Role.Button
                traversalIndex = order
                onClick("Open") { hands.open(face.id); true }
                if (asks) onLongClick("Show Menu") { hands.menu(face.id, point()); true }
            },
            disk = Modifier.clearAndSetSemantics {
                contentDescription = "Volume ${face.disk?.name.orEmpty()}"
                role = Role.Button
                traversalIndex = order + 0.5f
                onClick("Open") { hands.openDisk(face.id); true }
            },
        )
    }
}

/** Fades all that is drawn as one picture. A layer's own alpha cuts off what hangs outside its bounds: a card's disk and its shadow. */
private fun Modifier.fadesWhole(alpha: () -> Float) = drawWithContent {
    val shown = alpha().coerceIn(0f, 1f)
    if (shown >= 1f) return@drawWithContent drawContent()
    val room = 64.dp.toPx()
    drawIntoCanvas {
        it.saveLayer(Rect(-room, -room, size.width + room, size.height + room), Paint().apply { this.alpha = shown })
        drawContent()
        it.restore()
    }
}

/** The menu hangs under the card it belongs to, or where the ground was pressed. */
@Composable
private fun MapMenu(asked: Asked?, eye: MapEye, cards: MapCards, close: () -> Unit, items: @Composable ColumnScope.(UUID?) -> Unit) {
    // It keeps what it says while it leaves.
    var last by remember { mutableStateOf(asked) }
    if (asked != null && asked != last) last = asked
    val shown = last ?: return
    val at = remember(shown) {
        val card = shown.card?.let(cards::goal)?.let { eye.camera.screen(it) } ?: Place(shown.at.x, shown.at.y, 0f, 0f)
        val x = card.x.coerceIn(0f, eye.width)
        val y = card.y.coerceIn(0f, eye.height)
        Place(x, y, (card.right.coerceIn(0f, eye.width) - x).coerceAtLeast(0f), (card.bottom.coerceIn(0f, eye.height) - y).coerceAtLeast(0f))
    }
    Box(Modifier.absoluteOffset(at.x.dp, at.y.dp).size(at.width.dp, at.height.dp)) { MenuPopup(asked != null, close) { items(shown.card) } }
}

@Serializable private data class Spotted(val canvasX: Double, val canvasY: Double)

suspend fun placeCard(project: ProjectModel, service: String, x: Double, y: Double) = project.client.send("PATCH", "/services/$service", Spotted(x, y))

private suspend fun save(home: InstallationHome, project: ProjectModel, cards: MapCards, saves: Map<UUID, Point>) {
    val lost = HashSet<UUID>()
    for ((id, p) in saves) try { placeCard(project, id.toString(), p.x.toDouble(), p.y.toDouble()) } catch (e: CancellationException) { throw e } catch (e: Exception) {
        if (lost.isEmpty()) home.toasts.fail(e)
        lost += id
    }
    project.loadServices()
    if (lost.isNotEmpty()) cards.forget(lost)
}

@Serializable private data class Series(val series: List<Line>? = null) { @Serializable data class Line(val id: String, val values: List<Double?>? = null) }

/** The last hour of each service that answers requests. */
private suspend fun readPulses(project: ProjectModel): Map<UUID, List<Double>>? {
    val answer = attempt { project.client.get<Series>("/projects/${project.id}/observability", project.query + mapOf("metric" to "requests", "since" to "1h")) } ?: return null
    return buildMap {
        for (line in answer.series.orEmpty()) {
            // The minute still running holds part of its requests: it would always look like a drop.
            val values = line.values.orEmpty().dropLast(1).map { it ?: 0.0 }
            if (values.size > 1 && values.any { it > 0 }) runCatching { UUID.fromString(line.id) }.getOrNull()?.let { put(it, values) }
        }
    }
}
