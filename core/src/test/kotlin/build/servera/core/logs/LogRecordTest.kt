package build.servera.core.logs

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Test
import java.time.Instant

class LogRecordTest {
    private fun record(message: String, more: String = "", ts: String = "2026-12-22T03:18:43.934570Z") =
        LogRecord.of(WrittenJSON.read("""{"id":7,"ts":"$ts","service":"api","replica":"api-0","level":"info","message":${WrittenJSON.Text(message).json}$more}"""))!!

    @Test fun jsonStaysAsItWasWritten() {
        val text = """{"b":1.50,"a":[true,null,{"x":"\"q\"\n"}],"n":12345678901234567890}"""
        assertEquals(text, WrittenJSON.read(" $text ").json)
        assertEquals("😀é", WrittenJSON.read(""""\ud83d\ude00\u00e9"""").string)
        assertEquals("{\n  \"a\": [\n    1\n  ],\n  \"b\": {}\n}", WrittenJSON.read("""{"a":[1],"b":{}}""").printed())
        for (bad in listOf("", "{", "[1,", "\"a", "{\"a\" 1}", "nul")) assertThrows(WrittenJSON.Unreadable::class.java) { WrittenJSON.read(bad) }
    }

    @Test fun placesInTheLog() {
        val r = record("ok")
        assertEquals("2026-12-22T03:18:43.934570Z_7", r.cursor())
        assertEquals("2026-12-22T03:18:43.934570Z_8", r.cursor(1))
        assertNull(LogRecord.of(WrittenJSON.read("""{"id":7,"ts":"yesterday"}""")))
        val page = LogPage.read("""{"entries":[{"id":1,"ts":"2026-12-22T03:18:43Z","message":"a"}],"hasMore":true}""")
        assertTrue(page.more)
        assertEquals("2026-12-22T03:18:43Z_1", page.oldest)
        assertEquals("stdout" to "info", page.lines[0].stream to page.lines[0].level)
    }

    @Test fun whatALineSays() {
        assertEquals("red text", record("\u001B[31mred\u001B[0m text\r\n").line.text)
        assertEquals("one space is a habit", record(" one space is a habit").line.text)
        assertEquals("  two are not", record("  two are not").line.text)
        assertEquals("started", record("[2026-12-22 06:18:43,900] started").line.text)
        assertEquals("another time is said", "2026-12-20 01:02:03 started", record("2026-12-20 01:02:03 started").line.text)
        assertEquals("#1", record("a").line.cells["replica"])
        assertEquals("api-0 stderr", record("a", ""","stream":"stderr"""").line.place)
    }

    @Test fun fieldsBesideTheMessage() {
        val r = record("{\"user\":7}", ""","attributes":{"pid":1,"time":1766373523,"user":7,"err":{"type":"TypeError","message":"x is\n undefined"},"none":null}""", "2025-12-22T03:18:43Z")
        assertEquals("a line that is its fields is not said twice", "", r.line.text)
        assertEquals(listOf(LogField("user", "7"), LogField("err", "TypeError: x is undefined"), LogField("none", "null")), r.line.fields)
        assertEquals(listOf("user", "err.type", "err.message", "none", "pid", "time"), r.facts.map { it.name })
        assertEquals(listOf(true, false, false, false, true, true), r.facts.map { it.asked })
        assertEquals(listOf("7"), listOf(r).valuesOf("user"))
        assertEquals(listOf("err", "none", "pid", "time", "user"), listOf(r).fieldNames)
    }

    @Test fun moments() {
        val at = Instant.parse("2026-12-22T03:18:43.934570Z")
        assertTrue(LogText.sameMoment(at.plusSeconds(3 * 3600 + 1), at))
        assertFalse(LogText.sameMoment(at.plusSeconds(400), at))
        assertFalse(LogText.sameMoment(at.plusSeconds(20 * 3600), at))
        assertTrue(LogText.exact(at).endsWith(".934"))
    }

    @Test fun files() {
        val lines = listOf(record("a, \"b\"", ""","attributes":{"n":1}"""))
        assertEquals("2026-12-22T03:18:43.934570Z api [info] a, \"b\" {\"n\":1}", LogFormat.Text.written(lines))
        assertEquals("timestamp,service,level,message,attributes,deployment,replica\n2026-12-22T03:18:43.934570Z,api,info,\"a, \"\"b\"\"\",\"{\"\"n\"\":1}\",,api-0", LogFormat.CSV.written(lines))
        assertTrue(LogFormat.JSON.written(lines).startsWith("""{"timestamp":"2026-12-22T03:18:43.934570Z","message":"a, \"b\"","severity":"info","attributes":{"n":1},"tags":{"serviceName":"api""""))
        assertTrue(Regex("""shop-\d{4}-\d\d-\d\d-\d\d-\d\d\.log""").matches(LogFormat.file("shop", "log")))
    }

    @Test fun requests() {
        val page = RequestEntry.read("""{"entries":[
            {"ts":"2026-12-22T03:18:43Z","method":"GET","host":"shop.example","path":"/cart","status":503,"durationMs":12.5,"clientIp":"10.0.0.1","userAgent":"curl 8"},
            {"ts":"2026-12-22T03:18:43Z","method":"GET","host":"shop.example","path":"/cart","status":503,"durationMs":12.5,"clientIp":"10.0.0.1"}],"warnings":["b"]}""")
        assertEquals(1, page.silent)
        assertEquals("two alike have keys of their own", 2, page.entries.map { it.first }.distinct().size)
        assertEquals(RequestEntry.short("2026-12-22T03:18:43Z  GET shop.example /cart 503 12.5 10.0.0.1"), page.entries[0].first)
        val entry = page.entries[0].second
        for ((q, fits) in listOf("" to true, "5xx" to true, "-5XX" to false, "503 get" to true, "404" to false, "\"curl 8\"" to true, "/cart -10.0.0.1" to false)) assertEquals(q, fits, RequestEntry.matcher(q)(entry))
        assertEquals("\"curl 8\"", entry.facts.first { it.name == "User agent" }.like)
        assertEquals(listOf("cart"), RequestEntry.words("cart 5xx"))
    }

    /** The same letters as the dashboard makes: what its own function (web/src/features/logs/request.ts) answers. */
    @Test fun keysAreTheDashboards() {
        assertEquals("262p94epp1d", RequestEntry.short("a"))
        assertEquals("2dic9ba9q67", RequestEntry.short("b"))
    }
}
