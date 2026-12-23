package build.servera.app.pages.project.settings

import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.tween
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.relocation.BringIntoViewRequester
import androidx.compose.foundation.relocation.bringIntoViewRequester
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.Stable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.platform.LocalWindowInfo
import androidx.compose.ui.unit.dp
import build.servera.app.model.LocalHome
import build.servera.app.model.LocalPlace
import build.servera.core.Format
import build.servera.core.ProjectGroup
import build.servera.core.Tone
import build.servera.design.ActionRow
import build.servera.design.Hairline
import build.servera.design.Icons
import build.servera.design.Inks
import build.servera.design.Pane
import build.servera.design.PaneRow
import build.servera.design.Scale
import build.servera.design.Size
import build.servera.design.Skeleton
import build.servera.design.Step
import build.servera.design.Text
import build.servera.design.WorkButton
import kotlinx.coroutines.delay
import java.util.UUID

/** The first eight, unless only one more would be left over. */
fun <T> List<T>.firstOnes(all: Boolean): List<T> = if (all || size <= 9) this else take(8)

/** The way to the rest of a list that shows its first ones. */
@Composable
fun MoreRow(hidden: Int, what: String = "More", show: () -> Unit) { if (hidden > 0) ActionRow("Show ${Format.count(hidden)} $what", Icons.ChevronDown, onClick = show) }

/** What a row's menu says before what it does: facts one looks up now and then, a line each. */
@Composable
fun MenuFacts(lines: List<String>) {
    if (lines.isEmpty()) return
    Column(Modifier.padding(horizontal = 16.dp, vertical = 8.dp), Arrangement.spacedBy(4.dp)) { for (it in lines) Text(it, Step.Caption, ink = Inks.FgMuted) }
    Hairline(Modifier.padding(vertical = 4.dp))
}

/** A row in place of what could not be read, with its way to try again. */
@Composable
fun UnreadRow(title: String, why: String, retry: suspend () -> Unit) =
    PaneRow(title, note = why, tone = Tone.Danger, trail = { WorkButton("Try Again", scale = Scale.Small, action = retry) })

/** A group whose rows are not read yet, or cannot be: the rest of the page does without it. */
@Composable
fun GroupWaits(title: String, failure: String?, modifier: Modifier = Modifier, retry: suspend () -> Unit) = Pane(title, modifier) {
    if (failure != null) UnreadRow("$title cannot be read", failure, retry)
    else Box(Modifier.heightIn(min = Size.Row).padding(horizontal = 20.dp), Alignment.CenterStart) { Skeleton(128.dp) }
}

/** The row that is new or has just changed, for as long as it says so. */
@Stable
class FreshRow {
    var id by mutableStateOf<UUID?>(null)
        private set

    fun mark(id: UUID) { this.id = id }
    fun forget(id: UUID) { if (this.id == id) this.id = null }
}

/** The ground of a row that is new: it lights up and fades. */
@Composable
fun Modifier.fresh(row: FreshRow, id: UUID): Modifier {
    val lit = remember { Animatable(0f) }
    val on = row.id == id
    LaunchedEffect(on) {
        if (!on) return@LaunchedEffect
        lit.snapTo(1f)
        delay(900)
        lit.animateTo(0f, tween(1500))
        row.forget(id)
    }
    val ground = Inks.Surface3.color
    return drawBehind { if (lit.value > 0) drawRect(ground, alpha = lit.value) }
}

/** A group something may lead to. It is brought into view, and stays there while those above it get their rows. */
@Composable
fun Modifier.ledTo(group: ProjectGroup): Modifier {
    val route = LocalHome.current.route
    val place = LocalPlace.current
    val wanted = place.near == null && place.section?.let(ProjectGroup::of) == group
    val requester = remember { BringIntoViewRequester() }
    val most = LocalWindowInfo.current.containerSize.height * 0.6f
    LaunchedEffect(wanted) {
        if (!wanted) return@LaunchedEffect
        repeat(16) { requester.bringIntoView(Rect(0f, 0f, 1f, most)); delay(200) }
        route.settle { it.copy(section = null) }
    }
    return bringIntoViewRequester(requester)
}
