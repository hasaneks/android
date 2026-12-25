package build.servera.app.pages.project.settings

import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import build.servera.app.frame.WhileSeen
import build.servera.app.model.LocalHome
import build.servera.app.model.ProjectModel
import build.servera.app.pages.settings.TokenDialog
import build.servera.core.ProjectGroup
import build.servera.core.Tone
import build.servera.core.Unread
import build.servera.core.project.ProjectToken
import build.servera.core.project.of
import build.servera.design.ActionRow
import build.servera.design.Dialog
import build.servera.design.DialogSize
import build.servera.design.Icons
import build.servera.design.LocalWide
import build.servera.design.MenuItem
import build.servera.design.Pane
import build.servera.design.PaneRow
import build.servera.design.QuestionFrame
import build.servera.design.RowMenu
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.launch

/** Your tokens that reach this project and no other: for CI, scripts and agents. */
@Composable
fun ProjectTokens(project: ProjectModel) {
    val home = LocalHome.current
    var tokens by remember { mutableStateOf<List<ProjectToken>?>(null) }
    var failure by remember { mutableStateOf<String?>(null) }
    val fresh = remember { FreshRow() }
    var all by remember { mutableStateOf(false) }
    var creating by remember { mutableStateOf(false) }
    var locked by remember { mutableStateOf(false) }
    var revoking by remember { mutableStateOf<ProjectToken?>(null) }
    var stopping by remember { mutableStateOf<ProjectToken?>(null) }

    suspend fun load() {
        try {
            tokens = project.client.get<List<ProjectToken>>("/tokens").of(project.id)
            failure = null
        } catch (e: CancellationException) { throw e } catch (e: Exception) { if (tokens == null) failure = Unread.why(e) }
    }
    suspend fun revoke(token: ProjectToken) {
        project.client.delete("/tokens/${token.id}")
        tokens = tokens?.filter { it.id != token.id }
    }
    suspend fun asks(token: ProjectToken, first: Boolean) = project.client.send("PATCH", "/tokens/${token.id}", body = mapOf("asks" to first))
    fun act(work: suspend () -> Unit) { home.saving.launch { try { work() } catch (e: CancellationException) { throw e } catch (e: Exception) { home.toasts.fail(e) } } }

    // Read again whenever the app comes back to the front.
    WhileSeen(project.id) { load() }
    val list = tokens
    val group = Modifier.ledTo(ProjectGroup.Tokens)
    if (list == null) GroupWaits("Tokens", failure, group) { load() }
    else {
        val live = list.filter { it.state() != ProjectToken.State.Expired }
        val first = live.firstOnes(all)
        val shown = if (all) list else first
        val wide = LocalWide.current
        Pane("Tokens", group) {
            for (token in shown) key(token.id) {
                val state = token.state()
                PaneRow(token.name, note = token.note(), tone = if (state == ProjectToken.State.Soon) Tone.Warning else null, value = token.used(wide), modifier = Modifier.fresh(fresh, token.id), trail = {
                    RowMenu("More for ${token.name}") {
                        MenuFacts(token.facts())
                        if (state == ProjectToken.State.Expired) MenuItem("Remove") { act { revoke(token) } }
                        else {
                            // Not there where the installation does not know of it, nor for one that only reads.
                            if (token.asks != null && token.role != "viewer") {
                                if (token.asks == true) MenuItem("Stop Asking…") { stopping = token }
                                else MenuItem("Ask First") { act { try { asks(token, true) } finally { load() } } }
                            }
                            MenuItem("Revoke…", danger = true) { revoking = token }
                        }
                    }
                })
            }
            MoreRow(list.size - shown.size, if (first.size == live.size) "Expired" else "More") { all = true }
            ActionRow("Create Token", Icons.Plus) { creating = true }
        }
    }
    if (creating) Dialog({ creating = false; locked = false }, locked = locked) { TokenDialog(project, { locked = it }) { id -> home.scope.launch { load(); fresh.mark(id) } } }
    Dialog(revoking, { revoking = null }, DialogSize.Small) { token ->
        QuestionFrame("Revoke ${token.name}?", "Revoke", "Whatever uses it loses access at once.") { revoke(token); revoking = null }
    }
    Dialog(stopping, { stopping = null }, DialogSize.Small) { token ->
        QuestionFrame("Stop Asking for ${token.name}?", "Stop Asking", "It can then delete databases, write over data and open a database to the internet without your yes.", danger = false) {
            asks(token, false)
            load()
            stopping = null
        }
    }
}
