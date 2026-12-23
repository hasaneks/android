package build.servera.core.service

import build.servera.core.ServiceState
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.time.Instant
import kotlin.time.Duration.Companion.seconds

class BucketTest {
    private val now = Instant.parse("2026-12-23T12:00:00Z")
    private val well = BucketInfo(objects = 12)

    @Test fun asksOftenWhileSomethingIsUnderWay() {
        assertEquals(60.seconds, BucketInfo.pause(well, false))
        assertEquals(3.seconds, BucketInfo.pause(BucketInfo(), false))
        assertEquals(3.seconds, BucketInfo.pause(null, true))
        assertEquals(3.seconds, BucketInfo.pause(well, true))
        assertEquals(2.seconds, BucketInfo.pause(well.copy(backup = BucketInfo.Backup(restoreState = "running")), false))
    }

    @Test fun isBeingCreated() {
        assertTrue(BucketInfo.creating(true, false, ServiceState("down")))
        assertTrue(BucketInfo.creating(false, false, ServiceState("none", doing = "queued")))
        assertTrue(BucketInfo.creating(false, true, ServiceState("none")))
        assertFalse(BucketInfo.creating(false, true, ServiceState("down")))
        assertFalse(BucketInfo.creating(false, false, ServiceState("none")))
    }

    @Test fun saysHowItsBackupIs() {
        fun says(backup: BucketInfo.Backup, objects: Int = 12, failure: String? = null) = well.copy(objects = objects, backup = backup).let { BucketWords.of(it, backup, false, failure, now) }
        val made = BucketInfo.Backup(offsite = true, mirroredAt = now.minusSeconds(3 * 3600), mirroredObjects = 40)
        assertEquals("3 hr ago", says(made).value)
        assertEquals("None", says(BucketInfo.Backup(offsite = false)).value)
        assertEquals("Within the hour", says(BucketInfo.Backup(offsite = true)).value)
        assertEquals("Not backed up for 3 hr: Access denied", says(made.copy(mirrorError = "Access denied: <html><body>403</body></html>")).problem)
        assertEquals("Not backed up yet: no route", says(BucketInfo.Backup(offsite = true, mirrorError = "no route")).problem)
        assertEquals(BucketWords(problem = "The bucket is empty, but its backup has 40 objects", mend = BucketWords.Mend.Restore), says(made.copy(mirrorError = "it is empty"), 0))
        assertEquals("The restore stopped after 12 objects: the disk is full", says(made.copy(restoreState = "failed", restoreDetail = "The restore stopped after 12 objects: ENOSPC", reason = "the disk is full")).problem)
        assertEquals("Not backed up: busy", says(made, failure = "busy").problem)
    }

    @Test fun readsHowFarAMoveIs() {
        assertEquals(0.5, copied("Copying data, 512 MB of 1 GB")!!, 0.001)
        assertEquals(1.0, copied("3 GB of 1 GB")!!, 0.0)
        assertNull(copied("Checking the copy"))
        assertNull(copied("0 bytes of 0 bytes"))
        assertNull(copied(null))
    }

    @Test fun mountsInAFolderOfItsOwn() {
        assertNull(mountProblem("/data"))
        assertEquals("Start with a slash: /data.", mountProblem("data"))
        assertEquals("Use a folder of its own, like /data.", mountProblem("//"))
        assertEquals("Use a folder of its own, like /data.", mountProblem("/app/../etc"))
    }
}
