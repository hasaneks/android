package build.servera.app.pages.add

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.text.selection.SelectionContainer
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.text.LinkAnnotation
import androidx.compose.ui.text.SpanStyle
import androidx.compose.ui.text.TextLinkStyles
import androidx.compose.ui.text.buildAnnotatedString
import androidx.compose.ui.text.style.TextDecoration
import androidx.compose.ui.text.withLink
import androidx.compose.ui.text.withStyle
import androidx.compose.ui.unit.dp
import build.servera.app.model.LocalHome
import build.servera.core.APIError
import build.servera.core.SettingsPane
import build.servera.core.Tone
import build.servera.core.add.MoveEnvironment
import build.servera.core.add.MoveSource
import build.servera.core.add.SwitchPlan
import build.servera.core.attempt
import build.servera.core.words
import build.servera.design.CancelButton
import build.servera.design.CopyButton
import build.servera.design.DialogFrame
import build.servera.design.Dot
import build.servera.design.Inks
import build.servera.design.Kind
import build.servera.design.LocalDismiss
import build.servera.design.LocalWide
import build.servera.design.Medium
import build.servera.design.PageError
import build.servera.design.Pane
import build.servera.design.Scale
import build.servera.design.SkeletonRows
import build.servera.design.Step
import build.servera.design.Switch
import build.servera.design.Text
import build.servera.design.WorkButton
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.delay
import kotlinx.serialization.Serializable

@Serializable private data class Cloudflare(val connected: Boolean)

/**
 * The switch of one environment before it happens (ADR 0025): what will be done, in order, with every record it
 * changes. It runs on the server; the panel follows it. `environment` is its name, when the move has other
 * environments, each with a switch of its own. One from Dokploy then waits for a command, which takes the place of the
 * steps here.
 */
@Composable
fun SwitchDialog(follow: MoveFollow, environment: String?, env: MoveEnvironment) {
    var waits by remember { mutableStateOf(false) }
    if (waits) SwitchCommandDialog(follow, env.environmentId) else SwitchReview(follow, environment, env) { waits = true }
}

/** `waits`: it runs, and waits for the command of the copy. */
@Composable
private fun SwitchReview(follow: MoveFollow, environment: String?, env: MoveEnvironment, waits: () -> Unit) {
    val route = LocalHome.current.route
    val dismiss = LocalDismiss.current
    val wide = LocalWide.current
    var plan by remember { mutableStateOf<SwitchPlan?>(null) }
    var failure by remember { mutableStateOf<String?>(null) }
    // What went wrong when it was pressed.
    var refused by remember { mutableStateOf<String?>(null) }
    var chosen by remember { mutableStateOf<Boolean?>(null) }
    // Off leaves out the last copy from Dokploy, where all of it is here already.
    var copy by remember { mutableStateOf(true) }
    var token by remember { mutableStateOf("") }
    // Null until it is known, and where nobody needs to know.
    var cloudflare by remember { mutableStateOf<Boolean?>(null) }

    suspend fun read() {
        try { plan = follow.plan(); failure = null } catch (e: CancellationException) { throw e } catch (e: Exception) { if (plan == null) failure = e.words }
    }
    LaunchedEffect(follow) { read() }
    val blocked = plan?.blocker != null
    // What stands in the way ends by itself, also what came up only when it was pressed.
    LaunchedEffect(blocked) {
        if (blocked) refused = null
        while (plan?.blocker != null) { delay(3000); read() }
    }
    val notes = plan?.domains.orEmpty().any { it.note != null }
    LaunchedEffect(notes) { if (notes && cloudflare == null) cloudflare = attempt { follow.project.client.get<Cloudflare>("/settings/cloudflare") }?.connected }

    val known = plan
    // Without a domain there is nobody to lead here: it brings the data once more.
    val leads = known?.domains?.isEmpty() != true
    val pause = known != null && known.apps.isNotEmpty() && (chosen ?: known.pausesAtFirst(copy))
    val from = known?.from ?: MoveSource.Railway
    val needsToken = known != null && known.needsToken(pause, owes = !env.cutover?.stopped.isNullOrEmpty())
    val steps = remember(known, pause, copy) { known?.steps(pause, env.lastCopyTook(from), copy).orEmpty() }
    val choices = buildMap<SwitchPlan.Kind, (Boolean) -> Unit> {
        put(SwitchPlan.Kind.Pause) { chosen = it }
        if (from == MoveSource.Dokploy && known?.copied == true) put(SwitchPlan.Kind.Copy) {
            copy = it
            // Without a copy a pause saves nothing, so it goes off too; it can still be turned on.
            if (chosen == true) chosen = null
        }
    }
    val ready = known != null && known.blocker == null

    DialogFrame(if (leads) "Switch${environment?.let { " $it" }.orEmpty()} to Servera" else "Copy${environment?.let { " $it’s" } ?: " the"} Data a Last Time", actions = listOf({ CancelButton() }, {
        WorkButton(if (leads) "Switch" else if (pause) "Pause and Copy" else "Copy", Kind.Primary, if (wide) Scale.Regular else Scale.Tall, fill = !wide, enabled = ready && (!needsToken || token.isNotBlank())) {
            if (known == null) return@WorkButton
            refused = null
            try {
                follow.begin(known, pause, token.said, copy)
                if (steps.any { it.id == SwitchPlan.Kind.Command }) waits() else dismiss()
            } catch (e: CancellationException) { throw e } catch (e: Exception) {
                refused = e.words
                // The records are others by now: they are read again.
                if ((e as? APIError)?.status == 409) read()
            }
        }
    })) {
        val problem = failure
        if (known?.blocker != null) Row(horizontalArrangement = Arrangement.spacedBy(10.dp), verticalAlignment = Alignment.CenterVertically) {
            // For Dokploy it can also be something that only a person ends.
            if (from == MoveSource.Railway) Dot(Tone.Warning, busy = true)
            Text(known.blocker.orEmpty(), Step.Body, ink = Inks.FgMuted)
        }
        else if (known != null) {
            if (needsToken) Column(Modifier.padding(bottom = 24.dp)) { MoveTokenField(token, from.tokenNote, from = from) { token = it } }
            Pane {
                steps.forEachIndexed { i, step ->
                    val on = when (step.id) { SwitchPlan.Kind.Pause -> pause; SwitchPlan.Kind.Copy -> copy; else -> true }
                    PlannedStep(i + 1, step, on, choices[step.id], cloudflare) { dismiss(); route.openSettings(SettingsPane.Domains) }
                }
            }
            refused?.let { Text(it, Step.Body, ink = Inks.Danger, modifier = Modifier.padding(top = 16.dp)) }
            if (steps.isNotEmpty()) Text("If it fails, ${from.title} goes on as before", Step.Caption, ink = Inks.FgMuted, modifier = Modifier.padding(top = 16.dp))
        } else if (problem != null) PageError(problem) { failure = null; read() }
        else SkeletonRows(4)
    }
}

