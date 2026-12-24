package build.servera.app.pages.add

import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.slideInHorizontally
import androidx.compose.animation.togetherWith
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.Stable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import build.servera.app.model.InstallationHome
import build.servera.app.model.LocalHome
import build.servera.core.APIClient
import build.servera.core.Format
import build.servera.core.SettingsPane
import build.servera.core.Tone
import build.servera.core.add.ImportFailure
import build.servera.core.add.ImportWords
import build.servera.core.add.RailwayCalls
import build.servera.core.add.RailwayChoice
import build.servera.core.add.RailwayComing
import build.servera.core.add.RailwayPlan
import build.servera.core.add.RailwayProject
import build.servera.core.add.toggled
import build.servera.core.attempt
import build.servera.core.words
import build.servera.design.Button
import build.servera.design.EmptyRow
import build.servera.design.Field
import build.servera.design.Groups
import build.servera.design.IconButton
import build.servera.design.Icons
import build.servera.design.Inks
import build.servera.design.Kind
import build.servera.design.LocalPageInsets
import build.servera.design.LocalWide
import build.servera.design.MenuItem
import build.servera.design.Motion
import build.servera.design.PageError
import build.servera.design.Pane
import build.servera.design.PaneRow
import build.servera.design.RowMenu
import build.servera.design.Scale
import build.servera.design.Semibold
import build.servera.design.ServiceIcon
import build.servera.design.Size
import build.servera.design.SkeletonRows
import build.servera.design.Step
import build.servera.design.SwitchRow
import build.servera.design.Text
import build.servera.design.WorkButton
import build.servera.design.stillMotion
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.serialization.Serializable

/** The answers so far. The token is kept nowhere but here. */
@Stable
class RailwayMove(private val client: APIClient, scope: CoroutineScope) {
    enum class Question { Token, Project, Review }

    var at by mutableStateOf(Question.Token)
        private set
    var token by mutableStateOf("")
        private set
    var problem by mutableStateOf<String?>(null)
        private set
    var projects by mutableStateOf(emptyList<RailwayProject>())
        private set
    var project by mutableStateOf<RailwayProject?>(null)
        private set
    var left by mutableStateOf(RailwayChoice())
    var copiesData by mutableStateOf(true)
    var plan by mutableStateOf<RailwayPlan?>(null)
        private set
    var failure by mutableStateOf<String?>(null)
    /** Import, once it is pressed. */
    val pressed = ImportRun(scope)
    private val calls get() = RailwayCalls(client, token)

    fun write(to: String) { if (to != token) problem = null; token = to }

    private fun said(e: Exception) = if (ImportFailure.isAway(e)) ImportFailure.says(e) else e.words

    suspend fun readProjects() {
        if (token.isBlank()) return
        try {
            projects = calls.projects()
            plan = null
            project = null
            when (projects.size) {
                0 -> problem = "This token sees no projects: choose their workspace when you create one"
                1 -> choose(projects[0])
                else -> at = Question.Project
            }
        } catch (e: CancellationException) { throw e } catch (e: Exception) { problem = said(e) }
    }

    fun choose(next: RailwayProject) {
        if (next.id != project?.id) {
            project = next
            left = RailwayChoice.of(next)
            plan = null
            failure = null
        }
        at = Question.Review
    }

    suspend fun readPlan() {
        val asked = project ?: return
        if (plan != null) return
        try {
            val answer = calls.plan(asked.id)
            if (asked.id != project?.id) return
            plan = answer
            failure = null
        } catch (e: CancellationException) { throw e } catch (e: Exception) { failure = said(e) }
    }

    fun back() { at = if (at == Question.Review && projects.size > 1) Question.Project else Question.Token }

    /** Makes the project. */
    suspend fun run(deploy: Boolean, home: InstallationHome): RailwayCalls.Made? =
        calls.import(project?.id ?: return null, plan ?: return null, left, deploy, copiesData, home.session.workspace?.id)
}

