package build.servera.core.project

import build.servera.core.APIClient
import build.servera.core.APIError
import build.servera.core.CanvasService
import build.servera.core.EnvironmentInfo
import build.servera.core.JSONValue
import build.servera.core.Json
import build.servera.core.NeedsList
import build.servera.core.ProjectNote
import build.servera.core.ProjectSummary
import build.servera.core.Tone
import build.servera.core.WayBack
import build.servera.core.held
import kotlinx.coroutines.runBlocking
import mockwebserver3.MockResponse
import mockwebserver3.MockWebServer
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import java.time.Instant
import java.time.LocalDate
import java.time.ZoneId
import java.util.UUID

private inline fun <reified T> read(text: String): T = Json.api.decodeFromString(text)

/** The cases of the dashboard's projectNote.test.ts, and the order projects stand in. */
class ProjectNoteTest {
    private fun environment(name: String = "production", services: Int = 3, running: Int = 3, failing: Int = 0, deploying: Int = 0, preview: Boolean = false) =
        """{"id":"${UUID.randomUUID()}","name":"$name","services":$services,"running":$running,"failing":$failing,"deploying":$deploying,"preview":$preview}"""
    private fun service(name: String, status: String = "active", state: String = "online") =
        """{"id":"${UUID.randomUUID()}","name":"$name","kind":"app","template":"","icon":"","sourceType":"image","status":"$status","state":{"is":"$state"}}"""
    private fun project(name: String, environments: List<String> = emptyList(), services: List<String> = emptyList(), favorite: Boolean = false, id: UUID = UUID.randomUUID()): ProjectSummary =
        read("""{"id":"$id","name":"$name","favorite":$favorite,"services":0,"running":0,"failing":0,"deploying":0,"environments":[${environments.joinToString(",")}],"preview":[${services.joinToString(",")}]}""")
    private fun note(vararg environments: String, services: List<String> = listOf(service("api"), service("web"), service("db"))) = ProjectNote.of(project("p", environments.toList(), services))

    @Test fun hasNoWordsWhenWellOrNothingWasMeantToRun() {
        for ((note, word, tone) in listOf(
            Triple(note(environment()), "Online", Tone.Success),
            Triple(note(environment(running = 0)), "Stopped", Tone.Neutral),
            Triple(note(environment(running = 0), services = listOf(service("api", "", "none"))), "Not deployed", Tone.Neutral),
            Triple(note(environment(services = 0, running = 0), services = emptyList()), "Empty", Tone.Neutral),
        )) assertEquals(ProjectNote(tone, word, null, word), note)
    }

    @Test fun saysTroubleInAWord() {
        val one = note(environment(running = 2, failing = 1), services = listOf(service("api", "crashed", "down"), service("db")))
        assertEquals(ProjectNote(Tone.Danger, "Down", "Down", "api is down"), one)
        assertEquals("2 are down", note(environment(running = 1, failing = 2)).whole)
        assertEquals(ProjectNote(Tone.Warning, "Deploying", "Deploying", "cms is deploying", true), note(environment(deploying = 1), services = listOf(service("cms", "building"))))
    }

    @Test fun namesAnEnvironmentTheCardDoesNotDraw() {
        val note = note(environment(), environment("staging", running = 2, failing = 1), services = listOf(service("api", "crashed", "down")))
        assertEquals("Down in staging", note.text)
        assertEquals("1 service is down in staging", note.whole)
    }

    @Test fun isNotGreenWhileAPartDoesNotRun() {
        val some = note(environment(running = 2))
        assertEquals(Tone.Neutral to "2 of 3 online", some.tone to some.text)
        val away = note(environment(running = 2), services = listOf(service("api", "active", "unknown")))
        assertEquals(Triple(Tone.Neutral, "Cannot reach", "Cannot reach, 2 of 3 online"), Triple(away.tone, away.text, away.whole))
    }

    @Test fun doesNotCountAPreview() = assertEquals(Tone.Success, note(environment(), environment("pr-12", running = 0, failing = 3, preview = true)).tone)

    @Test fun holdsItsOrder() {
        val a = UUID.randomUUID(); val b = UUID.randomUUID()
        val list = listOf(project("a", id = a), project("b", id = b), project("c", favorite = true))
        assertEquals(listOf("c", "b", "a"), list.held(listOf(b, a)).map { it.name })
        assertEquals(listOf("b", "a", "new"), listOf(project("new"), list[0], list[1]).held(listOf(b, a)).map { it.name })
        assertEquals("c", list.held(emptyList()).first().name)
    }
}

