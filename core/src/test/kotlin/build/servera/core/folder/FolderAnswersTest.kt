package build.servera.core.folder

import build.servera.core.APIClient
import build.servera.core.APIError
import build.servera.core.Json
import build.servera.core.folder.FolderPlan.Variable
import build.servera.core.folder.FolderQuestions.At
import build.servera.core.folder.FolderQuestions.Where
import kotlinx.coroutines.runBlocking
import mockwebserver3.MockResponse
import mockwebserver3.MockWebServer
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File
import java.net.ConnectException
import java.util.UUID

private val planID = UUID.randomUUID()
private fun person(name: String, apps: List<String> = listOf("shop"), from: String = "person", of: String? = null, own: Boolean? = null, optional: Boolean? = null) =
    Variable(name, apps, from, of, own, optional)

/** As the server answers it. */
private fun answer(
    variables: List<Variable>, apps: String = """[{"name":"shop","dir":"","stack":"Node.js","answers":true}]""", databases: String = "null", there: String = "null", ask: List<String>? = null,
): String {
    val update = ask?.let {
        ""","update":{"projectId":"${UUID.randomUUID()}","project":"shop","environmentId":"${UUID.randomUUID()}","environment":"production","services":{"shop":"${UUID.randomUUID()}"},"ask":${Json.api.encodeToString(it)}}"""
    }.orEmpty()
    return """{"id":"$planID","expiresAt":"","address":true,"databases":$there,"plan":{"kind":"app","name":"shop","summary":"","apps":$apps,"databases":$databases,"variables":${Json.api.encodeToString(variables)},"notes":null,"left":[],"files":1,"bytes":1}$update}"""
}
private fun planned(variables: List<Variable>, apps: String = """[{"name":"shop","dir":"","stack":"Node.js","answers":true}]""", databases: String = "null", there: String = "null", ask: List<String>? = null): PlannedFolder =
    Json.api.decodeFromString(answer(variables, apps, databases, there, ask))

/** The dashboard's cases of what a folder asks and what Deploy sends (web/src/features/add/drop/values.test.ts). */
class FolderAnswersTest {
    private val db1 = UUID.randomUUID()
    private val cache = UUID.randomUUID()
    private val database = person("DATABASE_URL", from = "database", of = "Postgres")
    private val ownDatabase = database.copy(own = true)
    private val postgres = """[{"kind":"postgres","name":"Postgres","apps":["shop"]}]"""
    private val elsewhere = """[{"kind":"postgres","name":"Postgres","apps":["shop"],"elsewhere":true}]"""

    private fun asks(planned: PlannedFolder, env: FolderValues = emptyMap(), update: Boolean = false) = FolderQuestions(planned, env, update)
    private fun FolderQuestions.sends(values: Map<String, String> = emptyMap(), databases: Map<String, At> = emptyMap()) = answers(values, emptyMap(), databases)
    private val List<Variable>.names get() = map { it.name }

    @Test fun asksOnlyForWhatNobodyElseKnows() {
        val asks = asks(planned(listOf(person("STRIPE_KEY"), person("SENTRY_DSN", optional = true), database, person("AUTH_SECRET", from = "secret"), person("SITE_URL", from = "address")), databases = postgres))
        assertEquals(listOf("STRIPE_KEY"), asks.needed.names)
        assertEquals(listOf("SENTRY_DSN"), asks.optional.names)
        assertTrue(asks.own.isEmpty())
    }

    @Test fun doesNotAskForWhatTheOwnEnvHas() {
        val asks = asks(planned(listOf(person("STRIPE_KEY", own = true), person("OTHER", own = true))), mapOf("" to mapOf("STRIPE_KEY" to "sk_test")))
        assertEquals(listOf("STRIPE_KEY"), asks.own.names)
        assertEquals(listOf("OTHER"), asks.needed.names)
    }

    @Test fun asksANewVersionOnlyForWhatIsNew() {
        val plan = planned(listOf(person("STRIPE_KEY"), person("NEW_KEY")), ask = listOf("NEW_KEY"))
        assertEquals(listOf("NEW_KEY"), asks(plan, update = true).needed.names)
        assertEquals(listOf("STRIPE_KEY", "NEW_KEY"), asks(plan).needed.names)
    }

    @Test fun readsTheEnvOfTheAppFirst() {
        val plan = planned(emptyList(), apps = """[{"name":"api","dir":"apps/api","stack":"Node.js","answers":true}]""")
        fun value(vararg env: Pair<String, String>) = asks(plan, env.associate { (dir, value) -> dir to mapOf("KEY" to value) }).value(person("KEY", listOf("api")))
        assertEquals("api", value("" to "root", "apps/api" to "api"))
        assertEquals("root", value("" to "root", "apps/web" to "web"))
        assertEquals(null, value("apps/web" to "web"))
    }

