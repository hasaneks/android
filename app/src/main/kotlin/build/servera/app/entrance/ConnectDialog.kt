package build.servera.app.entrance

import android.security.NetworkSecurityPolicy
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.text.selection.SelectionContainer
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.unit.dp
import build.servera.app.model.LocalApp
import build.servera.core.APIError
import build.servera.core.PairingLink
import build.servera.core.words
import build.servera.design.CancelButton
import build.servera.design.Dialog
import build.servera.design.DialogFrame
import build.servera.design.DialogSize
import build.servera.design.Inks
import build.servera.design.Kind
import build.servera.design.LocalDismiss
import build.servera.design.LocalWork
import build.servera.design.Medium
import build.servera.design.Step
import build.servera.design.Text
import build.servera.design.WorkButton
import kotlinx.coroutines.CancellationException
import java.io.IOException
import java.net.URI

/** Asks before connecting to the installation a link names: a link can come from anyone. */
@Composable
fun ConnectDialog(link: PairingLink, onClose: () -> Unit) = Dialog(onClose, DialogSize.Small) {
    val app = LocalApp.current
    val dismiss = LocalDismiss.current
    // Android would refuse to speak to it: that is said at once, before the code is tried.
    val plain = remember(link) { link.plainHost?.let { !NetworkSecurityPolicy.getInstance().isCleartextTrafficPermitted(it) } == true }
    var failure by remember { mutableStateOf(if (plain) "This address has no HTTPS, and the app connects only with it. Open your dashboard at its https:// address and show a new code there." else null) }
    // The code was used or is too old, or its address is no good: only a new one helps.
    var over by remember { mutableStateOf(plain) }
    DisposableEffect(link) { onDispose { app.leavePairing() } }
    val address = remember(link) { URI(link.server).let { if (it.port > 0) "${it.host}:${it.port}" else it.host ?: link.server } }
    // Closed while it connects, it does not connect: the work is this dialog's own.
    CompositionLocalProvider(LocalWork provides rememberCoroutineScope()) {
        DialogFrame("Connect to This Servera?", "Only if you just asked it for this code.", actions = buildList {
            add { CancelButton(if (over) "Close" else "Cancel") }
            if (!over) add {
                WorkButton(if (failure == null) "Connect" else "Try Again", Kind.Primary, modifier = Modifier.testTag("connect")) {
                    failure = null
                    try { app.pair(link); dismiss() }
                    catch (e: CancellationException) { throw e }
                    catch (e: APIError) {
                        if (e.status == 404 && e.message?.contains("pairing code") == true) { failure = "This code was used, or it is too old. Show a new one on your dashboard."; over = true } else failure = e.words
                    } catch (_: IOException) { failure = "No answer. Check that this phone can reach it." }
                    catch (e: Exception) { failure = e.words }
                }
            }
        }) {
            Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
                SelectionContainer { Text(address, Step.Subtitle, Medium, Inks.Fg) }
                failure?.let { Text(it, Step.Body, ink = Inks.Danger) }
            }
        }
    }
}
