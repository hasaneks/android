package build.servera.core.map

import build.servera.core.service.ServiceAction
import build.servera.core.CanvasService
import build.servera.core.Json
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.util.UUID
import kotlin.math.abs

/** Where cards and their lines stand, and where the eye goes. */
class MapTest {
    private fun item(x: Float, y: Float, volume: Boolean = false) = MapLayout.Item(UUID.randomUUID(), x, y, volume)
    private fun near(a: Float, b: Float) = assertEquals(a, b, 0.01f)

    @Test fun placedCardsStay() {
        val a = item(0f, 0f); val b = item(400f, 20f, true)
        assertEquals(mapOf(a.id to Point(0f, 0f), b.id to Point(400f, 20f)), MapLayout.positions(listOf(a, b)))
    }

    @Test fun aPileIsSpread() {
        val pile = List(9) { item(0f, 0f) }
        val at = MapLayout.positions(pile).values.toList()
        assertEquals(9, at.toSet().size)
        for (a in at) for (b in at) if (a != b) assertTrue("$a $b", abs(a.x - b.x) >= 300 || abs(a.y - b.y) >= 133)
        assertEquals(MapLayout.positions(pile), MapLayout.positions(pile))
    }

    @Test fun overlappingCardsMoveDown() {
        val a = item(0f, 0f); val b = item(260f, 10f)
        val at = MapLayout.positions(listOf(b, a))
        assertEquals(Point(0f, 0f), at[a.id])
        assertEquals("by dots, until there is one between them", Point(260f, 150f), at[b.id])
    }

    @Test fun aCardRestsBesideWhatIsThere() {
        assertEquals(Point(40f, 40f), MapLayout.resting(Point(40f, 40f), listOf(Point(1000f, 0f))))
        val rest = MapLayout.resting(Point(20f, 100f), listOf(Point.Zero))
        assertEquals("the nearest free place", Point(20f, 140f), rest)
    }

    @Test fun isReadRowByRow() {
        val a = UUID.randomUUID(); val b = UUID.randomUUID(); val c = UUID.randomUUID()
        assertEquals(listOf(b, a, c), MapLayout.reading(mapOf(a to Point(400f, 0f), b to Point(0f, 30f), c to Point(0f, 60f))))
    }

    @Test fun bounds() {
        val a = item(-20f, 0f); val b = item(400f, 100f, true)
        assertEquals(Box(-20f, 0f, 700f, 213f), MapLayout.bounds(MapLayout.boxes(listOf(a, b), MapLayout.positions(listOf(a, b))).values))
        assertEquals(Box.Zero, MapLayout.bounds(emptyList()))
    }

    @Test fun linesRunStraightWhereSidesMeet() {
        val s = Box(0f, 0f, 280f, 80f)
        val beside = MapLine.between(s, Box(400f, 0f, 280f, 80f), 4f)
        assertEquals(MapLine(Point(284f, 40f), Point(400f, 40f), true, 340f), beside)
        assertEquals(listOf(Point(284f, 40f), Point(393f, 40f)), beside.corners(MapLine.ARROW))
        val below = MapLine.between(s, Box(0f, 300f, 280f, 80f), 4f)
        assertEquals(Point(0f, 1f), below.direction)
        assertEquals(Point(140f, 300f), below.arrow().first())
    }

    @Test fun linesBendMidway() {
        val s = Box(0f, 0f, 280f, 80f); val t = Box(400f, 200f, 280f, 80f)
        // Farther apart to the side than above: 120 and 120, and the side wins.
        val line = MapLine.between(s, t, 4f)
        assertTrue(line.across)
        assertEquals(listOf(Point(284f, 60f), Point(340f, 60f), Point(340f, 220f), Point(400f, 220f)), line.corners())
        assertEquals("from both sides as one", line.bend, MapLine.between(t, s, 0f).bend, 0f)
    }

