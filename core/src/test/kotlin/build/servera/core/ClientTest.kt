package build.servera.core

import build.servera.core.settings.saveCloudflare
import build.servera.core.settings.telegram
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.toList
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import mockwebserver3.MockResponse
import mockwebserver3.MockWebServer
import mockwebserver3.SocketEffect
import org.junit.After
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Assert.fail
import org.junit.Before
import org.junit.Test
import java.util.UUID
import java.util.concurrent.atomic.AtomicInteger

/** What goes over the wire, and one press sending one request. */
class ClientTest {
    private val server = MockWebServer()
    private lateinit var client: APIClient
    @Before fun start() { server.start(); client = APIClient(server.url("/").toString(), "srv_test") }
    @After fun stop() = server.close()
    private fun answer(body: String, code: Int = 200, vararg headers: Pair<String, String>) =
        server.enqueue(MockResponse.Builder().code(code).body(body).apply { headers.forEach { addHeader(it.first, it.second) } }.build())

    @Test fun asks() = runBlocking {
        answer("""{"id":"${Demo.installationID}","name":"a","more":1}""")
        val node: NodeSummary = client.get("/nodes/1", mapOf("q" to "a+b c"))
        assertEquals("a", node.name)
        val asked = server.takeRequest()
        assertEquals("/api/v1/nodes/1?q=a%2Bb%20c", asked.target)
        assertEquals("Bearer srv_test", asked.headers["Authorization"])
    }

    /** What someone typed is sent, never written into the address: that is kept by every log on the way. */
    @Test fun keepsSecretsOutOfTheAddress() = runBlocking {
        answer("{}"); answer("{}"); answer("{}"); answer("{}")
        client.saveCloudflare("cf-secret")
        client.telegram("123:bot-secret", null)
        client.send("PATCH", "/git/connections/1", body = mapOf("token" to "git-secret"))
        client.post("/services/1/deployments", mapOf("environment" to "e"))
        val (cloudflare, telegram, git, action) = (0 until 4).map { server.takeRequest() }
        assertEquals(listOf("PUT", "/api/v1/settings/cloudflare", """{"token":"cf-secret"}"""), listOf(cloudflare.method, cloudflare.target, cloudflare.body?.utf8()))
        assertEquals(listOf("/api/v1/settings/notifications/telegram", """{"botToken":"123:bot-secret"}"""), listOf(telegram.target, telegram.body?.utf8()))
        assertEquals(listOf("/api/v1/git/connections/1", """{"token":"git-secret"}"""), listOf(git.target, git.body?.utf8()))
        assertEquals("/api/v1/services/1/deployments?environment=e", action.target)
    }

    @Test fun refuses() = runBlocking {
        answer("""{"error":"no such project","code":"gone"}""", 404)
        try { client.send("DELETE", "/projects/1"); fail() } catch (e: APIError) {
            assertEquals("No such project", e.message); assertEquals("gone", e.code); assertEquals(404, e.status)
        }
    }

    /** Somebody else saved in between: the same change is made to what is there then, and no field is lost. */
    @Test fun changesSettingsAgain() = runBlocking {
        answer("""{"a":1,"unknown":{"x":[1,2]}}""", 200, APIClient.SETTINGS to "one")
        answer("""{"error":"changed"}""", 412)
        answer("""{"a":2,"unknown":{"x":[1,2]}}""", 200, APIClient.SETTINGS to "two")
        answer("""{"a":2,"b":true,"unknown":{"x":[1,2]}}""")
        client.changeConfig(UUID.randomUUID(), emptyMap()) { it.with("b", JSONValue.Bool(true)) }
        val sent = (0 until 4).map { server.takeRequest() }
        assertEquals(listOf("GET", "PUT", "GET", "PUT"), sent.map { it.method })
        assertEquals(listOf("one", "two"), listOf(sent[1], sent[3]).map { it.headers[APIClient.SETTINGS] })
        assertEquals(JSONValue.parse("""{"a":2,"b":true,"unknown":{"x":[1,2]}}"""), JSONValue.parse(sent[3].body!!.utf8()))
    }

    @Test fun keepsItsTokenToItself() = runBlocking {
        val other = MockWebServer().also { it.start() }
        other.enqueue(MockResponse.Builder().body("logo").build())
        answer("own")
        assertArrayEquals("logo".toByteArray(), client.data(other.url("/logo").toString()))
        assertEquals(null, other.takeRequest().headers["Authorization"])
        client.data("/logo")
        assertEquals("Bearer srv_test", server.takeRequest().headers["Authorization"])
        other.close()
    }

