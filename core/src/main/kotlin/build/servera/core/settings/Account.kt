package build.servera.core.settings

import build.servera.core.APIClient
import build.servera.core.APIError
import build.servera.core.Format
import build.servera.core.Id
import build.servera.core.Time
import build.servera.core.words
import kotlinx.serialization.Serializable
import java.time.Instant
import java.util.UUID

/** A device the app is signed in on (GET /account/devices). */
@Serializable
data class AccountDevice(
    val id: Id, val name: String = "", val model: String = "", val createdAt: Time, val lastUsedAt: Time? = null,
    /** Whether the app on it has turned notifications on for this installation. */
    val notifications: Boolean? = null,
)

/** The account's passkeys (ADR 0111): `GET /account/passkeys`. */
@Serializable
data class AccountPasskeys(
    /** Where a browser can add one. Null: nowhere, as at a bare address. */
    val origin: String? = null,
    val passkeys: List<Passkey> = emptyList(),
) {
    @Serializable
    data class Passkey(
        val id: Id, val name: String,
        /** The dashboard's name it was made at: it works there only. */
        val host: String = "",
        val usable: Boolean = false, val createdAt: Time, val lastUsedAt: Time? = null,
    ) {
        val facts: List<String> get() = listOfNotNull("Added ${Format.ago(createdAt)}", if (usable) "For $host" else null)
        val note: String? get() = if (usable) null else "Made at $host. It does not work here."
    }

    /** How many there are, and how many of them work when that is not all. */
    val count: String get() = passkeys.count { it.usable }.let { if (it == passkeys.size) "$it" else "$it of ${passkeys.size} work here" }
    val canAdd: Boolean get() = !origin.isNullOrEmpty()
    /** Where there are none and none can be made there is nothing to show. */
    val shown: Boolean get() = canAdd || passkeys.isNotEmpty()
}

/** What `GET /me/security` says about signing in. */
@Serializable
data class AccountSecurity(
    val twoStep: Boolean = false,
    /** False for an account that an identity provider made: its second step is the provider's too. */
    val password: Boolean? = null,
    val recoveryCodesLeft: Int = 0,
    val sessions: List<Browser> = emptyList(),
    val providers: List<Provider>? = null,
    /** Why the email address cannot change; empty where it can, null where the installation does not say. */
    val emailFixed: String? = null,
) {
    @Serializable data class Browser(val id: String, val userAgent: String = "", val ip: String = "", val createdAt: Time, val lastSeenAt: Time? = null)
    @Serializable data class Provider(val id: Id, val kind: String = "", val name: String, val connected: Boolean = false)
}

/** A place the account is signed in: a browser, or this app on a phone or a computer. */
data class SignedIn(
    val id: String, val isApp: Boolean, val name: String, val shape: Shape, val current: Boolean, val lastSeen: Instant?,
    /** What tells it from another one like it, a line each. */
    val facts: List<String>,
) {
    enum class Shape { Laptop, Tablet, Phone }

    companion object {
        /** Everywhere the account is signed in: this device first, then by when each was last used. */
        fun all(browsers: List<AccountSecurity.Browser>, devices: List<AccountDevice>, here: UUID): List<SignedIn> {
            val seen = browsers.map { SignedIn(it.id, false, browserName(it.userAgent), browserShape(it.userAgent), false, it.lastSeenAt, listOf(it.ip, "Signed in ${Format.ago(it.createdAt)}")) }
            val apps = devices.map {
                SignedIn(it.id.toString(), true, "Servera on ${it.name}", appShape(it.model), it.id == here, it.lastUsedAt,
                    listOfNotNull(it.model, "Connected ${Format.ago(it.createdAt)}", if (it.notifications == true) "Gets notifications" else null))
            }
            return (seen + apps).sortedWith(compareByDescending<SignedIn> { it.current }.thenByDescending { it.lastSeen ?: Instant.MIN })
        }

        private val browsers = listOf(
            "Edg(e|A|iOS)?/" to "Edge", "OPR/|Opera" to "Opera", "SamsungBrowser/" to "Samsung Internet", "Firefox/|FxiOS/" to "Firefox", "Chrome/|CriOS/" to "Chrome", "Safari/" to "Safari",
        ).map { Regex(it.first) to it.second }
        private val systems = listOf(
            "iPhone" to "iPhone", "iPad" to "iPad", "Android" to "Android", "Macintosh|Mac OS X" to "Mac", "Windows" to "Windows", "CrOS" to "ChromeOS", "Linux" to "Linux",
        ).map { Regex(it.first) to it.second }

        /** "Safari on Mac", from what a browser calls itself; a program by its own name ("curl"). */
        fun browserName(agent: String): String {
            val system = systems.firstOrNull { it.first.containsMatchIn(agent) }?.second
            val browser = browsers.firstOrNull { it.first.containsMatchIn(agent) }?.second
            if (browser != null) return if (system == null) browser else "$browser on $system"
            val own = agent.substringBefore('/')
            return if (own.isEmpty() || own == "Mozilla" || own == agent) "Unknown browser" else own
        }

        private fun browserShape(agent: String) = when {
            "iPad" in agent || ("Android" in agent && "Mobile" !in agent) -> Shape.Tablet
            "iPhone" in agent || "Android" in agent -> Shape.Phone
            else -> Shape.Laptop
        }

        /** An app is paired with its device's model: "iPhone 17 Pro", "iPad Air", "MacBook Pro", "Google Pixel 11". */
        private fun appShape(model: String) = if (model.startsWith("Mac") || model.startsWith("iMac")) Shape.Laptop else if (model.startsWith("iPad") || "tablet" in model.lowercase()) Shape.Tablet else Shape.Phone
    }
}