@Composable
private fun PlannedStep(n: Int, step: SwitchPlan.Step, on: Boolean, choose: ((Boolean) -> Unit)?, cloudflare: Boolean?, connect: () -> Unit) {
    val faint = Modifier.alpha(if (on) 1f else 0.5f)
    Column(Modifier.fillMaxWidth().padding(horizontal = 20.dp, vertical = 14.dp), Arrangement.spacedBy(10.dp)) {
        Row(horizontalArrangement = Arrangement.spacedBy(16.dp), verticalAlignment = Alignment.CenterVertically) {
            Row(Modifier.weight(1f), Arrangement.spacedBy(16.dp)) {
                Text("$n", Step.Body, ink = Inks.FgSubtle, tabular = true, modifier = faint.width(10.dp))
                Column(verticalArrangement = Arrangement.spacedBy(2.dp)) {
                    Text(step.title, Step.Body, Medium, Inks.Fg, faint)
                    step.note?.let { Text(it, Step.Caption, ink = Inks.FgMuted) }
                }
            }
            if (choose != null) Switch(on, step.title, onChange = choose)
        }
        if (step.domains.isNotEmpty()) Column(Modifier.padding(start = 26.dp), Arrangement.spacedBy(12.dp)) {
            for (d in step.domains) Column(verticalArrangement = Arrangement.spacedBy(2.dp)) {
                Text(d.hostname, Step.Body, ink = Inks.Fg)
                if (d.mode == "cloudflare") Changes(d) else Records(d)
            }
            if (step.id == SwitchPlan.Kind.Hand) CouldBeOurs(step, cloudflare, connect)
        }
    }
}

/** What changes in Cloudflare: the record there now, and the one that takes its place. */
@Composable
private fun Changes(d: SwitchPlan.Domain) {
    for (c in d.plan?.changes.orEmpty().filter { it.action != "keep" }) {
        // A record is not broken between its type and its value.
        val before = c.before?.let { "${it.type}\u00A0${it.content}" }
        val after = c.after?.let { "${it.type}\u00A0${it.content}" }
        Text(listOfNotNull(before, after).joinToString(" → ") + if (after == null) " removed" else if (before == null) " added" else "", Step.Caption, ink = Inks.FgMuted)
    }
}

/** What to enter where the domain's DNS is. */
@Composable
private fun Records(d: SwitchPlan.Domain) {
    val (muted, strong) = Inks.FgMuted.color to Inks.Fg.color
    for (r in d.records.orEmpty()) Row(horizontalArrangement = Arrangement.spacedBy(4.dp), verticalAlignment = Alignment.CenterVertically) {
        SelectionContainer(Modifier.weight(1f, fill = false)) {
            Text(buildAnnotatedString { withStyle(SpanStyle(muted)) { append("${r.type}  ${r.name} → ") }; withStyle(SpanStyle(strong)) { append(r.value) } }, Step.Caption)
        }
        if (' ' !in r.value) CopyButton(r.value)
    }
}

/** Domains whose DNS is on Cloudflare could be changed by Servera, if it were connected. */
@Composable
private fun CouldBeOurs(step: SwitchPlan.Step, cloudflare: Boolean?, connect: () -> Unit) {
    val notes = step.domains.mapNotNull { it.note }.distinct()
    if (notes.isNotEmpty() && cloudflare == false) {
        val style = TextLinkStyles(SpanStyle(Inks.Fg.color, textDecoration = TextDecoration.Underline))
        Text(buildAnnotatedString { withLink(LinkAnnotation.Clickable("domains", style) { connect() }) { append("Connect Cloudflare") }; append(" and Servera changes the records that are there") }, Step.Caption, ink = Inks.FgMuted)
    } else for (it in notes) Text(it, Step.Caption, ink = Inks.Warning)
}
