package build.servera.core.settings

import build.servera.core.APIClient
import build.servera.core.APIError
import build.servera.core.Demo
import build.servera.core.DemoAnswers
import build.servera.core.JSONValue
import build.servera.core.Me
import build.servera.core.project.ProjectToken
import kotlinx.coroutines.runBlocking
import mockwebserver3.MockResponse
import mockwebserver3.MockWebServer
import mockwebserver3.RecordedRequest
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Assert.fail
import org.junit.Test
import java.util.UUID

/** What the settings write: each request once, with the body the server knows, and nothing lost that this app does not know. */
class SettingsWritesTest {
    private val server = MockWebServer().also { it.start() }
    private val client = APIClient(server.url("/").toString(), "srv_test")
    private fun answers(vararg bodies: String, status: Int = 200) = bodies.forEach { server.enqueue(MockResponse.Builder().code(status).body(it).build()) }
    private fun RecordedRequest.says() = "$method $target"
    private fun RecordedRequest.json() = JSONValue.parse(body!!.utf8())
    @After fun close() = server.close()

    @Test fun providerKeepsWhatIsUnknown() = runBlocking {
        val id = UUID.randomUUID()
        val p = SignInSettings.of(JSONValue.parse("""{"providers":[{"id":"$id","kind":"oidc","name":"Okta","issuer":"https://a","clientId":"c","enabled":true,"hue":3,"since":"x"}]}""")).providers.single()
        answers("""{"error":"unknown field \"since\""}""", status = 400)
        answers("""{"id":"$id","kind":"oidc","name":"Okta"}""")
        client.saveProvider(SaveProvider.of(p), p)
        val (first, second) = List(2) { server.takeRequest() }
        assertEquals("PATCH /api/v1/settings/sign-in/providers/$id", first.says())
        assertEquals("x", first.json()["since"].string)
        val sent = second.json()
        assertEquals(3, sent["hue"].int)
        assertTrue(sent["since"].isNull)
        assertEquals("Okta", sent["name"].string)
        assertEquals(2, server.requestCount)
    }

    /** A refusal for any other reason is said, and nothing is sent again. */
    @Test fun refusedIsSentOnce() = runBlocking {
        answers("""{"error":"the host does not answer"}""", status = 400)
        val current = StorageTarget(JSONValue.parse("""{"type":"s3","hue":1,"s3":{"endpoint":"e","bucket":"b","accessKey":"a","secretKey":"********"}}"""))
        try { client.saveStorage(StorageDraft.of(current), current); fail() } catch (e: APIError) { assertEquals(400, e.status) }
        assertEquals(1, server.requestCount)
    }

    @Test fun storageKeepsWhatIsUnknown() = runBlocking {
        answers("{}", "{}")
        val current = StorageTarget(JSONValue.parse("""{"type":"sftp","hue":1,"sftp":{"host":"h","port":22,"user":"u","password":"********","hostKey":"k","lane":2}}"""))
        val draft = StorageDraft.of(current)
        client.saveStorage(draft.copy(insecure = true), current)
        var sent = server.takeRequest().also { assertEquals("PUT /api/v1/settings/backup-target", it.says()) }.json()
        assertEquals(JSONValue.parse("""{"type":"sftp","hue":1,"sftp":{"host":"h","port":22,"user":"u","password":"********","insecureIgnoreHostKey":true,"lane":2}}"""), sent)
        // Another place starts anew, and is not given the old one's secret.
        client.saveStorage(draft.copy(host = "other", password = "p"), current)
        sent = server.takeRequest().json()
        assertEquals("p", sent["sftp.password"].string)
        assertTrue(sent["hue"].isNull && sent["sftp.lane"].isNull)
    }

    @Test fun emailServer() = runBlocking {
        answers("{}")
        val stored = EmailServer(JSONValue.parse("""{"configured":true,"host":"h","port":465,"username":"u","from":"a@b","tls":"tls","pool":4}"""))
        val input = EmailServerInput("h", 465, "u", "", "a@b", "tls")
        assertTrue(input.keeps(stored))
        client.saveEmailServer(input, stored)
        assertEquals(JSONValue.parse("""{"host":"h","port":465,"username":"u","password":"","from":"a@b","tls":"tls","pool":4}"""), server.takeRequest().json())
    }

    @Test fun updateWindow() = runBlocking {
        answers("{}", "{}")
        client.updateByItself(AutoHours(listOf(1)), UpgradeState.Auto(JSONValue.parse("""{"days":[2],"startHour":1,"endHour":2,"jitter":5}""")), Identity("p", " 1 "))
        client.stopUpdatingByItself()
        assertEquals(JSONValue.parse("""{"window":{"days":[1],"startHour":2,"endHour":5,"jitter":5},"password":"p","code":"1"}"""), server.takeRequest().also { assertEquals("PUT /api/v1/system/upgrade/auto", it.says()) }.json())
        assertEquals("{}", server.takeRequest().body!!.utf8())
    }

    @Test fun tokensAndTerminals() = runBlocking {
        val project = UUID.randomUUID()
        answers("""{"id":"$project","token":"srv_x"}""", "{}", "{}")
        client.createToken(" ci ", "member", listOf(project), 90)
        val waiting = WaitingTerminal(createdAt = java.time.Instant.EPOCH, userCode = "ABCD-1234")
        client.answerTerminal(waiting, true, project)
        client.answerTerminal(waiting, false, project)
        val sent = List(3) { server.takeRequest() }
        assertEquals(JSONValue.parse("""{"name":"ci","role":"member","projects":["$project"],"expiresInDays":90}"""), sent[0].json())
        assertEquals("POST /api/v1/cli/login/approve", sent[1].says())
        assertEquals(JSONValue.parse("""{"userCode":"ABCD-1234","approve":true,"projectId":"$project"}"""), sent[1].json())
        assertEquals(JSONValue.parse("""{"userCode":"ABCD-1234","approve":false}"""), sent[2].json())
    }

