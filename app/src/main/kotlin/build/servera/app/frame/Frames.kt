package build.servera.app.frame

import androidx.activity.compose.BackHandler
import androidx.activity.compose.PredictiveBackHandler
import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.ContentTransform
import androidx.compose.animation.core.ExperimentalTransitionApi
import androidx.compose.animation.core.SeekableTransitionState
import androidx.compose.animation.core.rememberTransition
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.scaleIn
import androidx.compose.animation.scaleOut
import androidx.compose.animation.slideInHorizontally
import androidx.compose.animation.slideInVertically
import androidx.compose.animation.slideOutHorizontally
import androidx.compose.animation.slideOutVertically
import androidx.compose.animation.togetherWith
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.asPaddingValues
import androidx.compose.foundation.layout.calculateEndPadding
import androidx.compose.foundation.layout.calculateStartPadding
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.ime
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawing
import androidx.compose.foundation.layout.systemBars
import androidx.compose.foundation.layout.displayCutout
import androidx.compose.foundation.layout.union
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Size as GeometrySize
import androidx.compose.ui.graphics.TransformOrigin
import androidx.compose.ui.platform.LocalLayoutDirection
import androidx.compose.ui.platform.LocalWindowInfo
import androidx.compose.ui.unit.dp
import build.servera.app.model.InstallationHome
import build.servera.app.model.LocalApp
import build.servera.app.model.LocalHome
import build.servera.app.model.LocalPlace
import build.servera.app.model.LocalRoute
import build.servera.app.pages.add.AddLayer
import build.servera.app.pages.add.FolderHost
import build.servera.app.pages.approve.ApproveDialog
import build.servera.app.pages.add.FullPageStage
import build.servera.app.pages.home.DeletedNews
import build.servera.app.pages.search.NotesVisits
import build.servera.app.pages.search.SearchLayer
import build.servera.app.pages.service.ServiceQuestionDialog
import build.servera.core.FullPage
import build.servera.core.HomePlace
import build.servera.core.Near
import build.servera.core.Place
import build.servera.core.Step
import build.servera.design.Inks
import build.servera.design.LocalAway
import build.servera.design.LocalPageInsets
import build.servera.design.LocalRemoteMarks
import build.servera.design.LocalTight
import build.servera.design.LocalToasts
import build.servera.design.LocalWide
import build.servera.design.LocalWork
import build.servera.design.Motion
import build.servera.design.Size
import build.servera.design.ToastLayer
import build.servera.design.Toasts
import build.servera.design.glass
import build.servera.design.stillMotion
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.launch
import java.util.UUID

/** The places at a phone's foot take this much of a page. */
private val FOOT = 60.dp

/** One installation: what all its pages share, and the frame its width asks for. */
@Composable
fun InstallationFrame(home: InstallationHome) {
    val app = LocalApp.current
    LaunchedEffect(home) { home.session.load() }
    WhileSeen(home) { home.session.loadAgain() }
    LaunchedEffect(home, home.live.connected) { if (home.live.connected) home.session.loadAgain(60) }
    // Started without a network: the installation answers now, so it can say who this is.
    LaunchedEffect(home.live.connected, home.model.answeredAt) { if (home.session.user == null && home.session.failure != null) home.session.load() }
    WhileSeen(home) { home.live.run() }
    WhileSeen(home) { home.model.run(home.live) }
    LaunchedEffect(app.errand) {
        val errand = app.errand?.takeIf { it.installation == home.installation.id } ?: return@LaunchedEffect
        app.errand = null
        home.route.follow(errand.place)
        if (errand.showsState) home.route.showingState = true
    }
    if (build.servera.app.BuildConfig.DEBUG) LaunchedEffect(home) { DebugStart.follow(home, app) }
    // A shell is a session on the server: it ends with the visit to its project.
    LaunchedEffect(home.route.place.project) { if (home.route.place.project == null) (home.kept.remove("terminals") as? AutoCloseable)?.close() }

    BoxWithConstraints(Modifier.fillMaxSize().background(Inks.Bg.color)) {
        // Each of the two frames makes its page anew, and a dialog goes with the page that opened it. With one open the
        // frame stays while the phone is turned, and the other one comes once it is closed.
        val frame = remember { booleanArrayOf(false) }
        if (!home.toasts.covered) frame[0] = maxWidth >= Size.Wide
        val wide = frame[0]
        val place = remember { Toasts.Place() }
        CompositionLocalProvider(
            LocalHome provides home, LocalRoute provides home.route, LocalPlace provides home.route.place, LocalToasts provides home.toasts, LocalWork provides home.saving,
            LocalRemoteMarks provides home.marks, LocalWide provides wide, LocalTight provides (wide && maxWidth < Size.Roomy), LocalBrief provides (maxWidth < 1280.dp),
            LocalAway provides home.model.away,
        ) {
            DisposableEffect(place) { home.toasts.show(place); onDispose { home.toasts.leave(place) } }
            val system = WindowInsets.systemBars.union(WindowInsets.displayCutout).asPaddingValues()
            val way = LocalLayoutDirection.current
            val sides = Modifier.padding(start = system.calculateStartPadding(way), end = system.calculateEndPadding(way))
            val insets = PaddingValues(top = system.calculateTopPadding() + Size.Bar, bottom = system.calculateBottomPadding() + if (wide) 0.dp else FOOT)
            Box(sides.fillMaxSize()) {
                CompositionLocalProvider(LocalPageInsets provides insets) { if (wide) WideFrame(system) else PhoneFrame(system) }
                StateLayer(system.calculateTopPadding())
                NotesVisits()
                DeletedNews()
                if (home.route.searching) SearchLayer { home.route.searching = false }
                home.route.adding?.let { start -> home.route.place.project?.let { AddLayer(home.model.open(it), start) { home.route.adding = null } } }
                FrameQuestions()
                FolderHost()
                home.route.asking?.let { ServiceQuestionDialog(it) { home.route.asking = null } }
                home.route.question?.let { ApproveDialog(it) { home.route.question = null } }
                ToastLayer(place, wide, system.calculateBottomPadding() + if (wide) 0.dp else 52.dp, Modifier.align(if (wide) Alignment.BottomEnd else Alignment.BottomCenter))
            }
        }
    }
}

