package build.servera.app.pages.settings.you

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.selection.SelectionContainer
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import build.servera.app.model.LocalHome
import build.servera.app.pages.logs.rememberHandedFile
import build.servera.app.pages.settings.DigitsField
import build.servera.app.pages.settings.IdentityFields
import build.servera.app.pages.settings.OwnerFields
import build.servera.app.pages.settings.ProblemNote
import build.servera.app.pages.settings.QRImage
import build.servera.app.pages.settings.rememberOpener
import build.servera.app.pages.settings.rememberProof
import build.servera.app.pages.settings.rememberUnlock
import build.servera.core.said
import build.servera.core.settings.Identity
import build.servera.core.settings.RecoveryCodes
import build.servera.core.settings.TwoStepSetup
import build.servera.core.settings.onlyInDashboard
import build.servera.design.Button
import build.servera.design.CancelButton
import build.servera.design.Clipboard
import build.servera.design.Corner
import build.servera.design.DialogButton
import build.servera.design.DialogFrame
import build.servera.design.Inks
import build.servera.design.Kind
import build.servera.design.LocalDismiss
import build.servera.design.LocalWide
import build.servera.design.MainButton
import build.servera.design.Skeleton
import build.servera.design.Step
import build.servera.design.Text
import build.servera.design.WantsLine
import build.servera.design.WorkButton
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.launch
import java.net.URI

/**
 * The second step of signing in: turning it on with an authenticator app, off with the password and a code, and
 * its recovery codes, which are shown once and so are not closed by accident: `lock` says that they are there.
 */
@Composable
fun TwoStepDialog(turnsOn: Boolean, turnsOff: Boolean, lock: (Boolean) -> Unit, changed: () -> Unit) {
    var codes by remember { mutableStateOf<List<String>?>(null) }
    fun got(made: List<String>?) { lock(made != null); codes = made; changed() }
    val made = codes
    if (made != null) SaveCodes(made, lock) else if (turnsOn) SetUpTwoStep(::got) else ConfirmTwoStep(turnsOff, ::got)
}

@Composable
private fun SetUpTwoStep(done: (List<String>) -> Unit) {
    val home = LocalHome.current
    val context = LocalContext.current
    val dismiss = LocalDismiss.current
    val open = rememberOpener()
    val proof = rememberProof()
    var setup by remember { mutableStateOf<TwoStepSetup?>(null) }
    // A phone cannot scan its own screen: its authenticator app is opened with a link instead.
    val wide = LocalWide.current
    var byHand by remember { mutableStateOf(!wide) }
    var code by remember { mutableStateOf("") }
    var starting by remember { mutableStateOf<Throwable?>(null) }
    var refused by remember { mutableStateOf<Throwable?>(null) }
    var enabling by remember { mutableStateOf(false) }

    suspend fun start() {
        starting = null
        try { setup = proof.run { home.client.act("POST", "/me/two-step/setup") } }
        catch (e: CancellationException) { currentCoroutineContext().ensureActive(); dismiss() }
        catch (e: Exception) { starting = e }
    }
    suspend fun enable(digits: String = code) {
        // The sixth digit sends the code, and so does the button: one of them at a time.
        if (digits.length != 6 || enabling) return
        enabling = true
        refused = null
        try { done(proof.run { home.client.call<RecoveryCodes, Map<String, String>>("POST", "/me/two-step/enable", body = mapOf("code" to digits)) }.recoveryCodes) }
        catch (e: CancellationException) { throw e } catch (e: Exception) { refused = e } finally { enabling = false }
    }
    LaunchedEffect(Unit) { if (setup == null) start() }

    val at = setup
    val failed = starting
    DialogFrame("Two-Step Sign-In", "Add this to an authenticator app, then enter its code.", actions = buildList {
        add { DialogButton(if (byHand) "Show QR Code" else "Enter Key by Hand", Kind.Ghost, enabled = at != null) { byHand = !byHand } }
        add { CancelButton() }
        if (failed == null) add { WorkButton("Turn On", Kind.Primary, goesOn = enabling) { enable() } }
    }) {
        if (failed != null) Column(verticalArrangement = Arrangement.spacedBy(16.dp)) {
            ProblemNote(failed)
            if (!failed.onlyInDashboard) WorkButton("Try Again") { start() }
        } else Column(Modifier.fillMaxWidth(), Arrangement.spacedBy(24.dp), Alignment.CenterHorizontally) {
            if (at == null) Skeleton(196.dp, 196.dp, Corner.Card.dp)
            else if (!byHand) QRImage(at.uri, "QR code for an authenticator app")
            else Column(verticalArrangement = Arrangement.spacedBy(20.dp), horizontalAlignment = Alignment.CenterHorizontally) {
                SelectionContainer { Text(at.grouped, Step.Subtitle, ink = Inks.Fg, mono = true, align = TextAlign.Center, modifier = Modifier.widthIn(max = 216.dp)) }
                Column(verticalArrangement = Arrangement.spacedBy(4.dp), horizontalAlignment = Alignment.CenterHorizontally) {
                    Button("Open Authenticator App") { if (!open(at.uri)) home.toasts.fail("No app on this device takes the key. Copy it instead.") }
                    WorkButton("Copy Key", done = "Copied") { Clipboard.copy(context, at.secret, secret = true) }
                }
            }
            WantsLine("Code", if (at == null || code.length == 6) null else "Enter the 6 digits of the app", Alignment.CenterHorizontally) {
                DigitsField(code, refused != null, focuses = at != null && !byHand, enabled = at != null, change = { code = it; refused = null }) { digits -> home.saving.launch { enable(digits) } }
                refused?.let { Text(it.said, Step.Caption, ink = Inks.Danger, align = TextAlign.Center) }
            }
        }
    }
}

