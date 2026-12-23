package build.servera.core.backups

import build.servera.core.JSONValue
import build.servera.core.ServiceConfig
import build.servera.core.Tone
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.time.Instant
import java.time.LocalDateTime
import java.time.ZoneId
import java.time.ZoneOffset

/** What a page of backups says, case by case as the dashboard's words.test.ts, reasons.test.ts and moments.test.ts. */
class BackupTest {
    private fun local(y: Int, mo: Int, d: Int, h: Int, m: Int = 0, s: Int = 0): Instant = LocalDateTime.of(y, mo, d, h, m, s).atZone(ZoneId.systemDefault()).toInstant()
    private val now = local(2026, 12, 22, 14, 20)
    private fun ago(hours: Number): Instant = now.minusSeconds((hours.toDouble() * 3600).toLong())

    private fun backup(hours: Number, kind: String = "logical", status: String = "succeeded", detail: String = "", finished: Number? = null, offsite: String = "uploaded", offsiteAt: Number? = null, offsiteDetail: String = "") =
        KeptBackup("$kind-$hours", kind, status, detail, "schedule", 1.0, ago(hours), ago(finished ?: (hours.toDouble() - 0.01)), offsite, offsiteAt?.let(::ago), offsiteDetail)

    private fun test(hours: Number, status: String, detail: String = "", tables: Int? = null, rows: Int? = null) =
        RestoreTest("$status-$hours", status, detail, tables, rows, null, ago(hours), if (status == "running") null else ago(hours))

    /** A schedule whose last run was 5 hours ago. */
    private val daily = ago(5).atZone(ZoneOffset.UTC).let { ServiceConfig.Backup(schedule = "${it.minute} ${it.hour} * * *") }

    private fun page(list: List<KeptBackup> = emptyList(), recovery: RecoveryState = RecoveryState(), tests: List<RestoreTest>? = emptyList(), unscheduled: Boolean = false, running: Boolean = true, away: ServerAway? = null, asked: Boolean = false) =
        Protection(list, recovery, tests, if (unscheduled) ServiceConfig.Backup() else daily, running, away, asked).headline(now)

    private fun plain(text: String?) = text?.replace('\u00a0', ' ')
    private fun facts(page: BackupHeadline) = page.facts.map { plain(it.text) }
    private fun day(hours: Number) = plain(BackupTime.inSentence(ago(hours), now))
    private fun since(hours: Number) = plain(BackupTime.sinceThen(ago(hours), now))
    private val pitr = RecoveryState(pitr = true, earliest = local(2026, 12, 12, 14, 2, 11))

    @Test fun saysFromWhenTheDataCanBeBroughtBack() {
        val whole = page(listOf(backup(5)), pitr, listOf(test(48, "succeeded")))
        assertEquals(Tone.Success, whole.tone)
        assertEquals("Can go back to any second since 12 December, 14:03", plain(whole.title))
        assertEquals(listOf("Test restore passed 2 days ago"), facts(whole))
        assertEquals("Can go back to any second since 11:50", plain(page(listOf(backup(1)), RecoveryState(pitr = true, earliest = ago(2.5))).title))

        val until = page(listOf(backup(5)), pitr.copy(binlog = RecoveryState.Log(true, ago(3), ago(2))), running = false)
        assertEquals(Tone.Neutral, until.tone)
        assertEquals("Can go back to any second from 12 December, 14:03 to ${day(3)}", plain(until.title))

        assertEquals("Backed up 5 hr ago", page(listOf(backup(5))).title)
        assertEquals(listOf("No test restore yet"), facts(page(listOf(backup(5)), RecoveryState(offsite = false))))
        // The row under it says that nothing is copied elsewhere; that a copy is still missing no row says.
        assertFalse(Regex("elsewhere|only").containsMatchIn(facts(page(listOf(backup(5, offsite = "none")), RecoveryState(offsite = false))).joinToString("")))
        assertTrue("Not copied elsewhere yet" in facts(page(listOf(backup(5, offsite = "none")))))
        assertTrue("Point-in-time recovery is starting" in facts(page(listOf(backup(5)), RecoveryState(pitr = true, archiving = true))))
    }

    @Test fun isNotGreenWhenTheScheduleFellBehind() {
        assertEquals(Tone.Warning, page(listOf(backup(80))).tone)
        assertEquals(listOf("No backups are scheduled"), facts(page(listOf(backup(80)), unscheduled = true)))
        assertEquals(listOf("The next one is made when it runs again", "No test restore yet"), facts(page(listOf(backup(80)), running = false)))
    }

