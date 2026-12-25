package build.servera.core.add

import build.servera.core.APIClient
import build.servera.core.APIError
import build.servera.core.CanvasService
import build.servera.core.Service
import build.servera.core.ServicePlace
import kotlinx.coroutines.runBlocking
import mockwebserver3.MockResponse
import mockwebserver3.MockWebServer
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Assert.fail
import org.junit.Test
import java.util.UUID

/** What goes to the server for each choice, in which order, and that nothing is made twice. */
class AddMakerTest {
    private val project = UUID.randomUUID()
    private val environment = UUID.randomUUID()
    private val workspace = UUID.randomUUID()
    private val made = UUID.randomUUID()
    private val deployment = UUID.randomUUID()
    private val said = ArrayList<String>()
    private var arrival: AddArrival? = null
    private val newProject = 200 to """{"project":{"id":"$project","name":"x"},"environment":{"id":"$environment"}}"""
    private val one = 200 to """{"id":"$made","name":"api"}"""
    private val begun = 200 to """{"id":"$deployment"}"""

    private fun sent(vararg answers: Pair<Int, String>, home: Boolean = false, there: List<CanvasService> = emptyList(), work: suspend AddMaker.() -> AddArrival): List<String> = MockWebServer().use { server ->
        server.start()
        for ((code, body) in answers) server.enqueue(MockResponse.Builder().code(code).body(body).build())
        val maker = AddMaker(APIClient(server.url("/").toString(), "t"), if (home) null else AddAt(project, environment), workspace, { there }, said::add)
        runBlocking { arrival = maker.work() }
        List(server.requestCount) { server.takeRequest() }.map { "${it.method} ${it.target.removePrefix("/api/v1")} ${it.body?.utf8().orEmpty()}".trim() }
    }
    private fun service(name: String, x: Double, y: Double) = CanvasService(Service(UUID.randomUUID(), name, kind = "app", canvasX = x, canvasY = y))

    @Test fun aRepositoryInAProjectIsMadeAndDeployed() {
        val sent = sent(one, begun, there = listOf(service("api", 40.0, 60.0))) { repo(AddRepoRef("acme/api", "main", "apps/api")) }
        assertEquals(listOf(
            """POST /projects/$project/services {"name":"api-2","source":{"type":"repo","repo":"acme/api","branch":"main","rootDir":"apps/api","autoDeploy":true},"canvasX":380.0,"canvasY":60.0}""",
            "POST /services/$made/deployments?environment=$environment",
        ), sent)
        assertEquals(AddArrival(project, AddFilled(listOf(AddFilled.Made(made, "api")), ServicePlace.Deployments, deployment)), arrival)
    }

    @Test fun atHomeAProjectIsMadeFirst() {
        val sent = sent(newProject, one, home = true) { database(AddDatabase("postgres", "PostgreSQL"), "17") }
        assertEquals(listOf(
            """POST /projects {"name":"PostgreSQL","workspaceId":"$workspace"}""",
            """POST /projects/$project/services {"name":"PostgreSQL","template":"postgres","version":"17","canvasX":0.0,"canvasY":0.0}""",
        ), sent)
        assertEquals(made, arrival?.service)
    }

    @Test fun aTemplateOpensOnItsDeployment() {
        val sent = sent(200 to """[{"id":"$made","name":"ghost"}]""", 200 to """[{"id":"$deployment"}]""") { template(AddTemplate("ghost", "Ghost", "", "")) }
        assertEquals(listOf("POST /projects/$project/stacks/ghost", "GET /services/$made/deployments?environment=$environment&limit=1"), sent)
        assertEquals(deployment, arrival?.filled?.deployment)
    }

    @Test fun aComposeFileGoesAsItIs() {
        val sent = sent(200 to "[]") { compose("a", "services: {}") }
        assertEquals(listOf("""POST /projects/$project/compose {"content":"services: {}"}"""), sent)
    }

    @Test fun aRequestOpensOnItsSettings() {
        val sent = sent(one, begun) { job(AddJob.Request("https://api.example.com/jobs", "POST"), "0 3 * * *") }
        assertEquals("""POST /projects/$project/services {"name":"api.example.com","source":{"type":"http","request":{"url":"https://api.example.com/jobs","method":"POST"},"autoDeploy":false},"cronSchedule":"0 3 * * *","canvasX":0.0,"canvasY":0.0}""", sent[0])
        assertEquals(ServicePlace.Settings, arrival?.filled?.place)
    }

