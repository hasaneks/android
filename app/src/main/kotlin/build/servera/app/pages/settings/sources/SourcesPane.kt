package build.servera.app.pages.settings.sources

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import build.servera.app.frame.WhileSeen
import build.servera.app.model.LocalHome
import build.servera.app.pages.settings.BrandLogo
import build.servera.app.pages.settings.ReadsAgain
import build.servera.app.pages.settings.UnknownPerson
import build.servera.app.pages.settings.lit
import build.servera.app.pages.settings.rememberOpener
import build.servera.core.Format
import build.servera.core.Tone
import build.servera.core.Unread
import build.servera.core.said
import build.servera.core.service.listed
import build.servera.core.settings.CodeSource
import build.servera.core.settings.GitConnection
import build.servera.core.settings.GitHubStatus
import build.servera.core.settings.Registries
import build.servera.core.settings.Registry
import build.servera.core.settings.RegistryDraft
import build.servera.design.ActionRow
import build.servera.design.Button
import build.servera.design.CancelButton
import build.servera.design.Dialog
import build.servera.design.DialogFrame
import build.servera.design.DialogSize
import build.servera.design.EmptyRow
import build.servera.design.Icons
import build.servera.design.Kind
import build.servera.design.LocalDismiss
import build.servera.design.LocalWide
import build.servera.design.MenuItem
import build.servera.design.MenuSection
import build.servera.design.NameLine
import build.servera.design.Pane
import build.servera.design.PaneRow
import build.servera.design.PickList
import build.servera.design.QuestionFrame
import build.servera.design.RedLine
import build.servera.design.RowMenu
import build.servera.design.Scale
import build.servera.design.Size
import build.servera.design.SkeletonRows
import build.servera.design.Step
import build.servera.design.Text
import build.servera.design.TickLine
import build.servera.design.WorkButton
import build.servera.design.breaking
import build.servera.design.ink
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.serialization.Serializable
import java.util.UUID

private const val FIRST = 12
private const val PACE = 60_000L

private enum class Part(val title: String, val logo: String) { GitHub("GitHub", "github"), Servers("Git servers", "git"), Registries("Container registries", "registry") }

private sealed interface Ask {
    data object Add : Ask
    data object Disconnect : Ask
    data class Change(val it: Registry) : Ask
    data class Renew(val it: GitConnection) : Ask
    data class Share(val it: CodeSource) : Ask
    data class Remove(val it: CodeSource) : Ask
}

@Serializable private data class Link(val url: String)

/**
 * The accounts that code and images come from, in one list: GitHub (ADR 0042), other Git servers (ADR 0044)
 * and container registries (ADR 0050). GitHub and the Git servers are the installation's, for its
 * administrators; the registries belong to the workspace in view.
 */
