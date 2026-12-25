package build.servera.core.logs

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import java.time.Instant

/** Lines that make one message, also when another service writes between two of them. */
class LogMessageTest {
    private fun line(id: Long, place: String?, text: String, at: Long = 0, error: Boolean = false) =
        LogLine(id, Instant.ofEpochSecond(1_800_000_000 + at), text, if (error) "error" else null, place = place)

    private val lines = listOf(
        line(1, "api", "TypeError: x is undefined", error = true),
        line(2, "worker", "job 7 done"),
        line(3, "api", "    at pay (pay.js:3:1)"),
        line(4, "worker", "job 8 done"),
        line(5, "worker", "  took 3 ms"),
        line(6, "api", "    at main (main.js:9:1)"),
        line(7, "api", "Listening on :80"),
        line(8, "api", "    at late (late.js:1:1)", at = 5),
        line(9, null, "  nobody's"),
    )

    @Test fun messages() {
        val all = LogMessages(lines)
        for (at in listOf(0, 2, 5)) assertEquals(listOf(0, 2, 5), all.message(at))
        assertEquals(listOf(1), all.message(1))
        assertEquals(listOf(3, 4), all.message(4))
        assertEquals("what comes seconds later is no part of it", listOf(7), all.message(7))
        assertEquals(listOf(8), all.message(8))
        assertEquals(listOf(1L, 2, 4, 7, 8, 9), all.firsts.map { it.id })
    }

    /** Its red goes on, and a line right after another's shows who wrote it. */
    @Test fun marks() {
        val layout = LogLayout()
        layout.lay(lines, LogLayout.Look(width = 600f))
        assertEquals(listOf(true, false, true, false, false, true, false, false, false), layout.items.map { it.mark.fails })
        assertEquals(listOf(false, false, false, false, true, false, false, false, false), layout.items.map { it.mark.goesOn })
        assertEquals(listOf(0, 2, 5), layout.messageOf(6))
        assertEquals("TypeError: x is undefined\n    at pay (pay.js:3:1)\n    at main (main.js:9:1)", layout.text(layout.message(0)))
        assertEquals(listOf(2), layout.whole(layout.message(0), 2))
        assertEquals(listOf(3, 4), layout.whole(layout.message(4), 4))
    }

    /** The mark of a cut row is one letter more, and has to fit as well. */
    @Test fun cutRowsLeaveRoomForTheirMark() {
        for ((most, text) in listOf(1 to "a".repeat(90), 1 to "ä".repeat(90), 2 to "o.*, json_agg(i.*) AS items")) {
            val layout = LogLayout()
            val look = LogLayout.Look(columns = listOf(LogColumn("service", 12)), width = 402f, size = 44f, stacks = true, most = most)
            layout.lay(listOf(line(1, null, text)), look)
            val shape = layout.items[0].shape
            assertTrue(shape.cut)
            assertTrue(layout.textX + (shape.end(shape.rows - 1) - shape.start(shape.rows - 1) + 1) * layout.letter <= look.width - look.inset)
        }
    }

    /** Beside the time there is room for a name, or it stands under it. */
    @Test fun aNameGoesUnderTheTimeWithLargeText() {
        fun laid(look: LogLayout.Look) = LogLayout().apply { lay(listOf(line(1, null, "ok")), look) }
        val look = LogLayout.Look(columns = listOf(LogColumn("service", 12)), width = 402f, stacks = true)
        val large = laid(look.copy(size = 44f))
        assertEquals(1, laid(look).headRows)
        assertEquals(2, large.headRows)
        val own = laid(look.copy(columns = emptyList(), size = 44f))
        assertTrue("a service's own log has only the time above it", own.stacks && own.headRows == 1 && own.textX == look.inset)
        val small = laid(look.copy(columns = emptyList()))
        assertTrue(!small.stacks && small.textX > look.inset)
        assertTrue(large.rowsY(large.items[0]) >= 2 * large.row && large.items[0].bottom >= large.rowsY(large.items[0]) + large.row)
    }

