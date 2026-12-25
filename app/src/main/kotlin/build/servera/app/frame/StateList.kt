package build.servera.app.frame

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.unit.dp
import build.servera.app.model.LocalHome
import build.servera.core.Format
import build.servera.core.NeedsList
import build.servera.core.Place
import build.servera.core.Tone
import build.servera.design.Corner
import build.servera.design.Dialog
import build.servera.design.Dot
import build.servera.design.DrawnCheck
import build.servera.design.FloatLayer
import build.servera.design.Hairline
import build.servera.design.Inks
import build.servera.design.LocalDismiss
import build.servera.design.LocalWide
import build.servera.design.Medium
import build.servera.design.Scale
import build.servera.design.Size
import build.servera.design.Step
import build.servera.design.Text
import build.servera.design.WorkButton
import build.servera.design.largeType
import kotlinx.coroutines.launch
import java.time.Instant
import java.util.UUID

/** The list hung under its control over a wide page, or as a phone's sheet. */
@Composable
fun StateLayer(top: androidx.compose.ui.unit.Dp) {
    val route = LocalHome.current.route
    if (!route.showingState) return
    val close = { route.showingState = false }
    if (LocalWide.current) FloatLayer(close, Alignment.TopEnd, modifier = Modifier.padding(top = top + Size.Bar - 2.dp, end = 56.dp, start = 12.dp, bottom = 12.dp).width(460.dp)) {
        Box(Modifier.heightIn(max = 560.dp).verticalScroll(rememberScrollState())) { StateList(close) }
    } else Dialog(close, scrolls = true) {
        val dismiss = LocalDismiss.current
        StateList(dismiss)
    }
}

/** What is broken before what waits, and in a project its own before the others. */
fun troubles(list: NeedsList, project: UUID?): List<NeedsList.Need> = listOf("broken", "waiting").flatMap { rank ->
    val (own, others) = list.rows.filter { it.rank == rank }.partition { project != null && it.projectId?.value == project }
    own + others
}

/** Where it is; the open project need not be named. */
private fun placeOf(need: NeedsList.Need, project: UUID?): String? =
    if (project != null && need.projectId?.value == project) need.place?.split(" · ")?.drop(1)?.joinToString(" · ") else need.place

/** What needs someone, each row the way to where it is mended; when nothing does, what was checked and at most one thing worth doing. */
@Composable
fun StateList(leave: () -> Unit) {
    val home = LocalHome.current
    val model = home.model
    val project = home.route.place.project
    // What was put aside is not answered with the next one at once: that waits for another day.
    var aside by rememberSaveable { mutableStateOf(false) }
    fun open(need: NeedsList.Need) { leave(); Place.of(need.action.url)?.let(home.route::follow) }

    Column(Modifier.fillMaxWidth().padding(6.dp)) {
        val failure = model.needsFailure
        val list = model.needs
        if (failure != null) Row(Modifier.fillMaxWidth().heightIn(min = 52.dp).padding(start = 14.dp, end = 6.dp, top = 6.dp, bottom = 6.dp), Arrangement.spacedBy(16.dp), Alignment.CenterVertically) {
            Text(failure.text, Step.Body, ink = Inks.Fg, modifier = Modifier.weight(1f))
            if (!failure.offline) WorkButton("Try Again", scale = Scale.Small) { model.loadNeeds() }
        } else if (list == null) Text("Checking…", Step.Body, ink = Inks.FgMuted, modifier = Modifier.padding(horizontal = 14.dp, vertical = 10.dp))
        else if (list.state == "needs") for (need in troubles(list, project)) {
            // Why, and what it is in, on one quiet line.
            val quiet = listOf(need.detail?.removeSuffix("."), placeOf(need, project)).filter { !it.isNullOrEmpty() }.joinToString("\u00A0· ")
            NeedRow(need, quiet, ::open)
        } else {
            Facts(list)
            val idea = if (aside || list.state != "fine") null else list.rows.firstOrNull { it.rank == "idea" }
            if (idea != null) {
                Hairline(Modifier.padding(bottom = 6.dp))
                NeedRow(idea, placeOf(idea, project).orEmpty(), ::open, if (idea.snoozable != true) null else ({
                    home.saving.launch { try { model.snooze(idea); aside = true } catch (e: Exception) { home.toasts.fail(e) } }
                }))
            }
        }
    }
}

/** What makes "All fine" true. How much traffic there is does not, unless that cannot be told. */
@Composable
private fun Facts(list: NeedsList) = Column(Modifier.padding(horizontal = 14.dp, vertical = 12.dp), Arrangement.spacedBy(12.dp)) {
    val facts = list.facts.filter { it.id != "requests" || !it.fresh }
    for (fact in facts) Row(horizontalArrangement = Arrangement.spacedBy(12.dp)) {
        Box(Modifier.width(16.dp).padding(top = 4.dp), Alignment.Center) { if (fact.fresh) DrawnCheck(16.dp, Inks.Success) else Dot(Tone.Neutral) }
        // One that is too old proves nothing: it says when it was last seen.
        Text(if (fact.fresh) fact.text else "${fact.text}, last seen ${Format.ago(fact.at ?: Instant.EPOCH)}", Step.Body, ink = if (fact.fresh) Inks.Fg else Inks.FgMuted)
    }
    if (facts.isEmpty()) Text(if (list.state == "fine") "Nothing runs here yet" else "Nothing was checked yet", Step.Body, ink = Inks.FgMuted)
}

/** One sentence and why, all of it the way to where it is mended. What is only worth doing stays as calm as the facts above it. */
@Composable
private fun NeedRow(need: NeedsList.Need, quiet: String, open: (NeedsList.Need) -> Unit, later: (() -> Unit)? = null) {
    val idea = need.rank == "idea"
    val since = need.since?.let { Format.ago(it) }
    Row(Modifier.fillMaxWidth().clip(RoundedCornerShape(Corner.Menu.dp)).clickable { open(need) }.padding(horizontal = 14.dp, vertical = 10.dp), Arrangement.spacedBy(12.dp)) {
        Box(Modifier.width(16.dp).padding(top = 7.dp), Alignment.Center) { if (!idea) Dot(if (need.rank == "broken") Tone.Danger else Tone.Warning) }
        Column(Modifier.weight(1f), Arrangement.spacedBy(2.dp)) {
            Text(need.says, Step.Body, if (idea) build.servera.design.Regular else Medium, Inks.Fg)
            if (quiet.isNotEmpty()) Text(quiet, Step.Caption, ink = if (idea) Inks.FgSubtle else Inks.FgMuted)
            // Beside large words there is no room for it.
            if (since != null && largeType && later == null) Text(since, Step.Caption, ink = Inks.FgSubtle)
        }
        if (later != null) Text("Not Now", Step.Body, ink = Inks.FgSubtle, modifier = Modifier.clickable(onClick = later).padding(4.dp), lines = 1)
        else if (since != null && !largeType) Text(since, Step.Caption, ink = Inks.FgSubtle, tabular = true, lines = 1)
    }
}
