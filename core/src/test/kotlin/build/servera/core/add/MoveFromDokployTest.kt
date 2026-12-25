package build.servera.core.add

import build.servera.core.CanvasService
import build.servera.core.DomainSummary
import build.servera.core.Service
import build.servera.core.ServiceState
import build.servera.core.VolumeSummary
import kotlinx.coroutines.runBlocking
import mockwebserver3.MockResponse
import mockwebserver3.MockWebServer
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import java.time.Duration
import java.time.Instant
import java.util.UUID

/** A move from Dokploy: its steps, as the dashboard reads them (features/project/migration.test.ts), and what its installation can do. */
class MoveFromDokployTest {
    private val web = UUID(0, 10)
    private val db = UUID(0, 11)
    private val shop = UUID(0, 13)
    private val folders = listOf("/data", "/uploads")
    private fun at(time: String) = Instant.parse("2026-12-22T${time}Z")

    private fun service(id: UUID, name: String, now: String = "online", domain: String? = null, volumes: List<String> = emptyList()) = CanvasService(
        Service(id, name, kind = if (id == web) "app" else "database"), state = ServiceState(now), volumes = volumes.map { VolumeSummary(mountPath = it) },
        domains = listOfNotNull(domain?.let { DomainSummary(shop, "shop.example.test", "custom", DomainSummary.DNS(it)) }),
    )
    private fun copy(id: UUID, state: String = "done", path: String? = null, from: String = "10:00:00", to: String = "10:02:00", counts: List<MoveEnvironment.Count> = emptyList(), warnings: List<String>? = null) =
        MoveEnvironment.Copy(id, state, at(from), at(to).takeIf { state != "running" }, counts = counts, path = path, warnings = warnings)
    private val all = listOf(copy(db), copy(web, path = "/data"), copy(web, path = "/uploads"))
    private val command = MoveEnvironment.Command(at("10:20:00"), at("11:20:00"))
    private fun cutover(state: String) = MoveEnvironment.Cutover(state, at("11:00:00"))

    private fun environment(copies: List<MoveEnvironment.Copy>, command: MoveEnvironment.Command? = null, cutover: MoveEnvironment.Cutover? = null, container: String? = "shop") = MoveEnvironment(
        UUID(0, 14), listOf(MoveEnvironment.Service(db, "db", "postgres", "database", container = container), MoveEnvironment.Service(web, "web", null, "app", folders, container)), copies, cutover, command,
    )
    private fun move(
        copies: List<MoveEnvironment.Copy>, command: MoveEnvironment.Command? = null, cutover: MoveEnvironment.Cutover? = null, domain: String? = "elsewhere", now: String = "online", switches: Boolean = true,
        canvas: List<CanvasService> = listOf(service(web, "web", now, domain, folders), service(db, "db")), container: String? = "shop",
    ) = Move.read(environment(copies, command, cutover, container), canvas, MoveSource.Dokploy, switches, at("10:30:00"))!!
    private fun steps(move: Move) = move.steps.joinToString(" ") { it.id.name.lowercase() }

    private val short = "bring services switch finish"
    private val long = "bring data services switch finish"

    @Test fun needsNoCopyBeforeTheSwitch() {
        assertEquals(short, steps(move(emptyList())))
        assertEquals(long, steps(move(all)))
        // A command to copy first is out; that of a switch belongs to the switch.
        assertEquals(long, steps(move(emptyList(), command)))
        assertEquals(short, steps(move(emptyList(), command, cutover("running"))))
        // Nor is what a switch copies a step that was done before it.
        assertEquals(short, steps(move(listOf(copy(db, "running")), command, cutover("running"))))
        assertEquals(short, steps(move(all, cutover = cutover("running"))))
        assertEquals(long, steps(move(all, cutover = cutover("failed"))))
        assertEquals("Move back to Dokploy", move(emptyList(), cutover = cutover("moving-back")).current.title)
    }

    @Test fun isNotFinishedWithoutItsData() {
        for (state in listOf("live", "ready", "local")) {
            assertEquals(Move.Kind.Data, move(emptyList(), domain = state).current.id)
            assertEquals(Move.Kind.Finish, move(all, domain = state).current.id)
            // Nor does it seem so while the map still has the domains here, right after a Move Back.
            assertEquals(Move.Kind.Switch, move(listOf(copy(db, "failed")), cutover = cutover("moved-back").copy(finishedAt = at("10:29:50")), domain = state).current.id)
        }
    }

