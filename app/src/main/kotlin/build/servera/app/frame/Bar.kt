package build.servera.app.frame

import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.togetherWith
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.compositionLocalOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.selectableGroup
import androidx.compose.ui.semantics.selected
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.rememberTextMeasurer
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import build.servera.app.model.InstallationModel
import build.servera.app.model.LocalHome
import build.servera.app.model.Route
import build.servera.app.model.Session
import build.servera.app.pages.settings.extensions.StandingMark
import build.servera.core.FullPage
import build.servera.core.HomePlace
import build.servera.core.Place
import build.servera.core.ProjectPlace
import build.servera.core.ServicePlace
import build.servera.core.Tone
import build.servera.design.Dot
import build.servera.design.Icon
import build.servera.design.IconButton
import build.servera.design.Icons
import build.servera.design.Inks
import build.servera.design.LocalTight
import build.servera.design.LocalWide
import build.servera.design.Mark
import build.servera.design.Medium
import build.servera.design.Motion
import build.servera.design.Regular
import build.servera.design.Round
import build.servera.design.Semibold
import build.servera.design.Size
import build.servera.design.Step
import build.servera.design.Text
import build.servera.design.type

// The bar (docs/design.md, "The bar"): on the left where you are, a path whose names lead back or change over;
// in the middle the places of what is open, as words; on the right the same few things at every distance. It
// has no ground: the page fades out under it.

/** The path has no room for the environment beside the names of a project and a service, nor for a pull request's title. */
val LocalBrief = compositionLocalOf { false }

/** The bar has one height, so its words stop growing where they would leave it. */
@Composable
fun KeepsSmall(most: Float, content: @Composable () -> Unit) {
    val density = LocalDensity.current
    CompositionLocalProvider(LocalDensity provides Density(density.density, minOf(density.fontScale, most)), content = content)
}

/** The path: the mark leads to every project, then a name for each step closer. The last name is a menu of its neighbours; the ones before it lead back. */
@Composable
fun BarPath(place: Place, modifier: Modifier = Modifier) {
    val home = LocalHome.current
    val route = home.route
    val wide = LocalWide.current
    val tight = LocalTight.current
    val brief = LocalBrief.current
    val title = titleOf(place, route, home.model)
    val parts = buildList {
        add(PathPart(Turn.Never) {
            // In a small window the arrow stands for the names that have no room, as on a phone.
            if (tight && place.page == null && place.distance == 2 || !wide && place.fartherOnPhone != null) {
                Round("Back", modifier = Modifier.offset(x = if (wide) 0.dp else (-8).dp).size(40.dp, Size.Target).testTag("back"), onClick = { route.farther(phone = !wide) }) { Icon(Icons.ChevronLeft, 22.dp, Inks.Fg) }
            } else if (wide) Round("All projects", modifier = Modifier.size(36.dp), onClick = { route.home() }) { Mark(Modifier.size(20.dp)) }
            else Box(Modifier.size(36.dp), Alignment.Center) { Mark(Modifier.size(20.dp)) }
        })
        // Of the full pages only a new project asks for a workspace.
        if (place.page != null) { if (place.page == FullPage.NewProject) add(PathPart(Turn.Last) { WorkspaceMenu() }) }
        else if (!wide && title != null) {
            add(PathPart(Turn.Last) { PathLabel(title) })
            if (place.home == HomePlace.Settings && place.extensionPages.isNotEmpty() && place.extension in route.unreviewed) add(PathPart(Turn.Never) { StandingMark(false, 18.dp, says = true, Modifier.padding(end = 8.dp)) })
        }
        else if (place.project != null) {
            val project = home.model.open(place.project!!)
            val name = project.project?.name ?: home.model.project(project.id)?.name.orEmpty()
            val several = project.environments.size > 1
            val preview = project.environment?.preview != null
            if (place.distance == 2) {
                if (wide && !tight) {
                    add(PathPart(if (preview) Turn.Next else Turn.First, known(name, 80.dp)) { Box(Modifier.clip(CircleShape).clickable { route.farther() }) { PathLabel(name, leads = true) } })
                    if (several && !brief) {
                        add(PathPart(Turn.Never) { PathStep() })
                        add(PathPart(if (preview) Turn.First else Turn.Next, if (preview) NUMBER else 80.dp) { EnvironmentMenu(project, leads = true) })
                    }
                    add(PathPart(Turn.Never) { PathStep() })
                }
                add(PathPart(Turn.Last) { ServiceMenu(project, place) })
            } else {
                add(PathPart(if (!wide || !several) Turn.Last else if (preview) Turn.Next else Turn.First, if (wide && several) known(name, 112.dp) else 0.dp) { ProjectMenu(project, name) })
                // On a phone it stands under the project's name, and in its menu.
                if (several && wide) {
                    add(PathPart(Turn.Never) { PathStep() })
                    // With little said beside it, a pull request keeps all of its title.
                    add(PathPart(if (preview) Turn.First else Turn.Last, if (!preview) 0.dp else if (brief) WHOLE else NUMBER) { EnvironmentMenu(project) })
                }
            }
        } else add(PathPart(Turn.Last) { WorkspaceMenu() })
    }
    PathRow(parts, modifier)
}

