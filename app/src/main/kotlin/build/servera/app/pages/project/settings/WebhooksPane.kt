package build.servera.app.pages.project.settings

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.widthIn
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import build.servera.app.frame.WhileSeen
import build.servera.app.model.LocalHome
import build.servera.app.model.ProjectModel
import build.servera.core.Format
import build.servera.core.ProjectGroup
import build.servera.core.Unread
import build.servera.core.project.Webhook
import build.servera.core.project.Webhooks
import build.servera.core.project.label
import build.servera.core.project.plainError
import build.servera.design.ActionRow
import build.servera.design.Dialog
import build.servera.design.DialogFrame
import build.servera.design.DialogSize
import build.servera.design.DrawnCheck
import build.servera.design.EmptyRow
import build.servera.design.Hairline
import build.servera.design.Icon
import build.servera.design.Icons
import build.servera.design.Inks
import build.servera.design.MarkImage
import build.servera.design.Medium
import build.servera.design.MenuItem
import build.servera.design.NameLine
import build.servera.design.Pane
import build.servera.design.QuestionFrame
import build.servera.design.RowMenu
import build.servera.design.Scale
import build.servera.design.Size
import build.servera.design.Spinner
import build.servera.design.Step
import build.servera.design.Text
import build.servera.design.WorkButton
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch

/** Where the project's events are sent: Slack, Discord, or an address of one's own. */
@Composable
fun WebhooksPane(project: ProjectModel) {
    val home = LocalHome.current
    var list by remember { mutableStateOf<Webhooks?>(null) }
    var failure by remember { mutableStateOf<String?>(null) }
    val fresh = remember { FreshRow() }
    var adding by remember { mutableStateOf(false) }
    var editing by remember { mutableStateOf<Webhook?>(null) }
    var looking by remember { mutableStateOf<Webhook?>(null) }
    var deleting by remember { mutableStateOf<Webhook?>(null) }
    // Its secret shows, which is told only once.
    var locked by remember { mutableStateOf(false) }

    suspend fun load() {
        try {
            list = project.client.get<Webhooks>("/projects/${project.id}/webhooks")
            failure = null
        } catch (e: CancellationException) { throw e } catch (e: Exception) { if (list == null) failure = Unread.why(e) }
    }

    WhileSeen(project.id) { while (true) { load(); delay(30_000) } }
    val group = Modifier.ledTo(ProjectGroup.Webhooks)
    val known = list
    if (known == null) return GroupWaits("Webhooks", failure, group) { load() }
    val admin = home.session.administers(project)
    Pane("Webhooks", group) {
        for (webhook in known.webhooks) key(webhook.id) {
            WebhookRow(project, webhook, webhook.gets(known.catalog, project.environments), admin, Modifier.fresh(fresh, webhook.id), { load() }, { looking = webhook }, { editing = webhook }, { deleting = webhook })
        }
        if (admin) ActionRow("Add Webhook", Icons.Plus) { adding = true } else if (known.webhooks.isEmpty()) EmptyRow("No webhooks")
    }
    if (adding) Dialog({ adding = false; locked = false }, locked = locked) { WebhookDialog(project, known.catalog, null, known.webhooks, { locked = it }) { load(); fresh.mark(it) } }
    Dialog(editing, { editing = null }) { webhook -> WebhookDialog(project, known.catalog, webhook, known.webhooks.filter { it.id != webhook.id }, {}) { load(); fresh.mark(it) } }
    Dialog(looking, { looking = null }, DialogSize.Large) { DeliveriesDialog(project, it, known.catalog) }
    Dialog(deleting, { deleting = null }, DialogSize.Small) { webhook ->
        QuestionFrame("Delete ${webhook.title}?", "Delete", "Nothing is sent there any more.") {
            project.client.delete("/webhooks/${webhook.id}")
            load()
            deleting = null
        }
    }
}

/** Where messages go to, by its own logo in its own colours; what has no logo has a mark. */
@Composable
fun ReceiverMark(format: String, size: Dp = 20.dp, modifier: Modifier = Modifier) =
    if (format == "slack" || format == "discord") MarkImage("brand-$format", size, modifier = modifier) else Icon(Icons.Webhook, size, Inks.Fg, modifier)

