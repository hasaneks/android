package build.servera.core.database

import build.servera.core.JSONValue
import build.servera.core.JSONValue.Bool
import build.servera.core.JSONValue.Str
import build.servera.core.Json
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.time.Duration
import java.time.Instant
import java.time.LocalDateTime
import java.time.ZoneId
import java.util.UUID

/** Tables that disappeared from a database: what is said of them, and of the way back. */
class LostTablesTest {
    private val db = UUID.randomUUID()
    private val copy = UUID.randomUUID()
    private val now = day(14, 5)
    private val detail = "users, orders, payments and 11 more, about 104,000 rows. A deploy of api was running."

    private fun day(hour: Int, minute: Int, second: Int = 0): Instant = LocalDateTime.of(2026, 12, 22, hour, minute, second).atZone(ZoneId.systemDefault()).toInstant()

    private fun loss(vararg over: Pair<String, JSONValue>): DataLoss {
        val fields = linkedMapOf<String, JSONValue>(
            "id" to Str(UUID.randomUUID().toString()), "serviceId" to Str(db.toString()), "service" to Str("postgres"), "state" to Str("open"), "quiet" to Bool(false),
            "title" to Str("14 tables disappeared from postgres"), "detail" to Str(detail), "happenedAt" to Str(day(14, 2, 11).toString()), "exact" to Bool(true),
        )
        fields += over
        return Json.api.decodeFromJsonElement(DataLoss.serializer(), JSONValue.Obj(fields).element())
    }

    private fun copied(state: String = "ready", detail: String? = null) =
        "copy" to JSONValue.obj("state" to Str(state), "serviceId" to Str(copy.toString()), "startedAt" to Str("2026-12-22T14:04:00Z")).with("detail", JSONValue.text(detail.orEmpty()))
    private fun back(state: String, detail: String = "") = "bringBack" to JSONValue.obj("state" to Str(state)).with("detail", JSONValue.text(detail))

    private fun title(vararg over: Pair<String, JSONValue>, later: Long = 0, elsewhere: Boolean = false) =
        LossWords.of(loss(*over), now.plus(Duration.ofDays(later)), elsewhere).title.replace('\u00a0', ' ')
    private fun words(vararg over: Pair<String, JSONValue>) = LossWords.of(loss(*over), now)

    @Test fun saysWhatAndWhen() {
        assertEquals("14 tables disappeared at 14:02", title())
        assertEquals("14 tables disappeared around 14:02", title("exact" to Bool(false)))
        assertEquals("14 tables disappeared yesterday at 14:02", title(later = 1))
        assertEquals("14 tables disappeared on 22 December at 14:02", title(later = 3))
        assertEquals("14 tables disappeared on 22 December 2026 at 14:02", title(later = 30))
        assertEquals("14 tables disappeared from postgres at 14:02", title(elsewhere = true))
        assertEquals("The table users lost its rows at 14:02", title("title" to Str("The table users in postgres lost its rows")))
        val words = words()
        assertTrue(words.note == detail && words.step == LossWords.Step.Reopen && !words.busy && !words.failed)
    }

    @Test fun speaksOfOneThingAsIt() {
        val one = loss("title" to Str("The table users disappeared from postgres"), copied())
        assertEquals("It", one.them)
        assertEquals("It is open again in a copy beside this database.", LossWords.of(one, now).note)
        assertEquals("Them", loss().them)
    }

    @Test fun saysWhyThereIsNoButton() {
        val words = words("problem" to Str("The log of that time is gone"))
        assertTrue(words.step == null && words.note == detail && words.problem == "The log of that time is gone.")
    }