@Composable
fun SourcesPane() {
    val home = LocalHome.current
    val session = home.session
    val client = home.client
    val open = rememberOpener()
    var github by remember { mutableStateOf<GitHubStatus?>(null) }
    var servers by remember { mutableStateOf<List<GitConnection>?>(null) }
    var registries by remember { mutableStateOf<List<Registry>?>(null) }
    var failures by remember { mutableStateOf(emptyMap<Part, String>()) }
    var asked by remember { mutableStateOf(false) }
    var asking by remember { mutableStateOf<Ask?>(null) }
    var all by remember { mutableStateOf(false) }
    var fresh by remember { mutableStateOf<String?>(null) }
    // GitHub's accounts from before the browser was opened there: the one that is new lights up.
    var known by remember { mutableStateOf<Set<Long>?>(null) }
    val workspace = session.workspace
    val seesImages = workspace != null && session.role != "viewer"

    fun lightUp(id: String) { all = true; fresh = id }
    /** What was read before stays, without a word about an answer that did not come. */
    suspend fun read(part: Part, has: () -> Boolean, work: suspend () -> Unit) {
        try { work(); failures = failures - part } catch (e: CancellationException) { throw e } catch (e: Exception) { if (!has()) failures = failures + (part to Unread.why(e)) }
    }
    suspend fun load() {
        // Who is here is not known yet.
        if (!session.isAdmin && !seesImages) return
        coroutineScope {
            if (session.isAdmin) {
                launch { read(Part.GitHub, { github != null }) { github = client.get("/github") } }
                launch { read(Part.Servers, { servers != null }) { servers = client.get("/git/connections") } }
            }
            if (seesImages) launch { read(Part.Registries, { registries != null }) { registries = client.get<Registries>("/workspaces/${workspace.id}/registries").registries } }
        }
        asked = true
        val before = known ?: return
        github?.installations?.firstOrNull { it.id !in before }?.let { known = null; lightUp("github-${it.id}") }
    }
    // Back from GitHub in the browser, it reads at once.
    WhileSeen(workspace?.id to session.isAdmin) { while (true) { load(); delay(PACE) } }
    ReadsAgain { load() }

    /** Leaves for GitHub, to choose an account and its repositories for the app there is. */
    suspend fun install() {
        val link: Link = client.act("POST", "/github/install")
        known = github?.installations.orEmpty().map { it.id }.toSet()
        asking = null
        open(link.url)
    }
    suspend fun approve(account: String) { client.send("POST", "/github/approve", body = mapOf("account" to account)); load() }

    val list = remember(github, servers, registries) { CodeSource.all(github, servers.orEmpty(), registries.orEmpty()) }
    if (!asked) return if (session.user == null) UnknownPerson() else SkeletonRows(3, marks = true)
    val shown = if (all || list.size <= FIRST + 2) list else list.take(FIRST)
    val shares = github?.workspaces.orEmpty().size > 1
    Pane {
        for (source in shown) key(source.id) {
            SourceRow(source, github?.app, session.isWorkspaceAdmin, shares, Modifier.lit(fresh == source.id), ::install, ::approve, { open(it) }) { asking = it }
        }
        for (part in Part.entries) failures[part]?.let { why ->
            PaneRow(part.title, note = why, tone = Tone.Danger, lead = { BrandLogo(part.logo) }, trail = { WorkButton("Try Again", scale = Scale.Small) { load() } })
        }
        if (shown.size < list.size) ActionRow("Show ${list.size - shown.size} More", Icons.ChevronDown) { all = true }
        if (session.isAdmin || session.isWorkspaceAdmin) ActionRow(if (session.isAdmin) "Add Source" else "Add Registry", Icons.Plus) { asking = Ask.Add }
        else if (list.isEmpty() && failures.isEmpty()) EmptyRow("Only public images")
    }

    val small = asking == Ask.Disconnect || asking is Ask.Remove
    Dialog(asking, { asking = null }, if (small) DialogSize.Small else DialogSize.Medium) { ask ->
        when (ask) {
            Ask.Add -> AddSourceDialog(
                if (session.isAdmin) github else null, if (session.isWorkspaceAdmin) workspace else null, registries.orEmpty(), session.workspaces.size > 1, ::install, { open(it) },
            ) { id -> load(); lightUp(id) }
            is Ask.Change -> RegistryForm(RegistryDraft(ask.it.registry, ask.it, registries.orEmpty()), "", null, null) { id -> load(); lightUp("registry-$id") }
            is Ask.Renew -> ReplaceToken(ask.it) { load(); lightUp("git-${ask.it.id}") }
            is Ask.Share -> WorkspacesDialog(ask.it, github?.workspaces.orEmpty(), list.mapNotNull { it.account }) { load() }
            is Ask.Remove -> RemoveSource(ask.it, workspace?.id) { asking = null; load() }
            Ask.Disconnect -> {
                val names = github?.installations.orEmpty().map { it.account }
                val with = if (names.isEmpty()) "" else ", and ${if (names.size > 3) Format.plural(names.size, "account") else listed(names)} with it"
                QuestionFrame(
                    "Disconnect GitHub?", "Disconnect",
                    "Servera forgets its app$with. Private repositories cannot be built until you connect GitHub again; what runs keeps running. The app stays on GitHub: delete it there if you no longer need it.",
                ) {
                    client.delete("/github")
                    asking = null
                    load()
                }
            }
        }
    }
}

