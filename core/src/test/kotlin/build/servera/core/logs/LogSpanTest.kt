package build.servera.core.logs

import build.servera.core.APIClient
import kotlinx.coroutines.runBlocking
import mockwebserver3.MockResponse
import mockwebserver3.MockWebServer
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import java.time.Instant
import java.time.LocalDate
import java.util.TimeZone
import java.util.UUID

/** What a log covers, and the map of its lines. */
class LogSpanTest {
    private val zone = TimeZone.getDefault()
    @Before fun here() = TimeZone.setDefault(TimeZone.getTimeZone("Europe/Istanbul"))
    @After fun back() = TimeZone.setDefault(zone)

    private val now = Instant.parse("2026-12-23T12:00:00Z")
    private fun name(from: String, until: String? = null) = LogSpan(from, until).name(now)

    @Test fun names() {
        assertEquals(listOf("Last hour", "Last 7 days", "Last 30 days", "Last 2 hours", "Last 15 minutes", "Last minute", "Last 90 seconds"), listOf("1h", "168h", "720h", "2h", "15m", "60s", "90s").map { name(it) })
        assertEquals("Since 14:00", name("2026-12-23T11:00:00Z"))
        assertEquals("14:00 – 14:30", name("2026-12-23T11:00:00Z", "2026-12-23T11:30:00Z"))
        assertEquals("14:00:05 – 14:30:00", name("2026-12-23T11:00:05Z", "2026-12-23T11:30:00Z"))
        assertEquals("20 Dec, 23:50 – 21 Dec, 00:10", name("2026-12-20T20:50:00Z", "2026-12-20T21:10:00Z"))
        assertEquals("20 Dec", name("2026-12-19T21:00:00Z", "2026-12-20T21:00:00Z"))
        assertEquals("19 Dec – 20 Dec", name("2026-12-18T21:00:00Z", "2026-12-20T21:00:00Z"))
        assertEquals("20 Dec, 14:00 – 24:00", name("2026-12-20T11:00:00Z", "2026-12-20T21:00:00Z"))
    }

    @Test fun spans() {
        assertEquals(7200L, LogSpan("2h").back)
        assertNull(LogSpan("2026-12-20T11:00:00Z").back)
        assertEquals(listOf("1h", "2h", "6h", "24h", "168h"), LogSpan("2h").offered.map { it.first.from })
        assertEquals(LogSpan.presets, LogSpan("60m").offered)
        assertTrue(LogSpan("1h").covers(now.minusSeconds(3000), now))
        assertFalse(LogSpan("1h").covers(now.minusSeconds(4000), now))
        val fixed = LogSpan(now.minusSeconds(60), now)
        assertEquals("2026-12-23T12:00:00.000Z", fixed.until)
        assertFalse("its end is not part of it", fixed.covers(now, now))
    }

    @Test fun typedTimes() {
        assertEquals(listOf(545, 545, 540, 1440, null, null, null), listOf("9:05", "0905", " 9 ", "24:00", "24:01", "9:60", "x").map(LogSpan::clock))
        val day = LocalDate.of(2026, 12, 20)
        assertEquals(Instant.parse("2026-12-20T06:05:00Z"), LogSpan.at(545, day))
        assertEquals(Instant.parse("2026-12-20T21:00:00Z"), LogSpan.at(1440, day))
    }

    @Test fun barsOfTheHistogram() {
        val bars = (0L until 4).map { LogSource.Bar(now.plusSeconds(it * 30), if (it == 1L) 0 else 5, 0) }
        assertEquals(30.0, LogBars.step(bars), 0.0)
        assertEquals(60.0, LogBars.step(bars.take(1)), 0.0)
        assertEquals(listOf(0, 1, 3, 3), listOf(-0.2f, 0.3f, 0.99f, 1.4f).map { LogBars.index(it, 4) })
        assertNull(LogBars.index(0.5f, 0))
        assertNull("nothing was written then", LogBars.picked(bars, 1..1))
        assertEquals(LogSpan(now, now.plusSeconds(30)), LogBars.picked(bars, 0..0))
        assertEquals(LogSpan(now.plusSeconds(30), now.plusSeconds(120)), LogBars.picked(bars, 1..3))
    }

    @Test fun whatIsAsked() = runBlocking {
        val server = MockWebServer().also { it.start() }
        val project = UUID.randomUUID()
        val service = UUID.randomUUID()
        fun answer(body: String, code: Int = 200) = server.enqueue(MockResponse.Builder().code(code).body(body).build())
        val source = LogSource(APIClient(server.url("/").toString(), "t"), project, mapOf("environment" to "e"), service)
        answer("""{"entries":[],"hasMore":false}""")
        source.page("a b", LogSpan("1h"), before = "c_1")
        assertEquals("/api/v1/projects/$project/logs?before=c_1&environment=e&from=1h&limit=300&q=a%20b&services=$service", server.takeRequest().target)
        answer("{}", 404)
        assertNull(source.around(7, 50))
        assertEquals("/api/v1/projects/$project/logs/7/context?environment=e&n=50", server.takeRequest().target)
        answer("""{"buckets":[{"ts":"2026-12-23T12:00:00Z","error":2,"info":3}]}""")
        assertEquals(listOf(LogSource.Bar(now, 5, 2)), source.bars("", LogSpan("1h"), 60))
        assertEquals("/api/v1/projects/$project/logs/histogram?environment=e&from=1h&services=$service&steps=60", server.takeRequest().target)
        server.close()
    }
}
