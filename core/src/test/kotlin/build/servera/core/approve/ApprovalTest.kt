package build.servera.core.approve

import build.servera.core.APIClient
import build.servera.core.APIError
import build.servera.core.Format
import build.servera.core.Json
import build.servera.core.NeedsList
import build.servera.core.Unread
import kotlinx.coroutines.runBlocking
import kotlinx.serialization.builtins.ListSerializer
import mockwebserver3.MockResponse
import mockwebserver3.MockWebServer
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.IOException
import java.time.Instant
import java.util.UUID

/** What an agent asks, in the cases of the dashboard's own test (web/src/features/approve/words.test.ts). */
class ApprovalTest {
    private val now = Instant.parse("2026-12-22T09:00:00Z")
    private fun at(minutes: Double): Instant = now.plusMillis((minutes * 60_000).toLong())
    private fun clock(minutes: Double) = Format.time(at(minutes), false)

    private val asked = Approval(
        UUID.randomUUID(), Approval.State.Waiting, "Claude Code", "CLI on laptop", "delete postgres in shop / production", canAnswer = true, createdAt = at(-2.0), expiresAt = at(8.0),
    )
    private val allowed = asked.copy(state = Approval.State.Allowed, decidedBy = "Ada", decidedAt = at(-1.0), expiresAt = at(9.0))

    @Test fun question() {
        assertEquals("Claude Code wants to delete postgres in shop / production", asked.title)
        assertEquals(listOf("Token “CLI on laptop” · 2 min ago", "Without an answer it is refused at ${clock(8.0)}"), asked.askedLines(now))
        assertEquals("Your role here cannot answer this", asked.copy(canAnswer = false).askedLines(now).first())
        assertEquals("Allow Once", asked.allowLabel)
        assertEquals("Allow for an Hour", asked.copy(forMinutes = 60).allowLabel)
        assertEquals("Allow Once", asked.copy(forMinutes = 0).allowLabel)
    }

    @Test fun answeredHere() {
        fun says(a: Approval) = a.outcome(true, now)
        assertEquals("Claude Code can do this once, until ${clock(9.0)}.", says(allowed))
        assertEquals("It went ahead.", says(allowed.copy(used = true)))
        assertEquals("Claude Code can work in this database until ${clock(9.0)}.", says(allowed.copy(forMinutes = 60)))
        assertEquals("The same is refused until ${clock(9.0)}.", says(allowed.copy(state = Approval.State.Refused)))
        assertEquals("", says(allowed.copy(state = Approval.State.Refused, expiresAt = at(-1.0))))
    }

    @Test fun answeredElsewhere() {
        val said = "Claude Code wanted to delete postgres in shop / production. Ada answered on Ada’s iPhone, 1 min ago."
        val there = allowed.copy(decidedOn = "Ada’s iPhone", expiresAt = at(-0.5))
        val refused = there.copy(state = Approval.State.Refused)
        fun says(a: Approval) = a.outcome(false, now)
        assertEquals(said, says(refused))
        assertEquals("$said It was not done in time.", says(there))
        assertEquals("$said The hour is over.", says(there.copy(forMinutes = 60)))
        assertEquals("Claude Code wanted to delete postgres in shop / production. Someone answered, 1 min ago.", says(refused.copy(decidedBy = null, decidedOn = "")))
        assertEquals("Claude Code wanted to delete postgres in shop / production. Ada answered.", says(refused.copy(decidedAt = null, decidedOn = null)))
    }

    @Test fun nobodyAnswered() {
        val a = asked.copy(state = Approval.State.Expired, canAnswer = false)
        assertEquals("Nobody Answered", a.title)
        assertEquals("Claude Code wanted to delete postgres in shop / production. It was refused, and nothing was changed.", a.outcome(false, now))
    }