    @Test fun countsOnThroughASwitchForWhoeverCopiedFirst() {
        fun count(copies: List<MoveEnvironment.Copy>, state: String? = null) = move(copies, cutover = state?.let { cutover(it).copy(copied = true) }).let { "${it.current.id.name.lowercase()} ${it.done}/${it.steps.size}" }
        assertEquals("switch 3/5", count(all))
        assertEquals("switch 3/5", count(listOf(copy(db, "running")) + all.drop(1), "running"))
        assertEquals("finish 4/5", count(all, "switched"))
        assertEquals("switch 3/5", count(all, "moving-back"))
    }

    @Test fun followsACopyThatAPersonMakesAfterASwitchFailed() {
        fun after(copies: List<MoveEnvironment.Copy>, command: MoveEnvironment.Command? = null, cancelled: Boolean? = null) =
            move(copies, command, MoveEnvironment.Cutover("failed", at("09:50:00"), at("10:10:00"), cancelled = cancelled), now = "down")
        fun how(m: Move) = "${m.current.id.name.lowercase()} ${m.tone?.name?.lowercase() ?: "calm"} ${if (m.waiting) "waiting " else ""}${m.data.joinToString(",") { it.state }}"
        val its = listOf(copy(db, "failed"))
        fun later(state: String) = listOf(copy(db, state, from = "10:25:00", to = "10:26:00"))
        // The copy that failed was the switch's own: that is told by the switch.
        assertEquals("switch danger failed,none,none", how(after(its)))
        assertEquals(short, steps(after(its)))
        assertEquals("switch calm failed,none,none", how(after(its, cancelled = true)))
        // Then somebody copies.
        assertEquals("data warning waiting none,none,none", how(after(its, command)))
        assertEquals("data warning waiting running,none,none", how(after(later("running"), command)))
        assertEquals("data danger failed,none,none", how(after(later("failed"))))
        assertEquals("data calm done,none,none", how(after(later("done"))))
        assertEquals("switch danger done,done,done", how(after(later("done") + all.drop(1))))
    }

    /** v0.1.0-rc.52 and older: the data is a step, and the domains are the person's. */
    @Test fun staysAsItWasWhereNothingSwitches() {
        val whole = "bring data services finish"
        assertEquals(listOf(whole, whole, whole), listOf(move(emptyList(), switches = false), move(all, switches = false), move(emptyList(), command, switches = false)).map(::steps))
        assertEquals(Move.Kind.Data to Move.Kind.Finish, move(emptyList(), switches = false).current.id to move(all, switches = false).current.id)
        // One without a domain of its own has no switch either way.
        assertEquals(whole, steps(move(emptyList(), domain = null)))
    }

    @Test fun knowsWhatIsStillHere() {
        val gone = move(listOf(copy(db)), canvas = listOf(service(web, "web", volumes = listOf("/data/")), service(db, "db")))
        assertEquals(listOf("db", "web /data"), gone.data.map { it.name })
        assertEquals(listOf("web /uploads"), environment(listOf(copy(db), copy(web, "running", "/uploads"))).copyingNow)
        // Imported before its data could be copied.
        assertEquals(listOf("web", "db"), move(emptyList(), container = null).startedEmpty.map { it.service.name })
        assertTrue(move(emptyList()).startedEmpty.isEmpty())
    }

    /** Of a copy from Dokploy, which can be the only one, a difference is always told, with what was left out. */
    @Test fun saysWhatTheCopyFound() {
        fun found(vararg copies: MoveEnvironment.Copy) = move(copies.toList() + all.drop(1), switches = false).steps.first { it.id == Move.Kind.Data }.result
        assertEquals("Same as on Dokploy", found(copy(db, counts = listOf(MoveEnvironment.Count("public.orders", 3, 3))))?.text)
        assertEquals(Move.Result("orders differs", warns = true, detail = listOf("orders: 5 on Dokploy, 3 here", "db: a role was left out")),
            found(copy(db, counts = listOf(MoveEnvironment.Count("public.orders", 5, 3)), warnings = listOf("a role was left out"))))
        assertEquals("1 warning", found(copy(db, warnings = listOf("a role was left out")))?.text)
    }