private const val ASIDE = "railway aside"

/**
 * Moving from Railway, one question at a time: the token, the project, what of it comes over. Railway is only
 * read, and nothing is made here until Import.
 */
@Composable
fun RailwayImportPage() {
    val home = LocalHome.current
    val route = home.route
    // One that waited while its person connected GitHub in Settings goes on.
    val move = remember(home) { val aside = home.kept.remove(ASIDE) as? RailwayMove; route.work("railway import") { aside ?: RailwayMove(home.client, home.scope) } }
    // One question back; from the first the page is left, unless its token would be lost.
    DisposableEffect(move) {
        route.escape = { if (move.at != RailwayMove.Question.Token) move.back() else if (move.token.isEmpty()) route.farther() }
        onDispose { route.escape = null }
    }
    val still = stillMotion
    AnimatedContent(move.at, Modifier.fillMaxSize().background(Inks.Bg.color).imePadding(), {
        val side = if (still) 0 else if (targetState > initialState) 1 else -1
        (slideInHorizontally(Motion.panel()) { side * it / 16 } + fadeIn(Motion.panel())) togetherWith fadeOut(Motion.leave())
    }, label = "question") { at ->
        when (at) {
            RailwayMove.Question.Token -> TokenQuestion(move)
            RailwayMove.Question.Project -> ProjectQuestion(move)
            RailwayMove.Question.Review -> ReviewQuestion(move)
        }
    }
}

/** One question: what it asks, in the same place every time, and under it the answers. `narrow`: a field, not a list. */
@Composable
private fun RailwayQuestion(title: String, line: String? = null, narrow: Boolean = false, back: (() -> Unit)? = null, more: (@Composable () -> Unit)? = null, foot: (@Composable () -> Unit)? = null, content: @Composable () -> Unit) {
    val route = LocalHome.current.route
    val wide = LocalWide.current
    val insets = LocalPageInsets.current
    Box(Modifier.fillMaxSize()) {
        Column(
            Modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(top = insets.calculateTopPadding() + if (wide) 72.dp else 20.dp, bottom = insets.calculateBottomPadding() + if (foot == null) 32.dp else 96.dp)
                .padding(horizontal = 20.dp), horizontalAlignment = Alignment.CenterHorizontally,
        ) {
            Box(Modifier.widthIn(max = 536.dp).fillMaxWidth().heightIn(min = Size.Target), Alignment.Center) {
                Text(title, Step.Heading, Semibold, Inks.Fg, Modifier.padding(horizontal = 44.dp), align = TextAlign.Center, header = true)
                if (back != null) IconButton(Icons.ChevronLeft, "Back", 20.dp, modifier = Modifier.align(Alignment.CenterStart).offset(x = (-8).dp), onClick = back)
                else if (!wide) IconButton(Icons.X, "Close", 20.dp, modifier = Modifier.align(Alignment.CenterStart).offset(x = (-8).dp)) { route.farther() }
                if (more != null) Box(Modifier.align(Alignment.CenterEnd)) { more() }
            }
            if (line != null) Text(line, Step.Lead, ink = Inks.FgMuted, align = TextAlign.Center, modifier = Modifier.padding(top = 8.dp))
            Box(Modifier.padding(top = 32.dp).widthIn(max = if (narrow) 360.dp else 536.dp).fillMaxWidth()) { content() }
        }
        if (foot != null) Box(Modifier.align(Alignment.BottomCenter).padding(bottom = insets.calculateBottomPadding() + if (wide) 24.dp else 8.dp)) { foot() }
    }
}