/** The list of what needs someone, as an installation sends it. */
class NeedsTest {
    private fun list(project: String): NeedsList = read("""{"state":"needs","count":1,"facts":[],"rows":[{"id":"down:api","rank":"broken","title":"api is down","where":"shop",
        "snoozable":false,"projectId":$project,"action":{"label":"View Logs","url":"/projects/shop"}}]}""")

    @Test fun project() {
        val id = UUID.randomUUID()
        assertEquals(id, list("\"$id\"").rows.first().projectId?.value)
        assertNull(list("null").rows.first().projectId?.value)
    }

    /** A row that names no project it knows is still trouble, and the others with it. */
    @Test fun unknownProject() {
        val list = list("\"x\"")
        assertEquals(listOf("api is down"), list.rows.map { it.title })
        assertNull(list.rows.first().projectId?.value)
        assertEquals("1 needs you", list.word.label)
    }

    /** A row or a fact that cannot be read is left out, and the others are still said. */
    @Test fun unreadableRow() {
        val now: NeedsList = read("""{"state":"needs","count":3,"rows":[{"id":"a","rank":"broken","title":"api is down","action":{"label":"Open","url":"/a"}},{"id":"b","rank":"waiting","title":"web","action":{"kind":"later"}},7],"facts":[{"id":"x"},{"id":"y","text":"3 servers"}]}""")
        assertEquals(listOf("api is down"), now.rows.map { it.title })
        assertEquals(listOf("3 servers"), now.facts.map { it.text })
        assertEquals("3 need you", now.word.label)
        // What is no list at all says nothing about what is wrong, and does not pass for "All fine".
        assertTrue(runCatching { read<NeedsList>("""{"state":"needs","count":1,"rows":"many","facts":[]}""") }.isFailure)
    }

    /** Tables that disappeared (ADR 0107) are one event, and its sentence says when. */
    @Test fun lostTables() {
        val at = LocalDate.now().atTime(0, 2).atZone(ZoneId.systemDefault()).toInstant()
        fun row(id: String, more: String = "") = """{"id":"$id","rank":"broken","title":"4 tables disappeared from postgres","snoozable":false,"action":{"label":"See Why","url":"/projects/shop"}$more}"""
        val now: NeedsList = read("""{"state":"needs","count":1,"facts":[],"rows":[${row("tables:1", ""","at":"$at"""")},${row("tables:2", ""","at":"$at","atAbout":true""")},${row("tables-unseen:db")}]}""")
        assertEquals(listOf("4 tables disappeared from postgres at\u00a000:02", "4 tables disappeared from postgres around\u00a000:02", "4 tables disappeared from postgres"), now.rows.map { it.says })
        assertEquals(listOf("tables:1", "tables:2"), now.lost.map { it.id })
    }
}

class ChangesTest {
    private val api = UUID.randomUUID()
    private val web = UUID.randomUUID()
    private fun list(vararg changes: Pair<UUID, String>): WaitingList =
        read("""{"services": [${changes.joinToString { (id, c) -> """{"service": {"id": "$id", "name": "${if (id == api) "api" else "web"}"}, "changes": $c}""" }}]}""")
    private fun review(vararg changes: Pair<UUID, String>) = Review.of(list(*changes).services)

    /** What a changed setting is, in the words of the place it is set. */
    @Test fun words() {
        fun value(path: String, json: String?) = ChangeWords.value(path, json?.let(JSONValue::parse))
        assertEquals("On failure", value("deploy.restartPolicy", "\"on-failure\""))
        assertEquals("1.5 GB", value("deploy.resources.memoryMB", "1536"))
        assertEquals("on", value("deploy.scale.minInstances", "0"))
        assertEquals("off", value("deploy.scale.minInstances", null))
        assertEquals("on", value("deploy.pageCheck", null))
        assertEquals("off", value("deploy.pageCheck", "false"))
        assertEquals("a, 2", value("networking.aliases", "[\"a\", 2]"))
        assertNull(value("source.branch", "\"\""))
        assertEquals("Request", value("source.type", "\"http\""))
        assertEquals("15 s", value("source.request.timeoutSeconds", "15"))
        assertEquals(listOf("URL", "GET"), listOf(ChangeWords.label("source.request.url"), ChangeWords.unset("source.request.method")))
        assertEquals(listOf("1", "No limit", "Not set"), listOf("deploy.replicas", "deploy.resources.memoryMB", "deploy.nothing").map(ChangeWords::unset))
    }