/** One account: its logo and name, where it is, and a line only when something is wrong with it. `shares`: there is more than one workspace to tell apart. */
@Composable
private fun SourceRow(
    source: CodeSource, app: GitHubStatus.App?, manages: Boolean, shares: Boolean, modifier: Modifier, install: suspend () -> Unit, approve: suspend (String) -> Unit, open: (String) -> Unit, ask: (Ask) -> Unit,
) = Row(modifier.fillMaxWidth().heightIn(min = Size.Row).padding(horizontal = 20.dp, vertical = 10.dp), Arrangement.spacedBy(16.dp), Alignment.CenterVertically) {
    val wide = LocalWide.current
    val of = source.of
    val trouble = source.trouble
    // The one thing it waits for.
    val action: (@Composable () -> Unit)? = when {
        of == CodeSource.Of.App && trouble?.second != Tone.Danger -> { { WorkButton("Install", scale = Scale.Small) { install() } } }
        of is CodeSource.Of.Installed && !of.it.approved -> { { WorkButton("Approve", scale = Scale.Small) { approve(of.it.account) } } }
        of is CodeSource.Of.Installed && !of.it.missingPermissions.isNullOrEmpty() -> { { Button("Allow on GitHub", scale = Scale.Small) { app?.let { open(it.permissionsUrl) } } } }
        else -> null
    }
    BrandLogo(source.logo)
    Column(Modifier.weight(1f), Arrangement.spacedBy(2.dp)) {
        NameLine(source.name, value = if (action == null) { { Text(source.place.breaking) } } else null)
        if (trouble != null) Text(trouble.first, Step.Caption, ink = trouble.second.ink)
        if (!wide && action != null) Box(Modifier.padding(top = 4.dp)) { action() }
    }
    if (wide) action?.invoke()
    if (!(when (of) { is CodeSource.Of.Images -> manages; CodeSource.Of.Token -> shares; else -> true })) return@Row
    RowMenu("More for ${source.name}") {
        @Composable fun share() { if (shares) MenuItem("Workspaces…") { ask(Ask.Share(source)) } }
        /** The app stands behind each of its accounts. */
        @Composable fun appMenu() {
            if (app != null) MenuItem("App Settings on GitHub") { open(app.htmlUrl) }
            MenuItem("Disconnect GitHub…", danger = true) { ask(Ask.Disconnect) }
        }
        when (of) {
            is CodeSource.Of.Installed -> {
                MenuItem("Choose Repositories") { open(of.it.htmlUrl) }
                share()
                MenuItem("Open on GitHub") { open("https://github.com/${of.it.account}") }
                MenuSection { appMenu() }
            }
            CodeSource.Of.App -> appMenu()
            CodeSource.Of.Token -> share()
            is CodeSource.Of.Server -> {
                MenuItem("Replace Token…") { ask(Ask.Renew(of.it)) }
                share()
                MenuItem("Open ${CodeSource.address(of.it.baseUrl).removePrefix("http://")}") { open(of.it.baseUrl) }
                MenuSection { MenuItem("Remove…", danger = true) { ask(Ask.Remove(source)) } }
            }
            is CodeSource.Of.Images -> {
                MenuItem("Change Credentials…") { ask(Ask.Change(of.it)) }
                MenuSection { MenuItem("Remove…", danger = true) { ask(Ask.Remove(source)) } }
            }
        }
    }
}

/** The question before a Git server or a registry goes. */
@Composable
private fun RemoveSource(source: CodeSource, workspace: UUID?, removed: suspend () -> Unit) {
    val client = LocalHome.current.client
    when (val of = source.of) {
        is CodeSource.Of.Server -> QuestionFrame(
            "Remove ${of.it.account} on ${CodeSource.address(of.it.baseUrl)}?", "Remove",
            "Servera deletes its webhooks there. Services from its private repositories cannot be built until you add it again; what runs keeps running.",
        ) { client.delete("/git/connections/${of.it.id}"); removed() }
        is CodeSource.Of.Images -> {
            val used = of.it.usedBy
            QuestionFrame(
                "Remove ${of.it.username} on ${CodeSource.name(of.it.registry)}?", "Remove",
                if (used == 0) "No service uses it now."
                else "${Format.plural(used, "service pulls its image", "services pull their images")} with it. ${if (used == 1) "It keeps" else "They keep"} running, but a deploy or a move to another server fails.",
            ) { client.delete("/workspaces/$workspace/registries/${of.it.id}"); removed() }
        }
        else -> {}
    }
}

/** Which workspaces may use an account's private repositories. `every` account there is: a workspace that may use all of them keeps the others. */
@Composable
private fun WorkspacesDialog(source: CodeSource, workspaces: List<GitHubStatus.Workspace>, every: List<String>, saved: suspend () -> Unit) {
    val client = LocalHome.current.client
    val dismiss = LocalDismiss.current
    val account = source.account.orEmpty()
    // The list behind the dialog is read again while it is open: what it shows is what it was opened with.
    val had = remember { workspaces }
    var on by remember { mutableStateOf(had.filter { CodeSource.mayUse(it.accounts, account) }.map { it.id }.toSet()) }
    var failure by remember { mutableStateOf<String?>(null) }
    DialogFrame("Workspaces for ${if (source.of is CodeSource.Of.Server) source.place else source.name}", "Its private repositories can be deployed in the workspaces you choose.", actions = listOf(
        { CancelButton() },
        {
            WorkButton("Save", Kind.Primary) {
                failure = null
                val changed = had.filter { (it.id in on) != CodeSource.mayUse(it.accounts, account) }
                if (changed.isEmpty()) return@WorkButton dismiss()
                try {
                    for (w in changed) client.send("PUT", "/workspaces/${w.id}/github", body = mapOf("accounts" to CodeSource.accounts(w.accounts, every, account, w.id in on)))
                    dismiss()
                } catch (e: CancellationException) { throw e } catch (e: Exception) { failure = e.said }
                saved()
            }
        },
    )) {
        Column(verticalArrangement = Arrangement.spacedBy(16.dp)) {
            PickList { for (w in had) TickLine(w.name, w.id in on) { on = if (w.id in on) on - w.id else on + w.id } }
            RedLine(failure)
        }
    }
}
