package build.servera.core.charts

import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import java.time.Instant
import java.util.TimeZone

class ChartScaleTest {
    private val zone = TimeZone.getDefault()
    @Before fun here() = TimeZone.setDefault(TimeZone.getTimeZone("Europe/Istanbul"))
    @After fun back() = TimeZone.setDefault(zone)

    private fun labels(max: Double, unit: ChartUnit) = ChartAxis.upTo(max, unit).ticks.map { it.label }

    @Test fun axesStepByRoundNumbers() {
        assertEquals(listOf("0", "1", "2", "3", "4"), labels(0.0, ChartUnit.Count))
        assertEquals(listOf("0", "20", "40", "60", "80", "100%"), labels(97.0, ChartUnit.Percent))
        assertEquals(listOf("0", "20", "40", "60", "80 MB"), labels(65.0 * 1_048_576, ChartUnit.Bytes))
        assertEquals(listOf("0", "0.01", "0.02", "0.03", "0.04", "0.05 vCPU"), labels(0.0, ChartUnit.Cores))
        assertEquals("25 is round, 2.5 is not", listOf("0", "25", "50", "75", "100", "125"), labels(110.0, ChartUnit.Count))
        assertEquals(listOf("0", "5k", "10k", "15k", "20k"), labels(17_000.0, ChartUnit.Count))
    }

    @Test fun aThousandHasTheNextName() {
        val second = ChartAxis.upTo(950.0, ChartUnit.Milliseconds)
        assertEquals("1.0 s", second.ticks.last().label)
        assertEquals(1000.0, second.top, 1e-9)
        assertTrue(labels(1000.0 * 1_048_576, ChartUnit.Bytes).last().endsWith(" GB"))
        assertEquals(ChartAxis.upTo(0.0, ChartUnit.Bytes), ChartAxis.upTo(Double.NaN, ChartUnit.Bytes))
    }

    @Test fun stretchesAndSteps() {
        assertEquals(listOf(1..2, 4..4), ChartSteps.runs(listOf(null, 1.0, 2.0, null, 3.0)))
        assertEquals(emptyList<IntRange>(), ChartSteps.runs(emptyList()))
        val start = Instant.parse("2026-12-23T10:00:00Z")
        val times = (0L..3).map { start.plusSeconds(it * 60) }
        assertEquals(2, ChartSteps.nearest(times, start.plusSeconds(70)) { it != 1 })
        assertEquals(1, ChartSteps.holding(start.plusSeconds(119), times, 60.0))
        assertNull(ChartSteps.holding(start.plusSeconds(240), times, 60.0))
        assertNull(ChartSteps.holding(start.minusSeconds(1), times, 60.0))
        assertEquals(listOf(1.0, null), ChartSteps.finished(listOf(1.0, 2.0)))
    }

    @Test fun namesOfSteps() {
        assertEquals(listOf(60.0, 3600.0, 0.5, 5400.0), listOf("1m0s", "1h0m0s", "500ms", "1h30m").map(ChartSteps::seconds))
        assertEquals(listOf("per minute", "per 5 min", "per hour"), listOf(30.0, 300.0, 3600.0).map(ChartSteps::per))
        val now = Instant.parse("2026-12-23T12:00:00Z")
        assertEquals("14:05", ChartSteps.name(Instant.parse("2026-12-23T11:05:00Z"), 60.0, now))
        assertEquals("14:05 – 14:10", ChartSteps.name(Instant.parse("2026-12-23T11:05:00Z"), 300.0, now))
        assertEquals("20 Dec, 23:00 – 00:00", ChartSteps.name(Instant.parse("2026-12-20T20:00:00Z"), 3600.0, now))
    }

    @Test fun timesAreRoundOnTheReadersClock() {
        val from = Instant.parse("2026-12-22T11:07:00Z")
        val day = TimeTicks(from, from.plusSeconds(86400), 5)
        assertEquals(listOf("18:00", "23 Dec", "06:00", "12:00"), day.at.map(day::name))
        val week = TimeTicks(from, from.plusSeconds(7 * 86400), 8)
        assertEquals(86400L, week.step)
        assertEquals("23 Dec", week.name(week.at.first()))
        val minute = TimeTicks(from, from.plusSeconds(60), 5)
        assertEquals("14:07:15", minute.name(minute.at[1]))
    }

    @Test fun marksNeverTouch() {
        val from = Instant.parse("2026-12-22T11:00:00Z")
        val marks = TimeTicks.marks(from, from.plusSeconds(3600), 340f) { 32f }
        assertTrue(marks.isNotEmpty() && marks.zipWithNext().all { (a, b) -> b.x - a.x > 40 })
        assertTrue(marks.all { it.x >= 16 && it.x <= 324 })
        assertTrue(TimeTicks.marks(from, from, 340f) { 32f }.isEmpty())
        // Over months not every week has room for its day.
        for (days in listOf(90L, 500L, 3500L)) {
            val long = TimeTicks.marks(from, from.plusSeconds(days * 86400), 234f) { 33f }
            assertTrue("$days", long.size > 1 && long.zipWithNext().all { (a, b) -> b.x - a.x > 40 })
        }
    }
}
