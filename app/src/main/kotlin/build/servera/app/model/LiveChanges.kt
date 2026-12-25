package build.servera.app.model

import androidx.compose.runtime.Stable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import build.servera.core.APIClient
import build.servera.core.Json
import build.servera.core.LiveChange
import build.servera.core.LivePace
import build.servera.core.attempt
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.catch
import kotlinx.coroutines.launch
import kotlinx.coroutines.withTimeoutOrNull
import java.util.UUID

/**
 * What an AI agent, the CLI, a teammate or a finishing deploy changes appears while a screen is open: the
 * installation streams which project changed, and the screens that show it load again at once instead of on
 * their next poll. Changes that arrive together are taken as one batch. Where there is no stream (an older
 * installation, the demo) `wait` is a poll. Everything here runs on the main thread.
 */
@Stable
class LiveChanges(private val client: APIClient, private val scope: CoroutineScope) {
    /** The stream is open: screens can wait for a change rather than poll. */
    var connected by mutableStateOf(false)
        private set
    /** Grows with every batch. */
    var revision by mutableIntStateOf(0)
        private set

    private class Waiter(val project: UUID?) { val woken = CompletableDeferred<Unit>() }
    private val waiters = ArrayList<Waiter>()
    private var pending = ArrayList<LiveChange>()
    private var flush: Job? = null

    /** Follows the stream until it is cancelled, connecting again after a pause when it drops or is refused. */
    suspend fun run() {
        try {
            while (true) {
                client.events("/changes", onOpen = { scope.launch { opened() } }).catch { }.collect { event ->
                    if (event.name == "change") attempt { Json.api.decodeFromString(LiveChange.serializer(), event.data) }?.let(::receive)
                }
                // Back to polling: whoever waits looks now, then sleeps as before.
                if (connected) { connected = false; wake(null) }
                delay(15_000)
            }
        } finally { connected = false }
    }

    private fun opened() {
        if (connected) return
        connected = true
        // Things may have changed while the stream was down: everyone looks again.
        wake(null)
    }

    /**
     * Waits before a screen loads again: `seconds`, as its poll did, or, while the stream is open, until a
     * change touches `project` (any change when null), with a slower poll as a safety net. What is `busy` is
     * looked at as often as without a stream: not every end is told.
     */
    suspend fun wait(seconds: Long, project: UUID? = null, busy: Boolean = false) {
        if (!connected) return delay(seconds * 1000)
        val waiter = Waiter(project)
        waiters += waiter
        try { withTimeoutOrNull(LivePace.seconds(seconds, tells = true, busy) * 1000) { waiter.woken.await() } } finally { waiters -= waiter }
    }

    private fun receive(change: LiveChange) {
        pending += change
        flush?.cancel()
        flush = scope.launch {
            delay(250)
            val batch = pending
            pending = ArrayList()
            revision++
            // A change with no project (settings, servers) concerns every screen.
            wake(if (batch.any { it.project == null }) null else batch.flatMap { listOfNotNull(it.project, it.target) }.toSet())
        }
    }

    private fun wake(ids: Set<UUID>?) {
        for (waiter in waiters.toList()) if (ids == null || waiter.project == null || waiter.project in ids) waiter.woken.complete(Unit)
    }
}
