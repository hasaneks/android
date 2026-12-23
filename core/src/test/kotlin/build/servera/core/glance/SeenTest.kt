package build.servera.core.glance

import build.servera.core.Format
import build.servera.core.Json
import build.servera.core.push.FollowPace
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.time.Duration
import java.time.Instant
import java.util.UUID

/** What the widget may still say, and how often the phone asks. */
class SeenTest {
    private val at = Instant.parse("2026-12-23T11:05:00Z")
    private fun after(minutes: Long) = at.plus(Duration.ofMinutes(minutes))
    private val id = UUID.randomUUID()
    private val need = Glance.Need("api is down", "It ran out of memory", null, true, "/projects/1")
    private val fine = Glance(Glance.State.Fine, id, "home", facts = listOf("All 9 services online"))
    private val needs = Glance(Glance.State.Needs, id, "home", 1, listOf(need))

    @Test fun claimsNothingAfterTwoHours() {
        for (glance in listOf(fine, needs)) {
            assertEquals(glance, Seen(glance, at).shown(after(119)))
            val old = Seen(glance, at).shown(after(120))
            assertEquals(Glance.State.Unknown, old.state)
            assertEquals(listOf("Last seen at ${Format.time(at, false)}"), old.lines)
            assertEquals(id, old.installation); assertEquals("home", old.name)
            assertTrue(old.needs.isEmpty() && old.facts.isEmpty())
        }
    }

    /** What was not known says why as it did. */
    @Test fun keepsWhyItWasNotKnown() {
        for (state in listOf(Glance.State.Unknown, Glance.State.NotConnected)) {
            val glance = Glance(state, id, why = "Servera does not answer")
            assertEquals(glance, Seen(glance, at).shown(after(600)))
        }
    }

    @Test fun doesNotTrustAClockThatWasSetBack() {
        assertEquals(Glance.State.Unknown, Seen(fine, at).shown(after(-5)).state)
        assertTrue(Seen(fine, at).due(after(-5)))
    }

    @Test fun asksSoonerWhileSomethingIsWrong() {
        assertFalse(Seen(fine, at).due(after(15)))
        assertTrue(Seen(fine, at).due(after(29)))
        assertTrue(Seen(needs, at).due(after(15)))
        assertTrue(Seen(Glance(Glance.State.Unknown), at).due(after(15)))
    }

    @Test fun isKeptWhole() {
        val seen = Seen(needs, at)
        assertEquals(seen, Json.api.decodeFromString(Seen.serializer(), Json.api.encodeToString(Seen.serializer(), seen)))
    }

    @Test fun followsADeployLessAndLess() {
        fun wait(minutes: Long) = FollowPace.wait(Duration.ofMinutes(minutes))?.seconds
        assertEquals(listOf(4L, 10L, 10L, 30L, 30L), listOf(0L, 2, 9, 10, 59).map(::wait))
        assertNull(wait(60))
    }
}