@Composable
private fun TokenQuestion(move: RailwayMove) {
    val session = LocalHome.current.session
    val scope = LocalHome.current.scope
    if (session.user != null && session.role == "viewer") return RailwayQuestion("Move from Railway", "Viewers cannot import") {}
    RailwayQuestion("Move from Railway", "Your apps keep running there until you switch", narrow = true) {
        Column(verticalArrangement = Arrangement.spacedBy(24.dp)) {
            // The keyboard waits: it would cover what the question says.
            RailwayTokenField(move.token, "Kept encrypted, and forgotten when the move is finished", move.problem, submit = { move.pressed.start { move.readProjects() } }, write = move::write)
            WorkButton("Continue", Kind.Primary, Scale.Tall, fill = true, goesOn = move.pressed.working, enabled = move.token.isNotBlank()) { move.readProjects() }
        }
    }
}

@Composable
private fun ProjectQuestion(move: RailwayMove) {
    var query by remember { mutableStateOf("") }
    val all = remember(move.projects) { move.projects.sortedWith { a, b -> ImportWords.compare(a.name, b.name) } }
    val shown = query.trim().let { words -> if (words.isEmpty()) all else all.filter { it.name.contains(words, ignoreCase = true) } }
    RailwayQuestion("Choose a Project", back = move::back) {
        Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
            if (all.size > 10) Field("Search projects", query, { query = it }, prompt = "Search", submit = { shown.singleOrNull()?.let(move::choose) })
            Pane {
                for (project in shown) key(project.id) {
                    // Two of the same name are told apart by their size.
                    val twin = all.any { it.id != project.id && it.name == project.name }
                    PaneRow(project.name, value = if (twin) Format.plural(project.services, "service") else null, onClick = { move.choose(project) })
                }
                if (shown.isEmpty()) EmptyRow("No project by that name")
            }
        }
    }
}

@Serializable private data class GitHub(val configured: Boolean? = null, val staticToken: Boolean? = null)

/** Lists longer than this get a way to take none of it. */
private const val LONG = 10

@Composable
private fun ReviewQuestion(move: RailwayMove) {
    val home = LocalHome.current
    val plan = move.plan
    val what = remember(plan, move.left) { plan?.let { RailwayComing(it, move.left) } }
    val coming = what?.coming.orEmpty()
    val github by produceState<GitHub?>(null) { value = attempt { home.client.get<GitHub>("/github") } }
    LaunchedEffect(move, move.project?.id) { move.readPlan() }

    fun start(deploy: Boolean) = move.pressed.start {
        val here = home.route.place
        val made = move.run(deploy, home) ?: return@start
        home.model.load()
        // Someone who went on to something else meanwhile is not taken away from it.
        if (home.route.place == here) { home.route.escape = null; home.route.arrive(made.project, made.environment, null) }
        if (made.remarks.isNotEmpty()) home.toasts.show(made.remarks.joinToString("\n"), Tone.Warning)
    }
    fun leave(change: (RailwayChoice) -> RailwayChoice) { if (!move.pressed.working) move.left = change(move.left) }

    RailwayQuestion(
        "What Comes Over", back = { if (!move.pressed.working) move.back() },
        more = if (coming.isEmpty()) null else ({ RowMenu(enabled = !move.pressed.working) { MenuItem("Import Without Deploying") { start(deploy = false) } } }),
        foot = plan?.takeIf { !it.isEmpty }?.let { p -> {
            ImportPill(p.projectName, if (coming.isEmpty()) "Import" else "Import ${Format.plural(coming.size, "Service")}", coming.isNotEmpty(), move.pressed) { start(deploy = true) }
        } },
    ) {
        val failure = move.failure
        if (failure != null && plan == null) return@RailwayQuestion PageError(failure, "The project could not be read") { move.failure = null; move.readPlan() }
        Groups {
            // Known before the plan is read; the main one first.
            val environments = move.project?.environments.orEmpty()
            if (environments.size > 1) Pane("Environments") {
                for (env in environments.sortedBy { it.name != "production" }) key(env.id) { TakeRow(env.name, env.id !in move.left.environments) { leave { it.copy(environments = it.environments.toggled(env.id)) } } }
            }
            if (plan == null || what == null) ServicesComing(minOf(maxOf(move.project?.services ?: 3, 1), 8))
            else {
                Services(what, github, home, { home.kept[ASIDE] = move; home.route.openSettings(SettingsPane.Sources) }, ::leave)
                Databases(what, move, ::leave)
                if (what.domains.isNotEmpty()) Pane("Domains") {
                    for (d in what.domains) key(d.plan.environment, d.plan.hostname) {
                        TakeRow(d.plan.hostname, d.comes, value = if (d.plan.taken == true) "On this Servera already" else ImportWords.dns(d.plan.state, d.plan.provider), fixed = d.fixed) {
                            leave { it.copy(domains = it.domains.toggled(d.plan.hostname)) }
                        }
                    }
                }
                if (plan.isEmpty) Pane { EmptyRow("${plan.projectName} has no services") }
            }
        }
    }
}

