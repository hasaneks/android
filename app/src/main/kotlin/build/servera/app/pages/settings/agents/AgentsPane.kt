package build.servera.app.pages.settings.agents

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Row
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import build.servera.app.frame.WhileSeen
import build.servera.app.model.LocalHome
import build.servera.app.pages.project.settings.UnreadRow
import build.servera.app.pages.settings.AgentMark
import build.servera.app.pages.settings.FactsMenu
import build.servera.app.pages.settings.ListAction
import build.servera.app.pages.settings.NamedRow
import build.servera.app.pages.settings.PaneMenu
import build.servera.app.pages.settings.ReadsAgain
import build.servera.app.pages.settings.RowLead
import build.servera.app.pages.settings.TokenDialog
import build.servera.app.pages.settings.act
import build.servera.app.pages.settings.lit
import build.servera.app.pages.settings.origin
import build.servera.core.Tone
import build.servera.core.Unread
import build.servera.core.project.ProjectToken
import build.servera.core.settings.AccountKey
import build.servera.core.settings.AgentWords
import build.servera.core.settings.called
import build.servera.core.settings.isSignIn
import build.servera.design.Button
import build.servera.design.Clipboard
import build.servera.design.Dialog
import build.servera.design.DialogSize
import build.servera.design.Icon
import build.servera.design.Icons
import build.servera.design.LocalWide
import build.servera.design.MenuItem
import build.servera.design.Pane
import build.servera.design.PaneRow
import build.servera.design.QuestionFrame
import build.servera.design.Scale
import build.servera.design.SkeletonRows
import build.servera.design.WorkButton
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.delay
import java.util.UUID

private const val FIRST = 8
/** An agent that was handed the prompt is waited for this long. */
private const val WAITS = 20 * 60_000L
private const val PACE = 2500L

/**
 * Agents and Tokens: one list of everything that signs in as you without a browser (an agent is a token with a
 * name), and at its end the ways to one more.
 */