    @Test fun followsTheCopyThenTheWayBack() {
        val preparing = words(copied("preparing"))
        assertTrue(preparing.step == LossWords.Step.Reopen && preparing.busy)
        val failed = words(copied("failed", "base backup checksum mismatch"))
        assertTrue(failed.note == "The copy could not be made: base backup checksum mismatch." && failed.failed && failed.step == LossWords.Step.Reopen)
        val ready = words(copied("ready", "The last second is missing"))
        assertTrue(ready.note == "They are open again in a copy beside this database. The last second is missing." && ready.step == LossWords.Step.Back && !ready.busy)
        val running = words(copied(), back("running"))
        assertTrue(running.note == "They are being brought back." && running.step == LossWords.Step.Back && running.busy)
        val stuck = words(copied(), back("failed", "the disk is full"))
        assertTrue(stuck.note == "They could not be brought back: the disk is full." && stuck.failed && stuck.step == LossWords.Step.Back)
    }

    @Test fun waitsHereAndOnTheCopy() {
        val mine = loss()
        val looked = loss("state" to Str("copied"), "endedWhy" to Str("looked"), "serviceId" to Str(UUID.randomUUID().toString()), copied())
        val all = listOf(mine, loss("quiet" to Bool(true)), loss("state" to Str("dismissed")), looked)
        assertEquals(listOf(mine), all.openIn(db))
        assertEquals(looked, all.missing(copy))
        val back = listOf(loss(copied(), "endedWhy" to Str("back")))
        assertNull(back.missing(copy))
        assertEquals(back[0], back.broughtBack(copy))
        assertNull(back.broughtBack(db))
        assertNull(all.broughtBack(copy))
        assertEquals(
            listOf("The lost tables are back in postgres", "The lost table is back in postgres", "The lost database is back in postgres"),
            listOf("14 tables disappeared from postgres", "The table users in postgres lost its rows", "The database shop disappeared from postgres").map { loss("title" to Str(it)).backIn },
        )
        assertNull(listOf(loss(copied("preparing"))).missing(copy))
    }

    private fun table(name: String, action: String, schema: String = "public", database: String = "app") = BackPlan.Table(database, schema, name, action)
    private fun plan(vararg tables: BackPlan.Table, keys: Boolean = false, problem: String? = null) =
        BackPlan(tables.toList(), if (keys) listOf(BackPlan.Other("foreign key")) else emptyList(), problem)

    @Test fun saysWhatBringingThemBackDoes() {
        assertEquals(
            "2 tables are created again, with everything they held then. It is all or nothing, and nothing else in postgres changes.",
            plan(table("a", "create"), table("b", "create")).words("postgres"),
        )
        assertTrue(plan(table("a", "create"), table("b", "fill")).words("postgres").startsWith("1 table is created again and 1 is filled, with"))
        assertEquals(
            "1 empty table is filled, with everything it held then. It is all or nothing, and nothing else in postgres changes. Writes to the table that is filled wait until it is done.",
            plan(table("b", "fill")).words("postgres"),
        )
        assertEquals(
            "2 tables are created again, with everything they held then. It is all or nothing. Their foreign keys to and from other tables come back too, and writes to those wait until it is done.",
            plan(table("a", "create"), table("b", "create"), keys = true).words("postgres"),
        )
        assertTrue("Its foreign keys" in plan(table("a", "create"), keys = true).words("postgres"))
        // MySQL has no schemas, and cannot make tables and fill others in one go.
        val gone = table("a", "create", schema = "")
        assertTrue(
            "Those that are gone come back first, all or none, and the empty ones are filled right after, and nothing else in mysql changes." in
                plan(gone, table("b", "fill", schema = "")).words("mysql"),
        )
        assertTrue("It is all or nothing" in plan(gone).words("mysql"))
        assertEquals("a", plan(gone).name(gone))
        assertEquals("There is nothing to bring back.", plan(table("b", "skip"), problem = "there is nothing to bring back").words("postgres"))
    }

    @Test fun namesATableByWhatTellsItApart() {
        val one = plan(table("users", "skip"), table("entries", "skip", schema = "audit"))
        assertEquals(listOf("users", "audit.entries"), one.tables.map(one::name))
        val two = plan(table("users", "skip"), table("users", "skip", database = "shop"))
        assertEquals(listOf("app: users", "shop: users"), two.tables.map(two::name))
    }
}
