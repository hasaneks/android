package build.servera.app.pages.project.settings

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.selection.triStateToggleable
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.state.ToggleableState
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.unit.dp
import build.servera.app.model.LocalHome
import build.servera.app.model.ProjectModel
import build.servera.app.pages.project.TakeMark
import build.servera.core.project.CheckProblem
import build.servera.core.project.HeaderDraft
import build.servera.core.project.Webhook
import build.servera.core.project.WebhookDraft
import build.servera.core.project.WebhookEvents
import build.servera.core.project.Webhooks
import build.servera.core.project.addWebhook
import build.servera.core.project.checkWebhook
import build.servera.core.project.problems
import build.servera.core.project.saveWebhook
import build.servera.core.said
import build.servera.design.Button
import build.servera.design.CancelButton
import build.servera.design.CopyField
import build.servera.design.DialogFrame
import build.servera.design.Field
import build.servera.design.FormField
import build.servera.design.IconButton
import build.servera.design.Icons
import build.servera.design.Inks
import build.servera.design.Kind
import build.servera.design.LocalDismiss
import build.servera.design.LocalWide
import build.servera.design.MainButton
import build.servera.design.Medium
import build.servera.design.Regular
import build.servera.design.Scale
import build.servera.design.Segmented
import build.servera.design.Size
import build.servera.design.Step
import build.servera.design.Text
import build.servera.design.TroubleNote
import build.servera.design.WantsLine
import build.servera.design.WorkButton
import build.servera.design.asSentence
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import java.io.IOException
import java.util.UUID

private class Made(val secret: String, val arrived: Boolean)
/** What the test found. Without the other side's own words nothing was tried, and there is nothing to overrule. */
private class Trouble(val problem: CheckProblem, val answer: String)

private val aboutAddress = Regex("^url (destination )?", RegexOption.IGNORE_CASE)
private fun <T> Set<T>.toggled(it: T) = if (it in this) this - it else this + it

/**
 * Adding or changing a webhook: where it goes and what it gets, tried out on the way in as a channel of the
 * installation is; for a receiver of one's own, then its secret. `webhook`: the one to change; none adds one.
 * `others`: the project's others, which its name must tell it apart from.
 */
