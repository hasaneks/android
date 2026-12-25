package build.servera.core.servers

import build.servera.core.APIClient
import build.servera.core.APIError
import build.servera.core.JSONValue
import build.servera.core.Json
import build.servera.core.NeedsList
import build.servera.core.Place
import build.servera.core.Tone
import kotlinx.coroutines.runBlocking
import mockwebserver3.MockResponse
import mockwebserver3.MockWebServer
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Assert.fail
import org.junit.Test
import java.time.Instant
import java.util.UUID

class ServerTest {
    private val gb = 1_073_741_824.0
    private val now: Instant = Instant.parse("2026-06-01T12:00:00Z")
    private val a = UUID.fromString("00000000-0000-4000-8000-00000000000a")
    private fun node(name: String = "one", capacity: ServerNode.Capacity? = null, online: Boolean = true) = ServerNode(UUID.nameUUIDFromBytes(name.toByteArray()), name, "ready", online = online, capacity = capacity)
    private fun disk(free: Double) = ServerNode.Capacity(diskBytes = 100 * gb, diskFree = free * gb)

    @Test fun reads() {
        val node = Json.api.decodeFromString<ServerNode>("""{"id":"$a","name":"x","status":"pending","schedulable":true,"online":false,"public":false,"meshIndex":3,"meshEndpoint":"1.2.3.4:51820","meshUnreachable":null,"new":1}""")
        assertTrue(node.joining && node.behindRouter && !node.takesWork)
        assertNull(node.publicAddress)
        assertEquals("Behind a router", node.whereabouts)
        assertEquals("10.127.0.3", node.meshAddress)
        assertEquals("1.2.3.4", node.copy(isPublic = true, address = "").publicAddress)
        assertEquals("server-4", ServerNode.nextName(listOf("a", "server-3")))
    }

    /** An installation of before knows no `address`: it is sent only where there is one. */
    @Test fun sendsAnAddressOnlyWhereItAsks() = MockWebServer().use { server ->
        server.start()
        repeat(2) { server.enqueue(MockResponse.Builder().body("""{"joinCommand":"curl","node":{"id":"$a","name":"x"}}""").build()) }
        val calls = ServerCalls(APIClient(server.url("/").toString(), "t"))
        runBlocking { calls.add("x", false); calls.add("x", false, "203.0.113.10") }
        assertEquals(listOf("""{"name":"x","noPublicAddress":false}""", """{"name":"x","noPublicAddress":false,"address":"203.0.113.10"}"""), List(2) { server.takeRequest().body?.utf8() })
    }

    @Test fun standsAsItIs() {
        assertNull(node().standing(ServersTold(), now).word)
        assertEquals("Takes no new services", node().copy(schedulable = false).standing(ServersTold(), now).word)
        assertEquals("Updating", node().standing(ServersTold(updating = "one"), now).word)
        val away = node(online = false)
        assertEquals("Offline", away.standing(ServersTold(), now).word)
        assertEquals("Reconnecting", away.copy(lastSeenAt = now.minusSeconds(100)).standing(ServersTold(), now).word)
        val gone = away.copy(lastSeenAt = now.minusSeconds(7200)).standing(ServersTold(), now)
        assertTrue(gone.tone == Tone.Danger && gone.word!!.startsWith("Offline for 2"))
    }

    @Test fun tellsTrouble() {
        assertTrue(node(capacity = disk(12.0)).troubles(ServersTold()).isEmpty())
        val tight = node(capacity = disk(9.0))
        assertEquals(Tone.Warning, tight.troubles(ServersTold()).tone(ServerMeasure.Disk))
        // A meter shows it, so no word is said of it.
        assertNull(tight.standing(ServersTold(), now).word)
        assertEquals(Tone.Danger, node(capacity = disk(0.5)).troubles(ServersTold()).tone(ServerMeasure.Disk))
        val need = NeedsList.Need("server-disk-soon:${tight.id}", "waiting", "The disk of one is full in 3 days", action = NeedsList.Need.Action("Open", "/servers"))
        val all = tight.copy(meshUnreachable = listOf("b", "c")).troubles(ServersTold(listOf(need)))
        assertEquals(listOf("Cannot reach b, c", "The disk is almost full", "The disk is full in 3 days"), all.map { it.title })
    }

    @Test fun troubleComesFirst() {
        val list = listOf(node("server-10"), node("server-2"), node("held").copy(schedulable = false), node("away", online = false), node("new").copy(status = "pending"))
        assertEquals(listOf("away", "new", "held", "server-2", "server-10"), list.inOrder(ServersTold(), now).map { it.name })
    }

    @Test fun disksInFewLines() {
        val storage = ServerStorage(
            listOf(ServerStorage.Array("md0", "raid1", 2, 1, "resync 4%"), ServerStorage.Array("md1", "raid1", 2, 2)),
            listOf(ServerStorage.Disk("sda", wearPercent = 3), ServerStorage.Disk("sdb", wearPercent = 7), ServerStorage.Disk("sdc", passed = false)), now.minusSeconds(100_000),
        )
        val facts = storage.facts(now)
        assertEquals(listOf("md0", "RAID 1", "sdc", "Other disks", "Disks last checked"), facts.map { it.name })
        assertEquals("1 of 2 disks · RAID 1 · resync 4%", facts[0].says)
        assertEquals("2 healthy · up to 7%\u00a0worn", facts[3].says)
        assertTrue(facts[0].wrong && facts[2].wrong && !facts[3].wrong)
    }

