package build.servera.app.pages.project

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.selection.toggleable
import androidx.compose.foundation.selection.triStateToggleable
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.state.ToggleableState
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.SpanStyle
import androidx.compose.ui.text.buildAnnotatedString
import androidx.compose.ui.text.withStyle
import androidx.compose.ui.unit.dp
import build.servera.app.model.LocalHome
import build.servera.app.model.ProjectModel
import build.servera.core.APIError
import build.servera.core.EnvironmentInfo
import build.servera.core.Format
import build.servera.core.ProjectPlace
import build.servera.core.project.ChangeWords
import build.servera.core.project.SyncPart
import build.servera.core.project.SyncRow
import build.servera.core.project.compareEnvironments
import build.servera.core.project.copyEnvironment
import build.servera.core.said
import build.servera.design.CancelButton
import build.servera.design.DialogActions
import build.servera.design.Hairline
import build.servera.design.Icon
import build.servera.design.IconButton
import build.servera.design.Icons
import build.servera.design.Inks
import build.servera.design.Kind
import build.servera.design.LocalDismiss
import build.servera.design.LocalWide
import build.servera.design.MenuButton
import build.servera.design.MenuItem
import build.servera.design.PageError
import build.servera.design.ScrollsWithin
import build.servera.design.Semibold
import build.servera.design.Size
import build.servera.design.SkeletonRows
import build.servera.design.Step
import build.servera.design.Text
import build.servera.design.TickMark
import build.servera.design.WorkButton
import build.servera.design.coloured
import java.util.UUID
import kotlinx.coroutines.CancellationException

/**
 * Sync (ADR 0057): what differs between another environment and the one in view, and copying what is chosen into
 * this one. Nothing is deployed: the copies wait here, like any edit.
 */