    /** A variable that leads to another place says where; the same place written in another way was only edited. */
    @Test fun whereVariablesLead() {
        fun says(from: String, to: String) = review(api to """{"variables": [{"key": "DATABASE_URL", "change": "edited", "from": "$from", "to": "$to"}]}""").services.first().changes.first().say
        assertEquals(Review.Say.Values("Postgres", "Replica", code = false), says("\${{Postgres.DATABASE_URL}}", "\${{Replica.DATABASE_URL}}"))
        assertEquals(Review.Say.Values("Postgres DATABASE_URL", "Shared DB", code = false), says("\${{Postgres.DATABASE_URL}}", "\${{shared.DB}}"))
        assertEquals(Review.Say.Saying("Edited"), says("\${{Postgres.DATABASE_URL}}", "\${{ Postgres.DATABASE_URL }}"))
    }

    @Test fun aSharedVariableIsOneChange() {
        val shared = """{"key": "TOKEN", "change": "added", "by": "Ada"}"""
        val review = review(api to """{"fields": [{"path": "deploy.replicas", "from": 1, "to": 3}], "shared": [$shared]}""", web to """{"shared": [$shared]}""")
        assertEquals(2, review.count)
        assertEquals(listOf(api) to listOf(web), review.services.map { it.id } to review.others.map { it.id })
        assertEquals(Review.Say.Values("1", "3", "1", false), review.services[0].changes[0].say)
        assertEquals("api goes back to what runs now. Shared variables stay.", review.discarding)
    }

    @Test fun discardsWhatHasAWayBack() {
        val review = review(api to """{"fields": [{"path": "deploy.replicas"}], "variables": [{"key": "A", "change": "added"}], "settings": ["backup", "other"], "variablesRestorable": true}""",
            web to """{"variables": [{"key": "B", "change": "removed"}]}""")
        assertEquals(listOf(Triple(api, "api", Review.Undo(listOf("A"), listOf("deploy.replicas")))), review.undos)
        assertEquals("api goes back to what runs now. Point-in-time recovery and B cannot be discarded.", review.discarding)
    }

    @Test fun authors() {
        fun change(by: String?, at: Long) = Review.Change("$at", "x", say = Review.Say.Saying("Edited"), by = by, at = Instant.ofEpochSecond(at))
        assertEquals(Review.Author("Bob", Instant.ofEpochSecond(3)), Review.author(listOf(change("Ada", 9), change("Bob", 3), change("Bob", 1), change(null, 20))))
        assertEquals("the same many: by name", "Ada", Review.author(listOf(change("Bob", 1), change("Ada", 2)))?.by)
        assertNull(Review.author(listOf(change(null, 1))))
    }

    /** An edit reaches the map first; until the list has it too, its count is an old one. */
    @Test fun isInStep() {
        fun item(changes: Int): CanvasService = read("""{"service": {"id": "$api", "name": "api", "kind": "app"}, "settingsChanged": true, "changes": $changes,
            "deployment": {"id": "$web", "status": "active", "createdAt": "2026-12-20T10:00:00Z"}}""")
        val list = list(api to """{"fields": [{"path": "deploy.replicas"}]}""")
        assertTrue(list.isInStep(listOf(item(1))))
        assertFalse(list.isInStep(listOf(item(2))))
        assertFalse(WaitingList().isInStep(listOf(item(1))))
    }
}

class SettingsRulesTest {
    private val reach = GitHubReach(configured = true, installations = listOf(GitHubReach.Installed("Acme")))
    private fun request(state: String, number: Int, more: String = ""): Previews.Request =
        read("""{"id": "${UUID.randomUUID()}", "number": $number, "state": "$state", "author": "ada", "headRef": "fix", "baseRef": "main"$more}""")

    @Test fun previewsSayWhatIsMissing() {
        val none = Previews(Previews.Settings(), repos = listOf("acme/shop", "https://gitlab.com/acme/api.git"))
        assertEquals("Servera cannot read your repositories yet", none.need(null)?.line)
        assertNull(none.need(reach))
        assertEquals("Servera cannot read acme/shop and acme/api yet", none.copy(unread = none.repos).need(reach)?.line)
        assertEquals("No service is built from a repository", none.copy(repos = emptyList()).need(reach)?.line)
        assertEquals(listOf("other"), none.copy(repos = listOf("acme/a", "other/b", "other/c")).withoutApp(reach))
        assertEquals("View on GitLab", Repository.view(none.repos[1]))
    }

