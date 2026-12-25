package build.servera.core.settings

import build.servera.core.APIClient
import build.servera.core.APIError
import build.servera.core.Destination
import build.servera.core.Json
import build.servera.core.PairingLink
import build.servera.core.said
import kotlinx.coroutines.async
import kotlinx.coroutines.delay
import kotlinx.coroutines.runBlocking
import mockwebserver3.Dispatcher
import mockwebserver3.MockResponse
import mockwebserver3.MockWebServer
import mockwebserver3.RecordedRequest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Assert.fail
import org.junit.Test
import java.util.concurrent.CopyOnWriteArrayList

/** Confirming with a passkey (the server's ADR 0130): the exchange with the installation, whose link counts, and which question is asked. */
class PasskeyConfirmationTest {
    /** The example of RFC 7636, appendix B. */
    @Test fun challenge() = assertEquals("E9Melhoa2OwvFrEMTJguCHaoeK1t8URWbuGJSstw-cM", PasskeyConfirmation("dBjftJeZ4CVP-mB92K27uhbUJU1p1r_wW1gFWFOEjXk").challenge)

    @Test fun eachVerifierIsItsOwn() {
        val made = List(50) { PasskeyConfirmation() }
        assertEquals(50, made.map { it.verifier }.toSet().size)
        assertTrue(made.all { Regex("[A-Za-z0-9_-]{43}").run { matches(it.verifier) && matches(it.challenge) } })
        assertEquals("PasskeyConfirmation", "${made[0]}")
    }

    @Test fun readsTheLinkBack() {
        val links = mapOf(
            "servera://confirmed?code=abc" to "abc", "servera://confirmed?x=1&code=a-_b" to "a-_b", "servera://confirmed?code=" to null, "servera://confirmed" to null, "SERVERA://Confirmed?code=abc" to "abc",
            "servera://pair?code=abc" to null, "https://confirmed?code=abc" to null, "other://confirmed?code=abc" to null, "servera:confirmed?code=abc" to null, "not a link" to null, "servera://confirmed?code=%zz" to null,
        )
        assertEquals(links, links.mapValues { PasskeyConfirmation.code(it.key) })
    }

    /** One that comes from another app or a page opens nothing and connects nothing. */
    @Test fun aStrayLinkIsNothing() {
        val link = "servera://confirmed?code=abc"
        assertNull(PairingLink.of(link))
        assertNull(Destination.of(link))
        assertTrue(PasskeyLinks().arrived(link))
        assertFalse(PasskeyLinks().arrived("servera://pair?url=https%3A%2F%2Fa.example.com&code=abc"))
    }

    @Test fun knowsWhereTheBrowserCanAsk() {
        val cases = listOf(
            Triple("https://servera.example.com/confirm#x", "https://servera.example.com", true),
            Triple("https://servera.example.com:8443/confirm#x", "https://servera.example.com:8443", true),
            Triple("https://new.example.com/confirm#x", "https://servera.example.com", true),
            Triple("http://localhost:4080/confirm#x", "http://127.0.0.1:4080", true),
            Triple("http://acme.localhost:4081/confirm#x", "http://127.0.0.1:4080", true),
            Triple("http://servera.localhost/confirm#x", "http://servera.localhost", true),
            // Localhost is another computer there.
            Triple("http://localhost:4080/confirm#x", "http://192.168.1.20:4080", false),
            Triple("http://acme.localhost:4081/confirm#x", "https://servera.example.com", false),
            Triple("https://localhost:4080/confirm#x", "https://servera.example.com", false),
            Triple("http://localhost:4080/confirm#x", "http://127.example.com", false),
            // No browser has passkeys there.
            Triple("http://192.168.1.20:4080/confirm#x", "http://192.168.1.20:4080", false),
            Triple("servera://pair?url=x", "https://servera.example.com", false), Triple("file:///etc/passwd", "http://127.0.0.1", false), Triple("intent://x#Intent;end", "http://127.0.0.1", false),
        )
        assertEquals(cases, cases.map { (page, server) -> Triple(page, server, PasskeyConfirmation.opens(page, server)) })
    }

    /** Plays the installation: `right` is the code its page gave. */
    private class Installed(begins: Int = 200, page: String = "http://localhost/confirm#one", private val right: String = "once") : AutoCloseable {
        val asked = CopyOnWriteArrayList<Pair<String, Map<String, String>>>()
        private val server = MockWebServer().apply {
            dispatcher = object : Dispatcher() {
                override fun dispatch(request: RecordedRequest): MockResponse {
                    val path = request.target.removePrefix("/api/v1")
                    val body = Json.api.decodeFromString<Map<String, String>>(request.body?.utf8().orEmpty()).also { asked += path to it }
                    val (code, answer) = if (path.endsWith("/browser")) begins to """{"url":"$page","expiresAt":"2026-12-25T10:05:00Z"}"""
                    else if (body["browserCode"] == right) 200 to """{"until":"2026-12-25T10:10:00Z"}""" else 422 to """{"error":"this confirmation is too old or was used: confirm again"}"""
                    return MockResponse.Builder().code(code).body(answer).build()
                }
            }
            start()
        }
        val client = APIClient(server.url("/").toString().replace("localhost", "127.0.0.1"), "t")
        override fun close() = server.close()
    }