/** What the system's way back does. A page can take it for a step inside itself; past the first page it leaves the app. */
@Composable
private fun Back(phone: Boolean) {
    val route = LocalRoute.current
    val place = route.place
    val next = if (phone) place.fartherOnPhone else place.farther
    BackHandler(route.escape != null || next != null || place.home != HomePlace.Projects) {
        val escape = route.escape
        if (escape != null) escape() else if (next != null) route.go(next) else route.home()
    }
}

/** A full page takes the window for a while: making a project, or bringing one in. */
@Composable
private fun FullPages(top: androidx.compose.ui.unit.Dp, bar: Boolean) {
    val route = LocalRoute.current
    val page = route.place.page
    var shown by remember { mutableStateOf(page) }
    if (page != null) shown = page
    AnimatedVisibility(page != null, enter = if (bar) fadeIn(Motion.surface()) else slideInVertically(Motion.travel()) { it } + fadeIn(Motion.surface()), exit = if (bar) fadeOut(Motion.leave()) else slideOutVertically(Motion.travel()) { it }) {
        BackHandler(page != null) { route.escape?.invoke() ?: route.farther() }
        val insets = LocalPageInsets.current
        CompositionLocalProvider(LocalPageInsets provides PaddingValues(top = if (bar) insets.calculateTopPadding() else top + 4.dp, bottom = if (bar) insets.calculateBottomPadding() else insets.calculateBottomPadding() - FOOT)) {
            Box(Modifier.fillMaxSize().background(Inks.Bg.color).clickable(null, null) { }) { shown?.let { FullPageStage(it) } }
        }
    }
}

private fun ContentTransformComing(origin: TransformOrigin): ContentTransform =
    (fadeIn(Motion.surface()) + scaleIn(Motion.travel(), 0.86f, origin)) togetherWith (fadeOut(Motion.surface()) + scaleOut(Motion.travel(), 1.06f, origin))
private fun ContentTransformLeaving(origin: TransformOrigin): ContentTransform =
    (fadeIn(Motion.surface()) + scaleIn(Motion.travel(), 1.06f, origin)) togetherWith (fadeOut(Motion.surface()) + scaleOut(Motion.travel(), 0.86f, origin))

private fun cardOf(place: Place): Any? = place.near?.let { if (it.isVolume) Cards.volume(it.id) else Cards.service(it.id) } ?: place.project?.let(Cards::project)

