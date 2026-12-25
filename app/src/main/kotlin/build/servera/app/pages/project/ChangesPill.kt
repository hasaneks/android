package build.servera.app.pages.project

import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.slideInVertically
import androidx.compose.animation.slideOutVertically
import androidx.compose.animation.togetherWith
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.text.selection.SelectionContainer
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusManager
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.IntSize
import androidx.compose.ui.unit.dp
import build.servera.app.model.LocalHome
import build.servera.app.model.LocalPlace
import build.servera.app.model.OwnerCheck
import build.servera.app.model.ProjectModel
import build.servera.app.model.Saving
import build.servera.core.CanvasService
import build.servera.core.Format
import build.servera.core.ServicePlace
import build.servera.core.Tone
import build.servera.core.project.ChangesAPI
import build.servera.core.project.Review
import build.servera.core.said
import build.servera.design.Button
import build.servera.design.DOUBLE_CLICK
import build.servera.design.Dialog
import build.servera.design.DialogSize
import build.servera.design.Dot
import build.servera.design.Inks
import build.servera.design.Kind
import build.servera.design.Medium
import build.servera.design.MenuPopup
import build.servera.design.Motion
import build.servera.design.Scale
import build.servera.design.Spinner
import build.servera.design.Step
import build.servera.design.Text
import build.servera.design.glass
import build.servera.design.largeType
import java.util.UUID
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch

/**
 * Saved, not live yet (docs/design.md, "Changes"): one pill at the foot, in the same place on the map and in a
 * service, where it is for that service alone. It says how many changes wait, and has the two things to do
 * about them. `only`: inside a service, only its own.
 */
@Composable
fun ChangesPill(project: ProjectModel, only: UUID? = null, modifier: Modifier = Modifier) {
    val home = LocalHome.current
    val place = LocalPlace.current
    val focus = LocalFocusManager.current
    // The last count that was known, while a newer one is on its way, and while the pill leaves.
    var count by remember { mutableStateOf<Int?>(null) }
    var reviewing by remember { mutableStateOf(false) }
    var working by remember { mutableStateOf(false) }
    var problems by remember { mutableStateOf(emptyList<String>()) }
    val id = remember { UUID.randomUUID() }

    // Something lies over what the pill is about.
    val hidden = if (only == null) place.near != null else place.terminal || place.deployment != null
    val waiting = project.changed.filter { only == null || it.id == only }
    // Changed, and never deployed: nothing says how much is different.
    val idle = if (waiting.isEmpty()) project.undeployed.filter { only == null || it.id == only } else emptyList()
    // What just failed as it is would fail again: the next edit brings Deploy back, and Review has it still.
    val mayDeploy = home.session.reads(project) && (waiting.isEmpty() || waiting.any { it.justFailed != true })
    // Null while nothing waits, or how much is not known yet.
    val says = when {
        hidden -> null
        idle.isNotEmpty() -> "Not deployed yet"
        waiting.isEmpty() -> null
        else -> count?.let { Format.plural(it, "change") }
    }

    /** From inside a service its deployments are where the work is seen. */
    fun arrive() {
        val item = only?.let(project::item) ?: return
        if (home.route.place.service == only && ServicePlace.Deployments in ServicePlace.of(item)) home.route.go { it.copy(servicePlace = ServicePlace.Deployments, section = null) }
    }

    /** The list has what was being typed too: Deploy takes it along. */
    fun review() {
        home.scope.launch {
            Saving.done(home.installation.id, focus)
            reviewing = true
        }
    }

    fun deploy() {
        val chosen = idle.ifEmpty { waiting }.map { it.id }
        if (working || chosen.isEmpty()) return
        working = true
        problems = emptyList()
        home.saving.launch {
            try {
                val result = project.deployChanges(chosen, null, focus)
                problems = result.problems
                if (result.started) arrive()
            } finally { working = false }
        }
    }

    DisposableEffect(says == null) { home.toasts.pill(id, says != null); onDispose { home.toasts.pill(id, false) } }
    LaunchedEffect(waiting.map { it.id to it.pending }) { count = countOf(project, waiting, count) }

    Box(modifier, Alignment.Center) {
        // Where it was a moment ago: the end of a double click on it is not for what lies under it.
        var size by remember { mutableStateOf(IntSize.Zero) }
        var guards by remember { mutableStateOf(false) }
        LaunchedEffect(says == null) {
            guards = says == null && size != IntSize.Zero
            delay(DOUBLE_CLICK)
            guards = false
        }
        if (guards) with(LocalDensity.current) { Box(Modifier.size(size.width.toDp(), size.height.toDp()).clickable(null, null) { }.clearAndSetSemantics { }) }
        // What it says while it leaves.
        var last by remember { mutableStateOf("") }
        if (says != null) last = says
        val idles = idle.isNotEmpty()
        AnimatedVisibility(says != null, enter = slideInVertically(Motion.panel()) { it / 4 } + fadeIn(Motion.panel()), exit = slideOutVertically(Motion.leave()) { it / 6 } + fadeOut(Motion.leave())) {
            // Like the system's own bars, it grows only as far as its words fit beside each other.
            val density = LocalDensity.current
            CompositionLocalProvider(LocalDensity provides Density(density.density, minOf(density.fontScale, 1.3f))) {
                Row(
                    Modifier.onSizeChanged { size = it }.glass(CircleShape).clickable(null, null) { }.padding(start = 20.dp, top = 6.dp, end = 6.dp, bottom = 6.dp),
                    Arrangement.spacedBy(4.dp), Alignment.CenterVertically,
                ) {
                    Dot(Tone.Change)
                    AnimatedContent(last, Modifier.padding(start = 6.dp, end = 12.dp), { fadeIn(Motion.surface()) togetherWith fadeOut(Motion.leave()) }, label = "count") { Text(it, Step.Body, Medium, Inks.Fg, tabular = true, lines = 1) }
                    if (!idles) Button("Review", Kind.Ghost, Scale.Small, modifier = Modifier.testTag("pending-review")) { review() }
                    if (mayDeploy) Box(contentAlignment = Alignment.Center) {
                        // Its word makes room for the wait, so the pill keeps its width.
                        Button(if (working) "" else "Deploy", Kind.Primary, Scale.Small, enabled = !working, modifier = Modifier.testTag("pending-deploy")) { deploy() }
                        if (working) Spinner(14.dp)
                        MenuPopup(problems.isNotEmpty(), { problems = emptyList() }) { ProblemLines(problems, Modifier.padding(horizontal = 20.dp, vertical = 12.dp)) }
                    }
                }
            }
        }
    }
    if (reviewing) Dialog({ reviewing = false }, DialogSize.Large, scrolls = largeType) { ReviewChanges(project, only, ::arrive) }
}

