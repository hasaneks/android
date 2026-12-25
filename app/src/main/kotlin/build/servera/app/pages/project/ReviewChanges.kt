package build.servera.app.pages.project

import androidx.compose.animation.AnimatedVisibility
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.selection.toggleable
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.SpanStyle
import androidx.compose.ui.text.buildAnnotatedString
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.withStyle
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import build.servera.app.model.LocalHome
import build.servera.app.model.ProjectModel
import build.servera.core.Format
import build.servera.core.ProjectPane
import build.servera.core.ProjectPlace
import build.servera.core.project.Review
import build.servera.core.said
import build.servera.design.ActionRow
import build.servera.design.AfterAMoment
import build.servera.design.Button
import build.servera.design.Chevron
import build.servera.design.Confirm
import build.servera.design.DOUBLE_CLICK
import build.servera.design.DialogFrame
import build.servera.design.Field
import build.servera.design.Hairline
import build.servera.design.IconButton
import build.servera.design.Icons
import build.servera.design.Ink
import build.servera.design.Inks
import build.servera.design.Kind
import build.servera.design.LocalDismiss
import build.servera.design.LocalFills
import build.servera.design.LocalWide
import build.servera.design.PageError
import build.servera.design.Scale
import build.servera.design.ScrollsWithin
import build.servera.design.Semibold
import build.servera.design.Skeleton
import build.servera.design.Step
import build.servera.design.Text
import build.servera.design.TickMark
import build.servera.design.WorkButton
import build.servera.design.coloured
import build.servera.design.largeType
import build.servera.design.pressRow
import java.util.UUID
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.launch

/**
 * What waits for a deploy, change by change (ADR 0056): what runs now and what will, who made it and when. One
 * can be put back, a service left out, and the deploy given a note the history keeps. `only`: this service's
 * changes.
 */
@Composable
fun ReviewChanges(project: ProjectModel, only: UUID? = null, deployed: () -> Unit = {}) {
    val home = LocalHome.current
    val dismiss = LocalDismiss.current
    val focus = LocalFocusManager.current
    var review by remember { mutableStateOf<Review?>(null) }
    var failure by remember { mutableStateOf<String?>(null) }
    var out by remember { mutableStateOf(emptySet<UUID>()) }
    var note by remember { mutableStateOf<String?>(null) }
    // Changes on their way back: a row leaves when it is pressed, and returns if that fails.
    var leaving by remember { mutableStateOf(emptySet<String>()) }
    var problems by remember { mutableStateOf(emptyList<String>()) }
    // When one was put back last: the next row slides under the end of a double click.
    var pressed by remember { mutableStateOf(0L) }
    var discarding by remember { mutableStateOf(false) }
    var working by remember { mutableStateOf(false) }
    val mayDeploy = home.session.reads(project)
    val title = only?.let(project::item)?.let { "Changes to ${it.service.name}" } ?: "Review Changes"

    suspend fun load() {
        try {
            val list = project.changes.list()
            val now = Review.of(list.services.filter { only == null || it.service.id == only }, project.services.orEmpty().map { it.service })
            review = now
            failure = null
            // Gone from the list, so done: the same setting changed again is a new change.
            leaving = leaving intersect now.services.flatMap { part -> part.changes.map { "${part.id}|${it.id}" } }.toSet()
        } catch (e: CancellationException) { throw e } catch (e: Exception) { if (review == null) failure = e.said else problems = listOf(e.said) }
    }

    /** After something went back. Nothing left to review: it closes. */
    suspend fun settle() {
        load()
        project.loadServices()
        if (review?.count == 0) dismiss()
    }

    fun putBack(change: Review.Change, service: UUID) {
        val undo = change.undo ?: return
        val now = System.currentTimeMillis()
        if (now - pressed <= DOUBLE_CLICK) return
        pressed = now
        val id = "$service|${change.id}"
        problems = emptyList()
        leaving = leaving + id
        home.saving.launch {
            try {
                project.changes.discard(service, undo)
                settle()
            } catch (e: CancellationException) { throw e } catch (e: Exception) { leaving = leaving - id; problems = listOf(e.said) }
        }
    }

    suspend fun discardAll(review: Review) {
        problems = emptyList()
        val failed = ArrayList<String>()
        for ((id, name, undo) in review.undos) try { project.changes.discard(id, undo) } catch (e: CancellationException) { throw e } catch (e: Exception) { failed += "$name: ${e.said}" }
        settle()
        problems = failed
    }

    suspend fun deploy(everyone: List<Review.Part>) {
        val chosen = everyone.map { it.id }.filter { it !in out }
        if (chosen.isEmpty() || working) return
        working = true
        try {
            problems = emptyList()
            val result = project.deployChanges(chosen, note?.trim()?.ifEmpty { null }, focus)
            problems = result.problems
            if (result.started) deployed()
            if (result.problems.isEmpty() && result.started) dismiss()
        } finally { working = false }
    }

    LaunchedEffect(Unit) { load() }
    val shown = review ?: return DialogFrame(title) { failure?.let { PageError(it) { load() } } ?: ReviewWaiting() }
    val everyone = shown.services + shown.others
    DialogFrame(title, if (only == null) null else Review.author(shown.services.firstOrNull()?.changes.orEmpty())?.words) {
        if (shown.count == 0) return@DialogFrame Text("Nothing waits for a deploy.", Step.Body, ink = Inks.FgMuted)
        val choosing = everyone.size > 1 && mayDeploy
        val column = mayDeploy && shown.undos.isNotEmpty()
        val choose = { id: UUID -> { on: Boolean -> out = if (on) out - id else out + id } }
        ScrollsWithin(arrangement = Arrangement.spacedBy(28.dp)) {
            for (part in shown.services) key(part.id) {
                ReviewPart(
                    part.name.takeIf { only == null }, part.changes, Review.author(part.changes), if (choosing) part.id !in out else null, choose(part.id), column,
                    leaving = { "${part.id}|${it.id}" in leaving }, back = if (mayDeploy) { change -> putBack(change, part.id) } else null,
                )
            }
            if (shown.shared.isNotEmpty()) ReviewPart("Shared Variables", shown.shared, Review.author(shown.shared), column = column, leads = {
                dismiss()
                home.route.go { it.leavingService().copy(projectPlace = ProjectPlace.Settings, projectPane = ProjectPane.Variables) }
            })
            // The services that only get the shared ones.
            if (only == null && shown.others.isNotEmpty()) Column {
                for (part in shown.others) key(part.id) { ReviewPart(part.name, emptyList(), null, if (choosing) part.id !in out else null, choose(part.id)) }
            }
        }
        if (problems.isNotEmpty()) ProblemLines(problems, Modifier.padding(top = 20.dp))
        note?.let { words ->
            Field("Note", words, { note = it.take(500) }, "What is this deploy for?", focusesFirst = true, modifier = Modifier.padding(top = 20.dp)) { home.saving.launch { deploy(everyone) } }
        }
        if (mayDeploy) ReviewActions(shown.undos.isNotEmpty(), note == null, { discarding = true }, { note = "" }) {
            WorkButton("Deploy", Kind.Primary, enabled = everyone.any { it.id !in out } && !working, modifier = Modifier.testTag("review-deploy")) { deploy(everyone) }
        }
    }
    if (discarding) Confirm("Discard ${Format.plural(shown.undos.sumOf { it.third.count }, "Change")}?", "Discard", { discarding = false }, shown.discarding) { discardAll(shown) }
}