/** The password, and a code of the second step. */
@Serializable
data class Identity(val password: String = "", val code: String = "") {
    val trimmed: Identity get() = copy(code = code.trim())
    override fun toString() = "Identity"
}

/**
 * Only the dashboard does this: a provider's sign-in needs a browser, an account may have no password to
 * confirm, and an older installation knows no way for an app to confirm one.
 */
val Throwable.onlyInDashboard: Boolean get() = this is APIError && (status == 403 || status == 409) && code != "confirm_identity" && "dashboard" in said.orEmpty()

/**
 * Proves that the person at an app is the account's owner. What changes how someone signs in is not done for
 * a phone that merely lies open: the installation answers `confirm_identity`, this asks for the password (and
 * the second step), and the request runs again. It holds for ten minutes.
 */
class Prover(
    private val client: APIClient, private val twoStep: () -> Boolean,
    /** Asks the person and confirms; with a `password` that is known already only the code is missing. Throws when it is refused or left. */
    private val ask: suspend (password: String?) -> Unit,
) {
    suspend fun confirm(password: String, code: String = "") = client.send("POST", "/me/confirm", Identity(password, code).trimmed)

    /** Runs `work`, and once more after the person has confirmed. */
    suspend fun <T> run(password: String? = null, work: suspend () -> T): T {
        try { return work() } catch (e: APIError) { if (e.code != "confirm_identity") throw e }
        if (password != null && !twoStep()) confirm(password) else ask(password)
        return work()
    }
}

/** Which field of a changed password the installation's words are about. */
enum class PasswordPart {
    Current, Next, All;
    companion object {
        fun of(error: Throwable): PasswordPart = error.words.lowercase().let { if ("new password" in it) Next else if ("password is not right" in it) Current else All }
    }
}

/** Another address to sign in with, for the password and a code of the second step (POST /me/email). */
@Serializable data class NewEmail(val email: String, val password: String, val code: String) { override fun toString() = "NewEmail" }
/** With an email server the address changes once the code mailed to it is entered; without one it has changed. */
@Serializable data class EmailAsked(val codeSent: Boolean = false)

/** The installation's words are about the new address, not about the email server's. */
val Throwable.ofNewAddress: Boolean get() = words.let { "address" in it && "server's address" !in it }

suspend fun APIClient.changeEmail(to: String, identity: Identity): EmailAsked = call("POST", "/me/email", identity.trimmed.let { NewEmail(to, it.password, it.code) })
suspend fun APIClient.confirmEmail(code: String) = send("POST", "/me/email/confirm", body = mapOf("code" to code.trim()))

@Serializable data class NewPassword(val current: String, val new: String)
@Serializable data class RecoveryCodes(val recoveryCodes: List<String> = emptyList())
/** What an authenticator app is set up with: the key by hand, or the link its QR code holds. */
@Serializable data class TwoStepSetup(val secret: String, val uri: String) {
    /** In groups that can be read and typed. */
    val grouped: String get() = secret.chunked(4).joinToString(" ")
}
/** The link that signs one app in, for two minutes. */
@Serializable data class PairingCode(val link: String, val expiresAt: Time)