@Composable
fun SyncDialog(project: ProjectModel) {
    val home = LocalHome.current
    val dismiss = LocalDismiss.current
    val may = home.session.reads(project)
    // Kept while it is open; it starts with the first.
    var picked by remember { mutableStateOf<UUID?>(null) }
    var parts by remember { mutableStateOf<List<SyncPart>?>(null) }
    // The environment `parts` was read from.
    var read by remember { mutableStateOf<UUID?>(null) }
    var failure by remember { mutableStateOf<String?>(null) }
    var refused by remember { mutableStateOf<String?>(null) }
    // The choice starts from the server's suggestion, and is kept for each environment copied from.
    var chosenBy by remember { mutableStateOf(emptyMap<UUID, Set<String>>()) }

    // The project's own environments, then its previews.
    val sources = project.environments.filter { it.id != project.environmentID }.partition { it.preview == null }.let { it.first + it.second }
    val source = sources.firstOrNull { it.id == picked } ?: sources.firstOrNull()
    val all = parts.orEmpty()
    val chosen = source?.let { chosenBy[it.id] } ?: remember(all) { SyncPart.suggested(all) }
    val count = all.sumOf { it.taken(chosen).size }
    val reading = read != source?.id

    suspend fun compare() {
        val from = source?.id ?: return
        val to = project.environmentID ?: return
        try {
            val answer = project.client.compareEnvironments(project.id, from, to)
            // Another one was picked meanwhile.
            if (picked != null && picked != from) return
            parts = answer
            read = from
            failure = null
        } catch (e: CancellationException) { throw e } catch (e: Exception) { failure = e.said }
    }

    suspend fun copy() {
        val to = project.environment ?: return
        refused = null
        try {
            val copied = project.client.copyEnvironment(project.id, source?.id ?: return, to.id, all, chosen)
            dismiss()
            project.edited += all.filter { it.taken(chosen).isNotEmpty() }.mapNotNull { it.service }
            project.loadServices()
            // On the map the copies show by themselves, as what waits for a deploy; anywhere else it is said.
            val route = home.route
            if (route.place.projectPlace != ProjectPlace.Services || route.place.service != null)
                home.toasts.show("${Format.plural(copied, "change")} copied to ${to.short}", action = "Show") { route.openProject(project.id, to.id) }
        } catch (e: CancellationException) { throw e } catch (e: Exception) {
            refused = if ((e as? APIError)?.status == 409) "Something changed meanwhile. Look at the list again." else e.said
            // Something no longer differs: the list is read again.
            compare()
        }
    }

    LaunchedEffect(source?.id) { compare() }
    Column(Modifier.fillMaxWidth().padding(24.dp)) {
        Row(Modifier.padding(bottom = 20.dp), Arrangement.spacedBy(12.dp)) {
            SyncTitle(project, source, sources, Modifier.weight(1f)) { picked = it }
            // Where there is something to copy, Cancel closes it.
            if (!may || all.isEmpty()) IconButton(Icons.X, "Close", 20.dp, modifier = Modifier.offset(8.dp, (-6).dp), onClick = dismiss)
        }
        val failed = failure
        when {
            source == null -> Text("There is no other environment to copy from.", Step.Body, ink = Inks.FgMuted)
            failed != null -> PageError(failed) { failure = null; compare() }
            parts == null -> SkeletonRows(4)
            all.isEmpty() -> Text("There is nothing to copy.", Step.Body, ink = Inks.FgMuted, modifier = Modifier.alpha(if (reading) 0.4f else 1f))
            // The list stays, dimmed, while the one of another environment is read.
            else -> ScrollsWithin(Modifier.alpha(if (reading) 0.4f else 1f), Arrangement.spacedBy(28.dp)) {
                for (part in all) SyncPartView(part, chosen, !reading, if (may) { next -> chosenBy = chosenBy + (source.id to next) } else null)
            }
        }
        if (!may || all.isEmpty()) return@Column
        refused?.let { Text(it, Step.Body, ink = Inks.Danger, modifier = Modifier.padding(top = 16.dp)) }
        @Composable fun waits(modifier: Modifier = Modifier) = Text("Nothing is deployed yet", Step.Caption, ink = Inks.FgMuted, modifier = modifier)
        @Composable fun copies() = WorkButton("Copy ${if (count == 0) "Changes" else Format.plural(count, "Change")}", Kind.Primary, enabled = count > 0 && !reading) { copy() }
        if (LocalWide.current) Row(Modifier.padding(top = 24.dp), Arrangement.spacedBy(8.dp), Alignment.CenterVertically) { waits(Modifier.weight(1f)); CancelButton(); copies() }
        else DialogActions(listOf({ CancelButton() }, { copies() }, { waits() }), Modifier.padding(top = 24.dp))
    }
}

/** The title says where it is copied from. With more than one to choose from, pressing it shows them. */
@Composable
private fun SyncTitle(project: ProjectModel, source: EnvironmentInfo?, sources: List<EnvironmentInfo>, modifier: Modifier, pick: (UUID) -> Unit) = FlowRow(modifier.heightIn(min = 28.dp), Arrangement.spacedBy(5.dp)) {
    Text("Sync ${project.environment?.short.orEmpty()}${if (source == null) "" else " from"}", Step.Title, Semibold, Inks.Fg, lines = 1, header = true)
    if (source == null) return@FlowRow
    if (sources.size == 1) Text(source.short, Step.Title, Semibold, Inks.Fg, lines = 1)
    else MenuButton("Copy from ${source.label}", menu = { for (it in sources) MenuItem(it.label, checked = it.id == source.id) { pick(it.id) } }) {
        Row(horizontalArrangement = Arrangement.spacedBy(4.dp), verticalAlignment = Alignment.CenterVertically) {
            Text(source.short, Step.Title, Semibold, Inks.Fg, Modifier.weight(1f, fill = false), lines = 1)
            Icon(Icons.ChevronDown, 16.dp, Inks.FgSubtle)
        }
    }
}

