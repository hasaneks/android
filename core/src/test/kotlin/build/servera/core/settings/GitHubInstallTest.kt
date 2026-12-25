package build.servera.core.settings

import build.servera.core.APIClient
import build.servera.core.APIError
import build.servera.core.JSONValue
import kotlinx.coroutines.runBlocking
import mockwebserver3.MockResponse
import mockwebserver3.MockWebServer
import org.junit.Assert.assertEquals
import org.junit.Assert.fail
import org.junit.Test
import java.util.UUID

/** What is sent to connect a GitHub account, to an installation of today and to an older one. */
class GitHubInstallTest {
    private val workspace = UUID.randomUUID()
    private val link = MockResponse.Builder().body("""{"url":"https://github.com/apps/x/installations/new"}""").build()
    private fun refusal(status: Int, error: String) = MockResponse.Builder().code(status).body(JSONValue.obj("error" to JSONValue.Str(error)).element().toString()).build()

    /** The bodies that were sent, and the address that came back. */
    private fun asks(vararg answers: MockResponse, work: suspend (APIClient) -> String?): Pair<String?, List<JSONValue>> = MockWebServer().use { server ->
        answers.forEach(server::enqueue)
        server.start()
        val url = runBlocking { work(APIClient(server.url("/").toString(), "t")) }
        url to List(server.requestCount) { server.takeRequest().also { assertEquals("POST /api/v1/github/install", "${it.method} ${it.target}") }.body!!.utf8().let(JSONValue::parse) }
    }

    @Test fun namesTheWorkspace() {
        val (url, sent) = asks(link) { it.gitHubInstall(workspace, "new") }
        assertEquals("https://github.com/apps/x/installations/new", url)
        assertEquals(listOf(JSONValue.parse("""{"returnTo":"new","workspace":"$workspace"}""")), sent)
        assertEquals(listOf(JSONValue.parse("{}")), asks(link) { it.gitHubInstall(null) }.second)
    }

    /** It refuses a field it does not know with either of two statuses, by the release. */
    @Test fun asksAnOlderInstallationWithoutIt() = listOf(400, 422).forEach { status ->
        val (url, sent) = asks(refusal(status, "invalid request body: json: unknown field \"workspace\""), link) { it.gitHubInstall(workspace, "new") }
        assertEquals("https://github.com/apps/x/installations/new", url)
        assertEquals(JSONValue.parse("""{"returnTo":"new"}"""), sent.last())
    }

    /** Any other refusal is said, and nothing is asked twice. */
    @Test fun saysAnyOtherRefusal() = listOf(403 to "only an administrator can do this", 422 to "there is no such workspace").forEach { (status, error) ->
        assertEquals(1, asks(refusal(status, error)) { try { it.gitHubInstall(workspace); fail(); null } catch (e: APIError) { assertEquals(status, e.status); null } }.second.size)
    }
}
