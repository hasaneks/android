package build.servera.core.push

import build.servera.core.APIClient
import build.servera.core.APIError
import build.servera.core.Destination
import build.servera.core.Format
import build.servera.core.JSONValue
import build.servera.core.Place
import build.servera.core.ServicePlace
import build.servera.core.glance.Glance
import build.servera.core.Installation
import build.servera.core.NeedsList
import build.servera.core.Json
import kotlinx.coroutines.runBlocking
import mockwebserver3.MockResponse
import mockwebserver3.MockWebServer
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.time.Instant
import java.util.Base64
import java.util.UUID

/** What an installation sends, and what a person reads. */
class PushTest {
    private fun hex(text: String) = text.filterNot(Char::isWhitespace).chunked(2).map { it.toInt(16).toByte() }.toByteArray()

    /** RFC 9180, A.2.1: DHKEM(X25519, HKDF-SHA256), HKDF-SHA256, ChaCha20Poly1305, base mode. */
    @Test fun opensTheStandardsOwnExample() {
        val key = hex("8057991eef8f1f1af18f4a9491d16a1ce333f695d4db8e38da75975c4478e0fb")
        assertArrayEquals(hex("4310ee97d88cc1f088a5576c77ab0cf5c3ac797f3d95139c6c84b5429c59662a"), PushBox.publicKey(key))
        val sealed = hex("1afa08d3dec047a643885163f1180476fa7ddb54c6a8029ea33f95796bf2ac4a" + "1c5250d8034ec2b784ba2cfd69dbdb8af406cfe3ff938e131f0def8c8b60b4db21993c62ce81883d2dd1b51a28")
        val plain = PushBox.open(sealed, key, hex("4f6465206f6e2061204772656369616e2055726e"), hex("436f756e742d30"))
        assertEquals("Beauty is truth, truth beauty", plain?.decodeToString())
        // Sealed for something else.
        assertNull(PushBox.open(sealed, key))
    }

    @Test fun opensOnlyWhatIsForIt() {
        val id = UUID.randomUUID(); val other = UUID.randomUUID(); val key = PushBox.makeKey()
        fun sealed(of: UUID) = Base64.getEncoder().encodeToString(PushBox.seal("""{"v":1,"type":"test","title":"Test","body":"b","installation":"$of","new":1}""".toByteArray(), PushBox.publicKey(key)))
        assertEquals("Test", PushPayload.of(sealed(id), "$id") { key }?.title)
        assertNull("another installation's", PushPayload.of(sealed(other), "$id") { key })
        assertNull("another key", PushPayload.of(sealed(id), "$id") { PushBox.makeKey() })
        assertNull("no key", PushPayload.of(sealed(id), "$id") { null })
        assertNull("changed on its way", PushPayload.of(sealed(id).dropLast(8) + "AAAAAAA=", "$id") { key })
        assertNull(PushPayload.of("not base64!", "$id") { key }); assertNull(PushPayload.of("AAAA", "$id") { key }); assertNull(PushPayload.of(null, null) { key })
    }

