package build.servera.app.pages.settings.signin

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import build.servera.app.frame.WhileSeen
import build.servera.app.model.LocalHome
import build.servera.app.pages.settings.DashboardButton
import build.servera.app.pages.settings.FactsMenu
import build.servera.app.pages.settings.ListAction
import build.servera.app.pages.settings.NamedRow
import build.servera.app.pages.settings.ProviderMark
import build.servera.app.pages.settings.ReadsAgain
import build.servera.app.pages.settings.RowLead
import build.servera.app.pages.settings.act
import build.servera.app.pages.settings.isPrivate
import build.servera.app.pages.settings.lit
import build.servera.app.pages.settings.rememberProof
import build.servera.core.Format
import build.servera.core.JSONValue
import build.servera.core.Unread
import build.servera.core.settings.PeopleRules
import build.servera.core.settings.ProviderPreset
import build.servera.core.settings.ScimToken
import build.servera.core.settings.SignInProvider
import build.servera.core.settings.SignInSettings
import build.servera.core.settings.onlyInDashboard
import build.servera.design.Clipboard
import build.servera.design.CopyField
import build.servera.design.Dialog
import build.servera.design.DialogFrame
import build.servera.design.DialogSize
import build.servera.design.EmptyRow
import build.servera.design.EmptyState
import build.servera.design.FormField
import build.servera.design.Groups
import build.servera.design.Icons
import build.servera.design.MainButton
import build.servera.design.MenuItem
import build.servera.design.MenuSection
import build.servera.design.PageError
import build.servera.design.Pane
import build.servera.design.PaneRow
import build.servera.design.QuestionFrame
import build.servera.design.Segmented
import build.servera.design.SkeletonRows
import kotlinx.coroutines.CancellationException
import java.util.UUID

private sealed interface Ask {
    data object Add : Ask
    data class Edit(val it: SignInProvider) : Ask
    data class Groups(val it: SignInProvider) : Ask
    data class NewToken(val it: SignInProvider) : Ask
    data class TurnOff(val it: SignInProvider) : Ask
    data class Made(val name: String, val token: ScimToken) : Ask
    data class Remove(val it: SignInProvider) : Ask
}