    @Test fun knowsHowLongTheLastCopyTook() {
        val two = environment(listOf(copy(db), copy(web, path = "/data", to = "10:01:00"), copy(web, "failed", "/uploads", to = "12:00:00")))
        assertEquals(Duration.ofMinutes(2) to Duration.ofMinutes(3), two.lastCopyTook(MoveSource.Railway) to two.lastCopyTook(MoveSource.Dokploy))
        assertEquals(null to null, environment(emptyList()).lastCopyTook(MoveSource.Railway) to environment(emptyList()).lastCopyTook(MoveSource.Dokploy))
    }

    /** The server lets a command last longer once something of it has come. */
    @Test fun tellsANewerCommandFromOneThatRuns() {
        fun replaced(made: String, expires: String) = environment(emptyList(), MoveEnvironment.Command(at(made), at(expires))).replaces(at("11:20:00"))
        assertEquals(listOf(false, false, false, true), listOf(replaced("10:20:00", "11:20:00"), replaced("10:20:00", "11:45:00"), replaced("10:10:00", "11:45:00"), replaced("10:20:05", "11:20:05")))
        assertFalse(environment(emptyList()).replaces(at("11:20:00")))
    }

    @Test fun asksForWhatIsMissing() {
        assertEquals(listOf("web /data", "web /uploads"), move(all.dropLast(1)).missing.map { it.name })
        assertEquals(3, move(all).missing.size)
        val sent = requests(201 to """{"command":"curl x","expiresAt":"2026-12-22T11:20:00Z"}""") { client ->
            val made = MoveCalls(client, UUID(0, 1), mapOf("environment" to "e")).command(listOf(web))
            // It holds a token, which no log should have.
            assertEquals("curl x" to "MoveCommand", made.command to "$made")
        }
        assertEquals(listOf("""POST /projects/${UUID(0, 1)}/migration/command?environment=e {"serviceIds":["$web"]}"""), sent)
    }

    @Test fun knowsWhenASwitchUndoesWhatItDid() {
        fun step(id: String, state: String) = MoveEnvironment.Cutover.Step(id, state = state)
        assertTrue(cutover("running").copy(steps = listOf(step("copy", "failed"))).puttingBack)
        assertFalse(cutover("running").copy(steps = listOf(step("copy", "done"), step("proxy", "failed"))).puttingBack)
        assertFalse(cutover("failed").copy(steps = listOf(step("copy", "failed"))).puttingBack)
        // From the moment of cancelling, before its step has ended.
        assertTrue(cutover("running").copy(cancelled = true).puttingBack)
        assertFalse(cutover("failed").copy(cancelled = true).puttingBack)
    }

    /** What this installation can do, and what it was asked for that. */
    private fun learns(move: Migration, vararg codes: Int, known: MoveCalls.Dokploy = MoveCalls.Dokploy()): Pair<MoveCalls.Dokploy, List<String>> = MockWebServer().use { server ->
        server.start()
        for (code in codes) server.enqueue(MockResponse.Builder().code(code).body("{}").build())
        val new = runBlocking { MoveCalls(build.servera.core.APIClient(server.url("/").toString(), "t"), UUID(0, 1), emptyMap()).dokploy(move, known) }
        new to List(server.requestCount) { server.takeRequest().target.removePrefix("/api/v1/projects/${UUID(0, 1)}") }
    }

    @Test fun asksWhatTheInstallationCanDo() {
        val old = Migration(listOf(environment(emptyList(), container = null)), source = "dokploy")
        val new = Migration(listOf(environment(emptyList())), source = "dokploy")
        assertEquals(MoveCalls.Dokploy(true, true) to listOf("/migration/command", "/api/move/switch"), learns(old, 405, 410))
        assertEquals(MoveCalls.Dokploy(false, false) to listOf("/migration/command"), learns(old, 404))
        // What was imported since says so itself; whoever may not switch is told apart as well.
        assertEquals(listOf(410 to true, 404 to false, 502 to null, 200 to null).map { MoveCalls.Dokploy(true, it.second) }, listOf(410, 404, 502, 200).map { learns(new, it).first })
        // A switch says that there is one, and what is known is not asked for again.
        assertEquals(MoveCalls.Dokploy(true, true) to emptyList<String>(), learns(Migration(listOf(environment(emptyList(), cutover = cutover("moved-back"))), source = "dokploy")))
        assertEquals(MoveCalls.Dokploy(true, true) to emptyList<String>(), learns(old, known = MoveCalls.Dokploy(true, true)))
        assertEquals(MoveCalls.Dokploy() to emptyList<String>(), learns(old.copy(source = "railway")))
    }
}