/** A phone's page of its own inside a place says what it is; the arrow before it leads back. */
private fun titleOf(place: Place, route: Route, model: InstallationModel): String? {
    val server = place.server
    return when {
        place.terminal -> "Terminal"
        place.deployment != null -> "Deployment"
        place.distance == 2 -> if (place.servicePlace == ServicePlace.Data && place.open != null)
            build.servera.app.pages.data.dataTitle(place.open!!, place.section, place.project?.let { model.open(it).item(place.service)?.service?.template }) else null
        place.distance == 1 -> if (place.projectPlace == ProjectPlace.Settings) place.projectPane?.label else null
        server != null -> route.names[server] ?: "Server"
        else -> if (place.home != HomePlace.Settings) null else place.extension?.let { route.names[it] ?: "Extension" } ?: place.pane?.label
    }
}

/** A name in the path. One that `leads` back is quiet; one with a menu says so. */
@Composable
fun PathLabel(
    text: String, leads: Boolean = false, menu: Boolean = false,
    /** Something new waits in its menu. */
    news: Boolean = false,
    image: (@Composable () -> Unit)? = null,
    /** In small words under the name: the environment, where the path has no room for it. */
    under: String? = null,
    /** The widest its words are, however much room there is. */
    most: Dp = Dp.Infinity,
) {
    val tight = LocalTight.current
    val wide = LocalWide.current
    val density = LocalDensity.current
    val measurer = rememberTextMeasurer()
    val style = type(Step.Lead, if (leads) Regular else Semibold)
    val words = remember(text, style, density.fontScale) { measurer.measure(text, style, maxLines = 1).size.width + 2 }
    val small = type(Step.Micro)
    val below = remember(under, small, density.fontScale) { under?.let { measurer.measure(it, small, maxLines = 1).size.width + 2 } ?: 0 }
    with(density) {
        val sides = if (tight) 6.dp else 10.dp
        val base = maxOf(if (most == Dp.Infinity) words else minOf(words, most.roundToPx()), below) + 2 * sides.roundToPx() + if (news) 12.dp.roundToPx() else 0
        // Icons grow with the text, so both are counted as large as they get.
        val grown = density.fontScale.coerceIn(1f, 1.4f)
        val picture = if (image == null) 0 else (20.dp * grown + 6.dp).roundToPx() + 1
        val arrow = if (menu) (14.dp * grown + 6.dp).roundToPx() + 1 else 0
        ByRoom(base + picture + arrow, 36.dp.roundToPx()) { room ->
            // With little room the arrow goes before the name does, and on a phone the picture after it.
            val points = menu && (room >= base + picture + arrow || wide && !tight)
            val pictured = image != null && (wide || !menu || room >= base + picture)
            Row(Modifier.height(36.dp).padding(horizontal = sides), Arrangement.spacedBy(6.dp), Alignment.CenterVertically) {
                if (pictured) image()
                Column(Modifier.weight(1f, fill = false).widthIn(max = most)) {
                    Text(text, Step.Lead, if (leads) Regular else Semibold, if (leads) Inks.FgMuted else Inks.Fg, lines = 1)
                    if (under != null) Text(under, Step.Micro, ink = Inks.FgMuted, lines = 1)
                }
                if (news) Box(Modifier.size(6.dp).background(Inks.Fg.color, CircleShape).semantics { contentDescription = "Invitation" })
                if (points) Icon(Icons.ChevronDown, 14.dp, Inks.FgSubtle)
            }
        }
    }
}

/** Between two names of the path. */
@Composable
fun PathStep() = Text("/", Step.Lead, ink = Inks.FgSubtle, modifier = Modifier.alpha(0.6f))