/** The password and a current code, for what a stolen phone must not be able to do. */
@Composable
private fun ConfirmTwoStep(turnsOff: Boolean, done: (List<String>?) -> Unit) {
    val client = LocalHome.current.client
    val dismiss = LocalDismiss.current
    val proof = rememberProof()
    var identity by remember { mutableStateOf(Identity()) }
    var failure by remember { mutableStateOf<Throwable?>(null) }
    DialogFrame(
        if (turnsOff) "Turn Off Two-Step Sign-In?" else "New Recovery Codes",
        if (turnsOff) "Your password alone signs you in again. Your browsers are signed out." else "The codes you have now stop working.",
        actions = listOf(
            { CancelButton() },
            {
                WorkButton(if (turnsOff) "Turn Off" else "Make New Codes", if (turnsOff) Kind.Danger else Kind.Primary) {
                    failure = null
                    try {
                        if (turnsOff) {
                            client.send("POST", "/me/two-step/disable", identity.trimmed)
                            dismiss()
                            done(null)
                        } else done(proof.run { client.call<RecoveryCodes, Identity>("POST", "/me/two-step/recovery-codes", identity.trimmed) }.recoveryCodes)
                    } catch (e: CancellationException) { throw e } catch (e: Exception) { failure = e }
                }
            },
        ),
    ) {
        Column(verticalArrangement = Arrangement.spacedBy(20.dp)) {
            // Off, it changes a way into the account: that takes the password only.
            if (turnsOff) IdentityFields(identity) { identity = it; failure = null } else OwnerFields(identity, code = true) { identity = it; failure = null }
            ProblemNote(failure)
        }
    }
}

@Composable
private fun SaveCodes(codes: List<String>, lock: (Boolean) -> Unit) {
    val server = LocalHome.current.installation.server
    val context = LocalContext.current
    val end = rememberUnlock(lock)
    val file = rememberHandedFile()
    val host = remember(server) { runCatching { URI(server).host }.getOrNull() ?: "servera" }
    val text = "Servera recovery codes ($host)\nEach works once, instead of a code from your authenticator app.\n\n${codes.joinToString("\n")}\n"
    DialogFrame("Save Recovery Codes", "Each signs you in once when you do not have your phone. They are not shown again.", closes = false, actions = listOf(
        { WorkButton("Copy", done = "Copied") { Clipboard.copy(context, text, secret = true) } },
        { WorkButton("Download") { file.give(text, "servera-recovery-codes-$host.txt") } },
        { MainButton("I Saved Them") { end() } },
    )) {
        SelectionContainer {
            Column(Modifier.fillMaxWidth().background(Inks.Field.color, RoundedCornerShape(Corner.Card.dp)).padding(horizontal = 12.dp, vertical = 20.dp), Arrangement.spacedBy(10.dp)) {
                for (two in codes.chunked(2)) Row(Modifier.fillMaxWidth()) {
                    for (code in two) Box(Modifier.weight(1f), Alignment.Center) { Text(code, Step.Lead, ink = Inks.Fg, mono = true) }
                }
            }
        }
    }
}