    @Test fun previewsStandInOrder() {
        val list = Previews(Previews.Settings(), listOf(request("dismissed", 9), request("active", 3), request("active", 5), request("fork", 1)))
        assertEquals(listOf(1, 5, 3, 9), list.inOrder.map { it.number })
        assertEquals("Run #1 from ada's Fork?", list.inOrder[0].question)
        assertEquals("db started without its backup. It is too large", request("active", 1, ""","seeds": [{"serviceName": "db", "state": "failed", "detail": "It is <b>too</b> large"}]""").problem)
        assertEquals("fix → main", request("active", 1).facts.first())
    }

    @Test fun naps() {
        assertEquals(listOf("15 minutes", "30 minutes", "1 hour", "4 hours", "Never"), Previews.naps(0).map { it.second })
        assertEquals(45, Previews.naps(45)[2].first)
        assertEquals("7 at once", Previews.limits(7)[4].second)
    }

    @Test fun webhooks() {
        val catalog = listOf("crashed" to "error", "failed" to "error", "live" to "info", "late" to "warning").map { Webhooks.Event(it.first, "g", it.first.replaceFirstChar(Char::uppercase), it.second) }
        assertEquals(WebhookEvents.Problems, WebhookEvents.of(listOf("late", "failed", "crashed"), catalog))
        assertEquals(WebhookEvents.All, WebhookEvents.of(listOf("*"), catalog))
        val staging: EnvironmentInfo = read("""{"id": "${UUID.randomUUID()}", "name": "staging", "slug": "staging", "createdAt": "2026-12-20T10:00:00Z"}""")
        assertEquals("Live · staging", Webhook(UUID.randomUUID(), events = listOf("live"), environmentIds = listOf(staging.id)).gets(catalog, listOf(staging)))
        assertEquals("slack", Webhook.receiver("https://hooks.slack.com/services/T"))
        assertEquals("discord", Webhook.receiver("https://discord.com/api/webhooks/1"))
        assertEquals("servera", Webhook.receiver("https://discord.com/other"))
        assertEquals("example.com", Webhook.title("", "servera", "https://example.com/a?b"))
        assertEquals("Slack 3", Webhook.counted("Slack", listOf("Slack", "Slack 2")))
    }

    @Test fun headers() {
        val drafts = listOf(HeaderDraft(0, "Kept", stored = true), HeaderDraft(1, " New ", "v"), HeaderDraft(2))
        assertEquals(mapOf("Gone" to null, "New" to "v"), HeaderDraft.changed(drafts, listOf("Kept", "Gone")))
        assertEquals("Enter its value", HeaderDraft(1, "New").wants)
        assertEquals("Enter its name", HeaderDraft(1, value = "v").wants)
    }

    @Test fun tokens() {
        val project = UUID.randomUUID()
        val now = Instant.parse("2026-12-20T10:00:00Z")
        fun token(name: String, used: Long?, ends: Long? = null, asks: Boolean? = null, projects: List<UUID> = listOf(project)) =
            ProjectToken(UUID.randomUUID(), name, "srv_ab", "member", projects, now.minusSeconds(500_000), used?.let(now::minusSeconds), ends?.let(now::plusSeconds), asks)
        val list = listOf(token("ended", 1, -5), token("old", 900_000), token("new", null), token("wide", 1, projects = listOf(project, project)), token("soon", 10, 90_000, false))
        assertEquals(listOf("soon", "new", "old", "ended"), list.of(project, now).map { it.name })
        assertTrue(list[4].note(now)!!.let { it.startsWith("Stops working ") && it.endsWith(" · Does Not Ask") })
        assertNull(list[0].note(now))
        assertEquals("Not used yet", list[2].used(true, now))
        assertEquals("srv_ab…", list[2].facts(now)[0])
        assertEquals("Never expires", list[2].facts(now)[3])
    }

    @Test fun valuesWithSeveralLines() {
        fun values(now: String?, next: String?) = Review.Say.Values(now, next, code = true).lines
        assertTrue(values("npm ci", "npm ci\nnpm run migrate") && values("a\nb", null))
        assertFalse(values("npm ci", "npm start\n") || values(null, null))
    }