    @Test fun aDatabaseIsNewUnlessSomebodyChooses() {
        val there = """[{"kind":"postgres","serviceId":"$db1","name":"postgres"},{"kind":"redis","serviceId":"$cache","name":"cache"}]"""
        val asks = asks(planned(listOf(database), databases = postgres, there = there))
        assertEquals(listOf(At.New, At.Service(db1)), asks.databases[0].among.map { it.kind })
        assertEquals(mapOf("postgres" to "new"), asks.sends().databases)
        assertEquals(mapOf("postgres" to "$db1"), asks.sends(databases = mapOf("postgres" to At.Service(db1))).databases)
    }

    @Test fun aDatabaseStaysWhereTheEnvSays() {
        val address = "postgres://me:p%40ss@db.example.com:5432/shop"
        val asks = asks(planned(listOf(ownDatabase), databases = elsewhere), mapOf("" to mapOf("DATABASE_URL" to address)))
        assertEquals(Where(At.Own, "db.example.com"), asks.databases[0].among[0])
        val stays = asks.sends(); val new = asks.sends(databases = mapOf("postgres" to At.New))
        assertEquals(FolderAnswers(mapOf("DATABASE_URL" to address)), stays)
        assertEquals(FolderAnswers(databases = mapOf("postgres" to "new")), new)
    }

    @Test fun takesAlongTheSecretsItWasWrittenWith() {
        val env = mapOf("" to mapOf("DATABASE_URL" to "postgres://db.example.com/shop", "ENCRYPTION_KEY" to "mine"))
        val asks = asks(planned(listOf(person("ENCRYPTION_KEY", from = "secret", of = "Postgres", own = true), ownDatabase), databases = elsewhere), env)
        assertTrue(asks.needed.isEmpty() && asks.own.isEmpty() && asks.optional.isEmpty())
        assertEquals(env[""], asks.sends().values)
        assertTrue(asks.sends(databases = mapOf("postgres" to At.New)).values.isEmpty())
    }

    @Test fun neverShowsThePasswordOfAnAddress() {
        for (address in listOf("postgres://u:secret@h.example.com/x", "mongodb+srv://u:secret@c0.example.net/x", "host=db password=secret", "postgres://u:sec/ret@h/x")) {
            val asks = asks(planned(listOf(ownDatabase), databases = elsewhere), mapOf("" to mapOf("DATABASE_URL" to address)))
            assertFalse("sec" in asks.databases[0].among[0].name)
        }
    }

    @Test fun namesWhatStaysEmptyOnPurpose() {
        val sent = asks(planned(listOf(person("A"), person("B"), person("C", optional = true)))).sends(mapOf("A" to "one", "B" to "  ", "C" to ""))
        assertEquals(FolderAnswers(mapOf("A" to "one"), without = listOf("B")), sent)
    }

    @Test fun sendsTheEnvAndWhatWasChangedInIt() {
        val sent = asks(planned(listOf("A", "B", "C").map { person(it, own = true) }), mapOf("" to mapOf("A" to "1", "B" to "2", "C" to "3"))).sends(mapOf("B" to "other", "C" to ""))
        assertEquals(FolderAnswers(mapOf("A" to "1", "B" to "other"), without = listOf("C")), sent)
    }

    @Test fun leavesTheDatabasesOfANewVersionAlone() =
        assertEquals(FolderAnswers(update = true), asks(planned(listOf(database), databases = postgres, ask = emptyList()), update = true).sends())

    @Test fun theButtonSaysWhatIsMissing() {
        assertEquals(listOf("Deploy", "Deploy Without It", "Deploy Without 2 of Them", "Deploy Without Them"), (0..3).map { FolderQuestions.deploys(it, 3) })
        assertEquals("Deploy Without It", FolderQuestions.deploys(1, 1))
    }

    @Test fun aPastedEnvFillsAllItNames() {
        assertEquals(mapOf("A" to "1", "B" to "2"), FolderQuestions.pasted("A=1\nB=2\nX=3", "A", listOf("A", "B")))
        assertEquals(mapOf("KEY" to "-----BEGIN-----\nabc\n-----END-----"), FolderQuestions.pasted("-----BEGIN-----\nabc\n-----END-----\n", "KEY", listOf("KEY")))
        assertEquals(null, FolderQuestions.pasted("one line\n", "KEY", listOf("KEY")))
    }