    @Test fun zoomKeepsThePointUnderTheFingers() {
        val p = Point(120f, 300f)
        val was = MapCamera(40f, 90f, 0.5f)
        val now = was.zoomed(1.2f, p)
        near(was.world(p).x, now.world(p).x); near(was.world(p).y, now.world(p).y)
        assertEquals(MapCamera.MOST, was.zoomed(9f, p).scale, 0f)
        assertEquals(MapCamera.LEAST, was.zoomed(0f, p).scale, 0f)
    }

    @Test fun fitsBetweenTheBars() {
        val room = Room(16f, 100f, 16f, 200f)
        val seen = MapCamera.fitting(Box(-500f, 0f, 2000f, 400f), 400f, 800f, room).screen(Box(-500f, 0f, 2000f, 400f))
        near(16f, seen.x); near(384f, seen.right); near(350f, seen.midY)
        assertEquals("never blown up", 1f, MapCamera.fitting(Box(0f, 0f, 10f, 10f), 400f, 800f, room).scale, 0f)
        assertEquals("nothing there", MapCamera(200f, 350f, 1f), MapCamera.fitting(Box.Zero, 400f, 800f, room))
    }

    @Test fun comingCloserGoesStraight() {
        val from = MapCamera(0f, 0f, 0.2f); val p = Point(100f, 100f)
        val to = from.zoomed(1f, p)
        for (t in listOf(0.2f, 0.5f, 0.9f)) from.towards(to, t).let { near(from.world(p).x, it.world(p).x) }
        assertEquals(to.scale, from.towards(to, 1f).scale, 0.001f)
    }

    @Test fun distances() = assertEquals(
        listOf(MapDistance.Near, MapDistance.Middle, MapDistance.Far, MapDistance.Names, MapDistance.Away), listOf(1f, 0.6f, 0.3f, 0.25f, 0.1f).map(MapDistance::at))
}

/** What a card says (HeldBackTests and ServiceTests of the iOS app), and the moments of a deploy. */
class CardFaceTest {
    private val id = UUID.randomUUID().toString()
    private fun service(more: String): CanvasService = Json.api.decodeFromString(CanvasService.serializer(), """{"service": {"id": "$id", "name": "web", "kind": "app"}, $more}""")
    private fun deployment(status: String, more: String = "", of: String = id) = """{"id": "$of", "status": "$status", "createdAt": "2026-12-20T10:00:00Z"$more}"""
    private fun line(more: String) = CardFace.line(service(more))

    @Test fun reasons() {
        for ((detail, says) in listOf(
            "deployment failed: the container could not start: permission denied" to "The container could not start",
            "deployment failed: not healthy before timeout: port 9999 is not accepting connections; it last printed: Listening on :80" to "Nothing answers on port 9999",
            "pull image: there is no image ghcr.io/acme/web:9: manifest unknown" to "There is no web:9",
            "deployment failed: container exited with code 1; it last printed: Missing PORT" to "Missing PORT",
            "the server's disk is full. Make room on it, then deploy again" to "The server's disk is full",
            "deployment failed: container exited with code 127; it last printed: exec: \"sh\": executable file not found in \$PATH" to "This image has no shell, so it cannot run a start command",
        )) assertEquals(says, CardFace.reason(detail))
        assertNull(CardFace.reason(null))
    }

    @Test fun heldBackAndWaiting() {
        val held = "Not switched: /checkout answers 500 on the new version, and 2 other pages are broken too. Visitors still have the version before."
        assertEquals(CardFace.Line("Held back: /checkout answers 500, and 2 other pages are broken too", CardFace.Line.Tone.Warning),
            line(""""state": {"is": "online", "lastFailed": true, "lastHeld": true}, "failed": ${deployment("failed", ""","statusDetail": "$held"""")}"""))
        assertEquals(CardFace.Line("Waiting for prices", CardFace.Line.Tone.Work),
            line(""""state": {"is": "online", "doing": "deploying"}, "next": ${deployment("deploying", ""","statusDetail": "Waiting for prices"""")}"""))
        assertEquals("Waiting for Postgres", line(""""state": {"is": "none", "doing": "queued"}, "deployment": ${deployment("queued", ""","statusDetail": "Waiting for Postgres"""")}""")?.text)
    }