    /** An installation from before requests is asked once: without its request the service would be an empty one. */
    @Test fun aRequestIsNotMadeWithoutIt() {
        val old = 400 to """{"error":"invalid body: json: unknown field \"request\""}"""
        try { sent(old, one, begun) { job(AddJob.Request("https://a.dev", "GET"), "0 3 * * *") }; fail("it was made") } catch (e: APIError) { assertEquals(APIError.APART, e.message) }
    }

    @Test fun readsAnAddress() {
        for ((text, url) in listOf(
            "https://a.dev/jobs" to "https://a.dev/jobs", " api.example.com/jobs " to "https://api.example.com/jobs", "api.internal:8080/run" to "http://api.internal:8080/run",
            "localhost:3000" to "https://localhost:3000", "ftp://a.dev" to null, "backup" to null, "https://" to null, "a.dev/a b" to null, "" to null,
        )) assertEquals(text, url, AddRequest.read(text))
        assertTrue(AddRequest.saysItself(" HTTPS://a.dev") && !AddRequest.saysItself("a.dev"))
        assertEquals(listOf("api.example.com", "a".repeat(63)), listOf(AddNames.host("https://API.example.com:8443/x"), AddNames.host("https://${"a".repeat(63)}.example.com/")))
    }

    @Test fun aFunctionOpensOnItsCode() {
        val sent = sent(one, begun) { function(AddRuntime("bun", "Bun"), AddMaker.Starter.Webhook) }
        assertEquals("""POST /projects/$project/services {"name":"webhook","source":{"type":"code","runtime":"bun","autoDeploy":false},"starter":"webhook","canvasX":0.0,"canvasY":0.0}""", sent[0])
        assertEquals(AddFilled(listOf(AddFilled.Made(made, "api")), ServicePlace.Code), arrival?.filled)
    }

    @Test fun aTakenNameTriesTheNext() {
        val taken = 409 to """{"error":"taken"}"""
        val sent = sent(taken, taken, one, begun) { image("ghcr.io/acme/web:1") }
        assertEquals(listOf("web", "web-2", "web-3"), sent.take(3).map { Regex("\"name\":\"([^\"]+)").find(it)!!.groupValues[1] })
        assertEquals(4, sent.size)
        try { sent(taken, taken, taken, taken, taken) { image("web") }; fail() } catch (e: APIError) { assertEquals(409, e.status) }
    }

    /** An installation that does not know a schedule there takes it as a setting, before anything runs. */
    @Test fun aScheduleBecomesASettingOnAnOlderInstallation() {
        val sent = sent(400 to """{"error":"json: unknown field \"cronSchedule\""}""", one, 200 to """{"deploy":{"x":1}}""", 200 to "{}", begun) { job(AddJob.Image("nginx", "nginx -t"), "0 3 * * *") }
        assertTrue(""""startCommand":"nginx -t","cronSchedule":"0 3 * * *"""" in sent[0])
        assertTrue("cronSchedule" !in sent[1] && "startCommand" !in sent[1])
        assertEquals("GET /services/$made/config?environment=$environment", sent[2])
        assertEquals("""PUT /services/$made/config?environment=$environment {"deploy":{"x":1,"cronSchedule":"0 3 * * *","startCommand":"nginx -t"}}""", sent[3])
        assertEquals("POST /services/$made/deployments?environment=$environment", sent[4])
    }

    @Test fun whatFailedHalfwayIsSaidAndNothingIsMadeAgain() {
        val sent = sent(newProject, 500 to """{"error":"no room"}""", home = true) { bucket() }
        assertEquals(2, sent.size)
        assertEquals(listOf("The project was created, but adding to it failed: No room"), said)
        assertEquals(AddArrival(project, AddFilled()), arrival)

        said.clear()
        val apps = sent(one, 500 to """{"error":"no room"}""", begun) { apps(AddRepoRef("acme/shop"), listOf("", "web", "api")) }
        assertEquals(3, apps.size)
        assertEquals(listOf("Only 1 of 3 services were created: No room"), said)

        said.clear()
        sent(one, 500 to """{"error":"no server"}""") { image("nginx") }
        assertEquals(listOf("api was created, but could not be deployed: No server"), said)
    }

    @Test fun anEmptyProjectHasNothingInIt() {
        assertEquals(1, sent(newProject, home = true) { empty() }.size)
        assertTrue(""""name":"Shop"""" in sent(newProject, home = true) { empty("Shop") }.single())
        assertTrue(""""name":"service"""" in sent(one) { empty() }.single())
    }
}
