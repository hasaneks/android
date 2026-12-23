package build.servera.core.health

import build.servera.core.APIClient
import build.servera.core.JSONValue
import kotlinx.coroutines.runBlocking
import mockwebserver3.MockResponse
import mockwebserver3.MockWebServer
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import java.time.Instant
import java.util.UUID

class HealthTest {
    private val now: Instant = Instant.parse("2026-06-01T12:00:00Z")
    private val ended = "Not switched: /checkout answers 500 on the new version. Visitors still have the version before."

    @Test fun inTheActivity() {
        fun outcome(vararg all: Happening.Ended) = Happening(UUID.randomUUID(), now, "").ended(all.toList())
        val alone = outcome(Happening.Ended("failed", ended))
        assertTrue(alone.problem == "Held back: /checkout answers 500 on the new version" && alone.held)
        val one = outcome(Happening.Ended("active", "", "api"), Happening.Ended("failed", ended, "web"))
        assertTrue(one.problem == "web was held back: /checkout answers 500 on the new version" && one.held)
        // What really failed comes before what was only held back.
        val both = outcome(Happening.Ended("failed", ended, "web"), Happening.Ended("failed", "out of memory", "api"))
        assertTrue(both.problem!!.startsWith("api: ") && !both.held)
    }

    @Test fun titles() {
        val id = UUID.randomUUID()
        fun set(vararg settings: Happening.Setting, variables: List<Happening.Variable> = emptyList()) =
            Happening.of(Happening.Entry(now, Happening.ChangeSet(id, createdAt = now, summary = listOf(Happening.Changed(id, "web", settings.toList(), variables)))), emptyMap())!!
        assertEquals("Added A and B", set(variables = listOf(Happening.Variable("A", "added"), Happening.Variable("B", "added"))).title)
        assertEquals("Changed A and B", set(variables = listOf(Happening.Variable("A", "added"), Happening.Variable("B", "removed"))).title)
        assertEquals("a, b and 2 more", Happening.listed(listOf("a", "b", "c", "d")))
    }

    @Test fun blocks() {
        val all = listOf("a", "b", "c").map { HealthBlock("cpu", it) }
        assertEquals(listOf("b", "c", "a"), all.moved("a", 2).map { it.id })
        assertEquals("cpu-4", all.fresh("cpu").id)
        assertTrue(HealthBlock.drawsItself(HealthBlock.standard(true)))
        assertFalse(HealthBlock.drawsItself(HealthBlock.standard(true).reversed()))
        val saved = HealthBlock("logs").errorsOnly(true).query(" x ").status("5xx").finished("  ")
        assertTrue(saved.title == "Errors" && saved.query == "x" && saved.status.isEmpty() && saved.search == "@level:error x")
        // Another kind has no use for the search.
        assertEquals("", saved.kind("cpu").finished("").query)
    }

    @Test fun failures() {
        val id = UUID.randomUUID()
        val times = listOf(now, now.plusSeconds(60))
        fun series(vararg values: Double?) = HealthAnswer.Series(times, "1m", listOf(HealthAnswer.Series.Line("$id", "web", values.toList())))
        val found = HealthFailure.requests(series(100.0, 100.0), series(null, 25.0)).single()
        assertEquals("25 of 200 requests failed", found.requests)
        assertEquals(times[1], found.at)
        assertEquals("All 200 requests failed", HealthFailure.requests(series(100.0, 100.0), series(100.0, 100.0)).single().requests)
        assertTrue(HealthFailure.requests(series(5.0, 5.0), series(0.0, 0.0)).isEmpty())
        val both = HealthFailure.together(listOf(found, HealthFailure(id, "web", words = "no", at = now)))
        assertTrue(both.single().run { requests != null && words == "no" && at == times[1] })
    }

    @Test fun savesTheBoard() = MockWebServer().use { server ->
        server.start()
        val project = UUID.randomUUID()
        val reads = HealthReads(APIClient(server.url("/").toString(), "t"), project, mapOf("environment" to "e"))
        server.enqueue(MockResponse.Builder().body("""{"blocks":[{"id":"a","kind":"cpu","title":"CPU","later":{"x":1}}]}""").build())
        server.enqueue(MockResponse.Builder().body("{}").build())
        server.enqueue(MockResponse.Builder().body("""{"times":null,"series":null}""").build())
        runBlocking {
            reads.save(reads.board().map { it.wide(true) })
            reads.answer(HealthAsk.Series(HealthMetric.CPU, listOf("one", "two")), 6)
        }
        server.takeRequest()
        val put = server.takeRequest()
        assertEquals("PUT /api/v1/projects/$project/dashboard?environment=e", "${put.method} ${put.target}")
        // What this app does not know of a block is kept.
        assertEquals(JSONValue.parse("""{"blocks":[{"id":"a","kind":"cpu","title":"CPU","later":{"x":1},"wide":true}]}"""), JSONValue.parse(put.body!!.utf8()))
        val asked = server.takeRequest().url
        assertEquals(listOf("cpu", "6h", "one,two"), listOf("metric", "since", "services").map { asked.queryParameter(it) })
    }
}
