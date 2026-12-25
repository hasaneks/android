package build.servera.core.servers

import build.servera.core.APIClient
import build.servera.core.Json
import build.servera.core.Place
import build.servera.core.settings.Identity
import build.servera.core.settings.UpgradeState.Stage.Done
import build.servera.core.settings.UpgradeState.Stage.Later
import build.servera.core.settings.UpgradeState.Stage.Now
import kotlinx.coroutines.runBlocking
import mockwebserver3.MockResponse
import mockwebserver3.MockWebServer
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.time.Instant
import java.util.UUID

/** The move of Servera itself, as the dashboard says it (web/src/features/nodes/home.test.ts). */
class HomeMoveTest {
    private val small = UUID.randomUUID()
    private val big = UUID.randomUUID()
    private val move = HomeMove("a", small, "small", big, "big", "running", "prepare")
    private fun stages(step: String, state: String = "running", away: Boolean = false) = move.copy(step = step, state = state).steps(away).map { it.stage }

    @Test fun goesThroughItsSteps() {
        assertEquals(listOf(Now, Later, Later), stages("check"))
        assertEquals(listOf(Now, Later, Later), stages("hold"))
        assertEquals(listOf(Done, Now, Later), stages("switch"))
        assertEquals(listOf(Done, Now, Later), stages("start"))
        assertEquals(listOf(Done, Done, Now), stages("follow"))
        assertEquals(listOf(Done, Done, Done), stages("done", "done"))
        // A step this app does not know of is the first one still, and cannot be called off.
        assertEquals(listOf(Now, Later, Later), stages("something new"))
        assertFalse(move.copy(step = "something new").cancellable)
    }

    @Test fun takesNoAnswerForTheChange() {
        assertEquals(listOf(Done, Now, Later), stages("hold", away = true))
        assertEquals(listOf(Done, Done, Now), stages("follow", away = true))
    }

    @Test fun saysHowFarItIs() {
        val steps = move.copy(percent = 40.0, detail = "Copying the buckets", expectedSeconds = 22.0).steps()
        assertEquals(listOf("Copy everything", "Start on big", "Connect small"), steps.map { it.name })
        assertEquals(listOf("40%", "Copying the buckets", "Servera is away for about 25 seconds"), listOf(steps[0].value, steps[0].note, steps[1].note))
        assertEquals("Waits for a backup of db, a build of web", move.copy(step = "hold", waitsFor = listOf("a backup of db", "a build of web")).steps()[0].note)
        assertEquals("Servera is away for about 10 minutes", move.copy(expectedSeconds = 600.0).steps()[1].note)
        assertEquals("Servera is away for about 5 seconds", move.copy(expectedSeconds = 1.0).steps()[1].note)
        val away = move.copy(percent = 100.0, detail = "Copying", expectedSeconds = 22.0).steps(away = true)
        assertEquals(listOf(null, null, "Servera answers again in a moment"), listOf(away[0].value, away[0].note, away[1].note))
    }

    @Test fun canBeCalledOffUntilServeraStepsAside() {
        assertEquals(listOf("check", "prepare", "hold"), listOf("check", "prepare", "hold", "switch", "start", "follow").filter { move.copy(step = it).cancellable })
        assertFalse(move.copy(state = "failed").cancellable)
    }

    @Test fun tellsOfAFailureForADay() {
        val at = Instant.parse("2026-06-23T10:00:00Z")
        val failed = move.copy(state = "failed", endedAt = at)
        assertTrue(failed.failedLately(at.plusSeconds(3600)))
        assertFalse(failed.failedLately(at.plusSeconds(90_000)) || move.failedLately(at))
    }

    @Test fun saysWhereAPrivateInstallationOpens() {
        val home = SystemHome(small, "small", "https://k7f3q.example.com")
        assertEquals("k7f3q.example.com", home.opens("none"))
        assertEquals(listOf(null, null, null, null), listOf(home.opens("address"), home.opens("cloudflare"), home.opens(null), home.copy(url = null).opens("none")))
    }

