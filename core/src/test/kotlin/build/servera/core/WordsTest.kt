package build.servera.core

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotEquals
import org.junit.Test
import java.time.Instant

/** Every case of words.json, which the dashboard, the command line and the server read too. */
class WordsTest {
    private val file = JSONValue.parse(WordsTest::class.java.getResourceAsStream("/words.json")!!.readBytes().decodeToString())
    private fun word(v: JSONValue) = Word(v["label"].string!!, Tone.valueOf(v["tone"].string!!.replaceFirstChar { it.uppercase() }), v["busy"].bool ?: false)
    private fun cases(name: String) = file["format.$name"].array!!.also { assertFalse(name, it.isEmpty()) }

    @Test fun states() {
        for ((n, w) in file["service"].obj!!) assertEquals(word(w), Words.service(n))
        for ((n, w) in file["deployment"].obj!!) { assertEquals(word(w), Words.deployment(n)); assertNotEquals(n, DeploymentStatus.Unknown, DeploymentStatus.of(n)) }
        for ((n, w) in file["rank"].obj!!) assertEquals(word(w), Words.rank(n))
        assertEquals(word(file["lastFailed"]), Words.lastFailed)
        assertEquals(word(file["lastHeld"]), Words.lastHeld)
    }

    @Test fun needs() {
        assertEquals("All fine", Words.needs("fine", 0, false).label)
        assertEquals(Word("1 needs you", Tone.Danger), Words.needs("needs", 1, true))
        assertEquals(Word("3 need you", Tone.Warning), Words.needs("needs", 3, false))
        assertEquals("Cannot check", Words.needs("something new", 2, true).label)
    }

    @Test fun briefAndHeld() {
        assertEquals("It ran out of memory", Words.brief("It ran out of memory: it used 512 MB, the most it may."))
        assertEquals("4.1 GB of 80 GB is free", Words.brief("4.1 GB of 80 GB is free. Builds stop when it is full."))
        assertEquals("No answer from pay.example.com", Words.brief("No answer from pay.example.com"))
        assertEquals("/checkout answers 500 on the new version", Words.held("Not switched: /checkout answers 500 on the new version. Visitors still have the version before."))
        assertEquals(null, Words.held("the build failed"))
    }

    @Test fun numbers() {
        val now = Instant.ofEpochSecond(1_790_000_000)
        for (c in cases("ago")) assertEquals(c["text"].string, Format.ago(now.minusSeconds(c["seconds"].double!!.toLong()), now))
        for (c in cases("duration")) assertEquals(c["text"].string, Format.duration(c["ms"].double!! / 1000))
        for (c in cases("latency")) assertEquals(c["text"].string, Format.latency(c["ms"].double!!))
        for (c in cases("bytes")) assertEquals(c["text"].string, Format.bytes(c["bytes"].double!!))
        for (c in cases("percent")) assertEquals(c["text"].string, Format.percent(c["value"].double!!))
        for (c in cases("count")) {
            assertEquals(c["text"].string, Format.count(c["value"].double!!.toLong()))
            assertEquals(c["short"].string, Format.short(c["value"].double!!))
        }
    }
}
