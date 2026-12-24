package build.servera.core

import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import java.util.UUID

/**
 * Turns the code of a pairing link into this phone's place on an installation. A code works once, so what it
 * gave is kept until everything else is known too: another try goes on from there instead of using it again.
 */
class Pairing {
    class Connected(val installation: Installation, val token: String)

    @Volatile private var given: Pair<PairingLink, PairResponse>? = null
    /** Keeping it and giving it back never cross: the phone would hold a token that was just taken away. */
    private val ending = Mutex()

    /** `keep`: has the phone hold on to it. Once begun it is carried to its end, whoever stopped waiting. */
    suspend fun connect(link: PairingLink, name: String, model: String, keep: suspend (Connected) -> Unit) {
        val paired = given?.takeIf { it.first == link }?.second ?: use(link, name, model)
        val me: Me = try { APIClient(link.server, paired.token).get("/me") } catch (e: APIError) {
            // The installation does not know the phone any more: there is nothing to go on from.
            if (e.signedOut) given = null
            throw e
        }
        val connected = Connected(Installation(paired.installationId, link.server, paired.deviceId, me.user.name, me.user.email, paired.version), paired.token)
        currentCoroutineContext().ensureActive()
        withContext(NonCancellable) {
            ending.withLock {
                if (given?.second !== paired) throw CancellationException("It was given back meanwhile")
                keep(connected)
                given = null
            }
        }
    }

    private suspend fun use(link: PairingLink, name: String, model: String): PairResponse {
        val paired: PairResponse = APIClient(link.server, null).call("POST", "/devices/pair", PairRequest(link.code, name, model))
        // The id the installation gives must be the one its QR code showed.
        if (paired.installationId != link.installationID) throw APIError(0, "The server is not the installation the code came from.")
        given = link to paired
        return paired
    }

    /** Nobody goes on with it: the installation is told, so that it does not list a phone that never came. */
    suspend fun leave() {
        val (link, paired) = ending.withLock { given.also { given = null } } ?: return
        attempt { APIClient(link.server, paired.token).delete("/account/devices/${paired.deviceId}") }
    }
}

/**
 * The installations as the phone finds them at its start. One whose token is there but cannot be opened at this
 * moment (a Keystore that does not answer) does not show, and is not forgotten either: it is saved with the
 * others, for the next start.
 */
class KeptInstallations(saved: List<Installation>, holds: (UUID) -> Boolean, opens: (UUID) -> Boolean) {
    val shown: List<Installation>
    private val waiting: List<Installation>
    init { saved.filter { holds(it.id) }.partition { opens(it.id) }.let { shown = it.first; waiting = it.second } }

    /** What to save while these show. One that was paired again meanwhile is in it once. */
    fun toSave(shown: List<Installation>): List<Installation> = shown.filter { !it.isDemo }.let { now -> now + waiting.filter { w -> now.none { it.id == w.id } } }
}