    @Test fun domains() = runBlocking {
        val d = """{"panel":"a","base":"b","panelUrl":"https://a"}"""
        answers(d, d, d)
        client.commitMove(Identity("p"), true)
        client.moveBack(Identity("p", "1"), "old")
        client.retireAddresses(Identity("p", "1"), "old")
        val sent = List(3) { server.takeRequest() }
        assertEquals(listOf("move/commit", "move-back", "retire").map { "POST /api/v1/settings/domains/$it" }, sent.map { it.says() })
        assertEquals(JSONValue.parse("""{"password":"p","code":"","signInReady":true}"""), sent[0].json())
        assertEquals(JSONValue.parse("""{"password":"p","code":"1","to":"old"}"""), sent[1].json())
        assertEquals(JSONValue.parse("""{"password":"p","code":"1","name":"old"}"""), sent[2].json())
    }

    @Test fun channels() = runBlocking {
        val channel = """{"id":"1","name":"a","kind":"webhook"}"""
        answers("""{"error":""}""", """{"channel":$channel,"secret":"s"}""", channel)
        val changes = mapOf("url" to JSONValue.Str("https://a"))
        client.checkChannel(ChannelKind.Webhook, null, changes)
        assertEquals("s", client.saveChannel(ChannelKind.Webhook, null, changes, true).secret)
        client.saveChannel(ChannelKind.Webhook, Channel("1", "a", "webhook"), changes, false)
        val sent = List(3) { server.takeRequest() }
        assertEquals(listOf("POST /api/v1/settings/notifications/check", "POST /api/v1/settings/notifications", "PATCH /api/v1/settings/notifications/1"), sent.map { it.says() })
        assertEquals(JSONValue.parse("""{"url":"https://a","kind":"webhook","checked":true}"""), sent[1].json())
        assertEquals(JSONValue.parse("""{"url":"https://a"}"""), sent[2].json())
    }

    /** What needs a confirmed person is asked for once more after they confirmed, not before. */
    @Test fun proof() = runBlocking {
        answers("""{"error":"confirm it is you","code":"confirm_identity"}""", status = 403)
        answers("{}", "{}")
        var asked = 0
        lateinit var prover: Prover
        prover = Prover(client, { false }) { asked++; prover.confirm("p") }
        prover.run { client.delete("/settings/backup-target") }
        assertEquals(1, asked)
        assertEquals(listOf("DELETE /api/v1/settings/backup-target", "POST /api/v1/me/confirm", "DELETE /api/v1/settings/backup-target"), List(3) { server.takeRequest().says() })
    }

    /** The demo's recorded answers are those of a real installation: every pane reads its own. */
    @Test fun demo() = runBlocking {
        val before = DemoAnswers.missing.toSet()
        val demo = APIClient(Demo.SERVER, null)
        val me = demo.get<Me>("/me")
        val workspace = me.workspaces!!.first().id
        demo.get<AccountSecurity>("/me/security")
        demo.get<AccountPasskeys>("/account/passkeys")
        assertTrue(demo.get<List<AccountDevice>>("/account/devices").isNotEmpty())
        assertTrue(demo.get<Members>("/workspaces/$workspace/members").members.isNotEmpty())
        SignInSettings.of(demo.get<JSONValue>("/settings/sign-in"))
        assertTrue(AccountKey.all(demo.get<List<ProjectToken>>("/tokens")).isNotEmpty())
        assertTrue(CodeSource.all(demo.get("/github"), demo.get("/git/connections"), demo.get<Registries>("/workspaces/$workspace/registries").registries).isNotEmpty())
        demo.get<InstallationDomains>("/settings/domains")
        demo.get<Cloudflare>("/settings/cloudflare")
        assertTrue(demo.get<NotificationSettings>("/settings/notifications").events.isNotEmpty())
        demo.get<BackupsOverview>("/settings/backups/overview")
        demo.get<StorageState>("/settings/backup-target")
        assertTrue(demo.get<List<BackedUp>>("/settings/backups/coverage").isNotEmpty())
        demo.get<List<OwnBackup>>("/settings/control-plane-backups")
        UpgradeStanding.of(demo.get("/system/version"), demo.get("/system/upgrade"))
        val log = demo.get<ActivityPage>("/workspaces/$workspace/audit-log", mapOf("installation" to "true"))
        assertTrue(log.entries.isNotEmpty() && log.entries.all { "{" !in LogWords.sentence(it) })
        assertEquals(emptySet<String>(), DemoAnswers.missing.toSet() - before)
    }

    /** Written to a picture on request, so that a phone's camera can be asked whether it reads. */
    @Test fun qr() {
        val code = QRCode.of("https://servera.example.com/pair#code=abcdefghijklmnop&installation=0123456789")
        assertTrue(code != null && code.side >= 21)
        val out = System.getenv("QR_OUT") ?: return
        val n = code!!.side + 8
        java.io.File(out).writeText("P1\n$n $n\n" + (0 until n).joinToString("\n") { y -> (0 until n).joinToString(" ") { x -> if (x in 4 until n - 4 && y in 4 until n - 4 && code[x - 4, y - 4]) "1" else "0" } })
    }
}
