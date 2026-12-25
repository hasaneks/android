package build.servera.app.pages.settings.activity

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.text.SpanStyle
import androidx.compose.ui.text.buildAnnotatedString
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.withStyle
import androidx.compose.ui.unit.dp
import build.servera.app.frame.Avatar
import build.servera.app.frame.WhileSeen
import build.servera.app.model.LocalHome
import build.servera.app.pages.settings.AgentMark
import build.servera.app.pages.settings.FactList
import build.servera.app.pages.settings.ListAction
import build.servera.app.pages.settings.ReadsAgain
import build.servera.app.pages.settings.UnknownPerson
import build.servera.core.Format
import build.servera.core.Unread
import build.servera.core.code.Syntax
import build.servera.core.settings.ActivityPage
import build.servera.core.settings.Agent
import build.servera.core.settings.LogActor
import build.servera.core.settings.LogEntry
import build.servera.core.settings.LogKind
import build.servera.core.settings.LogWords
import build.servera.design.Button
import build.servera.design.CodeBlock
import build.servera.design.Dialog
import build.servera.design.DialogFrame
import build.servera.design.EmptyRow
import build.servera.design.EmptyState
import build.servera.design.Groups
import build.servera.design.Icon
import build.servera.design.Icons
import build.servera.design.Inks
import build.servera.design.LocalWide
import build.servera.design.Mark
import build.servera.design.MenuButton
import build.servera.design.MenuItem
import build.servera.design.MenuSection
import build.servera.design.PageError
import build.servera.design.Pane
import build.servera.design.Scale
import build.servera.design.Size
import build.servera.design.Skeleton
import build.servera.design.SkeletonRows
import build.servera.design.Step
import build.servera.design.Text
import build.servera.design.UnreadRow
import build.servera.design.largeType
import build.servera.design.pressRow
import java.util.UUID
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.launch

private data class Narrowed(val who: UUID? = null, val kind: String? = null)

/**
 * Who did what, and when, for the workspace's owners and admins. The installation's administrator reads its
 * own entries (sign-ins, servers, updates) with them.
 */
