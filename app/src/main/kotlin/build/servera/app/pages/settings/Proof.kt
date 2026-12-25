package build.servera.app.pages.settings

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.Stable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.LifecycleResumeEffect
import androidx.lifecycle.lifecycleScope
import build.servera.app.frame.browseHere
import build.servera.app.model.InstallationHome
import build.servera.app.model.LocalApp
import build.servera.app.model.LocalHome
import build.servera.core.APIClient
import build.servera.core.APIError
import build.servera.core.settings.Identity
import build.servera.core.settings.PasskeyConfirmation
import build.servera.core.settings.ProofWay
import build.servera.core.settings.Prover
import build.servera.core.settings.confirmWithPasskey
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
import build.servera.design.WorkButton
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch

private const val ASKS = "Confirm It Is You"
private const val COUNTS = "It counts for ten minutes, on this device."

/**
 * Proves that the person at the phone is the account's owner: asks for a passkey, or the password (and the second step),
 * when the installation wants it, and the request runs again. Leaving the question cancels it.
 */
@Stable
class Proof(home: InstallationHome) {
    /** `password`: known already, because the form had it, so only the code is missing. The answer is null when confirmed. */
    internal class Ask(val password: String?) { val answer = CompletableDeferred<Exception?>() }

    internal var ask by mutableStateOf<Ask?>(null)
        private set
    /** The page or the dialog that asks is gone: nobody would see the question. */
    private var left = false
    internal val prover: Prover = Prover(home.client, { home.session.user?.twoStep == true }, ::question)

    private suspend fun question(password: String?) {
        if (left) throw CancellationException("left")
        // One answer counts for all that wait for it.
        val asked = ask?.takeIf { !it.answer.isCompleted } ?: Ask(password).also { ask = it }
        try { asked.answer.await()?.let { throw it } } finally {
            if (ask === asked) ask = null
            // Nobody else goes on waiting for a question that is gone. It does nothing once there is an answer.
            asked.answer.complete(CancellationException("left"))
        }
    }
    internal fun leave() { left = true; ask?.answer?.complete(CancellationException("left")) }

    /** Asks before the work, where the work takes away the page that would ask. */
    suspend fun first() = question(null)

    suspend fun <T> run(password: String? = null, work: suspend () -> T): T = prover.run(password, work)
}

/** The proof of a page or a dialog, and the place where it asks. */
@Composable
fun rememberProof(): Proof {
    val home = LocalHome.current
    val proof = remember(home) { Proof(home) }
    DisposableEffect(proof) { onDispose { proof.leave() } }
    proof.ask?.let { ask ->
        Dialog({ ask.answer.complete(CancellationException("left")) }, DialogSize.Small) { ProofDialog(proof, ask) }
    }
    return proof
}

@Composable
private fun ProofDialog(proof: Proof, ask: Proof.Ask) = WhoFrame(
    // At the press, not once the dialog is gone: an answer on its way counts no more.
    ask.password, cancel = { DialogButton("Cancel", leaves = true, enabled = !it) { ask.answer.complete(CancellationException("left")) } },
    confirm = { proof.prover.confirm(ask.password ?: it.password, it.code) },
    // The password is the form's below: it says there that it is wrong.
    refused = { e -> (ask.password != null && "password" in e.words).also { if (it) ask.answer.complete(e) } },
) { ask.answer.complete(null) }

/**
 * Asks who it is: for a passkey where one confirms, or for the password and its code. `known`: the password, because the
 * form had it, so only the code is missing. `refused` says whether it was told elsewhere. `done` returns once the question can go.
 */
