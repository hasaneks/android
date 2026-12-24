package build.servera.core.glance

import build.servera.core.Installation
import build.servera.core.Unread
import build.servera.core.push.WorkNote
import kotlinx.coroutines.awaitCancellation
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.test.currentTime
import kotlinx.coroutines.test.runTest
import mockwebserver3.MockWebServer
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertSame
import org.junit.Assert.assertTrue
import org.junit.Test
import java.time.Duration
import java.time.Instant
import java.util.UUID

/** A widget keeps its answer for a quarter of an hour: one that was lost on the way is not it. */
class LookTest {
    @After fun online() { Unread.isOffline = { false } }

    private val id = UUID.randomUUID()
    private val fine = Glance(Glance.State.Fine, id)
    private val silent = Glance(Glance.State.Unknown, id, why = "Servera does not answer")
    private val before = Seen(fine, Instant.now().minus(Duration.ofMinutes(40)))
    private class Answers(vararg val all: Glance) { var asked = 0; fun next() = all[minOf(asked++, all.size - 1)] }

    @Test fun asksAgainBeforeItSaysThatNobodyAnswers() = runTest {
        val once = Answers(silent, fine)
        assertEquals(fine, Look.take(before, once::next).glance)
        assertEquals(2, once.asked)
        val twice = Answers(silent, silent, fine)
        assertEquals(fine, Look.take(before, twice::next).glance)
    }

    /** A server that is down is said to be, whatever was seen before. */
    @Test fun saysSilence() = runTest {
        val never = Answers(silent)
        assertEquals(silent, Look.take(before, never::next).glance)
        assertEquals(3, never.asked)
        assertEquals(8000, currentTime)
    }

    /** One that takes the question and never answers does not hold the widget up. */
    @Test fun doesNotWaitForeverWhenAskingAgain() = runTest {
        var asked = 0
        assertEquals(silent, Look.take(before) { if (asked++ > 0) awaitCancellation(); silent }.glance)
        assertEquals(2, asked)
        assertEquals(45_000, currentTime)
    }

    @Test fun doesNotBlameTheServerWithoutANetwork() = runTest {
        Unread.isOffline = { true }
        val never = Answers(silent)
        assertSame(before, Look.take(before, never::next))
        assertEquals(1, never.asked)
        for (kept in listOf(null, Seen(silent, Instant.now()))) assertEquals(listOf("This device is offline"), Look.take(kept, never::next).glance.lines)
    }

    @Test fun takesAnyAnswerAsItIs() = runTest {
        for (glance in listOf(Glance(Glance.State.Unknown, id, why = "The last check is too old"), Glance(Glance.State.NotConnected, id))) {
            val answers = Answers(glance)
            assertEquals(glance, Look.take(before, answers::next).glance)
            assertEquals(1, answers.asked)
        }
    }

    /** What the widget gets from a server that is not there is what is asked again. */
    @Test fun knowsSilenceWhenItSeesIt() = runBlocking {
        val gone = MockWebServer().run { start(); url("/").toString().also { close() } }
        assertTrue(Glance.load(Installation(id, gone, id, "", "", "1"), false, "t").silent)
        assertFalse(fine.silent)
    }

    @Test fun givesEveryWorkItsOwnNotification() {
        val numbers = (0 until 500).map { WorkNote.number(UUID(it.toLong(), 7)) }
        assertEquals(500, numbers.toSet().size)
        assertTrue(List(2000) { WorkNote.number(UUID.randomUUID()) }.all { it >= 1000 })
        assertNotEquals(WorkNote.number(UUID(1, 2)), WorkNote.number(UUID(1, 3)))
    }
}