@Composable
fun ActivityPane() {
    val home = LocalHome.current
    val session = home.session
    val wide = LocalWide.current
    var narrowed by remember { mutableStateOf(Narrowed()) }
    // What the entries in view were asked for.
    var shown by remember { mutableStateOf(Narrowed()) }
    var entries by remember { mutableStateOf<List<LogEntry>?>(null) }
    var people by remember { mutableStateOf(emptyList<LogActor>()) }
    var next by remember { mutableStateOf<String?>(null) }
    var failure by remember { mutableStateOf<String?>(null) }
    var narrowing by remember { mutableStateOf(false) }
    var older by remember { mutableStateOf(false) }
    // Why the older ones could not be read.
    var unread by remember { mutableStateOf<String?>(null) }
    var open by remember { mutableStateOf<LogEntry?>(null) }
    val admin = session.isAdmin
    val kinds = remember(admin) { LogKind.all.filter { admin || !it.installation } }

    suspend fun page(before: String?): ActivityPage {
        val workspace = session.workspace ?: throw CancellationException("no workspace")
        val query = buildMap {
            put("category", kinds.firstOrNull { it.id == narrowed.kind }?.actions.orEmpty())
            put("actor", narrowed.who?.toString().orEmpty())
            put("before", before.orEmpty())
            if (admin) put("installation", "true")
        }
        return home.client.get("/workspaces/${workspace.id}/audit-log", query.filterValues { it.isNotEmpty() })
    }
    suspend fun load() {
        if (!session.isWorkspaceAdmin && !session.isAdmin) return
        val asked = narrowed
        narrowing = entries != null && asked != shown
        try {
            val first = page(null)
            val had = entries
            val from = first.entries.lastOrNull()?.let { last -> had?.indexOfFirst { it.id == last.id } } ?: -1
            // Older ones that were asked for stay when there is only something newer.
            if (asked == shown && had != null && from >= 0 && had.size > from + 1) entries = first.entries + had.drop(from + 1)
            else { entries = first.entries; next = first.next?.ifEmpty { null } }
            people = first.actors.orEmpty()
            shown = asked
            failure = null
            unread = null
        } catch (e: CancellationException) { throw e } catch (e: Exception) {
            if (entries == null) failure = Unread.why(e) else if (asked != shown) { home.toasts.fail(e); narrowed = shown }
        } finally { narrowing = false }
    }
    suspend fun more() {
        val before = next
        if (older || before == null) return
        older = true
        try {
            val page = page(before)
            entries = entries.orEmpty() + page.entries
            next = page.next?.ifEmpty { null }
            unread = null
        } catch (e: CancellationException) { throw e } catch (e: Exception) { unread = Unread.why(e) } finally { older = false }
    }
    WhileSeen(narrowed to session.user?.id) { load() }
    ReadsAgain { load() }

    @Composable fun filter() = ActivityFilter(narrowed, people, kinds) { narrowed = it }
    /** A day, quieter than a heading: the log has one after the other. The first has the filter. */
    @Composable fun head(day: String, filtered: Boolean) = Row(Modifier.fillMaxWidth().heightIn(min = 32.dp).padding(horizontal = 4.dp), Arrangement.spacedBy(12.dp), Alignment.CenterVertically) {
        Text(day, Step.Body, FontWeight.Medium, Inks.FgMuted, Modifier.weight(1f), header = true)
        if (filtered && !wide) filter()
    }

    val list = entries
    val why = failure
    if (session.user == null) return UnknownPerson()
    if (!session.isWorkspaceAdmin && !session.isAdmin) return EmptyState("Only administrators can open this")
    if (list == null) {
        if (why != null) PageError(why) { load() }
        else Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
            Box(Modifier.heightIn(min = 32.dp).padding(horizontal = 4.dp), Alignment.CenterStart) { Skeleton(56.dp, 12.dp) }
            SkeletonRows(8, marks = true)
        }
        return
    }
    val days = remember(list) { list.groupBy { Format.dayLabel(it.at) }.toList() }
    // Where one person did everything, who it was says nothing.
    val several = remember(list) { list.distinctBy { it.actor.whose }.size > 1 }
    Box(Modifier.fillMaxWidth()) {
        if (days.isEmpty()) Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
            if (narrowed != Narrowed() && !wide) head("", true)
            Pane {
                if (narrowed == Narrowed()) EmptyRow("Nothing has been changed yet")
                else EmptyRow("Nothing like that has happened") { Button("Show Everything", scale = Scale.Small) { narrowed = Narrowed() } }
            }
        } else Box(Modifier.alpha(if (narrowing) 0.6f else 1f)) {
            Groups {
                for ((index, day) in days.withIndex()) key(day.first) {
                    Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                        head(day.first, index == 0)
                        Pane {
                            for (entry in day.second) key(entry.id) { LogRow(entry, several) { open = entry } }
                            if (next != null && index == days.lastIndex) {
                                val broken = unread
                                if (broken != null) UnreadRow("Older entries", broken) { more() }
                                else ListAction("Show Older", Icons.ChevronDown, 32.dp, enabled = !older) { home.scope.launch { more() } }
                            }
                        }
                    }
                }
            }
        }
        // In the line of the page's name; a phone has that in its bar, and the filter beside the first day.
        if (wide && (days.isNotEmpty() || narrowed != Narrowed())) Box(Modifier.align(Alignment.TopEnd).offset(y = -(4.dp + Size.Target))) { filter() }
    }
    Dialog(open, { open = null }) { EntryDialog(it) }
}