    private val project = UUID.randomUUID()
    private val environment = UUID.randomUUID()
    private fun service(name: String, cpu: Double = 0.0, memory: Double = 0.0, state: String = "running") =
        ServerContents.Service(UUID.nameUUIDFromBytes(name.toByteArray()), name, "app", projectId = project, projectName = "shop", environmentId = environment, environmentName = "production", containers = 1, healthy = 1, state = state, cpuPercent = cpu, memoryBytes = memory)
    private fun volume(of: ServerContents.Service?, bytes: Double) = ServerContents.Volume(UUID.randomUUID(), "data", "/data", bytes, project, "shop", of?.serviceId, of?.serviceName, environment, "staging")

    @Test fun whatTakesIt() {
        val web = service("web", 50.0, 10.0)
        val db = service("db", 10.0, 90.0, "failed").copy(restarts = 2)
        val contents = ServerContents(true, listOf(web, db), listOf(volume(db, 30.0), volume(null, 40.0)), listOf(ServerContents.Other("build", 20.0, 5.0)))
        val node = node(capacity = ServerNode.Capacity(diskBytes = 200.0, diskFree = 100.0))
        assertEquals(listOf("web", "Builds and jobs", "db"), ServerTaker.of(node, contents, ServerMeasure.CPU).map { it.name })
        val memory = ServerTaker.of(node, contents, ServerMeasure.Memory)
        assertEquals("Down, restarted 2 times" to Tone.Danger, memory[0].trouble)
        assertEquals(web.serviceId, ServerTaker.of(node, contents, ServerMeasure.CPU)[0].open!!(Place(server = a)).service)
        val disk = ServerTaker.of(node, contents, ServerMeasure.Disk)
        assertEquals(listOf("data", "db", "Everything else"), disk.map { it.name })
        assertEquals("No service uses it" to Tone.Neutral, disk[0].trouble)
        assertNull(disk[0].open)
        assertEquals("shop · staging", disk[1].of)
        assertEquals(30.0, disk[2].amount, 0.0)
        assertEquals("Its services with a volume wait for it. The others start on your other servers.", node.meanwhile(contents.copy(volumes = listOf(volume(db, 1.0))), true))
        assertEquals("Its services start again when it is back.", node.meanwhile(contents, false))
    }

    @Test fun whatIsLost() {
        assertNull(ServerContents().lost)
        assertEquals("1 backup without a copy elsewhere goes with it, and a, b and c can no longer be put back.", ServerContents(onlyBackups = 1, deleted = listOf("a", "b", "c")).lost)
    }

    @Test fun gapsStayEmpty() {
        val metrics = ServerMetrics(listOf(0, 60, 120, 600, 660).map { ServerMetrics.Point(now.plusSeconds(it.toLong()), cpuPercent = 50.0) })
        val line = metrics.line(ServerMeasure.CPU, 4.0, 1, now.plusSeconds(700))
        assertEquals(listOf(2.0, 2.0, 2.0, null, 2.0, 2.0), line.values)
        assertEquals(60.0, line.step, 0.0)
        assertEquals(now.plusSeconds(660), line.span.endInclusive)
        assertEquals(now.plusSeconds(700 - 3600), line.span.start)
    }

    @Test fun asksExactlyThis() = MockWebServer().use { server ->
        server.start()
        val calls = ServerCalls(APIClient(server.url("/").toString(), "t"))
        fun answer(body: String) = server.enqueue(MockResponse.Builder().body(body).build())
        val join = """{"joinCommand":"curl","node":{"id":"$a","name":"x","public":false}}"""
        listOf("{}", """{"moved":["web"],"needsVolumeMove":null}""", join, join, "", """[{"node":"x","bytes":5},{"node":"y","bytes":9}]""", "null", """[{"node":"x","error":"no room"}]""").forEach(::answer)
        runBlocking {
            calls.take(a, false)
            assertEquals(ServerMoved(listOf("web")), calls.moveAway(a))
            assertEquals(false, calls.add("x", true).node.isPublic)
            calls.newCommand(a)
            calls.remove(a)
            assertEquals(5.0, calls.freeSpace("x"), 0.0)
            try { calls.freeSpace("x"); fail() } catch (e: APIError) { assertTrue("no room" in e.message.orEmpty().lowercase()) }
        }
        val sent = List(8) { server.takeRequest() }
        assertEquals(
            listOf("PATCH /api/v1/nodes/$a", "POST /api/v1/nodes/$a/drain", "POST /api/v1/nodes", "POST /api/v1/nodes/$a/token", "DELETE /api/v1/nodes/$a", "POST /api/v1/system/volume-gc", "POST /api/v1/system/image-gc", "POST /api/v1/system/volume-gc"),
            sent.map { "${it.method} ${it.target}" },
        )
        assertEquals(JSONValue.parse("""{"schedulable":false}"""), JSONValue.parse(sent[0].body!!.utf8()))
        assertEquals(JSONValue.parse("""{"name":"x","noPublicAddress":true}"""), JSONValue.parse(sent[2].body!!.utf8()))
        assertFalse(server.requestCount > 8)
    }
}