@Composable
fun AgentsPane() {
    val home = LocalHome.current
    val client = home.client
    val wide = LocalWide.current
    var tokens by remember { mutableStateOf<List<ProjectToken>?>(null) }
    var failure by remember { mutableStateOf<String?>(null) }
    // The tokens there were when the prompt was copied: the next sign-in is the agent that got it.
    var before by remember { mutableStateOf<Set<UUID>?>(null) }
    var all by remember { mutableStateOf(false) }
    var creating by remember { mutableStateOf(false) }
    var locked by remember { mutableStateOf(false) }
    var made by remember { mutableStateOf<UUID?>(null) }
    var ending by remember { mutableStateOf<AccountKey?>(null) }
    var stopping by remember { mutableStateOf<AccountKey?>(null) }
    val had = before
    val list = tokens
    val arrived = if (had == null) null else list?.firstOrNull { it.id !in had && it.isSignIn }

    suspend fun load() {
        try { tokens = client.get("/tokens"); failure = null }
        catch (e: CancellationException) { throw e } catch (e: Exception) { if (tokens == null) failure = Unread.why(e) }
    }
    WhileSeen(home) { load() }
    ReadsAgain { load() }
    LaunchedEffect(had, arrived?.id) {
        if (had == null || arrived != null) return@LaunchedEffect
        repeat((WAITS / PACE).toInt()) { delay(PACE); load() }
        before = null
    }
    suspend fun end(key: AccountKey) = try { for (token in key.tokens) client.delete("/tokens/${token.id}") } finally { load() }
    suspend fun asks(key: AccountKey, first: Boolean) = try { for (token in key.tokens) client.send("PATCH", "/tokens/${token.id}", body = mapOf("asks" to first)) } finally { load() }

    @Composable fun row(key: AccountKey) {
        val state = key.state()
        NamedRow(
            key.name, note = key.note(), tone = if (state == ProjectToken.State.Soon) Tone.Warning else null, value = key.used(wide),
            modifier = Modifier.lit(key.tokens.any { it.id == arrived?.id || it.id == made }),
            lead = { RowLead { if (key.agent != null) AgentMark(key.agent) else Icon(if (key.isSignIn) Icons.SquareTerminal else Icons.KeyRound, 20.dp) } },
        ) {
            FactsMenu("More for ${key.name}", key.facts { id -> home.model.projects?.firstOrNull { it.id == id }?.name }) {
                if (state == ProjectToken.State.Expired) return@FactsMenu MenuItem("Remove") { home.act { end(key) } }
                when (key.asks) {
                    true -> MenuItem("Stop Asking…") { stopping = key }
                    false -> MenuItem("Ask First") { home.act { asks(key, true) } }
                    null -> {}
                }
                MenuItem(if (key.isSignIn) "Sign Out…" else "Revoke…", danger = !key.isSignIn) { ending = key }
            }
        }
    }

    val why = failure
    if (list == null) { if (why != null) Pane { UnreadRow("Agents and tokens", why) { load() } } else SkeletonRows(3, marks = true) }
    else {
        val rows = remember(list) { AccountKey.all(list) }
        val live = rows.filter { it.state() != ProjectToken.State.Expired }
        val first = if (live.size <= FIRST + 1) live else live.take(FIRST)
        val shown = if (all) rows else first
        Pane {
            for (key in shown) key(key.id) { row(key) }
            val hidden = rows.size - shown.size
            if (hidden > 0) ListAction(if (first.size == live.size) "Show $hidden Expired" else "Show $hidden More", Icons.ChevronDown) { all = true }
            NewAgentRow(had != null && arrived == null, arrived?.called, copied = {
                home.act {
                    load()
                    // Without the list, one that was there all along would seem to have arrived.
                    before = tokens?.map { it.id }?.toSet()
                }
            }) { load() }
            ListAction("Create Token", Icons.Plus) { made = null; creating = true }
        }
    }

    if (creating) Dialog({ creating = false; locked = false }, locked = locked) { TokenDialog(null, { locked = it }) { id -> made = id; home.act { load() } } }
    Dialog(ending, { ending = null }, DialogSize.Small) { key ->
        QuestionFrame(
            if (key.isSignIn) "Sign Out ${key.name}?" else "Revoke ${key.name}?", if (key.isSignIn) "Sign Out" else "Revoke",
            if (key.isSignIn) "It loses access until it signs in again." else "Whatever uses it loses access at once.", danger = !key.isSignIn,
        ) { end(key); ending = null }
    }
    Dialog(stopping, { stopping = null }, DialogSize.Small) { key ->
        QuestionFrame("Stop Asking for ${key.name}?", "Stop Asking", "It can then delete databases, write over data and open a database to the internet without your yes.", danger = false) {
            asks(key, false)
            stopping = null
        }
    }
}

/**
 * A prompt that has any agent install the CLI, sign in and deploy. Then the row waits with whoever copied it,
 * and says when the agent has arrived.
 */
@Composable
private fun NewAgentRow(waiting: Boolean, arrived: String?, copied: () -> Unit, approved: suspend () -> Unit) {
    val origin = LocalHome.current.origin
    val context = LocalContext.current
    var byHand by remember { mutableStateOf(false) }
    var approving by remember { mutableStateOf(false) }
    PaneRow("New agent", note = if (arrived != null) "$arrived is signed in" else if (waiting) "Paste it into your agent" else null, lead = { RowLead { Icon(Icons.Bot, 20.dp) } }, trail = {
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalAlignment = Alignment.CenterVertically) {
            // Whoever has the prompt comes back with a code.
            if (waiting) Button("Enter Code", scale = Scale.Small) { approving = true }
            else WorkButton("Copy Prompt", scale = Scale.Small, done = "Copied") { Clipboard.copy(context, AgentWords.prompt(origin)); copied() }
            PaneMenu("More for a new agent") {
                MenuItem("Set Up by Hand…") { byHand = true }
                if (waiting) MenuItem("Copy Prompt") { Clipboard.copy(context, AgentWords.prompt(origin)) } else MenuItem("Enter Code…") { approving = true }
            }
        }
    })
    if (byHand) Dialog({ byHand = false }, DialogSize.Large) { ByHandDialog(origin) }
    if (approving) Dialog({ approving = false }, DialogSize.Small) { ApproveSignInDialog(approved) }
}