    @Test fun confirms() = Installed().use { on ->
        val links = PasskeyLinks()
        var opened: String? = null
        runBlocking { on.client.confirmWithPasskey(links, { opened = it; links.arrived("servera://confirmed?code=once"); true }) { fail("refused") } }
        assertEquals("http://localhost/confirm#one", opened)
        assertEquals(listOf("/me/confirm/browser", "/me/confirm"), on.asked.map { it.first })
        val (began, ended) = on.asked.map { it.second }
        assertEquals(setOf("browserCode", "verifier"), ended.keys)
        // The secret goes out only at the end: what began it is its hash.
        assertEquals(mapOf("challenge" to PasskeyConfirmation(ended.getValue("verifier")).challenge), began)
    }

    /** Another app can send a link while the page is open: it is worth nothing, and the page's own still counts. */
    @Test fun aFalseCodeEndsNothing() = Installed().use { on ->
        val links = PasskeyLinks()
        val refused = mutableListOf<String?>()
        runBlocking {
            on.client.confirmWithPasskey(links, { listOf("servera://confirmed", "servera://confirmed?code=false", "servera://confirmed?code=once").forEach(links::arrived); true }) { refused += (it as APIError).message }
        }
        assertEquals(1, refused.size)
        assertEquals(listOf(null, "false", "once"), on.asked.map { it.second["browserCode"] })
    }

    /** One that came before anybody waited, or after, is nobody's. */
    @Test fun aLinkCountsOnlyWhileItIsWaitedFor() = Installed().use { on ->
        val links = PasskeyLinks()
        links.arrived("servera://confirmed?code=once")
        runBlocking {
            val waits = async { on.client.confirmWithPasskey(links, { true }) { } }
            delay(300)
            assertTrue(waits.isActive)
            // Whoever left the question confirms nothing, though the page went well.
            waits.cancel()
            waits.join()
            links.arrived("servera://confirmed?code=once")
            delay(100)
        }
        assertEquals(listOf("/me/confirm/browser"), on.asked.map { it.first })
    }

    @Test fun aNewOneTakesThePlaceOfTheLast() = Installed().use { on ->
        val links = PasskeyLinks()
        runBlocking {
            val first = async { on.client.confirmWithPasskey(links, { true }) { } }
            delay(200)
            on.client.confirmWithPasskey(links, { links.arrived("servera://confirmed?code=once"); true }) { }
            assertTrue(first.isActive)
            first.cancel()
        }
        val (one, two) = on.asked.filter { "challenge" in it.second }.map { it.second["challenge"] }
        assertFalse(one == two)
        assertEquals(two, PasskeyConfirmation(on.asked.last().second.getValue("verifier")).challenge)
    }

    /** Then the password is asked for: the passkey is gone, the browser does not open, or it would ask at a place no passkey is for. */
    @Test fun saysWhereThePasswordStays() {
        fun tried(on: Installed, opens: Boolean = true): Class<*> = on.use {
            val thrown = runBlocking { runCatching { it.client.confirmWithPasskey(PasskeyLinks(), { opens }) { } }.exceptionOrNull() }
            assertFalse(it.asked.any { one -> one.first == "/me/confirm" })
            thrown!!.javaClass
        }
        val unusable = PasskeyConfirmation.Unusable::class.java
        assertEquals(List(4) { unusable }, listOf(tried(Installed(409)), tried(Installed(404)), tried(Installed(), opens = false), tried(Installed(page = "http://evil.example.com/confirm#x"))))
        assertEquals(APIError::class.java, tried(Installed(500)))
    }

    /** They are not the network's: they say what to do. */
    @Test fun saysWhy() = assertEquals(
        listOf("Your passkey cannot be used from here.", "This took too long. Confirm again."), listOf(PasskeyConfirmation.Unusable(), PasskeyConfirmation.TooLate()).map { it.said },
    )

    @Test fun choosesTheQuestion() {
        assertEquals(ProofWay.Passkey, ProofWay.of(true, null))
        // The form that has the password changes a way into the account.
        assertEquals(ProofWay.Password, ProofWay.of(true, "secret"))
        // An installation from before, and one that has not answered yet.
        assertEquals(listOf(ProofWay.Password, ProofWay.Password), listOf(ProofWay.of(false, null), ProofWay.of(null, null)))
    }
}