/**
 * Counted as Review lists them: a shared variable is one change, whoever uses it. Until the list has an edit
 * the map already knows of, the last count stays; without a list it is the map's.
 */
private suspend fun countOf(project: ProjectModel, waiting: List<CanvasService>, last: Int?): Int? {
    if (waiting.isEmpty()) return null
    val whole = waiting.sumOf { it.pending }
    for (wait in listOf(0L, 600L, 2000L)) {
        delay(wait)
        val list = try { project.changes.list() } catch (e: CancellationException) { throw e } catch (e: Exception) { return whole }
        if (list.isInStep(waiting) || wait == 2000L) {
            val listed = Review.of(list.services.filter { entry -> waiting.any { it.id == entry.service.id } }).count
            return if (listed > 0) listed else whole
        }
    }
    return last
}

/** What waits for a deploy in the environment in view. */
val ProjectModel.changes: ChangesAPI get() = ChangesAPI(client, id, query)

class DeployResult(val started: Boolean, val problems: List<String>)

/** Deploys what waits in these services, and says what did not start. */
suspend fun ProjectModel.deployChanges(services: List<UUID>, note: String?, focus: FocusManager): DeployResult {
    Saving.done(installation.id, focus)
    // A phone asks for its owner before it changes what runs (ADR 0075).
    if (!OwnerCheck.confirm("Deploy ${Format.plural(services.size, "service")}")) return DeployResult(false, emptyList())
    return try {
        val answer = changes.deploy(services, note)
        for ((service, deployment) in answer.started) show(deployment, service)
        loadServices()
        DeployResult(answer.started.isNotEmpty(), answer.problems)
    } catch (e: CancellationException) { throw e } catch (e: Exception) { DeployResult(false, listOf(e.said)) }
}

/** What did not work, said where it was tried. */
@Composable
fun ProblemLines(says: List<String>, modifier: Modifier = Modifier) = SelectionContainer {
    Column(modifier.fillMaxWidth(), Arrangement.spacedBy(6.dp)) { for (it in says) Text(it, Step.Body, ink = Inks.Danger) }
}