/** The accounts people can sign in with besides a password (OpenID Connect, SAML, GitHub), and who still has a password. */
@Composable
fun SignInPane() {
    val home = LocalHome.current
    val session = home.session
    val client = home.client
    val context = LocalContext.current
    if (!session.isAdmin && session.user != null) return EmptyState("Only administrators can open this")

    val proof = rememberProof()
    var found by remember { mutableStateOf<SignInSettings?>(null) }
    var failure by remember { mutableStateOf<Throwable?>(null) }
    var asking by remember { mutableStateOf<Ask?>(null) }
    // Which one is being added: from there on the dialog is wide.
    var picked by remember { mutableStateOf<ProviderPreset?>(null) }
    var locked by remember { mutableStateOf(false) }
    var fresh by remember { mutableStateOf<UUID?>(null) }
    var choosing by remember { mutableStateOf<Boolean?>(null) }

    suspend fun load() {
        try { found = SignInSettings.of(client.get<JSONValue>("/settings/sign-in")); failure = null }
        catch (e: CancellationException) { throw e } catch (e: Exception) { if (found == null) failure = e }
    }
    WhileSeen(home) { load() }
    ReadsAgain { load() }
    fun close() { asking = null; picked = null; locked = false }
    fun path(p: SignInProvider) = "/settings/sign-in/providers/${p.id}"

    /** The provider then adds people, switches them off and keeps their groups, with a token that is shown once. Nothing happens until it has both. */
    suspend fun scim(p: SignInProvider) {
        val made = proof.run { client.act<ScimToken>("POST", "${path(p)}/scim-token") }
        locked = true
        asking = Ask.Made(p.name, made)
        load()
    }
    fun choose(only: Boolean) = home.act {
        choosing = only
        try {
            proof.run { client.send("PUT", "/settings/sign-in/policy", body = mapOf("providersOnly" to only)) }
            load()
        } finally { choosing = null }
    }

    @Composable fun row(p: SignInProvider, s: SignInSettings) = NamedRow(
        p.name, value = p.people, onClick = { asking = Ask.Edit(p) }, modifier = Modifier.lit(fresh == p.id), lead = { RowLead { ProviderMark(ProviderPreset.of(p)) } },
    ) {
        FactsMenu("More for ${p.name}", listOf(
            p.place,
            p.joinWorkspaceId?.let { id -> "New people join ${session.workspaces.firstOrNull { it.id == id }?.name ?: "a workspace"} as ${PeopleRules.label(p.joinRole).lowercase()}s" },
            if (p.groupMappings.isEmpty()) null
            else "${Format.plural(p.groupMappings.size, "group gives", "groups give")} workspaces${if (p.requireGroup == true) ", nobody else signs in" else ""}",
            if (p.scim) "Adds people through SCIM" else null,
        )) {
            MenuItem("Edit…") { asking = Ask.Edit(p) }
            if (p.kind != "github") {
                MenuItem("Groups…") { asking = Ask.Groups(p) }
                if (p.scim) {
                    MenuItem("New SCIM Token…") { asking = Ask.NewToken(p) }
                    MenuItem("Turn Off SCIM…") { asking = Ask.TurnOff(p) }
                } else MenuItem("Turn On SCIM") { home.act { scim(p) } }
            }
            if (p.kind == "saml") {
                MenuItem("Copy Entity ID") { Clipboard.copy(context, s.samlEntityId.orEmpty()) }
                MenuItem("Copy ACS URL") { Clipboard.copy(context, s.samlAcsUrl.orEmpty()) }
            } else MenuItem("Copy Redirect URI") { Clipboard.copy(context, s.redirectUri) }
            MenuSection { MenuItem("Remove…", danger = true) { asking = Ask.Remove(p) } }
        }
    }

    val settings = found
    val wrong = failure
    Groups {
        if (settings != null) {
            Pane {
                for (p in settings.providers) key(p.id) { row(p, settings) }
                // A provider sends people back to a public address, which a private installation has not.
                if (session.isPrivate) EmptyRow("People can sign in with other accounts once this installation is published")
                else ListAction("Add Provider", Icons.Plus) { asking = Ask.Add }
            }
            if (settings.providers.isNotEmpty()) Pane {
                PaneRow("Passwords", stacks = true, trail = {
                    Segmented("Who can sign in with a password", choosing ?: settings.policy.providersOnly, listOf(false to "Everyone", true to "Administrators")) { choose(it) }
                })
            }
        } else if (wrong == null) SkeletonRows(2, marks = true)
        else if (wrong.onlyInDashboard) Pane { EmptyRow("How people sign in is set in the dashboard") { DashboardButton("sign-in") } }
        else PageError(Unread.why(wrong)) { load() }
    }

    val asked = asking ?: return
    val large = asked is Ask.Edit || asked is Ask.Groups || asked == Ask.Add && picked != null
    Dialog(::close, if (large) DialogSize.Large else DialogSize.Medium, locked) {
        when (asked) {
            Ask.Add -> settings?.let { ProviderDialog(it, null, picked, { picked = it }) { made -> fresh = made.id; home.act { load() } } }
            is Ask.Edit -> settings?.let { ProviderDialog(it, asked.it, null, {}) { home.act { load() } } }
            is Ask.Groups -> GroupsDialog(asked.it) { home.act { load() } }
            is Ask.NewToken -> QuestionFrame("New SCIM Token for ${asked.it.name}?", "Make", "The one it has stops working.", danger = false) { scim(asked.it) }
            is Ask.TurnOff -> QuestionFrame("Turn Off SCIM for ${asked.it.name}?", "Turn Off", "Its token stops working. Accounts and their workspaces stay as they are.") {
                proof.run { client.delete("${path(asked.it)}/scim-token") }
                close()
                load()
            }
            is Ask.Made -> DialogFrame(
                "SCIM for ${asked.name}", "Give both to ${asked.name}. It then adds people here, and shuts them out when they leave. The token is not shown again.",
                closes = false, actions = listOf({ MainButton("Done", onClick = ::close) }),
            ) {
                Column(verticalArrangement = Arrangement.spacedBy(20.dp)) {
                    FormField("Base URL") { CopyField(asked.token.url) }
                    FormField("Token") { CopyField(asked.token.token, secret = true) }
                }
            }
            is Ask.Remove -> QuestionFrame(
                "Remove ${asked.it.name}?", "Remove",
                if (settings?.providers?.size == 1 && settings.policy.providersOnly) "Everyone can sign in with a password again. Their accounts stay."
                else "Whoever signs in with it needs another way in from now on. Their accounts stay.",
            ) {
                proof.run { client.delete(path(asked.it)) }
                close()
                load()
            }
        }
    }
}