    @Test fun saysAScheduleOfOnesOwnAsTheDashboardDoes() {
        assertEquals("Mondays at 03:00 UTC", BackupSchedule.words("0 3 * * 1"))
        assertEquals("30 1,13 * * 1-5 UTC", BackupSchedule.words(" 30 1,13 * * 1-5 "))
        assertEquals("Never", BackupSchedule.words(null))
    }

    @Test fun saysWhenThereIsNothingYet() {
        assertEquals("No backup yet", page().title)
        assertEquals("Not backed up", page(unscheduled = true).title)
        assertEquals("Making the first backup…", page(listOf(backup(0, status = "running"))).title)
        assertTrue(page(asked = true).busy)
        assertEquals("No backup yet", page(listOf(backup(1, kind = "base"))).title)
    }

    @Test fun saysThatAPartOfTheLogIsMissing() {
        val gap = pitr.copy(archiving = true, wholeSince = ago(200))
        assertEquals(listOf("Before that, a part of the log is missing", "Test restore passed 2 days ago"), facts(page(listOf(backup(5)), gap, listOf(test(48, "succeeded")))))
        assertEquals("Point-in-time recovery is starting again", facts(page(listOf(backup(5)), gap.copy(earliest = null))).first())
    }

    @Test fun troubleLeadsWithItsReasonAndWhatStillHolds() {
        val failed = backup(5, status = "failed", detail = "no space left on device")
        val one = page(listOf(failed, backup(29)))
        assertEquals(Tone.Danger, one.tone)
        assertEquals("The last backup failed", one.title)
        assertEquals("5 hr ago", one.aside)
        assertEquals("The server’s disk is full. Make room on it, then try again.", one.trouble?.reason)
        assertEquals(listOf("The newest good backup is from ${day(29)}."), facts(one))
        assertEquals(listOf("There is no good backup yet."), facts(page(listOf(failed))))
        assertEquals(listOf("You can still go back to any second since 12 December, 14:03."), facts(page(listOf(failed), pitr)))
        assertEquals(listOf("One passed 8 days ago."), facts(page(listOf(backup(5)), tests = listOf(test(3, "failed"), test(192, "succeeded")))))
        assertEquals(listOf("Testing again…"), facts(page(listOf(backup(5)), tests = listOf(test(0, "running"), test(3, "failed")))))
    }

    @Test fun whatGoesOnFailingSaysSinceWhen() {
        val list = listOf(backup(5, offsite = "failed", offsiteDetail = "refused"), backup(29, offsiteAt = 28))
        val copies = page(list)
        assertEquals("Copies elsewhere are failing", copies.title)
        assertNull(copies.aside)
        assertEquals(listOf("No backup has reached it since ${since(28)}."), facts(copies))
        assertEquals(listOf("No backup has reached it yet."), facts(page(list.take(1))))
        assertEquals(listOf("since ${since(28)}"), page(list, tests = listOf(test(3, "failed"))).more.map { plain(it.time(now)) })
        val wal = RecoveryState(walShipping = RecoveryState.Shipping(null, ago(4), "connect box:22: i/o timeout"))
        assertEquals(listOf("No changes have reached it since ${since(4)}."), facts(page(listOf(backup(5, offsiteAt = 5)), wal)))
    }

    @Test fun aFailedRestoreIsNewsForADayAndForAnHourWhereNothingChanged() {
        fun after(kind: String, error: String, hours: Number = 0.5) =
            page(listOf(backup(5)), RecoveryState(restore = RecoveryState.Restore(kind, startedAt = ago(hours), finishedAt = ago(hours), error = error)))
        assertEquals(listOf("The database itself was not changed."), facts(after("moment", "node is offline")))
        assertEquals("Its server is offline.", after("moment", "node is offline").trouble?.reason)
        assertEquals("The last import failed", after("import", "FATAL:  password authentication failed for user \"a\"").title)
        assertEquals("Backed up 5 hr ago", after("import", "FATAL:  password authentication failed for user \"a\"", 2).title)
        assertEquals("The last restore failed", after("backup", "out of disk", 2).title)
        assertEquals("Backed up 5 hr ago", after("backup", "out of disk", 25).title)
    }