/** A phone: the three distances as pages of one stack, the bar above them and the places in a pill under the thumb. Both stay where they are while the pages come and go. */
@OptIn(ExperimentalTransitionApi::class)
@Composable
private fun PhoneFrame(system: PaddingValues) {
    val route = LocalRoute.current
    val place = route.place
    val steps = Step.to(place)
    val cards = remember { Cards() }
    val window = LocalWindowInfo.current.containerSize
    val still = stillMotion
    val top = system.calculateTopPadding()
    Box(Modifier.fillMaxSize()) {
        val pages = remember { SeekableTransitionState(steps) }
        val moving = rememberTransition(pages, "pages")
        // The way back that was let go has ended by then: what brings the page back needs a life of its own.
        val scope = rememberCoroutineScope()
        LaunchedEffect(steps) {
            val quietly = route.quietly
            route.quietly = false
            if (quietly) pages.snapTo(steps) else if (pages.currentState != steps || pages.targetState != steps) pages.animateTo(steps)
        }
        Back(phone = true)
        // The page under shows while a finger holds the way back.
        PredictiveBackHandler(steps.isNotEmpty() && route.escape == null && place.page == null) { progress ->
            val under = steps.dropLast(1)
            try {
                progress.collect { pages.seekTo(it.progress * 0.35f, under) }
                route.place.fartherOnPhone?.let(route::go)
            } catch (e: CancellationException) { scope.launch { pages.animateTo(Step.to(route.place)) }; throw e }
        }
        CompositionLocalProvider(LocalCards provides cards) {
            moving.AnimatedContent(
                Modifier.fillMaxSize(),
                transitionSpec = {
                    val deeper = targetState.size > initialState.size
                    val changed = if (deeper) targetState.lastOrNull() else initialState.lastOrNull()
                    if (still) fadeIn(Motion.press()) togetherWith fadeOut(Motion.press())
                    else if (changed == Step.Project || changed == Step.Near) cards.origin(cardOf(if (deeper) route.place else before(route, place)), GeometrySize(window.width.toFloat(), window.height.toFloat())).let { if (deeper) ContentTransformComing(it) else ContentTransformLeaving(it) }
                    else if (deeper) (slideInHorizontally(Motion.travel()) { it / 3 } + fadeIn(Motion.surface())) togetherWith (slideOutHorizontally(Motion.travel()) { -it / 8 } + fadeOut(Motion.surface()))
                    else (slideInHorizontally(Motion.travel()) { -it / 8 } + fadeIn(Motion.surface())) togetherWith (slideOutHorizontally(Motion.travel()) { it / 3 } + fadeOut(Motion.surface()))
                },
            ) { shown ->
                val step = shown.lastOrNull()
                // A page on its way out keeps what it showed.
                val held = remember { arrayOf(route.place) }
                if (shown == Step.to(route.place).take(shown.size)) held[0] = route.place
                At(held[0]) { Box(Modifier.fillMaxSize().background(Inks.Bg.color)) { if (step == null) HomeStage() else StepPage(step, shown.count { it == Step.ExtensionPage } - 1) } }
            }
        }
        BarFade(top + Size.Bar)
        val under = place.copy(page = null)
        KeepsSmall(1.35f) {
            Row(Modifier.padding(top = top).fillMaxWidth().height(Size.Bar).padding(start = 12.dp, end = 6.dp), verticalAlignment = Alignment.CenterVertically) {
                BarPath(under, Modifier.weight(1f))
                BarActions(under)
            }
        }
        // The pill of places floats over the page and stays behind the keyboard.
        val typing = WindowInsets.ime.asPaddingValues().calculateBottomPadding() > 0.dp
        if (!typing) KeepsSmall(1.1f) {
            BarPlaces(under, floats = true, Modifier.align(Alignment.BottomCenter).padding(horizontal = 8.dp).padding(bottom = system.calculateBottomPadding() + 4.dp).glass(CircleShape))
        }
        FullPages(top, bar = false)
    }
}

/** The card a page that just closed goes back into. */
private fun before(route: build.servera.app.model.Route, now: Place): Place = route.previous ?: now

private data class Level(val project: UUID?, val near: Near?) { val depth get() = if (near != null) 2 else if (project != null) 1 else 0 }

/** A tablet's or an unfolded phone's room: the bar over one page, and closer pages that grow out of the card they are of. */
@Composable
private fun WideFrame(system: PaddingValues) {
    val route = LocalRoute.current
    val home = LocalHome.current
    val place = route.place
    val cards = remember { Cards() }
    val window = LocalWindowInfo.current.containerSize
    val still = stillMotion
    Back(phone = false)
    Box(Modifier.fillMaxSize()) {
        CompositionLocalProvider(LocalCards provides cards) {
            AnimatedContent(
                Level(place.project, place.near), Modifier.fillMaxSize(),
                transitionSpec = {
                    val size = GeometrySize(window.width.toFloat(), window.height.toFloat())
                    if (still || targetState.depth == initialState.depth) fadeIn(Motion.surface()) togetherWith fadeOut(Motion.surface())
                    else if (targetState.depth > initialState.depth) ContentTransformComing(cards.origin(cardOf(route.place), size))
                    else ContentTransformLeaving(cards.origin(cardOf(before(route, place)), size))
                }, label = "distance",
            ) { level ->
                val held = remember { arrayOf(route.place) }
                if (Level(route.place.project, route.place.near) == level) held[0] = route.place
                At(held[0]) {
                    Box(Modifier.fillMaxSize().background(Inks.Bg.color)) {
                        val project = level.project?.let(home.model::open)
                        if (project != null) ProjectLoads(project, held[0])
                        if (project == null) HomeStage() else if (level.near == null) ProjectPlaces(project, held[0]) else NearStage(project, level.near)
                    }
                }
            }
        }
        FullPages(system.calculateTopPadding(), bar = true)
        BarFade(system.calculateTopPadding() + Size.Bar)
        KeepsSmall(1.35f) {
            BarRow(
                Modifier.padding(top = system.calculateTopPadding()).fillMaxWidth().height(Size.Bar).padding(horizontal = 12.dp),
                { BarPath(place) }, { BarPlaces(place, floats = false) }, { BarActions(place) },
            )
        }
    }
}
