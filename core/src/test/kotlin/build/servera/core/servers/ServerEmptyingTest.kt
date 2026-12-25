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

class ServerEmptyingTest {
    private val small = UUID.randomUUID()
    private val big = UUID.randomUUID()
    private val node = ServerNode(small, "small", "online", schedulable = false, online = true)

    @Test fun countsWhatLeavesAServer() {
        val service = UUID.randomUUID()
        val environment = UUID.randomUUID()
        fun left(id: UUID, name: String) = ServerEmptying.Left(id, environment, name, "It has a standby here")
        fun emptying(moved: Int, now: String?) = ServerEmptying(null, "big", "running", 4, moved, listOf(left(service, "db"), left(UUID.randomUUID(), "cache")), now)
        assertEquals("Moving web to big, 4 of 4", emptying(1, "web").title)
        assertEquals("Moving everything to big, 3 of 4", emptying(0, null).title)
        assertEquals("Moving everything to big, 4 of 4", emptying(4, "").title)

        // What was moved by hand since is no longer named.
        val contents = Json.api.decodeFromString<ServerContents>("""{"reported":true,"services":[],"others":[],"volumes":[{"id":"${UUID.randomUUID()}","name":"data","mountPath":"/data","usedBytes":1,"projectId":"${UUID.randomUUID()}","projectName":"shop",
            "serviceId":"$service","serviceName":"db","environmentId":"$environment","environmentName":"production"}],
            "emptying":{"nodeId":"$small","toId":"$big","toName":"big","state":"stopped","total":4,"moved":1,"left":[],"startedAt":"2026-12-23T10:00:00Z"}}""")
        assertEquals(listOf("db"), emptying(1, null).stayed(contents.volumes).map { it.first.name })
        assertEquals(false, contents.emptying?.runs)
        assertNull(Json.api.decodeFromString<ServerContents>("""{"reported":true}""").emptying)
    }

    @Test fun isEmptiedWhenNothingIsLeft() {
        val done = ServerContents(true, emptying = ServerEmptying(big, "big", "done", 2, 2))
        assertEquals("big", node.emptied(done)?.toName)
        assertNull(node.emptied(null) ?: node.emptied(ServerContents(true)) ?: node.emptied(done.copy(emptying = done.emptying?.copy(state = "running"))))
        // It takes services again, or runs Servera itself.
        assertNull(node.copy(schedulable = true).emptied(done) ?: node.copy(controlPlane = true).emptied(done))
        assertNull(node.emptied(done.copy(volumes = listOf(ServerContents.Volume(big, "data", projectId = big, environmentId = big)))))
    }

    @Test fun anEmptiedServerGoesWhenNothingLeadsThere() {
        val home = SystemHome(big, "big")
        fun name(type: String) = NodeNames(listOf(NodeNames.Name("a.example.com", "domain", type)))
        assertTrue(node.canGo(NodeNames(), home))
        // Not known yet.
        assertFalse(node.canGo(null, home) || node.canGo(NodeNames(), null))
        assertFalse(node.canGo(name("A"), home) || node.canGo(NodeNames(unread = listOf("b.example.com")), home))
        assertTrue(node.canGo(name("AAAA"), home))
        // Visitors come in through it: no record says so, and it would take the way in with it.
        fun through(id: UUID?) = home.copy(address = SystemHome.Address("small", "certificate", throughId = id))
        assertFalse(node.canGo(NodeNames(), through(small)) || node.canGo(NodeNames(), through(null)))
        assertTrue(node.canGo(NodeNames(), through(big)))
    }

    @Test fun asksExactlyThis() = MockWebServer().use { server ->
        server.start()
        repeat(2) { server.enqueue(MockResponse.Builder().body("").build()) }
        val calls = ServerCalls(APIClient(server.url("/").toString(), "t"))
        runBlocking { calls.empty(small, big); calls.stopEmptying(small) }
        val sent = List(2) { server.takeRequest() }
        assertEquals(listOf("POST /api/v1/nodes/$small/empty", "DELETE /api/v1/nodes/$small/empty"), sent.map { "${it.method} ${it.target}" })
        assertEquals("""{"toId":"$big"}""", sent[0].body?.utf8())
    }
}