    @Test fun asksAnewHowItIsReached() {
        val before = SystemHome(small, "small")
        val moving = before.copy(move = move)
        val moved = SystemHome(big, "big", move = move.copy(state = "done"))
        assertEquals(4, setOf(before.reach, moving.reach, moved.reach, moved.copy(address = SystemHome.Address("small", "pointed")).reach).size)
        // How far the copy is says nothing about that.
        assertEquals(moving.reach, moving.copy(move = move.copy(percent = 50.0)).reach)
    }

    @Test fun asksWhatItWaitsFor() {
        val clear = Json.api.decodeFromString<HomeCheck>("""{"problems":[],"waitsFor":["a backup of db","a build of web"]}""")
        assertTrue(clear.clear && clear.question.endsWith("where they are. It starts now and waits for a backup of db, a build of web."))
        assertTrue(HomeCheck().question.endsWith("Your apps keep running where they are."))
        assertFalse(HomeCheck(listOf("big is offline")).clear)
    }

    @Test fun offersOnlyWhatCanTakeIt() {
        val node = ServerNode(big, "big", "online", online = true)
        val home = SystemHome(small, "small")
        assertTrue(node.canBeHome(home))
        assertFalse(node.canBeHome(null) || node.canBeHome(SystemHome(big, "big")) || node.canBeHome(home.copy(move = move)))
        assertFalse(listOf(node.copy(online = false), node.copy(isPublic = false), node.copy(status = "pending"), node.copy(controlPlane = true)).any { it.canBeHome(home) })
    }

    @Test fun anInstallationOnAComputerMovesToAServer() {
        assertEquals(listOf(false, false, true, true), listOf(null, "address", "cloudflare", "none").map(DialsOut::from))
        // Behind its tunnel still, but on a server.
        val computer = ServerNode(small, "small")
        val doors = listOf("address", "cloudflare", "none")
        assertEquals(listOf(false, true, true), doors.map { DialsOut.fromComputer(it, computer) })
        assertEquals(listOf(false, false, false), doors.map { DialsOut.fromComputer(it, computer.copy(meshEndpoint = "203.0.113.20:51820")) })
    }

    @Test fun asksForAnAddressWhereNothingFindsServera() {
        assertEquals(listOf(true, false, false, false, false), listOf("203.0.113.10", "203.0.113", "example.com", "203.0.113.10:22", "").map(DialsOut::isAddress))
        // One of before nothing could join, and says so. It is not known yet: nothing is refused.
        assertTrue("Cloudflare Tunnel" in DialsOut.alone("cloudflare", false)!! && "private" in DialsOut.alone("none", false)!!)
        assertNull(DialsOut.alone("address", false) ?: DialsOut.alone("cloudflare", true) ?: DialsOut.alone("none", null))
    }

    @Test fun anAddressAsksWhetherServeraMoves() {
        val place = Place.of("/servers/$big#${Place.MOVE_HOME}")!!
        assertTrue(place.server == big && place.section == Place.MOVE_HOME)
        assertNull(place.farther?.section)
        assertNull(Place.of("/servers/$big")?.section)
        assertNull(Place.of("/servers#${Place.MOVE_HOME}")?.section)
    }

    @Test fun asksExactlyThis() = MockWebServer().use { server ->
        server.start()
        val started = """{"attempt":"a","fromId":"$small","fromName":"small","toId":"$big","toName":"big","state":"running","step":"check"}"""
        for (body in listOf("""{"problems":null}""", started, "")) server.enqueue(MockResponse.Builder().body(body).build())
        val calls = ServerCalls(APIClient(server.url("/").toString(), "t"))
        runBlocking { assertTrue(calls.checkHome(big).clear && calls.moveHome(big, Identity("secret", " 123 ")).runs); calls.cancelHomeMove() }
        val sent = List(3) { server.takeRequest() }
        assertEquals(listOf("POST /api/v1/system/home/check", "POST /api/v1/system/home/move", "POST /api/v1/system/home/move/cancel"), sent.map { "${it.method} ${it.target}" })
        assertEquals(listOf("""{"nodeId":"$big"}""", """{"nodeId":"$big","password":"secret","code":"123"}"""), sent.take(2).map { it.body?.utf8() })
    }
}
