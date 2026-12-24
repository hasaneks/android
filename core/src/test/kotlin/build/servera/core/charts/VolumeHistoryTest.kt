package build.servera.core.charts

import build.servera.core.backups.BackupTime
import java.time.LocalDateTime
import java.time.ZoneId
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class VolumeHistoryTest {
    private val noon = LocalDateTime.of(2026, 6, 10, 12, 0).atZone(ZoneId.systemDefault()).toInstant()
    private fun history(vararg values: Double?) = VolumeHistory(values.indices.map { noon.plusSeconds(it * 3600L) }, values.toList(), 0.0, "last 6 hours")

    @Test fun grows() {
        assertEquals("+1 MB in the last 6 hours", history(0.0, null, 1_048_576.0).grew(null, noon))
        assertEquals("No change in the last 6 hours", history(5.0, 5.0).grew(null, noon))
        assertEquals("−1 MB in the last 6 hours", history(1_048_576.0, 9.0).ending(0.0).grew(null, noon))
        assertNull(history(null, 1.0).grew(null, noon))
        assertEquals(3600.0, history(1.0, 2.0).step, 0.0)
    }

    @Test fun saysSinceWhen() {
        val late = history(null, null, 1.0, 1.0)
        assertEquals("No change since today,\u00a014:00", late.grew(null, noon))
        // A step may begin before the volume was made.
        assertEquals("No change since today,\u00a014:20", late.grew(noon.plusSeconds(8400), noon))
        assertEquals("9\u00a0June,\u00a012:00", BackupTime.inSentence(noon.minusSeconds(86_400), noon.plusSeconds(86_400)))
        assertEquals("yesterday,\u00a012:00", BackupTime.inSentence(noon.minusSeconds(86_400), noon))
    }
}
