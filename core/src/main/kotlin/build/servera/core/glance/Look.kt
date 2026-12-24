package build.servera.core.glance

import build.servera.core.Unread
import kotlinx.coroutines.delay
import kotlinx.coroutines.withTimeoutOrNull
import java.time.Instant
import kotlin.time.Duration.Companion.seconds

/** One look for the widget. It stays for a quarter of an hour, so a single lost answer is not taken for silence. */
object Look {
    /** How long to wait before asking again: a private network may still be waking up with the phone. */
    private val PAUSES = listOf(2.seconds, 6.seconds)
    /** How long that may take in all: a server that takes the question and then says nothing would hold it up for minutes. */
    private val AGAIN = 45.seconds

    /**
     * What there is to see now. A phone without a network can say nothing of the installation: what was seen
     * before stays, with its own time, for as long as that may be claimed.
     */
    suspend fun take(kept: Seen?, load: suspend () -> Glance): Seen {
        var glance = load()
        withTimeoutOrNull(AGAIN) {
            for (pause in PAUSES) {
                if (!glance.silent || Unread.isOffline()) break
                delay(pause)
                glance = load()
            }
        }
        if (!glance.silent || !Unread.isOffline()) return Seen(glance, Instant.now())
        return kept?.takeIf { it.glance.state != Glance.State.Unknown } ?: Seen(glance.copy(why = "This device is offline"), Instant.now())
    }
}