/** The places of what is open: the words of the bar, or of the pill at a phone's foot. */
class Places(val words: List<Pair<String, String>>, val current: String, /** What they belong to: another one brings its own in. */ val level: Any, val choose: (String) -> Unit) {
    companion object {
        fun of(at: Place, route: Route, session: Session, model: InstallationModel): Places? {
            // A new project is begun at home, wherever one was.
            val place = if (at.page == FullPage.NewProject) Place() else at
            if (place.page != null) return null
            val id = place.project
            if (id != null && place.distance == 2) {
                val project = model.open(id)
                val reads = session.reads(project)
                val item = project.item(place.service)
                val volume = project.itemOfVolume(place.volume)
                val preview = model.preview(place.service, id)
                val places = when {
                    item != null -> ServicePlace.of(item, reads)
                    volume != null -> ServicePlace.ofVolume(volume.service.kind == "database")
                    preview != null -> ServicePlace.of(preview, reads)
                    else -> return null
                }
                // The one place there is needs no word.
                if (places.size < 2) return null
                return Places(places.map { it.raw to if (place.volume != null && it == ServicePlace.Overview) "Usage" else it.label }, (if (place.servicePlace in places) place.servicePlace else ServicePlace.Overview).raw, place.near!!) { word ->
                    route.go { it.copy(servicePlace = ServicePlace.entries.first { p -> p.raw == word }, section = null, open = null, deployment = null) }
                }
            }
            if (id != null) return Places(ProjectPlace.entries.map { it.raw to it.label }, place.projectPlace.raw, id) { word ->
                route.go { it.copy(projectPlace = ProjectPlace.entries.first { p -> p.raw == word }, projectPane = null) }
            }
            // Servers are the installation's: its administrator's place.
            return Places(HomePlace.entries.filter { it != HomePlace.Servers || session.isAdmin }.map { it.raw to it.label }, place.home.raw, "home") { word -> route.home(HomePlace.entries.first { it.raw == word }) }
        }
    }
}

/** The places of what is open, wherever they stand. */
@Composable
fun BarPlaces(place: Place, floats: Boolean, modifier: Modifier = Modifier) {
    val home = LocalHome.current
    // Floating, they would lie on the last lines of a terminal and on its keys.
    val places = if (floats && place.terminal) null else Places.of(place, home.route, home.session, home.model)
    if (floats) AnimatedContent(places, modifier, { fadeIn(Motion.surface()) togetherWith fadeOut(Motion.leave()) }, Alignment.Center, contentKey = { it?.level }, label = "places") { if (it != null) PlaceWords(it, true) }
    else if (places != null) Box(modifier) { PlaceWords(places, false) }
}

/** Words that lead to the places of what is open, with a marker that travels to the one in view. Where there is little room they give up air, and then they scroll. */
@Composable
private fun PlaceWords(places: Places, floats: Boolean) {
    val density = LocalDensity.current
    val measurer = rememberTextMeasurer()
    val style = type(if (floats) Step.Caption else Step.Body, Medium)
    val widths = remember(places.words, style, density.fontScale) { places.words.map { measurer.measure(it.second, style, maxLines = 1).size.width + 1 } }
    val haptics = LocalHapticFeedback.current
    val airs = if (floats) listOf(14.dp, 10.dp, 7.dp, 5.dp) else if (LocalTight.current) listOf(8.dp, 6.dp, 5.dp) else listOf(12.dp, 6.dp, 5.dp)
    val height = if (floats) 40.dp else 36.dp
    val edge = if (floats) 4.dp else 0.dp
    with(density) {
        fun total(air: Dp) = widths.sum() + widths.size * 2 * air.roundToPx() + 2 * edge.roundToPx()
        ByRoom(total(airs[0]), (height + edge * 2).roundToPx()) { room ->
            val air = airs.firstOrNull { total(it) <= room }
            val padding = air ?: 9.dp
            val at = places.words.indexOfFirst { it.first == places.current }.coerceAtLeast(0)
            val scroll = rememberScrollState()
            val start by animateFloatAsState((widths.take(at).sum() + at * 2 * padding.roundToPx()).toFloat(), Motion.panel(), label = "from")
            val width by animateFloatAsState((widths[at] + 2 * padding.roundToPx()).toFloat(), Motion.panel(), label = "width")
            if (air == null) LaunchedEffect(at, room) { scroll.animateScrollTo((widths.take(at).sum() + at * 2 * padding.roundToPx() - (room - widths[at]) / 2).coerceAtLeast(0)) }
            val mark = (if (floats) Inks.AccentSoft else Inks.Surface2).color
            Row(
                Modifier.padding(edge).then(if (air == null) Modifier.clip(CircleShape).horizontalScroll(scroll) else Modifier).semantics { selectableGroup(); contentDescription = "Places" }.drawBehind {
                    val inset = if (floats) 0f else 2.dp.toPx()
                    drawRoundRect(mark, Offset(start, inset), androidx.compose.ui.geometry.Size(width, size.height - 2 * inset), CornerRadius(size.height))
                },
            ) {
                for ((i, word) in places.words.withIndex()) Box(
                    Modifier.width((widths[i] + 2 * padding.roundToPx()).toDp()).height(height).clip(CircleShape).clickable(role = Role.Tab) {
                        if (word.first != places.current) haptics.performHapticFeedback(HapticFeedbackType.SegmentTick)
                        places.choose(word.first)
                    }.testTag("place-${word.first}").semantics { selected = i == at },
                    Alignment.Center,
                ) { Text(word.second, if (floats) Step.Caption else Step.Body, Medium, if (i == at) Inks.Fg else Inks.FgMuted, lines = 1) }
            }
        }
    }
}

