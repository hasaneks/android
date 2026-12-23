package build.servera.app.pages.settings.sources

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.unit.dp
import build.servera.app.model.LocalHome
import build.servera.app.pages.settings.BrandLogo
import build.servera.app.pages.settings.act
import build.servera.app.pages.settings.dashboard
import build.servera.core.APIError
import build.servera.core.Me
import build.servera.core.said
import build.servera.core.settings.CodeSource
import build.servera.core.settings.GitConnection
import build.servera.core.settings.GitHubStatus
import build.servera.core.settings.NewGitConnection
import build.servera.core.settings.Registry
import build.servera.core.settings.RegistryDraft
import build.servera.core.settings.RegistryRequest
import build.servera.core.settings.SavedRegistry
import build.servera.design.CancelButton
import build.servera.design.DialogButton
import build.servera.design.DialogFrame
import build.servera.design.Field
import build.servera.design.FormField
import build.servera.design.Inks
import build.servera.design.Kind
import build.servera.design.LocalDismiss
import build.servera.design.MainButton
import build.servera.design.PickLine
import build.servera.design.PickList
import build.servera.design.RedLine
import build.servera.design.Step
import build.servera.design.Text
import build.servera.design.TickLine
import build.servera.design.TroubleNote
import build.servera.design.WorkButton
import kotlinx.coroutines.CancellationException
import java.util.UUID

private sealed interface At {
    data object Pick : At
    data object GitHub : At
    data class Server(val kind: String, val title: String) : At
    data class Images(val host: String, val title: String) : At
}

private val gits = listOf("gitlab" to "GitLab", "gitea" to "Gitea", "forgejo" to "Forgejo")
private val hosts = listOf("docker.io" to "Docker Hub", "ghcr.io" to "GitHub Container Registry", "registry.gitlab.com" to "GitLab Container Registry", "" to "Another Registry")

/**
 * One way to add where code or images come from: which it is, then only what that one needs. GitHub is asked on
 * GitHub's own pages, in the browser. Without `github` (not an administrator) only registries are asked;
 * without `workspace`, whose the registries are, none can be added.
 */
@Composable
fun AddSourceDialog(
    github: GitHubStatus?, workspace: Me.Workspace?, registries: List<Registry>, manyWorkspaces: Boolean, install: suspend () -> Unit, open: (String) -> Unit, added: suspend (String) -> Unit,
) {
    val home = LocalHome.current
    var at by remember { mutableStateOf<At>(At.Pick) }
    var leaving by remember { mutableStateOf(false) }
    fun back() { at = At.Pick }
    when (val now = at) {
        At.Pick -> DialogFrame(if (github == null) "Add Registry" else "Add Source") {
            Column(verticalArrangement = Arrangement.spacedBy(16.dp)) {
                if (github != null) PickList(if (workspace == null) null else "Repositories") {
                    PickLine(if (github.configured) "Another GitHub Account" else "GitHub", working = leaving, press = {
                        if (!github.configured || github.isPrivate) at = At.GitHub
                        else if (!leaving) { leaving = true; home.act { try { install() } finally { leaving = false } } }
                    }) { BrandLogo("github") }
                    for ((kind, title) in gits) PickLine(title, press = { at = At.Server(kind, title) }) { BrandLogo(kind) }
                }
                if (workspace != null) PickList(if (github == null) null else "Container images") {
                    for ((host, title) in hosts) PickLine(title, press = { at = At.Images(host, title) }) { BrandLogo(CodeSource.logo(host)) }
                }
            }
        }
        At.GitHub -> AddGitHub(github, ::back, install, open)
        is At.Server -> GitServerForm(now.kind, now.title, ::back) { added("git-$it") }
        is At.Images -> RegistryForm(RegistryDraft(now.host, null, registries), now.title, if (manyWorkspaces) "For the services of ${workspace?.name.orEmpty()}." else null, ::back) { added("registry-$it") }
    }
}