    @Test fun words() {
        listOf(
            listOf("deployment.succeeded", "Deployed · api", "api (shop/production) deployed", "api is live", "shop"),
            listOf("deployment.failed", "Failed · api", "api (shop/staging) failed to deploy: the build failed: npm ci exited with 1.", "api failed", "The build failed: npm ci exited with 1 · shop, staging"),
            listOf("deployment.failed", "Held back · api", "api (shop/production) was held back: /checkout answers 500 on the new version.", "api was held back", "/checkout answers 500 on the new version · shop"),
            listOf("deployment.failed", "Held back · api", "api (shop/production) was held back: MAPS_KEY can be read in /app.js.", "api was held back", "MAPS_KEY can be read in /app.js · shop"),
            listOf("deployment.crashed", "Crashed · api", "api (shop/production) crashed: out of memory", "api is down", "Out of memory · shop"),
            listOf("backup.failed", "Backup failed · postgres", "Backup of postgres (shop/production) failed: no space left", "The last backup of postgres failed", "No space left · shop"),
            listOf("node.offline", "Offline · fra1", "🔴 fra1 is offline: it has not answered for 2m0s. Services on it may be down.", "fra1 is offline", "It has not answered for 2 min. Services on it may be down."),
            listOf("node.online", "Online · fra1", "🟢 fra1 is back online.", "fra1 is online again", "fra1 is back online."),
            listOf("monitor.triggered", "Triggered · api", "🔴 High CPU on api (shop/production): cpu is 0.9 (above 0.8)", "High CPU on api", "shop · cpu is 0.9 (above 0.8)"),
            listOf("monitor.resolved", "Resolved · api", "🟢 Resolved: High CPU on api (shop/staging)", "High CPU on api is over", "shop, staging"),
            // Nothing this knows: as it came, without the sign before it.
            listOf("test", "Test", "Notifications from this installation reach this device.", "Test", "Notifications from this installation reach this device."),
            // An installation that already says it so.
            listOf("deployment.succeeded", "api is live", "shop", "api is live", "shop"),
        ).forEach { (type, title, body, says, under) -> assertEquals(PushWords(says, under), PushWords.of(type, title, body)) }
    }

    /** The installation says a time of day in UTC; a phone shows its own. */
    @Test fun lostTables() {
        fun clock(at: String) = Format.time(Instant.parse(at), seconds = false)
        fun says(body: String, sent: String) = PushWords.of("database.tables_gone", "Tables disappeared · postgres", body, Instant.parse(sent))
        val rest = "users, orders, payments and 11 more, about 104,000 rows. A deploy of api was running. Servera can open them again."
        assertEquals(PushWords("14 tables disappeared from postgres", "At ${clock("2026-12-22T12:02:00Z")}. $rest"), says("14 tables disappeared from postgres at 12:02 UTC. $rest", "2026-12-22T12:04:10Z"))
        assertEquals(PushWords("14 tables disappeared from postgres", "Around ${clock("2026-12-21T23:58:00Z")}. $rest"), says("14 tables disappeared from postgres around 23:58 UTC. $rest", "2026-12-22T00:01:00Z"))
        // Which project's database it was stands before the time, as with every other notification.
        listOf(
            Triple("14 tables disappeared from postgres (shop/production) at 12:02 UTC.", "14 tables disappeared from postgres", "shop · at "),
            Triple("The table users in postgres (shop/staging) lost its rows at 12:02 UTC.", "The table users in postgres lost its rows", "shop, staging · at "),
            Triple("The database shop disappeared from postgres (shop/production) around 12:02 UTC.", "The database shop disappeared from postgres", "shop · around "),
        ).forEach { (said, title, begins) ->
            assertEquals(PushWords(title, "$begins${clock("2026-12-22T12:02:00Z")}. Servera can open them again."), says("$said Servera can open them again.", "2026-12-22T12:04:10Z"))
        }
    }

    /** A tap opens where it is mended: the server, the service's deployments, or the question. */
    @Test fun links() {
        val installation = UUID.randomUUID(); val one = UUID.randomUUID(); val two = UUID.randomUUID()
        fun place(payload: PushPayload) = Destination.of(payload.link)!!
        val payload = PushPayload(type = "node.offline", title = "", body = "", installation = installation, node = "$one")
        assertEquals(one, Place.of(place(payload)).server)
        val service = place(payload.copy(type = "deployment.failed", project = one, service = two))
        assertNull(service.address); assertEquals(two, service.serviceID); assertEquals(ServicePlace.Deployments, service.tab)
        assertEquals("/approve/$two", place(payload.copy(approval = two)).address)
    }