@Composable
private fun WhoFrame(
    known: String?, cancel: @Composable (confirmed: Boolean) -> Unit, confirm: suspend (Identity) -> Unit, refused: (Exception) -> Boolean = { false }, done: suspend () -> Unit,
) {
    val home = LocalHome.current
    val app = LocalApp.current
    val context = LocalContext.current
    val user = home.session.user
    // The way it opened with stays, also when the account is read again under what is being typed.
    val first = remember { ProofWay.of(user?.confirmsWithPasskey, known) }
    var byPassword by remember { mutableStateOf(false) }
    val way = if (byPassword) ProofWay.Password else first
    var identity by remember { mutableStateOf(Identity()) }
    var failure by remember { mutableStateOf<Exception?>(null) }
    var confirmed by remember { mutableStateOf(false) }
    // Each press is a request of its own, and ends the one before. `away`: the dashboard's page is over the app.
    var pressed by remember { mutableIntStateOf(0) }
    var away by remember { mutableStateOf(false) }
    var opened by remember { mutableStateOf(false) }
    var checking by remember { mutableStateOf(false) }
    fun usePassword(why: Exception?) { byPassword = true; failure = why }

    // Gone, or on to the password: a code that comes then is nobody's.
    LaunchedEffect(pressed, byPassword) {
        if (pressed == 0 || byPassword) return@LaunchedEffect
        opened = false
        checking = false
        away = true
        try {
            home.client.confirmWithPasskey(app.passkeys, { page -> context.browseHere(page).also { opened = it } }, { checking = true }) { failure = it; checking = false; away = false }
            confirmed = true
            done()
        } catch (e: CancellationException) { throw e } catch (e: PasskeyConfirmation.Unusable) {
            // What was known of the passkeys is not so any more.
            home.saving.launch { home.session.load() }
            usePassword(e)
        } catch (e: Exception) { failure = e }
        checking = false
        away = false
    }
    // Closing the page is no error, and nothing tells of it: back here without an answer, it can be asked for again.
    LifecycleResumeEffect(opened) {
        val back = if (opened) lifecycleScope.launch { delay(BACK_MILLIS); away = false } else null
        onPauseOrDispose { back?.cancel() }
    }

    DialogFrame(ASKS, COUNTS, actions = listOfNotNull(
        { cancel(confirmed) },
        if (way == ProofWay.Passkey) { { DialogButton("Use Password Instead", Kind.Ghost, enabled = !confirmed) { usePassword(null) } } } else null,
        if (way == ProofWay.Passkey) { { WorkButton("Confirm with Passkey", Kind.Primary, goesOn = away || checking || confirmed) { failure = null; pressed++ } } }
        else { {
            WorkButton("Confirm", Kind.Primary) {
                failure = null
                try { confirm(identity) } catch (e: CancellationException) { throw e } catch (e: Exception) { if (!refused(e)) failure = e; return@WorkButton }
                confirmed = true
                done()
            }
        } },
    )) {
        Column(verticalArrangement = Arrangement.spacedBy(20.dp)) {
            if (way == ProofWay.Password) IdentityFields(identity, password = known == null, code = user?.twoStep == true) { identity = it; failure = null }
            ProblemNote(failure)
        }
    }
}

private const val BACK_MILLIS = 1500L

/**
 * The password in a dialog that sends it along with what it is about. Where a passkey confirms there is no field: the
 * installation answers `confirm_identity`, and `Proof` asks. Not for what changes a way into the account: that takes
 * the password only.
 */
@Composable
fun OwnerFields(identity: Identity, code: Boolean? = null, focuses: Boolean = true, change: (Identity) -> Unit) {
    val user = LocalHome.current.session.user
    val way = remember { ProofWay.of(user?.confirmsWithPasskey, null) }
    if (way == ProofWay.Password) IdentityFields(identity, code = code ?: (user?.twoStep == true), focuses = focuses, change = change)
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
    )) else if (gate.asking) IdentityQuestion(gate) else content()
}

@Composable
private fun IdentityQuestion(gate: IdentityGate) {
    var confirmed by remember { mutableStateOf(false) }
    DisposableEffect(gate) { onDispose { if (!confirmed) gate.answer(false) } }
    WhoFrame(null, cancel = { DialogButton("Cancel", leaves = true, enabled = !it) { gate.answer(false) } }, confirm = { gate.client.send("POST", "/me/confirm", it.trimmed) }) {
        confirmed = true
        gate.answer(true)
        // What was asked for is under way: this stays until it is done.
        while (gate.asking) delay(100)
    }
}