/** One service, or what its services share: its name, who changed it and when, and the changes. */
@Composable
private fun ReviewPart(
    /** Absent where the dialog's own title says it, and who made the changes. */
    title: String?, changes: List<Review.Change>, author: Review.Author?,
    /** Whether it is deployed with the rest, where there is more than one. */
    on: Boolean? = null, choose: (Boolean) -> Unit = {},
    /** Keeps room for Put Back in every row, so that what they say ends in one line. */
    column: Boolean = false,
    leaving: (Review.Change) -> Boolean = { false }, back: ((Review.Change) -> Unit)? = null,
    /** Where they are edited. */
    leads: (() -> Unit)? = null,
) = Column(Modifier.fillMaxWidth()) {
    val large = largeType
    if (title != null) {
        val head = Modifier.heightIn(min = 36.dp).then(when {
            on != null -> Modifier.toggleable(on, role = Role.Checkbox, onValueChange = choose).semantics { contentDescription = "Deploy $title" }
            leads != null -> Modifier.pressRow(onClick = leads)
            else -> Modifier
        })
        @Composable fun name(modifier: Modifier) = Row(head.then(modifier), Arrangement.spacedBy(if (on == null) 4.dp else 12.dp), Alignment.CenterVertically) {
            if (on != null) TickMark(on)
            Text(title, Step.Lead, Semibold, Inks.Fg, Modifier.weight(1f, fill = false), lines = 1, header = on == null && leads == null)
            if (leads != null) Chevron()
        }
        @Composable fun who(modifier: Modifier = Modifier) { if (author != null) Text(author.words, Step.Caption, ink = Inks.FgMuted, modifier = modifier, lines = if (large) 2 else 1) }
        if (large) { name(Modifier.fillMaxWidth()); who(Modifier.padding(start = if (on == null) 0.dp else 30.dp)) }
        else Row(horizontalArrangement = Arrangement.spacedBy(16.dp), verticalAlignment = Alignment.CenterVertically) { name(Modifier.weight(1f)); who() }
    }
    Column(Modifier.padding(start = if (on == null) 0.dp else 30.dp).alpha(if (on != false) 1f else 0.4f)) {
        changes.forEachIndexed { i, change ->
            key(change.id) {
                AnimatedVisibility(!leaving(change)) {
                    Column {
                        if (i > 0) Hairline()
                        ReviewRow(change, change.by != author?.by, if (change.undo == null || back == null) null else { { back(change) } }, column)
                    }
                }
            }
        }
    }
}