/** Who receives it, and words only when it is paused or could not be reached. `gets`: where that is not the usual. */
@Composable
private fun WebhookRow(project: ProjectModel, webhook: Webhook, gets: String, admin: Boolean, modifier: Modifier, reload: suspend () -> Unit, look: () -> Unit, edit: () -> Unit, delete: () -> Unit) {
    val home = LocalHome.current
    var testing by remember { mutableStateOf(false) }
    var delivered by remember { mutableStateOf(false) }
    // The last test did not arrive: that is said of a paused one too.
    var missed by remember { mutableStateOf(false) }
    // What was just asked for, until the list has it.
    var wanted by remember { mutableStateOf<Boolean?>(null) }
    val enabled = wanted ?: webhook.enabled

    suspend fun test() {
        if (testing) return
        testing = true
        try {
            val delivery: Webhook.Delivery = project.client.act("POST", "/webhooks/${webhook.id}/test")
            // The list knows by then why it failed, and the row says it.
            reload()
            missed = delivery.error.isNotEmpty()
            delivered = !missed
            testing = false
            delay(2400)
            delivered = false
        } catch (e: CancellationException) { throw e } catch (e: Exception) { home.toasts.fail(e) } finally { testing = false }
    }
    suspend fun pause() {
        if (wanted != null) return
        val next = !webhook.enabled
        wanted = next
        try {
            project.client.send("PATCH", "/webhooks/${webhook.id}", body = mapOf("enabled" to next))
            reload()
        } catch (e: CancellationException) { throw e } catch (e: Exception) { home.toasts.fail(e) } finally { wanted = null }
    }

    Row(modifier.fillMaxWidth().heightIn(min = Size.Row).padding(horizontal = 20.dp, vertical = 10.dp), Arrangement.spacedBy(16.dp), Alignment.CenterVertically) {
        ReceiverMark(webhook.format, modifier = Modifier.alpha(if (enabled) 1f else 0.5f))
        Column(Modifier.weight(1f).semantics(mergeDescendants = true) { }, Arrangement.spacedBy(2.dp)) {
            NameLine(webhook.title) {
                if (testing) Text("Sending…", Step.Body, ink = Inks.FgMuted)
                else if (delivered) Row(horizontalArrangement = Arrangement.spacedBy(6.dp), verticalAlignment = Alignment.CenterVertically) { DrawnCheck(14.dp, Inks.Success); Text("Delivered", Step.Body, ink = Inks.Success) }
                else Text(if (enabled) gets else "Paused", Step.Body, ink = Inks.FgMuted, tabular = true)
            }
            if ((enabled || missed) && webhook.lastError.isNotEmpty()) Text(webhook.lastProblem?.line ?: plainError(webhook.lastError), Step.Caption, ink = Inks.Danger)
        }
        RowMenu("More for ${webhook.title}") {
            MenuFacts(listOf(webhook.url, webhook.lastDeliveryAt?.let { "Last sent ${Format.ago(it)}" } ?: "Nothing sent yet"))
            if (home.session.deploys(project)) MenuItem("Send a Test", enabled = !testing) { home.saving.launch { test() } }
            MenuItem("Deliveries", onClick = look)
            if (admin) {
                MenuItem("Edit…", onClick = edit)
                MenuItem(if (enabled) "Pause" else "Resume") { home.saving.launch { pause() } }
                Hairline(Modifier.padding(vertical = 4.dp))
                MenuItem("Delete…", danger = true, onClick = delete)
            }
        }
    }
}

/** What a webhook was last sent and what came back: looked at when something did not arrive. */
@Composable
private fun DeliveriesDialog(project: ProjectModel, webhook: Webhook, catalog: List<Webhooks.Event>) {
    var deliveries by remember { mutableStateOf<List<Webhook.Delivery>?>(null) }
    var failure by remember { mutableStateOf<String?>(null) }
    var all by remember { mutableStateOf(false) }
    suspend fun load() {
        try {
            deliveries = project.client.get<List<Webhook.Delivery>>("/webhooks/${webhook.id}/deliveries")
            failure = null
        } catch (e: CancellationException) { throw e } catch (e: Exception) { if (deliveries == null) failure = Unread.why(e) }
    }
    WhileSeen(webhook.id) { while (true) { load(); delay(5000) } }
    DialogFrame("Sent to ${webhook.title}") {
        val list = deliveries
        val failed = failure
        when {
            !list.isNullOrEmpty() -> Column(Modifier.offset(y = (-8).dp)) {
                val shown = list.firstOnes(all)
                shown.forEachIndexed { i, delivery ->
                    if (i > 0) Hairline()
                    key(delivery.id) { DeliveryLine(delivery, catalog) }
                }
                if (shown.size < list.size) { Hairline(); ActionRow("Show ${list.size - shown.size} More", Icons.ChevronDown) { all = true } }
            }
            failed != null -> Row(horizontalArrangement = Arrangement.spacedBy(16.dp), verticalAlignment = Alignment.CenterVertically) {
                Text(failed, Step.Body, ink = Inks.Danger, modifier = Modifier.weight(1f))
                WorkButton("Try Again", scale = Scale.Small) { load() }
            }
            list != null -> Text("Nothing was sent yet", Step.Body, ink = Inks.FgMuted)
            else -> Box(Modifier.fillMaxWidth().padding(vertical = 24.dp), Alignment.Center) { Spinner() }
        }
    }
}

@Composable
private fun DeliveryLine(delivery: Webhook.Delivery, catalog: List<Webhooks.Event>) = Column(Modifier.fillMaxWidth().padding(vertical = 10.dp).semantics(mergeDescendants = true) { }, Arrangement.spacedBy(2.dp)) {
    Row(horizontalArrangement = Arrangement.spacedBy(16.dp)) {
        Text(catalog.label(delivery.event), Step.Body, Medium, Inks.Fg, Modifier.weight(1f).alignByBaseline(), lines = 1)
        if (delivery.error.isEmpty()) Text("${delivery.statusCode} · ${Format.latency(delivery.durationMs.toDouble())}", Step.Body, ink = Inks.FgMuted, tabular = true, lines = 1, modifier = Modifier.alignByBaseline())
        Text(Format.ago(delivery.createdAt), Step.Body, ink = Inks.FgMuted, tabular = true, lines = 1, align = TextAlign.End, modifier = Modifier.widthIn(min = 84.dp).alignByBaseline())
    }
    val tries = delivery.attempts ?: 1
    if (delivery.error.isNotEmpty()) Text(plainError(delivery.error) + if (tries > 1) " (tried $tries times)" else "", Step.Caption, ink = Inks.Danger)
}
