package build.servera.core.settings

import build.servera.core.APIClient
import build.servera.core.APIError
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.channels.ReceiveChannel
import kotlinx.coroutines.withTimeoutOrNull
import kotlinx.serialization.Serializable
import java.io.IOException
import java.net.URI
import java.net.URLDecoder
import java.security.MessageDigest
import java.security.SecureRandom
import java.util.Base64

/**
 * A passkey confirms what the password does (the server's ADR 0130). It belongs to the dashboard's address, which no
 * app can name as its own, so the dashboard asks for it in the browser and hands back a code. Only who made the
 * challenge can use that code (PKCE): one that comes from anywhere else is worth nothing. The verifier is in memory
 * alone, and leaves it only for the installation.
 */
class PasskeyConfirmation(val verifier: String = random()) {
    val challenge: String get() = text(MessageDigest.getInstance("SHA-256").digest(verifier.toByteArray()))
    override fun toString() = "PasskeyConfirmation"

    // Not of the network: these say themselves what to do.
    /** No passkey can be asked for from here: the password is. */
    class Unusable : Exception("Your passkey cannot be used from here.")
    class TooLate : Exception("This took too long. Confirm again.")

    companion object {
        /** The page works for five minutes, and its code for two more. */
        const val LASTS_MILLIS = 7 * 60_000L

        private fun random() = text(ByteArray(32).also(SecureRandom()::nextBytes))
        private fun text(bytes: ByteArray): String = Base64.getUrlEncoder().withoutPadding().encodeToString(bytes)

        private fun uri(link: String): URI? = runCatching { URI(link) }.getOrNull()
        /** The dashboard's page ends at `servera://confirmed?code=…`. */
        fun isAnswer(link: String): Boolean = uri(link).let { it?.scheme.equals("servera", ignoreCase = true) && it?.authority.equals("confirmed", ignoreCase = true) }
        fun code(link: String): String? {
            if (!isAnswer(link)) return null
            val value = uri(link)?.rawQuery.orEmpty().split('&').firstOrNull { it.startsWith("code=") }?.removePrefix("code=") ?: return null
            return runCatching { URLDecoder.decode(value, "UTF-8") }.getOrNull()?.ifEmpty { null }
        }

        /**
         * Whether the browser can ask at that address. Browsers use passkeys over HTTPS or on the computer itself, and a
         * name under localhost is the server only for an app on the same computer.
         */
        fun opens(page: String, server: String): Boolean {
            val at = uri(page) ?: return false
            val from = uri(server) ?: return false
            return when (at.scheme?.lowercase()) {
                "https" -> !at.host.isNullOrEmpty() && (!isLocal(at) || isLocal(from))
                "http" -> isLocal(at) && isLocal(from)
                else -> false
            }
        }

        private val loopback = Regex("""127(\.\d{1,3}){3}""")
        private fun isLocal(at: URI): Boolean = at.host?.lowercase().orEmpty().let { it == "localhost" || it.endsWith(".localhost") || loopback.matches(it) || it == "[::1]" }
    }
}

/**
 * The links of the dashboard's page on their way to who waits for one. Any app or page can send one: where nobody
 * waits nothing happens, and who waits asks the installation what it is worth.
 */
class PasskeyLinks {
    private val lock = Any()
    private var waiting: Channel<String>? = null

    /** Whether it was such a link: then it is nothing else. */
    fun arrived(link: String): Boolean {
        if (!PasskeyConfirmation.isAnswer(link)) return false
        synchronized(lock) { waiting }?.trySend(link)
        return true
    }

    /** One at a time: a new one takes the place of the last. */
    internal suspend fun <T> wait(work: suspend (ReceiveChannel<String>) -> T): T {
        val own = Channel<String>(8)
        synchronized(lock) { waiting = own }
        try { return work(own) } finally { synchronized(lock) { if (waiting === own) waiting = null } }
    }
}

/** What asks who it is. */
enum class ProofWay {
    Passkey, Password;

    companion object {
        /** `known`: a password the form had already is one the account's way in depends on, and no passkey stands in for it. */
        fun of(confirmsWithPasskey: Boolean?, known: String?): ProofWay = if (known == null && confirmsWithPasskey == true) Passkey else Password
    }
}

@Serializable private data class ConfirmPage(val url: String)

/**
 * For ten minutes this device may do what asks who it is. `open` shows the dashboard's page, and says whether it could.
 * `checks`: a code has come, and the
 * installation is asked about it. One that it refuses is told to `refused`, and ends nothing: another app may
 * have sent it, and the page's own is still to come.
 */
suspend fun APIClient.confirmWithPasskey(links: PasskeyLinks, open: suspend (String) -> Boolean, checks: () -> Unit = {}, refused: (IOException) -> Unit) = links.wait { arriving ->
    val own = PasskeyConfirmation()
    val page = try { call<ConfirmPage, Map<String, String>>("POST", "/me/confirm/browser", mapOf("challenge" to own.challenge)) } catch (e: APIError) {
        // The last one was removed, or works at another address only.
        throw if (e.status == 404 || e.status == 409) PasskeyConfirmation.Unusable() else e
    }
    if (!PasskeyConfirmation.opens(page.url, server) || !open(page.url)) throw PasskeyConfirmation.Unusable()
    withTimeoutOrNull(PasskeyConfirmation.LASTS_MILLIS) {
        while (true) {
            val code = PasskeyConfirmation.code(arriving.receive()) ?: continue
            checks()
            try { send("POST", "/me/confirm", body = mapOf("browserCode" to code, "verifier" to own.verifier)); break } catch (e: IOException) { refused(e) }
        }
        true
    } ?: throw PasskeyConfirmation.TooLate()
    Unit
}