    @Test fun aHintBeginsLikeASentence() {
        assertEquals("From https://example.com", FolderQuestions.hint("from https://example.com"))
        assertEquals("sk_test_1", FolderQuestions.hint("sk_test_1"))
    }

    @Test fun aBrokenCommandIsOneLine() =
        assertEquals("gunicorn app:app --bind 0.0.0.0:8000 --workers 2", FolderQuestions.oneLine("gunicorn app:app \\\n  --bind 0.0.0.0:8000 \\\r\n  --workers 2\n"))

    @Test fun saysInTheDashboardsWordsWhatWentWrong() {
        val away = "Cannot reach Servera. Try again in a moment."
        assertEquals(away, folderSays(ConnectException()))
        assertEquals(away, folderSays(APIError(502, null)))
        assertTrue(folderSays(APIError(500, null)).startsWith("Servera could not do this."))
        assertEquals("It isn’t there: 'a'", folderSays(APIError(422, "it isn't there: 'a'")))
        assertEquals("a changed.", folderSays(FolderProblem("a changed.")))
    }
}

/** What goes to the server of a folder, and that nothing is made twice. */
class FolderSendTest {
    private val made = """{"project":{"id":"$planID","name":"shop"},"environment":{"id":"$planID"},"services":[{"id":"$planID","kind":"app"}],"deployments":[]}"""

    private fun sending(vararg answers: Pair<Int, String>, work: suspend (APIClient, PackedFolder) -> Unit): List<mockwebserver3.RecordedRequest> = MockWebServer().use { server ->
        server.start()
        for ((code, body) in answers) server.enqueue(MockResponse.Builder().code(code).body(body).build())
        val file = File.createTempFile("folder", ".tar.gz").apply { writeText("packed") }
        PackedFolder("my shop", file).use { runBlocking { work(APIClient(server.url("/").toString(), "srv_test"), it) } }
        List(server.requestCount) { server.takeRequest() }
    }

    @Test fun plansIntoAProjectOrAWorkspace() {
        val id = UUID.randomUUID()
        val plan = answer(listOf(person("A")))
        val sent = sending(200 to plan, 200 to plan) { client, folder ->
            assertEquals(planID, client.plan(folder, FolderPlace(project = id, environment = planID)) {}.id)
            client.plan(folder, FolderPlace(workspace = id)) {}
        }
        assertEquals(listOf("POST /api/v1/plans?environment=$planID&name=my%20shop&project=$id", "POST /api/v1/plans?name=my%20shop&workspace=$id"), sent.map { "${it.method} ${it.target}" })
        assertEquals(listOf("application/gzip", "packed"), listOf(sent[0].headers["Content-Type"], sent[0].body!!.utf8()))
    }

    @Test fun appliesWithTheAnswers() {
        val id = UUID.randomUUID()
        val answers = FolderAnswers(mapOf("A" to "1"), mapOf("postgres" to "new"), mapOf("shop" to "node ."), listOf("B"))
        val sent = sending(200 to made, 200 to made, 200 to made) { client, _ ->
            client.apply(planID, answers, FolderPlace(project = id, environment = planID, workspace = id))
            client.apply(planID, answers, FolderPlace(workspace = id))
            client.apply(planID, answers.copy(update = true), FolderPlace(project = id, environment = planID))
        }
        val start = """{"answers":{"A":"1"},"databases":{"postgres":"new"},"start":{"shop":"node ."},"without":["B"],"update":"""
        assertEquals(listOf("""${start}false,"projectId":"$id","environmentId":"$planID"}""", """${start}false,"workspaceId":"$id"}""", "${start}true}"), sent.map { it.body!!.utf8() })
        assertEquals("/api/v1/plans/$planID/apply", sent[0].target)
    }

    @Test fun sendsTheFolderAgainOnlyWhenItsPlanIsGone() {
        val plan = answer(emptyList())
        val planned = planned(emptyList())
        val again = sending(404 to "{}", 200 to plan, 200 to made) { client, folder -> client.apply(planned, folder, FolderAnswers(), FolderPlace()) }
        assertEquals(listOf("/plans/$planID/apply", "/plans?name=my%20shop", "/plans/$planID/apply"), again.map { it.target.removePrefix("/api/v1") })
        val refused = sending(409 to """{"error":"no"}""") { client, folder ->
            try { client.apply(planned, folder, FolderAnswers(), FolderPlace()); throw AssertionError() } catch (e: APIError) { assertEquals(409, e.status) }
        }
        assertEquals(1, refused.size)
    }
}
