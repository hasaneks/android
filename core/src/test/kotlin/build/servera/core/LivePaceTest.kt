package build.servera.core

import org.junit.Test
import org.junit.Assert.assertEquals

class LivePaceTest {
    @Test fun `without a stream it is a poll`() {
        assertEquals(3, LivePace.seconds(3, tells = false, busy = false))
        assertEquals(3, LivePace.seconds(3, tells = false, busy = true))
    }

    @Test fun `with a stream a quiet screen looks seldom`() {
        assertEquals(60, LivePace.seconds(3, tells = true, busy = false))
        assertEquals(80, LivePace.seconds(20, tells = true, busy = false))
    }

    @Test fun `with a stream what is under way is looked at as often as without`() {
        assertEquals(2, LivePace.seconds(2, tells = true, busy = true))
        assertEquals(3, LivePace.seconds(3, tells = true, busy = true))
    }
}
