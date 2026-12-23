package build.servera.core.backups

import build.servera.core.APIClient
import build.servera.core.APIError
import build.servera.core.backups.RecoveryState.Restore
import kotlinx.coroutines.runBlocking
import mockwebserver3.MockResponse
import mockwebserver3.MockWebServer
import mockwebserver3.SocketEffect
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.IOException
import java.net.ConnectException
import java.net.SocketException
import java.net.SocketTimeoutException
import java.net.UnknownHostException
import java.time.Instant

/**
 * A restore is asked for once and followed to its end: the cases of the dashboard's restoring.test.ts, and an
 * installation from before it answered at once.
 */
class RestoringTest {
    private val before = Instant.ofEpochSecond(1_790_000_000)
    private val began = before.plusSeconds(7200)
    private val mine = Restore("backup", startedAt = began)
    private val done = mine.copy(finishedAt = began.plusSeconds(300))
    private val old = Restore("backup", startedAt = before, finishedAt = before.plusSeconds(300))
    private val cut = SocketException("reset")

    /** Gives these answers in turn, and the last one from then on. */
    private class Says(private vararg val all: Any?) {
        var asked = 0
        fun next(): Restore? = when (val said = all[minOf(++asked, all.size) - 1]) { is IOException -> throw said; else -> said as Restore? }
    }

    /** How it ended: the restore, or what went wrong. */
    private fun ends(begin: Says, last: Says, tells: Boolean = false): Any? = runBlocking {
        try { Restoring.follow({ begin.next() }, { last.next() }, before, tells, pause = {}) } catch (_: Restoring.Unsure) { "unsure" } catch (e: IOException) { if (e === cut) "cut" else (e as? APIError)?.said }
    }

    @Test fun isAskedForOnceAndFollowedWhileServeraIsAway() {
        val begin = Says(null)
        assertEquals(done, ends(begin, Says(mine, cut, APIError(502, null), mine, done)))
        assertEquals(1, begin.asked)
    }

    @Test fun isFollowedWhenOnlyItsAnswerWasCutOff() {
        val begin = Says(cut)
        // While the server starts again, nothing at its address answers.
        assertEquals(done, ends(begin, Says(cut, ConnectException(), mine, done)))
        assertEquals(1, begin.asked)
    }

    @Test fun saysThatItNeverBeganWasRefusedOrFailed() {
        assertEquals("cut", ends(Says(cut), Says(old)))
        val silent = Says(cut)
        assertEquals("cut", ends(Says(cut), silent))
        assertEquals(40, silent.asked)
        val last = Says(mine)
        assertEquals("not now", ends(Says(APIError(409, "not now")), last))
        assertEquals(0, last.asked)
        assertEquals("damaged", ends(Says(null), Says(mine, done.copy(error = "damaged"))))
    }

    @Test fun saysThatARestartBrokeItOff() = assertTrue((ends(Says(null), Says(mine, null)) as String).startsWith("Servera restarted"))

    @Test fun takesTheWordOfAnOlderInstallation() {
        val last = Says(null)
        assertEquals(done, ends(Says(done), last))
        assertEquals(0, last.asked)
        // It cannot say whether one runs whose answer was cut off.
        assertEquals("unsure", ends(Says(cut), Says(null)))
        // A newer one that knows of none, after a restart as well, never began it.
        assertEquals("cut", ends(Says(cut), Says(null), tells = true))
        assertEquals("unsure", ends(Says(cut), Says(APIError(404, null))))
    }

    /** A restore may go on when only its answer was lost, and never began when the request did not arrive. */
    @Test fun theAnswerWasCutOff() {
        for (error in listOf(cut, SocketTimeoutException(), APIError(502, null), APIError(500, null), APIError(0, null))) assertTrue("$error", Restoring.isCut(error))
        for (error in listOf(ConnectException(), UnknownHostException(), APIError(409, "already restoring"))) assertFalse("$error", Restoring.isCut(error))
    }

    /** The network library would send it again when a kept connection breaks, or a proxy says to try again now. */
    @Test fun isSentOnce() = runBlocking {
        for (broken in listOf(MockResponse.Builder().onResponseStart(SocketEffect.CloseSocket()).build(), MockResponse(code = 503, headers = okhttp3.Headers.headersOf("Retry-After", "0")))) {
            MockWebServer().use { server ->
                server.start()
                val client = Restoring.once(APIClient(server.url("/").toString(), "t"))
                server.enqueue(MockResponse(body = "{}"))
                server.enqueue(broken)
                server.enqueue(MockResponse(body = "{}"))
                client.raw("/warm")
                val error = try { client.send("POST", "/backups/b1/restore", mapOf("wait" to "false")); null } catch (e: IOException) { e }
                assertTrue("$error", error != null && Restoring.isCut(error))
                assertEquals(2, server.requestCount)
                assertEquals("/api/v1/warm", server.takeRequest().target)
                assertEquals("/api/v1/backups/b1/restore?wait=false", server.takeRequest().target)
            }
        }
    }
}