    /** What is broken for good comes after what is under way and before a deployment that failed. */
    @Test fun lost() {
        for ((state, says) in listOf(
            """{"is": "online"}""" to "14 tables disappeared", """{"is": "online", "lastFailed": true}""" to "14 tables disappeared",
            """{"is": "unknown"}""" to "14 tables disappeared", """{"is": "down"}""" to "Down", """{"is": "online", "doing": "queued"}""" to "Queued",
        )) {
            val line = line(""""state": $state, "attention": [{"kind": "port", "title": "Nothing answers on port 80", "tab": "settings"}, {"kind": "tables", "title": "14 tables disappeared", "tab": "overview", "broken": true}]""")!!
            assertEquals(says, line.text)
            assertEquals(says != "Queued", line.tone == CardFace.Line.Tone.Danger)
        }
        assertEquals(CardFace.Line("Shows everybody a secret", CardFace.Line.Tone.Warning),
            line(""""state": {"is": "online"}, "attention": [{"kind": "secret", "title": "Shows everybody a secret", "tab": "deployments"}]"""))
    }

    @Test fun spoken() {
        val face = CardFace.of(service(""""state": {"is": "online"}, "domains": [{"hostname": "shop.example.com"}]"""), null, listOf(1.0, 2.0))
        assertEquals("web, Online, shop.example.com", face.spoken)
        assertFalse(face.off || face.trouble)
        val none = CardFace.of(service(""""state": {"is": "none"}"""), null, listOf(1.0, 2.0))
        assertTrue(none.off)
        assertNull("nothing answers there", none.pulse)
    }

    @Test fun momentsOfADeploy() {
        val now = service(""""state": {"is": "online", "doing": "building"}, "next": ${deployment("building")}""")
        val work = DeployMoment.next(null, now, true)
        assertEquals(RingPhase.Work, work?.phase)
        val live = service(""""state": {"is": "online"}, "deployment": ${deployment("active")}""")
        assertNull("nothing began here", DeployMoment.next(null, live, true))
        assertEquals("it waits for somebody to look", RingPhase.Work, DeployMoment.next(work, live, false)?.phase)
        val done = DeployMoment.next(work, live, true)
        assertEquals(RingPhase.Live, done?.phase)
        assertEquals(RingPhase.Gone, done?.after?.phase)
        assertNull(done?.after?.after)
        val held = service(""""state": {"is": "online", "lastFailed": true}, "failed": ${deployment("failed", ""","statusDetail": "Not switched: / answers 500."""")}""")
        assertEquals(RingPhase.Held, DeployMoment.next(work, held, true)?.phase)
        val other = service(""""state": {"is": "online"}, "deployment": ${deployment("active", of = UUID.randomUUID().toString())}""")
        assertEquals("cancelled", RingPhase.Gone, DeployMoment.next(work, other, true)?.phase)
    }

    @Test fun deeds() {
        val image = """"config": {"source": {"type": "image", "image": "nginx"}}"""
        assertEquals(listOf(ServiceAction.Redeploy, ServiceAction.Delete), ServiceAction.of(service("""$image, "state": {"is": "down", "lastFailed": true}, "failed": ${deployment("failed")}"""), true))
        assertTrue(ServiceAction.Stop in ServiceAction.of(service("""$image, "state": {"is": "down"}, "deployment": ${deployment("crashed")}"""), false))
        val job = service(""""config": {"source": {"type": "image"}, "deploy": {"cronSchedule": "0 3 * * *"}}, "state": {"is": "scheduled"}, "deployment": ${deployment("active")}""")
        assertTrue(ServiceAction.Run in ServiceAction.of(job, true) && ServiceAction.StopRun !in ServiceAction.of(job, true))
        assertTrue(ServiceAction.StopRun in ServiceAction.of(job, true, running = true) && ServiceAction.Run !in ServiceAction.of(job, true, running = true))
        assertEquals(emptyList<ServiceAction>(), ServiceAction.of(job, false, viewer = true, running = true))
    }
}