    /** What an installation leaves out takes a line or a button away, not the question. */
    @Test fun fieldsMissing() {
        val id = UUID.randomUUID()
        val a = Json.api.decodeFromString(Approval.serializer(), """{"id":"$id","state":"waiting","asker":"Claude Code","what":"delete postgres","createdAt":"2026-12-22T08:58:00Z","expiresAt":"2026-12-22T09:08:00Z","facts":null}""")
        assertEquals(id, a.id)
        assertTrue(!a.canAnswer && !a.canTakeBack && !a.used && a.facts.isEmpty())
        assertEquals(listOf("Your role here cannot answer this", "2 min ago", "Without an answer it is refused at ${clock(8.0)}"), a.askedLines(now))
    }

    /** A later installation may say what this version does not know: nobody is asked for a yes then. */
    @Test fun stateUnknown() {
        val said = """{"id":"${UUID.randomUUID()}","state":"handed-over","asker":"Claude Code","what":"delete postgres","canAnswer":true,"createdAt":"2026-12-22T08:58:00Z","expiresAt":"2026-12-22T09:08:00Z","decidedBy":"Ada"}"""
        val a = Json.api.decodeFromString(Approval.serializer(), said)
        assertNotEquals(Approval.State.Waiting, a.state)
        assertEquals("No Longer Waiting", a.title)
        for (here in listOf(true, false)) assertEquals("Claude Code wanted to delete postgres.", a.outcome(here, now))
        // One of them does not take the others of a list with it.
        val list = Json.api.decodeFromString(ListSerializer(Approval.serializer()), "[$said,${said.replace("handed-over", "waiting")}]")
        assertEquals(listOf("No Longer Waiting", "Claude Code wants to delete postgres"), list.map { it.title })
    }

    @Test fun trouble() {
        assertEquals("Cannot reach Servera. Try again in a moment.", Approval.trouble(IOException()))
        assertEquals("Cannot reach Servera. Try again in a moment.", Approval.trouble(APIError(503, "the database does not answer")))
        assertEquals("This was answered already.", Approval.trouble(APIError(409, "this was answered already")))
        val before = Unread.isOffline
        Unread.isOffline = { true }
        try { assertEquals("This device is offline.", Approval.trouble(IOException())) } finally { Unread.isOffline = before }
    }

    @Test fun notices() {
        val installation = UUID.randomUUID()
        val id = UUID.randomUUID()
        assertEquals(id to installation, ApprovalNotices.question("servera://open?installation=$installation&at=${ApprovalNotices.address(id)}"))
        assertNull(ApprovalNotices.question("servera://open?installation=$installation&at=/settings/agents"))
        val open = NeedsList.Need.Action("Open", "/")
        val list = NeedsList("needs", 2, rows = listOf(NeedsList.Need("approval:$id", "waiting", "a", action = open), NeedsList.Need("offsite", "idea", "b", action = open)))
        assertEquals(setOf(id), ApprovalNotices.waiting(list))
        assertEquals(emptySet<UUID>(), ApprovalNotices.waiting(null))
    }

    /** One press is one request, to the answer that was pressed. */
    @Test fun answers() = runBlocking {
        val server = MockWebServer().also { it.start() }
        val client = APIClient(server.url("/").toString(), "srv_test")
        val id = UUID.randomUUID()
        val body = """{"id":"$id","state":"allowed","asker":"a","what":"b","createdAt":"2026-12-22T08:58:00Z","expiresAt":"2026-12-22T09:08:00Z"}"""
        repeat(2) { server.enqueue(MockResponse.Builder().body(body).build()) }
        client.answer(id, true)
        client.answer(id, false)
        val sent = List(2) { server.takeRequest() }
        assertEquals(listOf("POST /api/v1/approvals/$id/allow", "POST /api/v1/approvals/$id/refuse"), sent.map { "${it.method} ${it.target}" })
        assertEquals(listOf(0L, 0L), sent.map { it.bodySize })
        assertEquals(2, server.requestCount)
        server.close()
    }
}
