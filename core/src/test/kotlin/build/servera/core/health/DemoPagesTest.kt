package build.servera.core.health

import build.servera.core.APIClient
import build.servera.core.Demo
import build.servera.core.DemoAnswers
import build.servera.core.ProjectSummary
import build.servera.core.servers.ServerCalls
import build.servera.core.servers.ServerMeasure
import build.servera.core.servers.ServerTaker
import build.servera.core.servers.ServersTold
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/** The demo's recorded answers are those of a real installation: the pages read all of them. */
class DemoPagesTest {
    private val client = APIClient(Demo.SERVER, null)

    @Test fun healthReadsTheDemo() = runBlocking {
        val project = client.get<List<ProjectSummary>>("/projects").first { it.name == "storefront" }
        val services = project.preview.orEmpty().map { it.id }
        val before = DemoAnswers.missing.toSet()
        val reads = HealthReads(client, project.id, emptyMap())
        for (hours in listOf(1, 6, 24, 168)) for (kind in HealthBlock.kinds) reads.answer(HealthAsk.of(HealthBlock(kind)), hours)
        assertTrue(HealthBlock.drawsItself(reads.board()))
        assertFalse(reads.trouble(1, services, true).unread)
        assertTrue(ActivityReads(client, project.id, emptyMap()).page(null, emptyList()).all.isNotEmpty())
        assertEquals(emptySet<String>(), DemoAnswers.missing.toSet() - before)
    }

    @Test fun serversReadTheDemo() = runBlocking {
        val before = DemoAnswers.missing.toSet()
        val calls = ServerCalls(client)
        calls.upgrade()
        for (node in calls.list()) {
            assertEquals(null, node.standing(ServersTold()).word)
            val contents = calls.contents(node.id)
            for (measure in ServerMeasure.entries) assertTrue(ServerTaker.of(node, contents, measure).isNotEmpty())
            for (hours in listOf(1, 24)) assertTrue(calls.metrics(node.id, hours).points.isNotEmpty())
        }
        assertEquals(emptySet<String>(), DemoAnswers.missing.toSet() - before)
    }
}