@Composable
private fun AddGitHub(github: GitHubStatus?, back: () -> Unit, install: suspend () -> Unit, open: (String) -> Unit) {
    val home = LocalHome.current
    val dismiss = LocalDismiss.current
    if (github != null && github.configured) {
        val locked = github.isPrivate
        val app = github.app
        DialogFrame(
            if (locked) "Let Other Accounts Use the App" else "Add GitHub Account",
            if (locked) "GitHub installs ${app?.name ?: "the app"} on ${app?.owner ?: "its owner"} only, while it is private. Choose Make public there, then come back."
            else "The app is public now. GitHub asks which account, and which of its repositories Servera may read.",
            actions = listOf(
                { DialogButton("Back", onClick = back) },
                { if (locked) MainButton("Open GitHub") { open(app?.advancedUrl ?: "https://github.com/settings/apps") } else WorkButton("Continue on GitHub", Kind.Primary) { install() } },
            ),
        )
    } else DialogFrame(
        // GitHub takes the new app as a form from a browser and sends that browser back to the installation,
        // which has to know who is there: the dashboard, not this app.
        "Connect GitHub", "GitHub makes an app of your own for Servera, then asks which repositories it may read. Your browser goes there from the dashboard: choose Add Source, then GitHub.",
        actions = listOf({ DialogButton("Back", onClick = back) }, { MainButton("Open Dashboard") { dismiss(); open(home.dashboard("sources")) } }),
    )
}

/** A GitLab, Gitea or Forgejo server, reached with an access token. */
@Composable
private fun GitServerForm(kind: String, title: String, back: () -> Unit, added: suspend (String) -> Unit) {
    val home = LocalHome.current
    val workspaces = home.session.workspaces
    val dismiss = LocalDismiss.current
    val gitlab = kind == "gitlab"
    var address by remember { mutableStateOf(if (gitlab) "https://gitlab.com" else "") }
    var token by remember { mutableStateOf("") }
    // Every workspace by default, so someone alone never has a step to take.
    var off by remember { mutableStateOf(emptySet<UUID>()) }
    var failure by remember { mutableStateOf<String?>(null) }
    val base = CodeSource.typed(address)
    DialogFrame("Connect $title", actions = listOf(
        { DialogButton("Back", onClick = back) },
        {
            WorkButton("Connect", Kind.Primary) {
                failure = null
                val made = try {
                    home.client.call<GitConnection, NewGitConnection>("POST", "/git/connections", NewGitConnection(if (gitlab) "gitlab" else "gitea", base, token.trim(), workspaces.map { it.id }.filter { it !in off }))
                } catch (e: CancellationException) { throw e } catch (e: Exception) { failure = e.said; return@WorkButton }
                dismiss()
                added(made.id)
            }
        },
    )) {
        Column(verticalArrangement = Arrangement.spacedBy(20.dp)) {
            FormField(
                "Address", hint = if (base.startsWith("http://")) "Without HTTPS the token travels unprotected: only for a server on your own network." else null, wants = if (base.isEmpty()) "Enter its address" else null,
            ) {
                Field(
                    "Address", address, { address = it }, prompt = when (kind) { "forgejo" -> "https://codeberg.org"; "gitea" -> "https://git.example.com"; else -> "https://gitlab.com" },
                    focusesFirst = !gitlab, keyboard = KeyboardType.Uri,
                )
            }
            FormField("Access token", hint = CodeSource.tokenHint(kind, base), wants = if (token.isBlank()) "Paste the token" else null) { Field("Access token", token, { token = it }, secure = true, focusesFirst = gitlab) }
            if (workspaces.size > 1) Column(verticalArrangement = Arrangement.spacedBy(2.dp)) {
                Text("Workspaces that may use it", Step.Body, FontWeight.Medium, Inks.Fg)
                PickList { for (w in workspaces) TickLine(w.name, w.id !in off) { off = if (w.id in off) off - w.id else off + w.id } }
            }
            RedLine(failure)
        }
    }
}