    @Test fun saysWhereARestoreEndedThatCouldNotGoUpToItsMoment() {
        val restore = RecoveryState.Restore("moment", ago(2), ago(1), ago(1), short = true, reached = local(2026, 12, 22, 6, 54, 50))
        val short = RecoveryState(pitr = true, earliest = ago(60), restore = restore)
        val early = page(listOf(backup(5), backup(29, kind = "base")), short)
        assertEquals("The last restore ended early", early.title)
        assertEquals("The new database goes only up to today, 06:54:50: a part of the log is missing.", plain(early.trouble?.reason))
        assertEquals(listOf("From the next full copy on, any second can be reached again."), facts(early))
        assertEquals(listOf("Any second since ${since(0.5)} can be reached."), facts(page(listOf(backup(0.5, kind = "base", finished = 0.5), backup(5)), short)))
        assertEquals("The new database ends before the moment you chose: a part of the log is missing.", page(recovery = short.copy(restore = restore.copy(reached = null))).trouble?.reason)
    }

    @Test fun aRestoreLeadsWhileItRuns() {
        val doing = page(listOf(backup(5)), RecoveryState(restore = RecoveryState.Restore("moment", local(2026, 12, 22, 14, 2, 11), ago(0.05))))
        assertTrue(doing.busy)
        assertEquals("Restoring…", doing.title)
        assertEquals(listOf("A new database, as it was today, 14:02:11", "Started 3 min ago"), facts(doing))
    }

    @Test fun aServerThatDoesNotAnswerIsNeverGreen() {
        val on = RecoveryState(pitr = true, earliest = ago(100))
        val heard = page(listOf(backup(3)), on, running = false, away = ServerAway("node2", ago(1)))
        assertEquals(Tone.Neutral, heard.tone)
        assertEquals("Can go back to any second from ${since(100)} to ${day(1)}", plain(heard.title))
        assertEquals(listOf("node2 does not answer", "No test restore yet"), facts(heard))
        assertEquals("Backed up 3 hr ago", page(listOf(backup(3)), on, running = false, away = ServerAway("node2")).title)
        assertEquals(listOf("node2 does not answer: nothing can be restored until it does."), facts(page(listOf(backup(3, status = "failed", detail = "x")), on, running = false, away = ServerAway("node2", ago(1)))))
    }

    @Test fun givesAReasonOnce() {
        val gone = "the database was not running on its server"
        val said = page(listOf(backup(1, status = "failed", detail = gone), backup(2, kind = "base", status = "failed", detail = gone)), RecoveryState(pitr = true), listOf(test(3, "failed", "the checksum is wrong")))
        assertEquals("The database was not running on its server", said.trouble?.reason)
        assertEquals(listOf("", "The checksum is wrong"), said.more.map { it.reason })
    }

    @Test fun theFirstStepMendsWhatIsWrong() {
        val good = BackupReach(good = backup(5))
        val none = BackupReach()
        fun step(t: BackupTrouble.Kind?, can: BackupReach, scheduled: Boolean = true, storage: Boolean = true, restore: Boolean = true) = Protection.firstStep(t, can, scheduled, storage, restore)
        assertEquals(BackupStep.Base, step(BackupTrouble.Kind.Base, none))
        assertEquals(BackupStep.Test, step(BackupTrouble.Kind.Test, good))
        assertEquals(BackupStep.Copy, step(BackupTrouble.Kind.Copy, good))
        assertEquals(BackupStep.Restore, step(BackupTrouble.Kind.Log, good, storage = false))
        assertEquals(BackupStep.Backup, step(null, none))
        assertEquals(BackupStep.Daily, step(BackupTrouble.Kind.Backup, none, scheduled = false))
        assertEquals(BackupStep.Restore, step(BackupTrouble.Kind.Restore, BackupReach(from = ago(50))))
        assertNull(step(null, good, restore = false))
    }

    @Test fun countsWhatTheEngineKeeps() {
        assertEquals("28 tables, 1,330 rows", test(1, "succeeded", tables = 28, rows = 1330).counted("postgres"))
        assertEquals("2 collections, 301 documents", test(1, "succeeded", tables = 2, rows = 301).counted("mongo"))
        assertEquals("5 keys", test(1, "succeeded", tables = 0, rows = 5).counted("redis"))
        assertNull(test(1, "succeeded", tables = 0, rows = 0).counted("redis"))
    }

