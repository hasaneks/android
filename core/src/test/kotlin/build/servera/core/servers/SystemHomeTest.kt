package build.servera.core.servers

import build.servera.core.APIClient
import build.servera.core.Json
import kotlinx.coroutines.runBlocking
import mockwebserver3.MockResponse
import mockwebserver3.MockWebServer
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.util.UUID

/** Where Servera runs and the names that lead to a server, as the dashboard says them (web/src/features/nodes/home.test.ts). */
class SystemHomeTest {
    private val small = UUID.randomUUID()
    private val big = UUID.randomUUID()

    @Test fun readsWhereServeraRuns() {
        val home = Json.api.decodeFromString<SystemHome>("""{"nodeId":"$small","name":"small","copies":[{"nodeId":"$big","name":"big"}],"former":["$big"],"reachable":true,
            "move":{"attempt":"a","fromId":"$small","fromName":"small","toId":"$big","toName":"big","state":"running","step":"something new",
                    "startedAt":"2026-12-23T10:00:00Z","updatedAt":"2026-12-23T10:00:00Z","percent":12}}""")
        assertTrue(home.moving && home.pause == 2)
        assertTrue(home.wasOn(big) && !home.wasOn(small) && home.hasCopyOn(big) && !home.hasCopyOn(small))
        // The one it runs on now is none it was on.
        assertFalse(home.copy(former = listOf(small)).wasOn(small))
        val bare = Json.api.decodeFromString<SystemHome>("""{"nodeId":"$small","name":"small"}""")
        assertTrue(!bare.moving && bare.pause == 60 && !bare.wasOn(big) && !bare.hasCopyOn(big))
        assertEquals(5, bare.copy(address = SystemHome.Address("mac", "tunnel")).pause)
    }

    @Test fun saysWhatKeepsTheAddressWhereItWas() {
        assertEquals("big does not answer: open TCP 443", SystemHome.Address("mac", "certificate", "big does not answer: open TCP 443").note)
        assertEquals("The address moves once its certificate is here.", SystemHome.Address("mac", "certificate", "").note)
        assertTrue("leads here now" in SystemHome.Address("mac", "pointed").note)
        assertEquals("Its tunnel is moving.", SystemHome.Address("mac", "tunnel").note)
    }

    @Test fun namesWhatStillLeadsHere() {
        fun names(vararg records: String) = NodeNames(records.map { NodeNames.Name(it, "domain", "A", "203.0.113.10") })
        assertTrue(names().warning == null && names().still == null && names().clear)
        assertEquals("a.example.com still leads here and will stop working.", names("a.example.com").warning)
        // One record has an A and an AAAA.
        assertEquals("a.example.com still leads here and will stop working.", names("a.example.com", "a.example.com").warning)
        assertEquals("a, b and c still lead here and will stop working.", names("a", "b", "c").warning)
        assertEquals("4 names still lead here and will stop working.", names("a", "b", "c", "d").warning)
        assertEquals(listOf("1 name still leads here", "2 names still lead here"), listOf(names("a").still, names("a", "b").still))
        // An IPv6 address is listed, and holds nothing back.
        assertTrue(NodeNames(listOf(NodeNames.Name("a", "domain", "AAAA"))).run { still == null && clear })

        val list = Json.api.decodeFromString<NodeNames>("""{"names":[{"record":"*.apps.example.com","kind":"apps","type":"A","value":"203.0.113.10","cloudflare":true},{"record":"shop.example.com","kind":"domain","type":"A"}],
            "unread":["old.example.com"],"to":"203.0.113.20","toName":"big"}""")
        assertTrue(list.own && list.toName == "big" && !list.clear)
        assertEquals("Could not check whether old.example.com still leads here.", NodeNames.doubt(list))
        assertEquals("Could not check whether a and b still lead here.", NodeNames.doubt(NodeNames(unread = listOf("a", "b"))))
        assertEquals("Could not check whether names still lead here.", NodeNames.doubt(null))
        assertNull(NodeNames.doubt(names("a")))
        assertEquals(listOf("A 203.0.113.10", "Behind Cloudflare: change it there"), list.names.map { it.says })
        assertEquals(listOf("Generated addresses", null), list.names.map { it.purpose })
    }

    @Test fun asksExactlyThis() = runBlocking<Unit> {
        MockWebServer().use { server ->
            server.start()
            for (body in listOf("""{"nodeId":"$small","name":"small"}""", """{"names":null}""", """{"names":[]}""", "")) server.enqueue(MockResponse.Builder().body(body).build())
            val calls = ServerCalls(APIClient(server.url("/").toString(), "t"))
            assertEquals("small", calls.home().name)
            assertTrue(calls.names(big).clear && calls.pointNames(big).clear)
            calls.deleteHomeCopy(big)
            assertEquals(
                listOf("GET /api/v1/system/home", "GET /api/v1/nodes/$big/names", "POST /api/v1/nodes/$big/names/point", "DELETE /api/v1/nodes/$big/home-copy"),
                List(4) { server.takeRequest().run { "$method $target" } },
            )
        }
    }
}
