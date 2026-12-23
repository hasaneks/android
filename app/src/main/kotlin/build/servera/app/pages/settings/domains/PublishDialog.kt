package build.servera.app.pages.settings.domains

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.SpanStyle
import androidx.compose.ui.text.style.TextDecoration
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import build.servera.app.model.LocalHome
import build.servera.app.pages.settings.act
import build.servera.app.pages.settings.rememberOpener
import build.servera.core.attempt
import build.servera.core.said
import build.servera.core.settings.Publishing
import build.servera.core.settings.publish
import build.servera.core.settings.saveCloudflare
import build.servera.design.CancelButton
import build.servera.design.DialogButton
import build.servera.design.DialogFrame
import build.servera.design.Field
import build.servera.design.FormField
import build.servera.design.Inks
import build.servera.design.Kind
import build.servera.design.LocalDismiss
import build.servera.design.MainButton
import build.servera.design.PickerButton
import build.servera.design.RedLine
import build.servera.design.Spinner
import build.servera.design.Step
import build.servera.design.Text
import build.servera.design.WorkButton
import build.servera.design.asSentence
import build.servera.design.breaking
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.delay

/**
 * Publishing, walked through: Cloudflare's token, the domain with what opens under it, and the wait until it
 * answers. It can be closed there: the server goes on by itself.
 */
@Composable
fun PublishDialog(from: Publishing, changed: suspend () -> Unit) {
    val home = LocalHome.current
    var state by remember { mutableStateOf(from) }
    var step by remember { mutableStateOf(from.step) }
    val latest by rememberUpdatedState(changed)
    fun take(now: Publishing) { state = now; step = now.step }
    LaunchedEffect(step) {
        if (step != Publishing.Step.Progress) return@LaunchedEffect
        while (!state.open) { delay(2000); attempt { home.client.get<Publishing>("/settings/publish") }?.let { state = it } }
        latest()
    }
    when (step) {
        Publishing.Step.Token -> TokenStep(state, if (state.step == Publishing.Step.Domain) { { step = Publishing.Step.Domain } } else null) { now -> take(now); home.act { changed() } }
        Publishing.Step.Domain -> DomainStep(state, { step = Publishing.Step.Token }) { published -> take(published); home.session.load(); changed() }
        Publishing.Step.Progress -> OpeningStep(state)
    }
}

/** `back`: the way back to the domains, from a token that works. */
@Composable
private fun TokenStep(state: Publishing, back: (() -> Unit)?, took: (Publishing) -> Unit) {
    val client = LocalHome.current.client
    var token by remember { mutableStateOf("") }
    var failure by remember { mutableStateOf<String?>(null) }
    val empty = token.isBlank()
    val wrong = failure ?: if (empty) state.tokenProblem?.asSentence else null
    DialogFrame("Publish", "Your apps open to everyone. Visitors come through your own Cloudflare account: a free one is enough, without a domain, and nothing has to be opened on your router.", actions = listOf(
        { if (back != null) DialogButton("Back", onClick = back) else CancelButton() },
        {
            WorkButton("Continue", Kind.Primary) {
                failure = null
                val now = try { client.saveCloudflare(token); client.get<Publishing>("/settings/publish") } catch (e: CancellationException) { throw e } catch (e: Exception) { failure = e.said; return@WorkButton }
                took(now)
            }
        },
    )) {
        Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
            FormField("API token", hint = "[Create one in Cloudflare](${Publishing.newToken}): what it needs is chosen there.", wants = if (empty) "Paste the token" else null) {
                Field("API token", token, { token = it; failure = null }, secure = true, wrong = wrong != null, focusesFirst = true)
            }
            // Under the hint, which stays: it is where another token comes from.
            RedLine(wrong)
        }
    }
}

@Composable
private fun DomainStep(state: Publishing, replace: () -> Unit, published: suspend (Publishing) -> Unit) {
    val client = LocalHome.current.client
    var chosen by remember { mutableStateOf(state.usable.firstOrNull()) }
    var failure by remember { mutableStateOf<String?>(null) }
    val at = chosen
    DialogFrame("Publish", actions = listOf(
        { DialogButton("Replace Token…", Kind.Ghost, onClick = replace) },
        { CancelButton() },
        {
            WorkButton("Publish", Kind.Primary, enabled = at != null) {
                failure = null
                val now = try { client.publish(at ?: return@WorkButton) } catch (e: CancellationException) { throw e } catch (e: Exception) { failure = e.said; return@WorkButton }
                published(now)
            }
        },
    )) {
        Column(verticalArrangement = Arrangement.spacedBy(20.dp)) {
            if (state.usable.size > 1 || state.unusable.isNotEmpty()) Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                if (at != null && state.usable.size > 1) FormField("Address") { PickerButton("Address", at, state.usable.map { it to it.title }, asField = true) { chosen = it; failure = null } }
                for (zone in state.unusable) Text("${zone.name}: ${zone.problem.orEmpty()}", if (at == null) Step.Body else Step.Caption, ink = Inks.FgMuted)
            }
            if (at != null) Column(verticalArrangement = Arrangement.spacedBy(14.dp)) {
                PublishedLines(state.lines(at.name))
                Text("Everyone can open these. The dashboard asks for a sign-in.", Step.Caption, ink = Inks.FgMuted)
            }
            RedLine(failure)
        }
    }
}

@Composable
private fun OpeningStep(state: Publishing) {
    val dismiss = LocalDismiss.current
    DialogFrame(if (state.open) "Published" else "Opening…", isDone = state.open, actions = listOf({
        if (state.open) MainButton("Done", leaves = true) { dismiss() } else DialogButton("Close", leaves = true) { dismiss() }
    })) {
        Column(verticalArrangement = Arrangement.spacedBy(20.dp)) {
            PublishedLines(state.lines(), links = state.open)
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                if (!state.open) Box(Modifier.padding(top = 2.dp)) { Spinner(14.dp) }
                Text(if (state.open) "Open to everyone" else state.problem?.asSentence ?: "Cloudflare takes up to a few minutes for a new name.", Step.Body, ink = Inks.FgMuted)
            }
        }
    }
}

/** Whose address each is, and the address. */
@Composable
private fun PublishedLines(lines: List<Publishing.Line>, links: Boolean = false) = Column(Modifier.fillMaxWidth(), Arrangement.spacedBy(8.dp)) {
    val open = rememberOpener()
    for (line in lines) Row(horizontalArrangement = Arrangement.spacedBy(16.dp)) {
        Text(line.name, Step.Body, ink = Inks.FgMuted, lines = 1, overflow = TextOverflow.MiddleEllipsis, modifier = Modifier.weight(0.32f))
        Row(Modifier.weight(0.68f), Arrangement.spacedBy(12.dp)) {
            val url = line.url?.takeIf { links }
            val address = AnnotatedString(line.address.breaking, if (url == null) SpanStyle() else SpanStyle(textDecoration = TextDecoration.Underline))
            Text(address, Step.Body, ink = Inks.Fg, modifier = Modifier.weight(1f, fill = false).then(if (url == null) Modifier else Modifier.clickable(onClickLabel = "Opens it") { open(url) }))
            if (line.teamOnly) Text("Team only", Step.Body, ink = Inks.FgMuted)
        }
    }
}