/** What the bar offers at every distance: Search, Add, how everything is, and the person. */
@Composable
fun BarActions(place: Place) {
    val home = LocalHome.current
    val (route, session, model) = Triple(home.route, home.session, home.model)
    // While nobody answers there is nothing to add to and little to find, and their room goes to the words that say so.
    val waits = (LocalTight.current || !LocalWide.current) && model.needsUnanswered
    Row(verticalAlignment = Alignment.CenterVertically) {
        if (!waits) BarButton(Icons.Search, "Search") { route.searching = true }
        if (!waits && mayAdd(place, session, model)) {
            // Until it is known who is here, only its room.
            val known = session.user != null
            Box(Modifier.alpha(if (known) 1f else 0f)) { BarButton(Icons.Plus, if (place.project == null) "New Project" else "Add", known) { route.add() } }
        }
        StateControl()
        AccountMenu()
    }
}

/** Whoever only looks adds nothing. */
fun mayAdd(place: Place, session: Session, model: InstallationModel): Boolean {
    val of = place.project?.let { p -> session.workspaces.firstOrNull { it.id == model.project(p)?.workspaceId } }
    return (of ?: session.workspace)?.role != "viewer"
}

@Composable
private fun BarButton(icon: Icons, label: String, enabled: Boolean = true, action: () -> Unit) =
    IconButton(icon, label, 20.dp, enabled = enabled, modifier = Modifier.width(40.dp).testTag("bar-${label.lowercase().replace(' ', '-')}"), onClick = action)

/** How everything is, in a dot and a few words, at the end of the bar at every distance. It opens the one list of what needs a person. */
@Composable
fun StateControl() {
    val home = LocalHome.current
    val model = home.model
    val wide = LocalWide.current && !LocalTight.current
    val word = model.state
    val known = model.needs != null || model.needsUnanswered
    val trouble = word.tone == Tone.Danger || word.tone == Tone.Warning
    val open = home.route.showingState
    LaunchedEffect(open) { if (open) model.loadNeeds() }
    val ink = if (trouble || open) Inks.Fg else Inks.FgMuted
    Round(if (known) "${word.label}. Show the list" else "Checking how things are", modifier = Modifier.height(Size.Target).widthIn(min = 36.dp).testTag("state"), onClick = { home.route.showingState = true }) {
        Row(Modifier.padding(horizontal = if (wide) 12.dp else 10.dp), Arrangement.spacedBy(8.dp), Alignment.CenterVertically) {
            Dot(if (known) word.tone else Tone.Neutral, busy = !known)
            // Until it is known, the room its word will take, so that nothing beside it moves.
            if (wide) Text(if (known) word.label else "All fine", Step.Body, Medium, ink, Modifier.alpha(if (known) 1f else 0f), tabular = true, lines = 1)
            // Where there is little room the dot says that all is well; a number says how many need someone.
            else if (trouble && !model.needsUnanswered && model.needs != null) Text("${model.needs!!.count}", Step.Body, Medium, ink, tabular = true)
            else if (model.needsUnanswered) Text(word.label, Step.Body, Medium, ink, lines = 1)
        }
    }
}

/** The page fades out under the bar, whatever the system has above it. */
@Composable
fun BarFade(top: Dp, modifier: Modifier = Modifier) {
    val bg = Inks.Bg.color
    val height = top + 16.dp
    Box(modifier.fillMaxWidth().height(height).background(Brush.verticalGradient(((top - 4.dp) / height).coerceAtLeast(0f) to bg, 1f to bg.copy(alpha = 0f))))
}
