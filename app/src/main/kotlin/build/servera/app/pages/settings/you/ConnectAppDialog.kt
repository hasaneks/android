package build.servera.app.pages.settings.you

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import build.servera.app.model.LocalHome
import build.servera.app.pages.settings.ProblemNote
import build.servera.app.pages.settings.QRImage
import build.servera.app.pages.settings.rememberProof
import build.servera.core.APIError
import build.servera.core.attempt
import build.servera.core.settings.AccountDevice
import build.servera.core.settings.PairingCode
import build.servera.core.settings.onlyInDashboard
import build.servera.design.Clipboard
import build.servera.design.Corner
import build.servera.design.DialogFrame
import build.servera.design.Inks
import build.servera.design.Kind
import build.servera.design.Skeleton
import build.servera.design.Step
import build.servera.design.Text
import build.servera.design.WorkButton
import build.servera.design.now
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.delay
import kotlinx.coroutines.ensureActive
import java.time.Duration
import java.util.UUID
import kotlin.math.roundToInt

/** A code that signs one app in for two minutes: a phone scans it, a Mac opens it as a link. It closes when the app has arrived. */
@Composable
fun ConnectAppDialog(before: Set<UUID>, arrived: (AccountDevice) -> Unit) {
    val client = LocalHome.current.client
    val context = LocalContext.current
    val proof = rememberProof()
    var code by remember { mutableStateOf<PairingCode?>(null) }
    var failure by remember { mutableStateOf<Throwable?>(null) }
    val latest by rememberUpdatedState(arrived)

    suspend fun make() {
        failure = null
        try { code = proof.run { client.call("POST", "/account/devices/pairing") } }
        catch (e: CancellationException) { currentCoroutineContext().ensureActive(); failure = APIError(0, "The code needs your password.") }
        catch (e: Exception) { failure = e }
    }
    LaunchedEffect(Unit) {
        make()
        while (true) {
            delay(2000)
            attempt { client.get<List<AccountDevice>>("/account/devices") }?.firstOrNull { it.id !in before }?.let { return@LaunchedEffect latest(it) }
        }
    }

    DialogFrame("Connect Phone or Mac", "Scan the code with a phone, or open its link on a Mac.") {
        val wrong = failure
        if (wrong != null) Column(verticalArrangement = Arrangement.spacedBy(16.dp)) {
            ProblemNote(wrong)
            if (!wrong.onlyInDashboard) WorkButton("Try Again") { make() }
        } else {
            val made = code
            val time = now(Duration.ofSeconds(1))
            val left = made?.let { (Duration.between(time, it.expiresAt).toMillis() / 1000.0).roundToInt().coerceAtLeast(0) }
            Column(Modifier.fillMaxWidth(), Arrangement.spacedBy(20.dp), Alignment.CenterHorizontally) {
                Box(contentAlignment = Alignment.Center) {
                    if (made == null) Skeleton(220.dp, 220.dp, Corner.Card.dp)
                    else QRImage(made.link, "QR code that connects an app", 220.dp, Modifier.alpha(if (left == 0) 0.12f else 1f))
                    if (left == 0) WorkButton("New Code", Kind.Primary) { make() }
                }
                Text(if (left == 0) "This code has expired" else left?.let { "Works for ${it / 60}:${"%02d".format(it % 60)}" } ?: " ", Step.Body, ink = Inks.FgMuted, tabular = true)
                WorkButton("Copy Link", done = "Copied", enabled = made != null && left != 0) { made?.let { Clipboard.copy(context, it.link, secret = true) } }
            }
        }
    }
}