    /** The connection breaks after the server read it all: it may have been done, so it is not sent again. */
    @Test fun uploadsOnce() = runBlocking {
        val file = java.io.File.createTempFile("folder", ".tar.gz").apply { writeText("packed") }
        val writes = listOf<suspend () -> Unit>(
            { client.post("/services/1/deployments") },
            { client.upload("PUT", "/me/avatar", "face".toByteArray(), "image/png") },
            { client.upload("/plans", emptyMap(), file, "application/gzip") {} },
        )
        for (write in writes) {
            // A connection that worked before is what the client would try again on.
            answer("{}")
            client.raw("/me")
            val before = server.requestCount
            server.enqueue(MockResponse.Builder().onResponseStart(SocketEffect.CloseSocket()).build())
            try { write(); fail("it was sent again") } catch (_: java.io.IOException) {}
            assertEquals(before + 1, server.requestCount)
        }
        file.delete()
        Unit
    }

    @Test fun streams() = runBlocking {
        answer(": hello\n\nevent: change\ndata: {\"a\":1}\n\ndata: one\ndata: two\n\n")
        assertEquals(listOf(ServerEvent("change", "{\"a\":1}"), ServerEvent("message", "one\ntwo")), client.events("/changes").toList())
    }

    @Test fun onePress() = runBlocking {
        val presses = OnePress<Int>()
        val asked = AtomicInteger()
        suspend fun server(after: Long = 0): Int { val n = asked.incrementAndGet(); delay(after); return n }
        val both = coroutineScope { listOf(async { presses.send(listOf("deploy")) { server(80) } }, async { presses.send(listOf("deploy")) { server(80) } }).awaitAll() }
        assertEquals(listOf(1, 1), both)
        assertEquals("the second half of a double click", 1, presses.send(listOf("deploy")) { server() })
        assertEquals(2, presses.send(listOf("stop")) { server() })
        assertEquals("after another change", 3, presses.send(listOf("deploy")) { server() })
        try { presses.send(listOf("stop")) { server(); throw APIError(409, null) }; fail() } catch (_: APIError) {}
        assertEquals("after a refusal", 5, presses.send(listOf("stop")) { server() })
        delay(OnePress.DOUBLE_CLICK_MILLIS + 50)
        assertEquals("later", 6, presses.send(listOf("stop")) { server() })
    }

    @Test fun aViewThatGoesTakesNobodyElsesAnswer() = runBlocking {
        val presses = OnePress<Int>()
        val asked = AtomicInteger()
        var ended = false
        val first = launch { presses.send(listOf("a")) { delay(120); asked.incrementAndGet() } }
        delay(20)
        val second = async { presses.send(listOf("a")) { delay(120); asked.incrementAndGet() } }
        delay(20)
        first.cancel()
        assertEquals(1, second.await())
        val alone = launch { presses.send(listOf("b")) { try { delay(5000) } catch (e: CancellationException) { ended = true; throw e }; 0 } }
        delay(50)
        alone.cancel()
        delay(100)
        assertTrue("a request nobody waits for goes on", ended)
    }

    /** The recorded answers read as the types the app has, and nothing in the demo changes. */
    @Test fun demo() = runBlocking {
        val demo = Demo.installation.let { APIClient(it.server, null) }
        val projects: List<ProjectSummary> = demo.get("/projects")
        assertEquals(3, projects.size)
        val needs: NeedsList = demo.get("/needs")
        assertTrue(needs.word.label.isNotEmpty())
        demo.get<Me>("/me")
        for (p in projects) {
            val canvas: Canvas = demo.get("/projects/${p.id}/canvas", mapOf("environment" to p.environments!!.first().id.toString()))
            assertTrue(p.name, canvas.services.isNotEmpty())
        }
        try { demo.post("/projects"); fail() } catch (e: APIError) { assertEquals(Demo.REFUSAL, e.message) }
        val key = "/projects/${projects[0].id}/logs/stream"
        if (DemoAnswers.answer(APIClient(Demo.SERVER, null).let { it.request(it.url(key)).build() })?.stream == true)
            withTimeout(5000) { demo.events(key).first() }
        Unit
    }

    /** A page is asked for with GET, which one that only takes a POST answers with 405. */
    @Test fun knowsWhatThereIs() = MockWebServer().use { server ->
        server.start()
        for (code in listOf(200, 405, 404, 403, 502)) server.enqueue(MockResponse.Builder().code(code).body("{}").build())
        val client = APIClient(server.url("/").toString(), "t")
        assertEquals(listOf(true, true, false, null, null), runBlocking { List(5) { client.knows("/import/dokploy") } })
    }

    /** What was sent may hold a password: it is gone with the double click it was kept for. */
    @Test fun forgetsWhatWasSent() = runBlocking {
        val presses = OnePress<Int>()
        assertEquals(1, presses.send(listOf("secret")) { 1 })
        assertTrue(presses.keeps)
        delay(OnePress.DOUBLE_CLICK_MILLIS + 250)
        assertFalse(presses.keeps)
    }
}
