package build.servera.app.pages.settings

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.Stable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.unit.dp
import build.servera.app.model.InstallationHome
import build.servera.app.model.LocalHome
import build.servera.core.APIClient
import build.servera.core.APIError
import build.servera.core.said
import build.servera.core.settings.Identity
import build.servera.core.settings.Prover
import build.servera.core.settings.onlyInDashboard
import build.servera.core.words
import build.servera.design.CancelButton
import build.servera.design.Dialog
import build.servera.design.DialogButton
import build.servera.design.DialogFrame
import build.servera.design.DialogSize
import build.servera.design.Field
import build.servera.design.FormField
import build.servera.design.Kind
import build.servera.design.LocalDismiss
import build.servera.design.MainButton
import build.servera.design.RedLine
import build.servera.design.WorkButton
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.delay

private const val ASKS = "Confirm It Is You"
private const val COUNTS = "It counts for ten minutes, on this device."

/**
 * Proves that the person at the phone is the account's owner: asks for the password (and the second step) when
 * the installation wants it, and the request runs again. Leaving the question cancels it.
 */
@Stable
class Proof(home: InstallationHome) {
    /** `password`: known already, because the form had it, so only the code is missing. The answer is null when confirmed. */
    internal class Ask(val password: String?) { val answer = CompletableDeferred<Exception?>() }

    internal var ask by mutableStateOf<Ask?>(null)
        private set
    internal val prover: Prover = Prover(home.client, { home.session.user?.twoStep == true }) { password ->
        val asked = Ask(password).also { ask = it }
        try { asked.answer.await()?.let { throw it } } finally { if (ask === asked) ask = null }
    }

    suspend fun <T> run(password: String? = null, work: suspend () -> T): T = prover.run(password, work)
}

/** The proof of a page or a dialog, and the place where it asks. */
@Composable
fun rememberProof(): Proof {
    val home = LocalHome.current
    val proof = remember(home) { Proof(home) }
    proof.ask?.let { ask ->
        // The page went away with the question: nobody will answer it.
        DisposableEffect(ask) { onDispose { ask.answer.complete(CancellationException("left")) } }
        Dialog({ ask.answer.complete(CancellationException("left")) }, DialogSize.Small) { ProofDialog(proof, ask) }
    }
    return proof
}

@Composable
private fun ProofDialog(proof: Proof, ask: Proof.Ask) {
    val twoStep = LocalHome.current.session.user?.twoStep == true
    var identity by remember { mutableStateOf(Identity()) }
    var failure by remember { mutableStateOf<Throwable?>(null) }
    DialogFrame(ASKS, COUNTS, actions = listOf(
        { CancelButton() },
        {
            WorkButton("Confirm", Kind.Primary) {
                failure = null
                try {
                    proof.prover.confirm(ask.password ?: identity.password, identity.code)
                    ask.answer.complete(null)
                } catch (e: CancellationException) { throw e } catch (e: Exception) {
                    // The password is the form's below: it says there that it is wrong.
                    if (ask.password != null && "password" in e.words) ask.answer.complete(e) else failure = e
                }
            }
        },
    )) {
        Column(verticalArrangement = Arrangement.spacedBy(20.dp)) {
            IdentityFields(identity, password = ask.password == null, code = twoStep) { identity = it; failure = null }
            ProblemNote(failure)
        }
    }
}

/** The password, and a code of the second step. */
@Composable
fun IdentityFields(identity: Identity, password: Boolean = true, code: Boolean = true, focuses: Boolean = true, change: (Identity) -> Unit) {
    if (!password && !code) return
    Column(verticalArrangement = Arrangement.spacedBy(20.dp)) {
        if (password) FormField("Password", wants = if (identity.password.isEmpty()) "Enter your password" else null) {
            Field("Password", identity.password, { change(identity.copy(password = it)) }, secure = true, focusesFirst = focuses)
        }
        if (code) FormField("Code from your app, or a recovery code", wants = if (identity.code.isBlank()) "Enter a code" else null) {
            Field("Code", identity.code, { change(identity.copy(code = it)) }, mono = true, focusesFirst = focuses && !password)
        }
    }
}

/**
 * What opens or closes the way to every backup asks for its person's password first (ADR 0079 in the main
 * repository); the device then stays confirmed for ten minutes. It asks inside the dialog itself.
 */
@Stable
class IdentityGate(internal val client: APIClient) {
    internal var asking by mutableStateOf(false)
        private set
    /** An installation from before an app could confirm keeps this to its dashboard. */
    internal var closed by mutableStateOf(false)
        private set
    private var waiting: CompletableDeferred<Unit>? = null

    /** Does it, or asks who it is first and then does it. It is cancelled when nobody answers. */
    suspend fun run(work: suspend () -> Unit) {
        try { return work() } catch (e: APIError) {
            if (e.onlyInDashboard && e.status == 403) { closed = true; throw CancellationException("dashboard") }
            if (e.status != 403 || e.code != "confirm_identity") throw e
        }
        asking = true
        try {
            CompletableDeferred<Unit>().also { waiting = it }.await()
            work()
        } finally { asking = false; waiting = null }
    }

    internal fun answer(yes: Boolean) { if (yes) waiting?.complete(Unit) else waiting?.cancel() }
}

/** A dialog's content, or the question of who it is in its place. */
@Composable
fun Identified(gate: IdentityGate, content: @Composable () -> Unit) {
    val home = LocalHome.current
    val dismiss = LocalDismiss.current
    val open = rememberOpener()
    if (gate.closed) DialogFrame("Only in the Dashboard", "This installation lets nobody but a person signed in to its dashboard change this.", actions = listOf(
        { DialogButton("Close", leaves = true) { dismiss() } },
        { MainButton("Open Dashboard") { open(home.dashboard("backups")); dismiss() } },
    )) else if (gate.asking) IdentityQuestion(gate, home.session.user?.twoStep == true) else content()
}

@Composable
private fun IdentityQuestion(gate: IdentityGate, twoStep: Boolean) {
    var identity by remember { mutableStateOf(Identity()) }
    var failure by remember { mutableStateOf<String?>(null) }
    var confirmed by remember { mutableStateOf(false) }
    DisposableEffect(gate) { onDispose { if (!confirmed) gate.answer(false) } }
    DialogFrame(ASKS, COUNTS, actions = listOf(
        { DialogButton("Cancel", leaves = true, enabled = !confirmed) { gate.answer(false) } },
        {
            WorkButton("Confirm", Kind.Primary) {
                try { gate.client.send("POST", "/me/confirm", identity.trimmed) } catch (e: CancellationException) { throw e } catch (e: Exception) { failure = e.said; return@WorkButton }
                confirmed = true
                gate.answer(true)
                // What was asked for is under way: this stays until it is done.
                while (gate.asking) delay(100)
            }
        },
    )) {
        Column(verticalArrangement = Arrangement.spacedBy(20.dp)) {
            IdentityFields(identity, code = twoStep) { identity = it; failure = null }
            RedLine(failure)
        }
    }
}