    @Test fun asksTheRelayAndTellsTheInstallation() = runBlocking {
        MockWebServer().use { server ->
            server.start()
            fun answer(code: Int, body: String = "") = server.enqueue(MockResponse.Builder().code(code).body(body).build())
            val grants = Grants(server.url("/").toString()); val address = mapOf("fcmToken" to "t", "app" to "android")
            answer(201, """{"grant":"g1"}"""); assertEquals("g1", grants.create(address))
            server.takeRequest().let { assertEquals("POST /v1/grants", "${it.method} ${it.target}"); assertEquals(JSONValue.parse("""{"fcmToken":"t","app":"android"}"""), JSONValue.parse(it.body!!.utf8())) }
            answer(410); assertFalse(grants.update("g1", address)); assertEquals("Bearer g1", server.takeRequest().headers["Authorization"])
            answer(204); assertTrue(grants.update("g1", address)); server.takeRequest()
            answer(429, """{"error":"too many"}""")
            assertEquals("Too many", runCatching { grants.create(address) }.exceptionOrNull()?.message); server.takeRequest()

            // An installation from before agents asked: once more, without the field it does not know.
            answer(400, """{"error":"json: unknown field \"answers\""}"""); answer(200, """{"enabled":true,"events":["test"],"catalog":[],"admin":true}""")
            val now = APIClient(server.url("/").toString(), "srv").notifyPhone("https://relay", "g1", "key", null)
            assertTrue(now.enabled)
            assertEquals(JSONValue.parse("""{"relayUrl":"https://relay","grant":"g1","publicKey":"key","answers":true}"""), JSONValue.parse(server.takeRequest().body!!.utf8()))
            assertEquals(JSONValue.parse("""{"relayUrl":"https://relay","grant":"g1","publicKey":"key"}"""), JSONValue.parse(server.takeRequest().body!!.utf8()))
            assertFalse(isFromBefore(APIError(500, "unknown field \"answers\"")))
        }
    }

    @Test fun phases() {
        assertEquals("api is deploying", DeployPhase("building").sentence("api")); assertNotNull(DeployPhase("building").note); assertNull(DeployPhase("deploying").note)
        assertEquals("api was held back", DeployPhase("held").sentence("api")); assertEquals("api was not deployed", DeployPhase("cancelled").sentence("api"))
    }

    @Test fun glance() = runBlocking {
        val id = UUID.randomUUID()
        val list = Json.api.decodeFromString(NeedsList.serializer(), """{"state":"needs","count":2,"facts":[],"rows":[
            {"id":"b","rank":"waiting","title":"The last backup of postgres failed","detail":"No space left. More.","where":"Shop","action":{"label":"Open","url":"/servers/1?a=b c"}},
            {"id":"a","rank":"broken","title":"api is down","detail":"It ran out of memory: it used 512 MB","where":"","action":{"label":"Open","url":"/x"}},
            {"id":"c","rank":"idea","title":"Keep a copy","action":{"label":"Open","url":"/y"}}]}""")
        val glance = Glance.of(list, id, null)
        assertEquals(listOf("api is down", "The last backup of postgres failed"), glance.lines)
        assertEquals("It ran out of memory", glance.needs[0].line); assertEquals("No space left · Shop", glance.needs[1].line)
        assertTrue(Destination.of(glance.link)!!.showsState)
        assertEquals("/servers/1?a=b c", Destination.of(glance.link(glance.needs[1]))!!.address)
        assertEquals(Glance.State.Unknown, glance.stale(Instant.now()).state)
        assertEquals("api is down", glance.copy(count = 1).headline)
        assertEquals("Not connected", Glance.load(null, false, null).headline)
        MockWebServer().use { server ->
            server.start()
            val installation = Installation(id, server.url("/").toString().trimEnd('/'), id, "", "", "")
            fun answer(code: Int, body: String) = server.enqueue(MockResponse.Builder().code(code).body(body).build())
            answer(401, "{}"); assertEquals(Glance.State.NotConnected, Glance.load(installation, false, "t").state)
            answer(404, "{}"); answer(200, "[]"); assertEquals(Glance.State.Fine, Glance.load(installation, false, "t").state)
            answer(503, ""); assertEquals("Servera does not answer", Glance.load(installation, true, "t").why)
        }
    }
}