/** A new token for a server that is connected, since they expire: its webhooks and workspaces stay. */
@Composable
fun ReplaceToken(server: GitConnection, saved: suspend () -> Unit) {
    val client = LocalHome.current.client
    val dismiss = LocalDismiss.current
    var token by remember { mutableStateOf("") }
    var failure by remember { mutableStateOf<String?>(null) }
    DialogFrame("Replace Token for ${CodeSource.address(server.baseUrl)}", actions = listOf(
        { CancelButton() },
        {
            WorkButton("Replace", Kind.Primary) {
                failure = null
                try { client.send("PATCH", "/git/connections/${server.id}", body = mapOf("token" to token.trim())) }
                catch (e: CancellationException) { throw e } catch (e: Exception) {
                    // An installation from before this could be done.
                    failure = if (e is APIError && e.status in listOf(404, 405)) "This Servera cannot replace a token yet. Update it, or remove the server and add it again." else (e as Throwable).said
                    return@WorkButton
                }
                dismiss()
                saved()
            }
        },
    )) {
        Column(verticalArrangement = Arrangement.spacedBy(20.dp)) {
            FormField("Access token", hint = CodeSource.tokenHint(server.flavor ?: server.kind, server.baseUrl.trimEnd('/')), wants = if (token.isBlank()) "Paste the token" else null) {
                Field("Access token", token, { token = it; failure = null }, secure = true, focusesFirst = true)
            }
            RedLine(failure)
        }
    }
}

/**
 * The credentials for a registry's private images, new or changed. Saving signs in there first, so a wrong
 * token is found here and not on a deploy; Save Anyway keeps it for a registry that this server cannot reach.
 */
@Composable
fun RegistryForm(draft: RegistryDraft, title: String, text: String?, back: (() -> Unit)?, saved: suspend (String) -> Unit) {
    val home = LocalHome.current
    val dismiss = LocalDismiss.current
    // The list behind the dialog is read again while it is open: the form stays the one that was opened.
    val form = remember { draft }
    val registry = form.registry
    var typed by remember { mutableStateOf(form.start) }
    var username by remember { mutableStateOf(registry?.username.orEmpty()) }
    var password by remember { mutableStateOf("") }
    var problem by remember { mutableStateOf<SavedRegistry?>(null) }
    val user = username.trim()
    val signIn = form.signIn(typed)
    val asksName = registry == null && (form.host.isEmpty() || form.other != null)

    suspend fun save(skipCheck: Boolean) {
        // Nothing changed: nothing to sign in with again.
        if (registry != null && user == registry.username && password.isEmpty()) return dismiss()
        problem = null
        val base = "/workspaces/${home.session.workspace?.id}/registries"
        val made = try {
            val answer: SavedRegistry = if (registry != null) home.client.call("PATCH", "$base/${registry.id}", RegistryRequest(null, user, password, skipCheck))
            else home.client.call("POST", base, RegistryRequest(form.name(typed), user, password, skipCheck))
            answer.registry ?: run { problem = answer; return }
        } catch (e: CancellationException) { throw e } catch (e: Exception) { problem = SavedRegistry(error = e.said); return }
        dismiss()
        saved(made.id)
    }

    DialogFrame(if (registry != null) "Change Credentials for ${CodeSource.name(registry.registry)}" else "Connect ${if (form.host.isEmpty()) "Registry" else title}", text, actions = buildList {
        add { if (back != null) DialogButton("Back", onClick = back) else CancelButton() }
        if (problem?.problem != null) add { WorkButton("Save Anyway") { save(true) } }
        add { WorkButton(if (registry == null) "Connect" else "Save", Kind.Primary) { save(false) } }
    }) {
        Column(verticalArrangement = Arrangement.spacedBy(20.dp)) {
            if (asksName) FormField("Registry", hint = form.hint(typed), wants = form.wants(typed)) {
                Field("Registry", typed, { typed = it; problem = null }, prompt = "registry.example.com", focusesFirst = true, keyboard = KeyboardType.Uri)
            }
            FormField(signIn.user, wants = if (user.isEmpty()) "Enter the username" else null) { Field(signIn.user, username, { username = it; problem = null }, focusesFirst = !asksName) }
            FormField(signIn.token, hint = signIn.hint, wants = if (registry == null && password.isEmpty()) "Paste the token" else null) {
                Field(signIn.token, password, { password = it; problem = null }, prompt = if (registry == null) "" else "Unchanged", secure = true)
            }
            problem?.let { at ->
                val said = at.error ?: "The sign-in failed"
                TroubleNote(at.problem?.summary ?: said, at.problem?.fix, said.takeIf { at.problem != null })
            }
        }
    }
}
