package build.servera.core

import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import mockwebserver3.MockResponse
import mockwebserver3.MockWebServer
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import java.util.UUID

/** A code works once: what became of it is not lost on the way. */
class PairingTest {
    private val server = MockWebServer()
    private val id = UUID.randomUUID()
    private val device = UUID.randomUUID()
    private val pairing = Pairing()
    private lateinit var link: PairingLink
    @Before fun start() { server.start(); link = PairingLink(server.url("/").toString().trimEnd('/'), id, "abc") }
    @After fun stop() = server.close()

    private fun answer(body: String, code: Int = 200) = server.enqueue(MockResponse.Builder().code(code).body(body).build())
    private fun paired(by: UUID = id) = answer("""{"token":"srv_new","deviceId":"$device","installationId":"$by","version":"1.0"}""")
    private fun me() = answer("""{"user":{"id":"$id","name":"Ada","email":"ada@example.com"}}""")
    private var kept: Pairing.Connected? = null
    private suspend fun connect(): Pairing.Connected { pairing.connect(link, "Phone", "Model") { kept = it }; return kept!! }
    private suspend fun refused(): APIError = try { connect(); throw AssertionError("it connected") } catch (e: APIError) { e }
    private fun asked() = (0 until server.requestCount).map { server.takeRequest().run { "$method $target ${headers["Authorization"].orEmpty()}".trim() } }

    @Test fun goesOnWhereItBroke() = runBlocking {
        paired(); answer("""{"error":"busy"}""", 503); me()
        assertEquals(503, refused().status)
        val made = connect()
        assertEquals(listOf("srv_new", "Ada", device), listOf(made.token, made.installation.userName, made.installation.deviceID))
        pairing.leave()
        assertEquals(listOf("POST /api/v1/devices/pair", "GET /api/v1/me Bearer srv_new", "GET /api/v1/me Bearer srv_new"), asked())
    }

    @Test fun leavesNoPhoneBehindThatNeverCame() = runBlocking {
        paired(); answer("", 500); answer("")
        refused()
        pairing.leave(); pairing.leave()
        assertEquals("DELETE /api/v1/account/devices/$device Bearer srv_new", asked().drop(2).single())
    }

    /** The question is closed just as the phone keeps it: it is connected, and its token stays good. */
    @Test fun carriesKeepingItToItsEnd() = runBlocking {
        paired(); me()
        val begun = CompletableDeferred<Unit>()
        val work = launch { pairing.connect(link, "Phone", "Model") { begun.complete(Unit); delay(200); kept = it } }
        begun.await(); work.cancel()
        pairing.leave()
        work.join()
        assertEquals("srv_new", kept?.token)
        assertEquals(2, server.requestCount)
    }

    /** What could not be kept is not lost: another try keeps it, without the code. */
    @Test fun keepsItOnAnotherTry() = runBlocking {
        paired(); me(); me()
        try { pairing.connect(link, "Phone", "Model") { throw IllegalStateException("full") }; throw AssertionError("it was kept") } catch (_: IllegalStateException) { }
        assertEquals("srv_new", connect().token)
        assertEquals(1, asked().count { it.startsWith("POST") })
    }

    @Test fun startsAnewWhereThePhoneIsNotKnown() = runBlocking {
        paired(); answer("", 401); paired(); me()
        assertTrue(refused().signedOut)
        delay(OnePress.DOUBLE_CLICK_MILLIS + 50)
        connect()
        assertEquals(2, asked().count { it.startsWith("POST") })
    }

    @Test fun takesNoOtherInstallation() = runBlocking {
        paired(UUID.randomUUID())
        assertEquals("The server is not the installation the code came from.", refused().message)
        pairing.leave()
        assertEquals(1, server.requestCount)
    }

    @Test fun knowsAnAddressWithoutHttps() {
        fun host(url: String) = PairingLink(url, id, "abc").plainHost
        assertEquals("10.0.0.5", host("http://10.0.0.5:8080"))
        assertEquals("127.0.0.1", host("http://127.0.0.1:18080"))
        assertNull(host("https://servera.example.ts.net"))
        assertNull(PairingLink.of("servera://pair?url=https%3A%2F%2Fa.example&id=$id&code=x")!!.plainHost)
    }

    @Test fun forgetsNoneItCannotOpenNow() {
        fun made(name: String) = Installation(UUID.randomUUID(), "https://$name.example", UUID.randomUUID(), name, "", "1")
        val (opens, closed, gone) = listOf("a", "b", "c").map(::made)
        val kept = KeptInstallations(listOf(opens, closed, gone), holds = { it != gone.id }, opens = { it == opens.id })
        assertEquals(listOf(opens), kept.shown)
        val new = made("d")
        assertEquals(listOf(opens, new, closed), kept.toSave(listOf(opens, new, Demo.installation)))
        // Taken out by its person, one is gone; paired again, one is there once.
        assertEquals(listOf(closed), kept.toSave(emptyList()))
        val again = closed.copy(server = "https://new.example")
        assertEquals(listOf(again), kept.toSave(listOf(again)))
    }
}
