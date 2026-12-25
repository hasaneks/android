package build.servera.app.pages.settings.you

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Row
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.unit.dp
import build.servera.app.frame.Avatar
import build.servera.app.frame.WhileSeen
import build.servera.app.model.LocalHome
import build.servera.app.pages.settings.DashboardButton
import build.servera.app.pages.settings.InBrowser
import build.servera.app.pages.settings.NamePictureDialog
import build.servera.app.pages.settings.NewPicture
import build.servera.app.pages.settings.ReadsAgain
import build.servera.app.pages.settings.dashboard
import build.servera.app.pages.settings.rememberOpener
import build.servera.core.APIError
import build.servera.core.Me
import build.servera.core.SettingsPane
import build.servera.core.Tone
import build.servera.core.Unread
import build.servera.core.settings.AccountDevice
import build.servera.core.settings.AccountPasskeys
import build.servera.core.settings.AccountSecurity
import build.servera.core.settings.onlyInDashboard
import build.servera.design.Chevron
import build.servera.design.Dialog
import build.servera.design.DrawnCheck
import build.servera.design.EmptyRow
import build.servera.design.Groups
import build.servera.design.Inks
import build.servera.design.LocalWide
import build.servera.design.PageError
import build.servera.design.Pane
import build.servera.design.PaneRow
import build.servera.design.SkeletonRows
import build.servera.design.Step
import build.servera.design.SwitchRow
import build.servera.design.Text
import build.servera.design.UnreadRow
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch

/** Fewer recovery codes than this, and it is time to make new ones. */
private const val FEW_CODES = 3

private enum class YouAsk { Picture, Email, Password, TwoStepOn, TwoStepOff, Codes }

/** Something that was asked for: what came, or why it did not. What was read stays when it cannot be read again. */
private class Read<T>(val value: T? = null, val failure: Exception? = null) {
    val asked get() = value != null || failure != null
    suspend fun again(ask: suspend () -> T): Read<T> = try { Read(ask()) } catch (e: CancellationException) { throw e } catch (e: Exception) { if (value != null) this else Read(failure = e) }
}

/** Who you are here, how you sign in, and where you are signed in. */
@Composable
fun YouPane() {
    val home = LocalHome.current
    val session = home.session
    val client = home.client
    val wide = LocalWide.current
    var security by remember { mutableStateOf(Read<AccountSecurity>()) }
    var devices by remember { mutableStateOf(Read<List<AccountDevice>>()) }
    var passkeys by remember { mutableStateOf(Read<AccountPasskeys>()) }
    var open by remember { mutableStateOf<YouAsk?>(null) }
    var locked by remember { mutableStateOf(false) }
    /** What was changed a moment ago: its row says so. */
    var changed by remember { mutableStateOf<YouAsk?>(null) }

    suspend fun load() = coroutineScope {
        launch { session.load() }
        launch { security = security.again { client.get("/me/security") } }
        launch { devices = devices.again { client.get("/account/devices") } }
        launch {
            // A Servera before passkeys has none.
            passkeys = passkeys.again { try { client.get("/account/passkeys") } catch (e: APIError) { if (e.status == 404) AccountPasskeys() else throw e } }
        }
        Unit
    }
    fun reload() { home.scope.launch { load() } }
    fun tell(what: YouAsk) { home.scope.launch { changed = what; load(); delay(2400); changed = null } }

    WhileSeen(home) { load() }
    ReadsAgain { load() }
    val user = session.user
    val failure = session.failure
    Groups {
        if (user != null && security.asked && devices.asked && passkeys.asked) {
            // An older installation shows none of it to an app.
            val inDashboard = security.value == null && security.failure?.onlyInDashboard == true
            val name = user.name.ifEmpty { user.email }
            // The address has a row of its own where it can be changed.
            val address = if (user.name.isEmpty() || security.value?.emailFixed != null) null else user.email
            Pane {
                PaneRow(
                    name, note = if (wide) null else address, value = if (wide) address else null,
                    lead = { Avatar(name, user.avatar, 32.dp) }, onClick = { open = YouAsk.Picture },
                )
                if (inDashboard) EmptyRow("Your password and second step are in the dashboard") { DashboardButton("you") }
                else SignIn(user, security.value, passkeys.value, passkeys.failure, changed, { open = it }) { load() }
                PaneRow("Agents and Tokens", onClick = { home.route.openSettings(SettingsPane.Agents) })
            }
            SignedInPane(security.value, devices.value, if (inDashboard) null else security.failure?.let(Unread::why), devices.failure?.let(Unread::why)) { load() }
        } else if (user == null && failure != null) PageError(failure) { load() }
        else { SkeletonRows(4); SkeletonRows(3, marks = true) }
    }

    Dialog(open, { open = null; locked = false }, locked = locked) { which ->
        when (which) {
            YouAsk.Picture -> NamePictureDialog(user?.name.orEmpty(), user?.avatar, person = true, longest = 80) { name, picture ->
                when (picture) {
                    NewPicture.Kept -> {}
                    NewPicture.Gone -> client.delete("/me/avatar")
                    is NewPicture.New -> client.upload("PUT", "/me/avatar", picture.data, "image/jpeg")
                }
                if (name != null) client.send("PATCH", "/me", body = mapOf("name" to name))
                session.load()
            }
            YouAsk.Email -> EmailDialog(security.value?.emailFixed.orEmpty()) { tell(YouAsk.Email) }
            YouAsk.Password -> PasswordDialog(passkeys.value?.passkeys.orEmpty().isNotEmpty()) { tell(YouAsk.Password) }
            YouAsk.TwoStepOn, YouAsk.TwoStepOff, YouAsk.Codes -> TwoStepDialog(which == YouAsk.TwoStepOn, which == YouAsk.TwoStepOff, { locked = it }, ::reload)
        }
    }
}