    @Test fun deleting() {
        val project: ProjectSummary = read("""{"id":"${UUID.randomUUID()}","name":"p","services":2,"running":0,"failing":0,"deploying":0,"environments":[{"id":"${UUID.randomUUID()}","name":"a","services":0,"running":0,"failing":0,"deploying":0}],"preview":[]}""")
        assertEquals("Everything in it stops. ", whatStops(project))
        assertEquals("", whatStops(project, project.environments!!.first().id))
        assertTrue(whatStops(null).startsWith("Running databases are backed up"))
        assertEquals("disk is full", APIError(409, "final backup failed, nothing was deleted: disk is full", "final_backup_failed").noFinalBackup)
        assertNull(APIError(409, "no").noFinalBackup)
        assertTrue(WayBack.None.withoutBackup.endsWith("is lost."))
    }

    @Test fun sync() {
        val id = UUID.randomUUID()
        val parts = SyncPart.of(read("""{"services": [{"serviceId": "$id", "name": "api", "settings": [{"path": "deploy.replicas", "from": 3, "to": null, "suggested": true}],
            "variables": [{"key": "S", "change": "added", "sealed": true, "suggested": true}, {"key": "V", "change": "changed", "suggested": false}]}], "shared": []}"""))
        assertEquals(listOf("api"), parts.map { it.name })
        assertEquals(setOf("$id/path/deploy.replicas"), SyncPart.suggested(parts))
        assertEquals(listOf("3", null), listOf(parts[0].rows[0].next, parts[0].rows[0].now))
        assertEquals("a sealed one is never taken", listOf("V"), parts[0].taken(parts[0].rows.map { it.id }.toSet() - "$id/path/deploy.replicas").map { it.key })
    }
}

/** What the writes of a project send. */
class ProjectWritesTest {
    private val server = MockWebServer()
    private lateinit var client: APIClient
    private val project = UUID.randomUUID()
    private val service = UUID.randomUUID()
    private val other = UUID.randomUUID()
    @Before fun start() { server.start(); client = APIClient(server.url("/").toString(), "srv_test") }
    @After fun stop() = server.close()
    private fun answer(body: String, code: Int = 200) = server.enqueue(MockResponse.Builder().code(code).body(body).build())
    private fun sent(line: String, body: String) = server.takeRequest().let {
        assertEquals(line, "${it.method} ${it.target.removePrefix("/api/v1")}")
        assertEquals(JSONValue.parse(body), JSONValue.parse(it.body!!.utf8()))
    }

    @Test fun deploys() = runBlocking {
        answer("""{"deployments": [{"serviceId": "$service", "id": "$other", "status": "queued", "createdAt": "2026-12-20T10:00:00Z"}], "failed": [{"name": "web", "error": "no source"}]}""")
        val changes = ChangesAPI(client, project, mapOf("environment" to "$other"))
        val result = changes.deploy(listOf(service), null)
        assertEquals(listOf(service to other), result.started.map { it.first to it.second.id })
        assertEquals(listOf("web: no source"), result.problems)
        sent("POST /projects/$project/changes/deploy?environment=$other", """{"services": ["$service"]}""")
        answer("")
        changes.discard(service, Review.Undo(paths = listOf("deploy.replicas")))
        sent("POST /services/$service/changes/discard?environment=$other", """{"paths": ["deploy.replicas"]}""")
    }

    @Test fun syncs() = runBlocking {
        answer("""{"copied": 2}""")
        val parts = listOf(SyncPart(service, "api", listOf(SyncRow("p", "p", path = "deploy.replicas"), SyncRow("k", "k", key = "A"))), SyncPart(null, "Shared", listOf(SyncRow("s", "s", key = "S"))))
        assertEquals(2, client.copyEnvironment(project, service, other, parts, setOf("p", "s")))
        sent("POST /projects/$project/environments/sync", """{"from": "$service", "to": "$other", "services": [{"serviceId": "$service", "paths": ["deploy.replicas"], "keys": []}], "shared": ["S"]}""")
    }

    /** Left away, a null would keep the header it is to remove. */
    @Test fun aHeaderIsRemovedByNull() = runBlocking {
        val draft = WebhookDraft("ops", null, listOf("*"), emptySet(), mapOf("Gone" to null, "New" to "v"), checked = false)
        answer("")
        client.saveWebhook(other, draft)
        val request = server.takeRequest()
        assertEquals("PATCH /api/v1/webhooks/$other", "${request.method} ${request.target}")
        assertEquals("""{"name":"ops","events":["*"],"environmentIds":[],"headers":{"Gone":null,"New":"v"}}""", request.body!!.utf8())
        answer("", 404)
        assertNull(client.checkWebhook(project, "https://example.com", emptyMap(), null))
        sent("POST /projects/$project/webhooks/check", """{"url": "https://example.com", "headers": {}}""")
    }
}
