package build.servera.app.model

import androidx.biometric.BiometricManager
import androidx.biometric.BiometricManager.Authenticators.BIOMETRIC_WEAK
import androidx.biometric.BiometricManager.Authenticators.DEVICE_CREDENTIAL
import androidx.biometric.BiometricPrompt
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.core.content.ContextCompat
import androidx.fragment.app.FragmentActivity
import build.servera.design.Button
import build.servera.design.CancelButton
import build.servera.design.Dialog
import build.servera.design.DialogFrame
import build.servera.design.DialogSize
import build.servera.design.Kind
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.suspendCancellableCoroutine
import java.lang.ref.WeakReference
import kotlin.coroutines.resume

/**
 * Asks the owner (a fingerprint, a face or the screen lock) before an action that changes what runs, such as a
 * redeploy or a rollback. A phone with no screen lock has no owner to ask: the same question stands there as a
 * plain one.
 */
object OwnerCheck {
    private var activity = WeakReference<FragmentActivity>(null)
    fun attach(to: FragmentActivity) { activity = WeakReference(to) }

    private class Question(val reason: String) { val answer = CompletableDeferred<Boolean>() }
    private var asking by mutableStateOf<Question?>(null)

    /** `reason` says what is about to happen: "Redeploy api". `asked`: a dialog has just put the plain question, which is not put twice. */
    suspend fun confirm(reason: String, asked: Boolean = false): Boolean {
        val owner = activity.get() ?: return false
        val allowed = BIOMETRIC_WEAK or DEVICE_CREDENTIAL
        if (BiometricManager.from(owner).canAuthenticate(allowed) != BiometricManager.BIOMETRIC_SUCCESS) return asked || ask(reason)
        return suspendCancellableCoroutine { waits ->
            fun answer(yes: Boolean) { if (waits.isActive) waits.resume(yes) }
            val prompt = BiometricPrompt(owner, ContextCompat.getMainExecutor(owner), object : BiometricPrompt.AuthenticationCallback() {
                override fun onAuthenticationSucceeded(result: BiometricPrompt.AuthenticationResult) = answer(true)
                override fun onAuthenticationError(code: Int, words: CharSequence) = answer(false)
            })
            waits.invokeOnCancellation { owner.runOnUiThread { prompt.cancelAuthentication() } }
            prompt.authenticate(BiometricPrompt.PromptInfo.Builder().setTitle(reason).setAllowedAuthenticators(allowed).setConfirmationRequired(true).build())
        }
    }

    private suspend fun ask(reason: String): Boolean {
        val question = Question(reason)
        asking = question
        try { return question.answer.await() } finally { if (asking === question) asking = null }
    }

    /** The plain question, over everything. The activity draws it. */
    @Composable
    fun Host() {
        val question = asking ?: return
        Dialog({ question.answer.complete(false) }, DialogSize.Small) {
            // The button says what it does, as in every other question: "Redeploy".
            val verb = if (question.reason.startsWith("Put back")) "Put Back" else question.reason.substringBefore(' ')
            DialogFrame("${question.reason}?", actions = listOf({ CancelButton() }, { Button(verb, Kind.Primary, build.servera.design.Scale.Tall, fill = true) { question.answer.complete(true) } }))
        }
    }
}