@Composable
private fun SignIn(user: Me.User, security: AccountSecurity?, passkeys: AccountPasskeys?, noPasskeys: Exception?, changed: YouAsk?, ask: (YouAsk) -> Unit, load: suspend () -> Unit) {
    val home = LocalHome.current
    val open = rememberOpener()
    val twoStep = user.twoStep == true
    if (security?.emailFixed != null) PaneRow("Email", value = if (changed == YouAsk.Email) null else user.email, onClick = { ask(YouAsk.Email) }, trail = if (changed == YouAsk.Email) { { Changed() } } else null)
    if (security?.password != false) {
        PaneRow("Password", onClick = { ask(YouAsk.Password) }, trail = if (changed == YouAsk.Password) { { Changed() } } else null)
        SwitchRow("Two-step sign-in", twoStep) { ask(if (it) YouAsk.TwoStepOn else YouAsk.TwoStepOff) }
        if (twoStep) {
            val left = security?.recoveryCodesLeft ?: 10
            PaneRow("Recovery codes", value = if (left > FEW_CODES) null else if (left == 0) "None left" else "$left left", valueTone = Tone.Warning, onClick = { ask(YouAsk.Codes) })
        }
    }
    if (passkeys != null) { if (passkeys.shown) PasskeyRows(passkeys, load) } else if (noPasskeys != null) UnreadRow("Passkeys", Unread.why(noPasskeys), load)
    for (provider in security?.providers.orEmpty()) {
        if (provider.connected) PaneRow("Sign In with ${provider.name}", value = "Connected")
        // A provider answers a browser that is signed in, never an app.
        else PaneRow("Sign In with ${provider.name}", trail = { InBrowser("Connect", "Connect ${provider.name} in the dashboard") { open(home.dashboard("you")) } })
    }
}

/** Said for a moment at the end of the row whose dialog did it. */
@Composable
private fun Changed() = Row(horizontalArrangement = Arrangement.spacedBy(6.dp), verticalAlignment = Alignment.CenterVertically) {
    DrawnCheck(14.dp, Inks.Success)
    Text("Changed", Step.Body, ink = Inks.Success)
    Chevron()
}