@Composable
fun WebhookDialog(project: ProjectModel, catalog: List<Webhooks.Event>, webhook: Webhook?, others: List<Webhook>, lock: (Boolean) -> Unit, saved: suspend (UUID) -> Unit) {
    val home = LocalHome.current
    val dismiss = LocalDismiss.current
    val wide = LocalWide.current
    var address by remember { mutableStateOf("") }
    var name by remember { mutableStateOf(webhook?.name.orEmpty()) }
    var which by remember { mutableStateOf(webhook?.let { WebhookEvents.of(it.events, catalog) } ?: WebhookEvents.Problems) }
    var events by remember { mutableStateOf((webhook?.events ?: catalog.problems).toSet()) }
    // Nothing: all of them, later ones too.
    var only by remember { mutableStateOf(webhook?.environmentIds?.ifEmpty { null }?.toSet<UUID>()) }
    var headers by remember { mutableStateOf(webhook?.headerNames.orEmpty().mapIndexed { i, it -> HeaderDraft(i, it, stored = true) }) }
    var next by remember { mutableIntStateOf(headers.size) }
    var trouble by remember { mutableStateOf<Trouble?>(null) }
    var made by remember { mutableStateOf<Made?>(null) }

    made?.let { return SecretFrame(it, dismiss) }

    val url = address.trim().ifEmpty { null }
    val receiver = url?.let(Webhook::receiver) ?: webhook?.format ?: "servera"
    val taken = others.map { it.title }
    // What it is called without a name of its own.
    val title = Webhook.title("", receiver, url ?: webhook?.url.orEmpty())
    // Its address names it: a second one of the same name has to be told apart.
    val twin = title in taken
    val changed = HeaderDraft.changed(headers, webhook?.headerNames.orEmpty())
    // Only what reaches somewhere is worth a test: a new name saves at once.
    val reaches = webhook == null || url != null || changed.isNotEmpty()
    // What the server says is wrong with the address, to be read under its field.
    val wrong = trouble?.problem?.summary?.let { said -> aboutAddress.find(said)?.let { "The URL " + said.substring(it.range.last + 1) } }
    fun addHeader() { headers = headers + HeaderDraft(next++) }

    /** Runs the test, then keeps the settings; ends as cancelled when a problem is shown, so that no button says it went well. */
    suspend fun run(test: Boolean) {
        fun stop(problem: CheckProblem, answer: String): Nothing { trouble = Trouble(problem, answer); throw CancellationException("A problem is shown") }
        trouble = null
        val typed = name.trim().take(80)
        var arrived = test
        try {
            if (test) {
                val result = project.client.checkWebhook(project.id, url, changed, webhook?.id)
                // An installation that cannot try it first keeps it as it is.
                if (result == null) arrived = false else if (result.error.isNotEmpty()) stop(result.problem ?: CheckProblem(result.error), result.error)
            }
            val draft = WebhookDraft(
                if (typed.isEmpty() && twin) Webhook.counted(title, taken) else typed, url,
                when (which) { WebhookEvents.All -> listOf("*"); WebhookEvents.Problems -> catalog.problems; WebhookEvents.Some -> catalog.map { it.type }.filter { it in events } },
                only.orEmpty(), changed, checked = test,
            )
            val id = if (webhook != null) { project.client.saveWebhook(webhook.id, draft); webhook.id } else {
                val answer = project.client.addWebhook(project.id, draft)
                val secret = answer.secret
                if (answer.webhook.format == "servera" && !secret.isNullOrEmpty()) {
                    lock(true)
                    made = Made(secret, arrived)
                    return saved(answer.webhook.id)
                }
                answer.webhook.id
            }
            saved(id)
            if (!arrived) return dismiss()
            // A moment to see that it arrived.
            home.scope.launch { delay(1100); dismiss() }
        } catch (e: IOException) { stop(CheckProblem(e.said), "") }
    }

    val own = receiver == "servera"
    val answered = trouble?.answer.orEmpty().isNotEmpty()
    DialogFrame(webhook?.let { "Edit ${it.title}" } ?: "Add Webhook", actions = listOfNotNull(
        if (wide && own) { { Button("Add Header", Kind.Ghost) { addHeader() } } } else null,
        { CancelButton() },
        if (answered) { { WorkButton(if (webhook == null) "Add Anyway" else "Save Anyway") { run(test = false) } } } else null,
        { WorkButton(if (webhook == null) "Test and Add" else if (reaches) "Test and Save" else "Save", Kind.Primary, done = if (reaches) "Delivered" else null) { run(test = reaches) } },
    )) {
        Column(verticalArrangement = Arrangement.spacedBy(20.dp)) {
            @Composable fun naming() = FormField("Name") { Field("Name", name, { name = it }, Webhook.counted(title, taken)) }
            if (webhook != null) naming()
            FormField("URL", if (webhook == null) null else "Leave it empty to keep this one.", wrong, if (webhook == null && url == null) "Paste the URL" else null) {
                Field(
                    "URL", address, { address = it; trouble = null }, webhook?.url ?: "https://example.com/alerts", wrong = wrong != null, focusesFirst = webhook == null, keyboard = KeyboardType.Uri,
                    trail = if (own) null else { { ReceiverMark(receiver, 16.dp, Modifier.padding(end = 8.dp)) } },
                )
            }
            if (webhook == null && twin) naming()
            FormField("What it gets", wants = if (which == WebhookEvents.Some && events.isEmpty()) "Choose an event" else null) {
                Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    Segmented("What it gets", which, listOf(WebhookEvents.Problems to "Problems", WebhookEvents.All to "Everything", WebhookEvents.Some to "Only Some")) {
                        // The ticks start from what was sent until now.
                        if (it == WebhookEvents.Some && which != WebhookEvents.Some) events = (if (which == WebhookEvents.All) catalog.map { e -> e.type } else catalog.problems).toSet()
                        which = it
                    }
                    if (which == WebhookEvents.Some) for ((group, items) in catalog.groupBy { it.group }) Column {
                        val types = items.map { it.type }.toSet()
                        val on = types.count { it in events }
                        Tick(group, if (on == items.size) ToggleableState.On else if (on > 0) ToggleableState.Indeterminate else ToggleableState.Off, strong = true) { events = if (on == items.size) events - types else events + types }
                        Ticks(items.map { it.type to it.label }, events, Modifier.padding(start = 28.dp)) { events = events.toggled(it) }
                    }
                }
            }
            val environments = project.environments.filter { it.preview == null || only?.contains(it.id) == true }
            if (environments.size > 1 || only != null) FormField("Environments", wants = if (only?.isEmpty() == true) "Choose an environment" else null) {
                Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    Segmented("Environments", only != null, listOf(false to "All", true to "Only Some")) { only = if (it) only.orEmpty() else null }
                    only?.let { chosen -> Ticks(environments.map { it.id to it.name }, chosen) { only = chosen.toggled(it) } }
                }
            }
            if (headers.isNotEmpty()) FormField("Headers") {
                Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    for (header in headers) key(header.key) { HeaderLine(header, { new -> headers = headers.map { if (it.key == new.key) new else it } }) { headers = headers.filter { it.key != header.key } } }
                }
            }
            // On a phone the foot is for the two buttons under the thumb.
            if (!wide && own) Button("Add Header", scale = Scale.Small) { addHeader() }
            trouble?.takeIf { wrong == null }?.let { TroubleNote(it.problem.summary.asSentence, it.problem.fix, it.answer.takeIf { said -> said != trouble?.problem?.summary }) }
        }
    }
}