/** The log by person and by kind. While it is narrowed, the button says to what. */
@Composable
private fun ActivityFilter(narrowed: Narrowed, people: List<LogActor>, kinds: List<LogKind>, change: (Narrowed) -> Unit) {
    val says = listOfNotNull(people.firstOrNull { it.id != null && it.id == narrowed.who }?.person, kinds.firstOrNull { it.id == narrowed.kind }?.label).joinToString(" · ")
    MenuButton(if (says.isEmpty()) "Filter" else "Filter, $says", menu = {
        MenuSection("Who", first = true) {
            MenuItem("Everyone", checked = narrowed.who == null) { change(narrowed.copy(who = null)) }
            for (person in people) if (person.id != null) MenuItem(person.person, checked = person.id == narrowed.who) { change(narrowed.copy(who = person.id)) }
        }
        MenuSection("What") {
            MenuItem("Everything", checked = narrowed.kind == null) { change(narrowed.copy(kind = null)) }
            for (kind in kinds) MenuItem(kind.label, checked = kind.id == narrowed.kind) { change(narrowed.copy(kind = kind.id)) }
        }
        if (says.isNotEmpty()) MenuSection { MenuItem("Clear") { change(Narrowed()) } }
    }) { Text(says.ifEmpty { "Filter" }, Step.Body, FontWeight.Medium, if (says.isEmpty()) Inks.FgMuted else Inks.Fg, lines = 1) }
}

/** Who, what, when. A long one wraps: what happened is never cut. `names`: several people are in the list. */
@Composable
private fun LogRow(entry: LogEntry, names: Boolean, open: () -> Unit) {
    // The largest letters leave no room beside the words: the time goes under them.
    val under = largeType
    val quiet = Inks.FgMuted.color
    val words = remember(entry, names, quiet) {
        buildAnnotatedString {
            if (names) { withStyle(SpanStyle(fontWeight = FontWeight.Medium)) { append(entry.who) }; append(" ${LogWords.sentence(entry)}") } else append(LogWords.alone(entry))
            withStyle(SpanStyle(quiet)) { append(entry.inProject) }
        }
    }
    @Composable fun time() = Text(remember(entry) { Format.time(entry.at, seconds = false) }, Step.Body, ink = Inks.FgMuted, tabular = true)
    Row(Modifier.fillMaxWidth().pressRow(onClick = open).heightIn(min = Size.Row).padding(horizontal = 20.dp, vertical = 10.dp), Arrangement.spacedBy(16.dp), Alignment.CenterVertically) {
        if (names) ActorMark(entry.actor)
        Column(Modifier.weight(1f), Arrangement.spacedBy(2.dp)) { Text(words, Step.Body, ink = Inks.Fg); if (under) time() }
        if (!under) time()
    }
}

/** Who did it at a glance: a person's picture, an agent's own mark, a key, or Servera's. */
@Composable
private fun ActorMark(actor: LogActor) = Box(Modifier.width(32.dp).clearAndSetSemantics { }, Alignment.Center) {
    when (actor.kind) {
        "system" -> Mark(Modifier.size(22.dp))
        "token" -> Agent.named("${actor.agent.orEmpty()} ${actor.token.orEmpty()}")?.let { AgentMark(it, 24.dp) } ?: Icon(Icons.KeyRound, 20.dp, Inks.FgMuted)
        else -> Avatar(actor.person, actor.avatar, 32.dp)
    }
}

/** One entry in full: what its line has no room for. */
@Composable
private fun EntryDialog(entry: LogEntry) {
    val details = remember(entry) { LogWords.details(entry) }
    val actor = entry.actor
    DialogFrame("${entry.who} ${LogWords.sentence(entry)}") {
        Column(verticalArrangement = Arrangement.spacedBy(20.dp)) {
            FactList(listOf(
                "When" to Format.dateTime(entry.at), "Who" to listOfNotNull(actor.name, actor.email).filter { it.isNotEmpty() }.joinToString(" · "),
                (if (actor.kind == "device") "In the app on" else "With") to actor.token.orEmpty(),
                "Agent" to actor.agent?.takeIf { actor.token?.contains(it) != true }.orEmpty(), "Project" to entry.project.orEmpty(),
            ) + details.facts)
            details.more?.let { CodeBlock(it, title = "As stored", lang = Syntax.Lang.Json) }
        }
    }
}