    /** What is as Servera does it by itself is left out, and what is not of backups stays. */
    @Test fun writesItsRules() {
        val config = JSONValue.parse("""{"a":1,"backup":{"schedule":"17 3 * * *","pitr":false,"other":2}}""")
        val rules = backupRules(config)
        assertEquals(ServiceConfig.Backup(schedule = "17 3 * * *", pitr = false), rules)
        assertEquals(JSONValue.parse("""{"a":1,"backup":{"retentionDays":7,"pause":true,"other":2}}"""), ServiceConfig.Backup(schedule = "", retentionDays = 7, pause = true).write(config))
        assertEquals(config, rules.write(config))
    }

    // Reasons

    @Test fun saysWhySomethingFailed() = listOf(
        "dump exited with code 1: pg_dump: error: could not write to file: No space left on device" to "The server’s disk is full. Make room on it, then try again.",
        "restore failed: exit 1: pg_restore: error: could not execute query: ERROR:  extension \"vector\" is not available" to "The extension vector is missing in the database’s image.",
        "could not access file \"\$libdir/postgis\": No such file" to "The extension postgis is missing in the database’s image.",
        "dump exited with code 137: " to "It was stopped from outside, most likely for lack of memory.",
        "dump exited with code 1: pg_dump: error: could not receive data from WAL stream" to "Could not receive data from WAL stream",
        "dump exited with code 1: " to "The server gave no reason.",
        "node1 keeps this backup and is offline" to "node1 keeps this backup and is offline",
        "the backup's file on this server is damaged, and its copy elsewhere could not be read: s3 get backups/e/s/20261222T054508Z.dump.age: 507 Insufficient Storage" to
            "The backup’s file on this server is damaged, and its copy elsewhere could not be read: 507 Insufficient Storage",
        "replay the binary log: binlog.000006: the backup's file is not on this server, and its copy elsewhere could not be read: decrypt b/e/s/binlog.000006.age: Please reduce your request rate." to
            "A file of the log is not on this server, and its copy elsewhere could not be read: the storage is too busy right now.",
    ).forEach { (error, words) -> assertEquals(words, BackupReason.of(error)) }

    @Test fun saysWhyAnImportFailed() = listOf(
        Triple("pg_dump: error: connection to server at \"db.example.com\" (203.0.113.7), port 5432 failed: Connection refused", "The other database refuses the connection. Check its address and its port.", true),
        Triple("ERROR 2005 (HY000): Unknown MySQL server host 'no-such.test' (-2)", "There is no server named no-such.test.", true),
        Triple("Could not connect to Valkey at no-such.test:6379: Name does not resolve", "There is no server named no-such.test.", true),
        Triple("ERROR 2003 (HY000): Can't connect to MySQL server on 'h:1' (110)", "The other database does not answer. Check its address, and that it lets this server in.", true),
        Triple("nothing was changed: ERROR 1045 (28000): Access denied for user 'a'@'10.0.0.1' (using password: YES)", "The other database refuses this user or password.", true),
        Triple("pg_dump: error: aborting because of server version mismatch pg_dump: detail: server version: 18.1 (Debian 18.1-1.pgdg13+1); pg_dump version: 17.6", "The other database is PostgreSQL 18, this one 17. It can only be copied into one that is as new.", true),
        Triple("psql: error: connection to server at \"127.0.0.1\", port 5432 failed: Connection refused", "The database did not answer.", false),
        Triple("safety backup failed, nothing was copied: write x: no space left on device", "What it holds now could not be backed up first. The server’s disk is full. Make room on it, then try again.", true),
    ).forEach { (error, words, unchanged) -> assertEquals(BackupReason.Failure(words, unchanged), BackupReason.restore("import", error)) }

    @Test fun checksAnAddressForWhatCanBeSeenInIt() {
        assertNull(BackupReason.address("postgres://u:p%40@db.example.com:5432/shop?sslmode=require", "postgres"))
        assertNull(BackupReason.address("mongodb+srv://u:p@cluster0.example.net", "mongo"))
        assertNull(BackupReason.address("redis://:p@[2001:db8::1]:6379", "redis"))
        assertEquals("It begins with postgresql://", BackupReason.address("mysql://u:p@h/x", "postgres"))
        assertEquals("It names no server", BackupReason.address("postgresql://u:p@:5432/x", "postgres"))
        assertEquals("localhost is this database itself: enter an address its server can reach", BackupReason.address("postgresql://u:p@localhost:5432/x", "postgres"))
        assertEquals("postgres.railway.internal only works inside Railway: use DATABASE_PUBLIC_URL", BackupReason.address("postgresql://u:p@postgres.railway.internal:5432/railway", "postgres", "DATABASE_PUBLIC_URL"))
    }