/** A change: its name, then what it was and will be. What does not fit beside the name goes under it. */
@Composable
private fun ReviewRow(change: Review.Change, signed: Boolean, back: (() -> Unit)?, column: Boolean) = Row(
    Modifier.fillMaxWidth().heightIn(min = 44.dp), Arrangement.spacedBy(8.dp), Alignment.CenterVertically,
) {
    @Composable fun name() = Text(change.name, if (change.variable) Step.Caption else Step.Body, ink = Inks.Fg, mono = change.variable)
    val say = change.say
    val words = when (say) {
        is Review.Say.Saying -> buildAnnotatedString { withStyle(SpanStyle(Inks.FgMuted.color)) { append(say.word) } }
        is Review.Say.Values -> values(say, broken = false)
    }
    val spoken = if (say is Review.Say.Values) Modifier.semantics { contentDescription = "${say.now ?: say.unset} to ${say.next ?: say.unset}" } else Modifier
    // What runs now and what will, each on lines of its own.
    val whole = @Composable { Column(verticalArrangement = Arrangement.spacedBy(3.dp)) { name(); Text(if (say is Review.Say.Values) values(say, broken = true) else words, Step.Body, modifier = spoken) } }
    Column(Modifier.weight(1f).padding(vertical = 11.dp), Arrangement.spacedBy(3.dp)) {
        // One line would show the first of several and leave out the others.
        if (say is Review.Say.Values && say.lines) whole() else FirstThatFits(Modifier.fillMaxWidth(),
            {
                Row(Modifier.fillMaxWidth(), Arrangement.spacedBy(24.dp)) {
                    Box(Modifier.alignByBaseline()) { name() }
                    Spacer(Modifier.weight(1f))
                    Text(words, Step.Body, modifier = spoken.alignByBaseline(), lines = 1)
                }
            },
            { Column(verticalArrangement = Arrangement.spacedBy(3.dp)) { name(); Text(words, Step.Body, modifier = spoken, lines = 1) } },
            whole,
        )
        val by = change.by
        if (signed && by != null) Text(Review.Author(by, change.at).words, Step.Caption, ink = Inks.FgMuted)
    }
    if (back != null) IconButton(Icons.Undo2, "Put Back", 16.dp, modifier = Modifier.offset(x = 12.dp).width(32.dp), onClick = back) else if (column) Spacer(Modifier.width(32.dp))
}

@Composable
private fun values(say: Review.Say.Values, broken: Boolean): AnnotatedString = buildAnnotatedString {
    @Composable fun value(text: String?, ink: Ink) = withStyle(
        if (text != null && say.code) SpanStyle(ink.color, 13.sp, fontFamily = FontFamily.Monospace) else SpanStyle((if (text == null) Inks.FgMuted else ink).color),
    ) { if (text == null) append(say.unset) else append(coloured(text, say.lang)) }
    value(say.now, Inks.FgMuted)
    withStyle(SpanStyle(Inks.FgSubtle.color)) { append(if (broken) "\u00A0→\n" else "\u00A0→ ") }
    value(say.next, Inks.Fg)
}

/** Discard All at the left, away from the main action; on a phone under it. */
@Composable
private fun ReviewActions(discards: Boolean, notes: Boolean, discard: () -> Unit, addNote: () -> Unit, main: @Composable () -> Unit) {
    if (LocalWide.current) return ActionRow(Modifier.padding(top = 24.dp), apart = if (discards) 16.dp else null) {
        if (discards) Button("Discard All…", Kind.Ghost, onClick = discard)
        if (notes) Button("Add Note", Kind.Ghost, onClick = addNote)
        main()
    }
    Column(Modifier.fillMaxWidth().padding(top = 24.dp), Arrangement.spacedBy(10.dp)) {
        CompositionLocalProvider(LocalFills provides true) { main() }
        @Composable fun others(modifier: Modifier) {
            if (discards) Button("Discard All…", scale = Scale.Tall, fill = true, modifier = modifier, onClick = discard)
            if (notes) Button("Add Note", scale = Scale.Tall, fill = true, modifier = modifier, onClick = addNote)
        }
        if (largeType) others(Modifier) else Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) { others(Modifier.weight(1f)) }
    }
}

/** The shape of what comes, once it takes long enough to be noticed. */
@Composable
private fun ReviewWaiting() = AfterAMoment(Modifier.semantics(mergeDescendants = true) { contentDescription = "Loading" }) {
    Column(Modifier.fillMaxWidth(), Arrangement.spacedBy(20.dp)) {
        Skeleton(120.dp, 16.dp)
        for (width in listOf(160.dp, 120.dp)) Row(Modifier.fillMaxWidth(), Arrangement.SpaceBetween) { Skeleton(width); Skeleton(72.dp) }
    }
}
