package build.servera.core

import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.Deferred
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.async
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch

/**
 * One press sends one request. The same change asked for again while it is on its way, or within a
 * double click, is the same press: it gets the same answer. What was refused is asked anew, and so is
 * everything after another change was sent, since that may have made the answer an old one. Once the double click is
 * over it is forgotten: what was sent may hold a password.
 */
class OnePress<T>(private val clock: () -> Long = System::nanoTime) {
    private inner class Sent(val what: List<Any>) {
        val at = clock()
        lateinit var task: Deferred<T>
        var ended = false
        var waiting = 1
    }

    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private val lock = Any()
    private var last: Sent? = null
    internal val keeps: Boolean get() = synchronized(lock) { last != null }

    suspend fun send(what: List<Any>, work: suspend () -> T): T {
        val sent = join(what, work)
        try {
            return sent.task.await()
        } catch (e: CancellationException) {
            leave(sent)
            throw e
        }
    }

    private fun join(what: List<Any>, work: suspend () -> T): Sent = synchronized(lock) {
        last?.let {
            if (it.what == what && (!it.ended || clock() - it.at < DOUBLE_CLICK_NANOS)) {
                it.waiting += 1
                return it
            }
        }
        val sent = Sent(what)
        sent.task = scope.async(start = CoroutineStart.LAZY) {
            try {
                val answer = work()
                synchronized(lock) { sent.ended = true }
                scope.launch { delay(DOUBLE_CLICK_MILLIS); synchronized(lock) { if (last === sent) last = null } }
                answer
            } catch (e: Throwable) {
                synchronized(lock) { if (last === sent) last = null }
                throw e
            }
        }
        last = sent
        sent.task.start()
        sent
    }

    /** Whoever asked is gone: with nobody left to hear the answer, the request ends too. */
    private fun leave(sent: Sent) = synchronized(lock) {
        sent.waiting -= 1
        if (sent.waiting == 0 && !sent.ended) {
            sent.task.cancel()
            if (last === sent) last = null
        }
    }

    companion object {
        /** How long the second half of a double click may take. */
        const val DOUBLE_CLICK_MILLIS = 500L
        private const val DOUBLE_CLICK_NANOS = DOUBLE_CLICK_MILLIS * 1_000_000
    }
}