    // Moments

    @Test fun theBackupOfAMomentIsTheOneMadeInThatSecond() {
        val at = local(2026, 12, 22, 3)
        fun made(date: Instant, kind: String = "logical", status: String = "succeeded") = KeptBackup("$date", kind, status, createdAt = date, finishedAt = date)
        val list = listOf(made(at.plusMillis(400)), made(at.plusSeconds(3600), status = "failed"), made(at.plusSeconds(7200), kind = "base"))
        assertEquals(list[0], list.at(at.plusSeconds(1)))
        for (other in listOf(0L, 3600, 7200)) assertNull(list.at(at.plusSeconds(other)))
    }

    @Test fun aRestoredDatabaseIsNamedByItsMoment() {
        fun name(of: String, at: Instant) = Clocks.restoredName(of, at, now)
        val noon = local(2026, 12, 22, 12)
        assertEquals("11:56 PostgreSQL", name("PostgreSQL", local(2026, 12, 22, 11, 56, 40)))
        assertEquals("21 Dec 23:05 PostgreSQL", name("PostgreSQL", local(2026, 12, 21, 23, 5)))
        // Restored again, it is still of the same one.
        assertEquals("12:00 PostgreSQL", name("21 Dec 23:05 PostgreSQL", noon))
        assertEquals("12:00 PostgreSQL", name("20 Dec 05:20 UTC PostgreSQL", noon))
        assertEquals("12:00 PostgreSQL", name(name("PostgreSQL", local(2026, 9, 3, 4, 5)), noon))
    }

    @Test fun readsATimeAsPeopleTypeIt() {
        fun read(text: String) = Clocks.parse(text)?.toString()
        assertEquals(listOf("14:02", "14:02:11", "14:02", "09:05", "14:02", "00:30", "14:02:11", "02:00"), listOf("14:02", "14:02:11", "1402", "9.05", "2:02 pm", "12.30 a.m.", "140211", "2 am").map(::read))
        assertTrue(listOf("", "2", "25:00", "14:60", "13 pm", "x").all { read(it) == null })
    }

    /** What stands above a chosen moment came later, and a hand between the lines finds the moment it points at. */
    @Test fun partsTheLinesAtAMoment() {
        val span = MomentSpan(ago(30), now)
        val around = DeployedAround(listOf("api" to listOf(PastDeployment("d1", "active", createdAt = ago(2), startedAt = ago(2)), PastDeployment("d2", "failed", createdAt = ago(3)))))
        val list = around.happenings(listOf(backup(4), backup(5), backup(1, status = "failed")), span)
        // The one that never ran changed nothing, and of backups with nothing between them the newest stands for all.
        assertEquals(listOf("d1", "logical-4"), list.map { it.id })
        assertEquals(ago(2).minusSeconds(1), list.firstMoment(span))
        val timeline = MomentTimeline(list, span, null, now, ends = false)
        assertEquals(listOf("end", "d1", "logical-4", "start"), timeline.lines.filter { it.told }.map { it.id })
        assertEquals(timeline.lines.indexOfFirst { it.id == "d1" } + 1, timeline.after(list.firstMoment(span)))
        assertEquals(span.to, timeline.moment(1.5, span))
        assertEquals(span.from, timeline.moment(99.0, span))
        assertEquals(ago(1), timeline.moment(2.0, span))
    }

    @Test fun namesTheStorageElsewhere() {
        fun s3(endpoint: String) = BackupTarget("s3", s3 = BackupTarget.Storage(endpoint))
        assertEquals("Hetzner", BackupTarget("sftp", BackupTarget.Host("u1234.your-storagebox.de")).short)
        assertEquals("nas.example.com", BackupTarget("sftp", BackupTarget.Host("nas.example.com")).name)
        assertEquals("Backblaze", s3("s3.eu-central-003.backblazeb2.com").short)
        assertEquals("Amazon S3", s3("s3.eu-west-1.amazonaws.com").name)
        assertEquals("Cloudflare R2", s3("abc123.r2.cloudflarestorage.com").name)
        assertEquals("minio.example.com", s3("minio.example.com").name)
    }
}