/** A service and what differs in it. Without `choose` the list can only be read. */
@Composable
private fun SyncPartView(part: SyncPart, chosen: Set<String>, enabled: Boolean, choose: ((Set<String>) -> Unit)?) = Column(Modifier.fillMaxWidth()) {
    val mine = part.rows.filter { !it.sealed }.map { it.id }
    val taken = part.taken(chosen).size
    val inset = if (choose == null) 0.dp else 32.dp
    @Composable fun name() = Text(part.name, Step.Lead, Semibold, Inks.Fg, lines = 1)
    if (choose != null && mine.isNotEmpty()) {
        val state = if (taken == mine.size) ToggleableState.On else if (taken == 0) ToggleableState.Off else ToggleableState.Indeterminate
        Row(
            Modifier.fillMaxWidth().triStateToggleable(state, enabled, Role.Checkbox) { choose(if (state == ToggleableState.On) chosen - mine.toSet() else chosen + mine) }.heightIn(min = 36.dp),
            Arrangement.spacedBy(12.dp), Alignment.CenterVertically,
        ) { TakeMark(state); name() }
    } else Box(Modifier.padding(start = inset).heightIn(min = 36.dp), Alignment.CenterStart) { name() }
    Column(Modifier.padding(start = inset)) {
        part.rows.forEachIndexed { i, row ->
            if (i > 0) Hairline()
            if (choose != null && !row.sealed) {
                val on = row.id in chosen
                Row(Modifier.fillMaxWidth().toggleable(on, enabled, Role.Checkbox) { choose(if (on) chosen - row.id else chosen + row.id) }, Arrangement.spacedBy(12.dp)) {
                    Box(Modifier.padding(top = 12.dp)) { TickMark(on) }
                    SyncSays(row, Modifier.weight(1f))
                }
            } else SyncSays(row, Modifier.padding(start = inset))
        }
    }
}

/** All, none, or some of them. */
@Composable
fun TakeMark(state: ToggleableState) = Box(contentAlignment = Alignment.Center) {
    TickMark(state == ToggleableState.On)
    if (state == ToggleableState.Indeterminate) Icon(Icons.Minus, 12.dp, Inks.Fg, stroke = 3f)
}

/** What it is, and what copying does to it ("1 → 3": what this environment has, then what it would get); under each other where they are long. */
@Composable
private fun SyncSays(row: SyncRow, modifier: Modifier) {
    @Composable fun title() = Text(row.name, if (row.key == null) Step.Body else Step.Caption, ink = if (row.sealed) Inks.FgMuted else Inks.Fg, mono = row.key != null)
    @Composable fun value() {
        val word = row.word
        if (word != null) return Text(word, if (row.sealed) Step.Caption else Step.Body, ink = Inks.FgMuted, lines = 4)
        val unset = ChangeWords.unset(row.path.orEmpty())
        val lang = ChangeWords.lang(row.path.orEmpty())
        Text(buildAnnotatedString {
            withStyle(SpanStyle(Inks.FgMuted.color)) { append(row.now?.let { coloured(it, lang) } ?: AnnotatedString(unset)); append(" → ") }
            withStyle(SpanStyle((if (row.next == null) Inks.FgMuted else Inks.Fg).color)) { append(row.next?.let { coloured(it, lang) } ?: AnnotatedString(unset)) }
        }, if (row.code) Step.Caption else Step.Body, mono = row.code, lines = 4)
    }
    Box(modifier.fillMaxWidth().heightIn(min = Size.Target).padding(vertical = 12.dp), Alignment.CenterStart) {
        FirstThatFits(Modifier.fillMaxWidth(),
            { Row(Modifier.fillMaxWidth(), Arrangement.spacedBy(24.dp), Alignment.CenterVertically) { title(); Spacer(Modifier.weight(1f)); value() } },
            { Column(verticalArrangement = Arrangement.spacedBy(2.dp)) { title(); value() } },
        )
    }
}
