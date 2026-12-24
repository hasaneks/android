package build.servera.app.push

import android.util.Base64
import build.servera.app.BuildConfig
import build.servera.app.model.Vault
import build.servera.app.model.client
import build.servera.core.Installation
import build.servera.core.attempt
import build.servera.core.push.Grants
import build.servera.core.push.PhoneNotifications
import build.servera.core.push.PushBox
import build.servera.core.push.notifyPhone
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.util.UUID

/**
 * Notifications on this phone (ADR 0077): the address the push service gives the app, a grant from the relay
 * for each installation, and a key each installation seals its notifications to. Turning them on asks the
 * push service for the address, the relay for a grant, and hands the installation the grant and the public
 * key. Whether the phone may notify is asked by the page before.
 */
object PushRegistry {
    class NoRelay : Exception("This build of the app has no notification relay.")

    private val transport get() = PushTransport.installed
    private val grants = Grants(BuildConfig.PUSH_RELAY)

    /** Whether this build can be told anything. */
    val possible: Boolean get() = transport != null && BuildConfig.PUSH_RELAY.isNotEmpty()

    /** Whether this phone has notifications on for the installation (it holds a grant for it). */
    fun isOn(installation: UUID): Boolean = grant(installation) != null

    private fun grant(of: UUID) = Vault.read("push-grant-$of")?.decodeToString()
    fun key(of: UUID): ByteArray? = Vault.read("push-key-$of")

    /** Turns notifications on for the installation, or brings them up to date; returns what it now sends this phone. */
    suspend fun turnOn(installation: Installation, events: List<String>? = null): PhoneNotifications = withContext(Dispatchers.IO) {
        val address = (transport ?: throw NoRelay()).address()
        // A grant the relay forgot is replaced.
        val grant = grant(installation.id)?.takeIf { grants.update(it, address) } ?: grants.create(address).also { Vault.save("push-grant-${installation.id}", it.toByteArray()) }
        val key = key(installation.id) ?: PushBox.makeKey().also { Vault.save("push-key-${installation.id}", it) }
        tell(installation, grant, key, events)
    }

    /** Changes which events the installation sends, with the grant and key the phone already has. */
    suspend fun update(installation: Installation, events: List<String>): PhoneNotifications = withContext(Dispatchers.IO) {
        val grant = grant(installation.id); val key = key(installation.id)
        if (grant == null || key == null) turnOn(installation, events) else tell(installation, grant, key, events)
    }

    private suspend fun tell(installation: Installation, grant: String, key: ByteArray, events: List<String>?) =
        installation.client().notifyPhone(BuildConfig.PUSH_RELAY, grant, Base64.encodeToString(PushBox.publicKey(key), Base64.NO_WRAP), events)

    /** Turns notifications off: the installation forgets the phone, the relay the grant, and the phone the key. */
    suspend fun turnOff(installation: Installation) {
        attempt { installation.client().delete("/devices/current/notifications") }
        drop(installation.id)
    }

    /** Drops the installation's grant at the relay and its key here (unpairing). */
    suspend fun drop(installation: UUID) = withContext(Dispatchers.IO) {
        val grant = grant(installation)
        Vault.delete("push-grant-$installation"); Vault.delete("push-key-$installation")
        if (grant != null) attempt { grants.drop(grant) }
        PushNotices.clear(installation)
    }

    /** The push service gave the phone another address (a restore, a reinstall): every grant follows it. */
    suspend fun moved(address: Map<String, String>, installations: List<UUID>) = withContext(Dispatchers.IO) {
        installations.forEach { id -> grant(id)?.let { attempt { grants.update(it, address) } } }
    }
}