/** The services while they are read. */
@Composable
private fun ServicesComing(rows: Int) = Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
    Box(Modifier.heightIn(min = Size.Small).padding(horizontal = 4.dp), Alignment.CenterStart) { Text("Services", Step.Subtitle, Semibold, Inks.Fg, header = true) }
    SkeletonRows(rows, marks = true)
}

@Composable
private fun Services(what: RailwayComing, github: GitHub?, home: InstallationHome, connect: () -> Unit, leave: ((RailwayChoice) -> RailwayChoice) -> Unit) {
    if (what.services.isEmpty()) return
    val none = what.services.none { it.comes }
    val ids = what.services.map { it.id }.toSet()
    Pane("Services", action = if (what.services.size <= LONG) null else ({
        Button(if (none) "All" else "None", Kind.Ghost, Scale.Small) { leave { it.copy(services = if (none) it.services - ids else it.services + ids) } }
    })) {
        for (s in what.services) key(s.id) { ServiceTake(s, leave) }
        if (github != null && github.configured != true && github.staticToken != true && what.coming.any(::onGitHub)) PaneRow(
            "GitHub is not connected", note = "Private repositories cannot be built", tone = Tone.Warning,
            trail = if (home.session.isAdmin) ({ Button("Connect…", scale = Scale.Small, onClick = connect) }) else null,
        )
    }
}

@Composable
private fun Databases(what: RailwayComing, move: RailwayMove, leave: ((RailwayChoice) -> RailwayChoice) -> Unit) {
    if (what.databases.isEmpty()) return
    val copies = what.databases.any { it.comes && it.plan.dataCopy }
    Pane("Databases") {
        for (s in what.databases) key(s.id) { ServiceTake(s, leave) }
        if (what.databases.any { it.plan.dataCopy }) SwitchRow(
            "Copy the data", move.copiesData && copies, if (move.copiesData) "Opens each to the internet, behind its password, until it is copied" else "The databases start empty", copies && !move.pressed.working,
        ) { move.copiesData = it }
    }
}

@Composable
private fun ServiceTake(s: RailwayComing.Service, leave: ((RailwayChoice) -> RailwayChoice) -> Unit) {
    // Left behind, and missed by what comes.
    val missed = !s.comes && s.usedBy.isNotEmpty()
    val said = if (missed) "${ImportWords.names(s.usedBy)} ${if (s.usedBy.size > 1) "use" else "uses"} it"
        else listOf(s.only.joinToString(", "), s.plan.becomes.orEmpty()).filter { it.isNotEmpty() }.joinToString(" · ")
    val source = s.plan.config?.source
    TakeRow(s.plan.name, s.comes, notes = s.remarks, value = said.ifEmpty { null }, warns = missed, lead = { ServiceIcon(s.plan.kind, s.plan.template, s.plan.template, source?.type, source?.repo, source?.image, 22.dp) }) {
        leave { it.copy(services = it.services.toggled(s.id)) }
    }
}

private fun onGitHub(s: RailwayComing.Service): Boolean = s.plan.config?.source?.takeIf { it.type == "repo" }?.repo?.let { "://" !in it || "github.com" in it } == true