    @Test fun rowsBreakAtSpaces() {
        fun rows(text: String, letters: Int, most: Int = Int.MAX_VALUE, words: Boolean = true) =
            LogLayout.wrapped(text, letters, most, words) { s, end -> minOf(letters, end - s) }.let { r -> r.starts.indices.map { text.substring(r.starts[it], r.ends[it]) } to r.cut }
        assertEquals(listOf("one two", "three") to false, rows("one two three", 8))
        assertEquals("a word longer than a row breaks anywhere", listOf("abcdefgh", "ij") to false, rows("abcdefghij", 8))
        assertEquals(listOf("a", "", "b") to false, rows("a\n\nb", 8))
        assertEquals(listOf("one two") to true, rows("one two three", 8, most = 1))
        assertEquals(listOf("one two ") to true, rows("one two three", 8, most = 1, words = false))
        assertEquals(listOf("") to false, rows("", 8))
    }

    /** What is placed from where it changed on stands as if all of it had been placed at once. */
    @Test fun moreAtEitherEndIsTheSameAsAllAtOnce() {
        val many = (0L until 4000).map { line(it, if (it % 3 == 0L) "a" else "b", if (it % 5 < 2) "  at step $it" else "message $it ".repeat((it % 7).toInt() + 1), it / 9, it % 11 == 0L) }
        val look = LogLayout.Look(columns = listOf(LogColumn("service", 8)), width = 400f, stacks = true)
        fun places(layout: LogLayout) = layout.items.map { listOf(it.line.id, it.y, it.height, it.mark, it.day) } to layout.height
        fun atOnce(lines: List<LogLine>) = places(LogLayout().apply { lay(lines, look) })
        val layout = LogLayout()
        for (end in listOf(1, 2, 700, 701, 1500, 2600)) { layout.lay(many.subList(600, 600 + end), look); assertEquals(atOnce(many.subList(600, 600 + end)), places(layout)) }
        layout.lay(many, look)
        assertEquals(atOnce(many), places(layout))
        layout.lay(many.drop(1000), look)
        assertEquals(atOnce(many.drop(1000)), places(layout))
        assertEquals(null, layout.place(999))
        assertEquals(0, layout.place(1000))
        layout.lay(emptyList(), look)
        assertTrue(layout.items.isEmpty() && layout.place(1000) == null)
    }

    @Test fun whatIsDrawnAndWhatIsCopied() {
        val layout = LogLayout()
        val structured = LogLine(1, Instant.EPOCH, "\tpaid", fields = listOf(LogField("user", "7"), LogField("ok", "true")))
        layout.lay(listOf(structured), LogLayout.Look(width = 900f))
        val shape = layout.items[0].shape
        assertEquals("    paid  user=7  ok=true", shape.text)
        assertEquals("\tpaid  user=7  ok=true", layout.text(listOf(0)))
        assertEquals(listOf("user=", "7", "ok=", "true"), shape.spans.map { shape.text.substring(it.start, it.end) })
        assertEquals(listOf(4..7), shape.found(listOf("PAID")))
        assertTrue("a day that is not today is said", layout.items[0].day != null)
        layout.lay(listOf(structured), LogLayout.Look(width = 900f, fields = false, dated = false))
        assertEquals("    paid", layout.items[0].shape.text)
        assertTrue(layout.items[0].day == null)
    }

    @Test fun hundredsOfThousandsOfLines() {
        val many = (0L until 300_000).map { line(it, "a", "GET /orders/$it 200 in 12 ms, and a few more words so that it wraps on a phone", it / 50) }
        val layout = LogLayout()
        val look = LogLayout.Look(width = 1080f, size = 34f, stacks = true, unit = 2.6f)
        layout.lay(many, look)
        // The best of a few: a busy machine is slow now and then, and laying all of them anew is slow each time.
        val more = (1..5).map { n -> many + (0L until n).map { line(300_000 + it, "a", "one more", 6000) } }
        val best = more.minOf { lines ->
            val started = System.nanoTime()
            layout.lay(lines, look)
            (System.nanoTime() - started) / 1e6
        }
        assertTrue("one more line is placed at once, not in $best ms", best < 200)
        assertEquals(300_004, layout.item(layout.height - 1))
        assertFalse(layout.items.zipWithNext().any { (a, b) -> a.bottom != b.y })
    }

    @Test fun clock() = assertEquals(build.servera.core.Format.time(Instant.ofEpochSecond(1_800_000_123)), LogClock.text(Instant.ofEpochSecond(1_800_000_123)))
}