/** The secret its requests are signed with, once. */
@Composable
private fun SecretFrame(made: Made, dismiss: () -> Unit) {
    // The second half of a double click answers nothing in the step that has just taken its place.
    var settled by remember { mutableStateOf(false) }
    LaunchedEffect(Unit) { delay(350); settled = true }
    DialogFrame(
        "Copy the Signing Secret", "${if (made.arrived) "The test arrived. " else ""}Each request’s X-Servera-Signature is made with this secret, which is not shown again.", closes = false,
        actions = listOf({ MainButton("Done", leaves = true, enabled = settled, onClick = dismiss) }),
    ) { CopyField(made.secret, secret = true, open = true) }
}

@Composable
private fun HeaderLine(header: HeaderDraft, change: (HeaderDraft) -> Unit, remove: () -> Unit) = WantsLine("Header ${header.key}", header.wants) {
    val name = header.name.ifEmpty { null }
    Row(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalAlignment = Alignment.CenterVertically) {
        Field("Header name", header.name, { change(header.copy(name = it)) }, "Name", mono = true, focusesFirst = !header.stored, enabled = !header.stored, modifier = Modifier.weight(1f).widthIn(max = 200.dp))
        Field("Value of ${name ?: "the header"}", header.value, { change(header.copy(value = it)) }, if (header.stored) "Leave empty to keep it" else "Value", mono = true, secure = true, modifier = Modifier.weight(1.4f))
        IconButton(Icons.X, "Remove ${name ?: "header"}", modifier = Modifier.offset(x = 8.dp), onClick = remove)
    }
}

/** Things that are chosen together: in two columns, on a phone in one. */
@Composable
private fun <T> Ticks(items: List<Pair<T, String>>, on: Set<T>, modifier: Modifier = Modifier, toggle: (T) -> Unit) = Column(modifier) {
    val columns = if (LocalWide.current) 2 else 1
    for (line in items.chunked(columns)) Row(horizontalArrangement = Arrangement.spacedBy(12.dp)) {
        for ((value, title) in line) Tick(title, ToggleableState(value in on), modifier = Modifier.weight(1f)) { toggle(value) }
        if (line.size < columns) Spacer(Modifier.weight(1f))
    }
}

@Composable
private fun Tick(title: String, state: ToggleableState, strong: Boolean = false, modifier: Modifier = Modifier, toggle: () -> Unit) = Row(
    modifier.fillMaxWidth().triStateToggleable(state, role = Role.Checkbox, onClick = toggle).heightIn(min = Size.Target), Arrangement.spacedBy(12.dp), Alignment.CenterVertically,
) {
    TakeMark(state)
    Text(title, Step.Body, if (strong) Medium else Regular, Inks.Fg, lines = 1)
}
