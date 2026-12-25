package build.servera.core.servicesettings

import build.servera.core.APIClient
import build.servera.core.Deployment
import build.servera.core.JSONValue
import build.servera.core.JSONValue.Bool
import build.servera.core.JSONValue.Num
import build.servera.core.JSONValue.Str
import build.servera.core.Json
import build.servera.core.service.Schedule
import kotlinx.coroutines.runBlocking
import mockwebserver3.MockResponse
import mockwebserver3.MockWebServer
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.time.Instant
import java.time.ZoneId
import java.time.ZoneOffset
import java.util.UUID

/** A service's settings: where their addresses lead, what is written, and what a field takes. */
class SettingsTest {
    private inline fun <reified T> read(json: String): T = Json.api.decodeFromString(json)

    /**
     * The names sections had before still lead to what they named, and a link to one of several settings
     * behind a row leads to that row.
     */
    @Test fun addresses() {
        fun leads(kind: String, section: String?, target: String? = null) = SettingPart.of(kind, section, target).let { "${it.part?.key ?: "top"}/${it.row.orEmpty()}" }
        assertEquals("top/", leads("app", null))
        assertEquals("top/icon", leads("app", "general", "icon"))
        assertEquals("networking/", leads("app", "networking"))
        assertEquals("networking/private", leads("app", "networking", "private"))
        assertEquals("scale/volume", leads("app", "storage"))
        assertEquals("source/build.builder", leads("app", "build"))
        assertEquals("top/delete", leads("app", "danger"))
        assertEquals("deploy/deploy.healthcheckPath", leads("app", "deploy", "deploy.liveness"))
        assertEquals("top/", leads("app", "nothing"))
        assertEquals("top/public", leads("database", "networking"))
        assertEquals("top/volume", leads("database", "storage"))
        assertEquals("top/deploy.resources.memoryMB", leads("database", "scale", "deploy.resources.memoryMB"))
        assertEquals("top/", leads("database", "general"))
        assertEquals("Running", SettingPart.Deploy.label)
    }

    /**
     * Settings are written whole: what has no meaning for the source goes, and a default that was put back is
     * no change.
     */
    @Test fun written() {
        var config = JSONValue.parse("""{"source":{"type":"image","image":"nginx","repo":"acme/shop","autoDeploy":true},"deploy":{"replicas":1,"startCommand":""},"own":"kept"}""")
        config = SettingRules.clean(config)
        assertTrue(config["source.repo"].isNull && config["source.autoDeploy"].bool == false && config["deploy.startCommand"].isNull)
        assertEquals("kept", config["own"].string)
        config = SettingRules.clean(config.with("source.autoUpdate", JSONValue.obj("fromHour" to Num(2.0))))
        assertFalse(config["source.autoUpdate"].isNull)
        config = SettingRules.clean(config.with("source.type", Str("repo")))
        assertTrue("the next image was not asked about", config["source.autoUpdate"].isNull)
        assertFalse(SettingRules.isSet(config, "deploy.replicas"))
        config = SettingRules.putBack(config, JSONValue.obj())
        assertTrue(config["deploy.replicas"].isNull)
    }

    /** It goes with its source, and a directory deployed over it is no request. */
    @Test fun request() {
        val config = JSONValue.parse("""{"source":{"type":"http","request":{"url":"https://a.dev","method":"POST"}},"deploy":{"cronSchedule":"0 3 * * *"}}""")
        assertEquals("POST", SettingRules.clean(config)["source.request.method"].string)
        assertTrue(SettingRules.clean(config.with("source.type", Str("image")).with("source.image", Str("redis:7")))["source.request"].isNull)
        fun deployment(source: String) = read<Deployment>("""{"id":"${UUID.randomUUID()}","status":"active","createdAt":"2026-12-20T10:00:00Z","source":$source}""")
        assertTrue(SettingRules.onlySends(config, null) && SettingRules.onlySends(config, deployment("{}")))
        assertFalse(SettingRules.onlySends(config, deployment("""{"upload":"u1"}""")))
        assertFalse(SettingRules.onlySends(config.with("source.type", Str("image")), null))
    }

    @Test fun saysASwitchThatIsOnByItself() {
        val deployed = JSONValue.parse("""{"deploy":{"pageCheck":true}}""")
        assertEquals(true, SettingRules.written(JSONValue.obj(), deployed)["deploy.pageCheck"].bool)
        assertEquals(false, SettingRules.written(JSONValue.parse("""{"deploy":{"pageCheck":false}}"""), deployed)["deploy.pageCheck"].bool)
        assertTrue(SettingRules.isOn("deploy.pageCheck", JSONValue.Null) && !SettingRules.isOn("deploy.liveness", JSONValue.Null))
    }

    @Test fun marksWhatWaits() {
        val now = JSONValue.parse("""{"deploy":{"resources":{"memoryMB":512},"replicas":1}}""")
        val runs = JSONValue.parse("""{"deploy":{"resources":{"memoryMB":1024}}}""")
        assertEquals("Not deployed yet · now 1 GB", SettingRules.waiting(now, runs, "deploy.resources.memoryMB"))
        assertNull(SettingRules.waiting(now, runs, "deploy.replicas"))
        assertNull(SettingRules.waiting(now, null, "deploy.resources.memoryMB"))
        assertEquals("Not deployed yet", SettingRules.waiting(now, JSONValue.obj(), "deploy.resources.memoryMB"))
    }

    @Test fun fields() {
        assertTrue(SettingCheck.memory("1.5 GB") == 1536.0 && SettingCheck.memory("512") == 512.0 && SettingCheck.memory("2") == 2048.0)
        assertTrue(SettingCheck.memoryText(1536.0) == "1.5 GB" && SettingCheck.memoryText(1300.0) == "1300 MB" && SettingCheck.processors("500m") == 0.5)
        assertTrue(SettingCheck.whole(1..50)("51") != null && SettingCheck.whole(1..50)("") == null)
        assertEquals("shop.acme.dev", SettingCheck.address("https://Shop.acme.dev/cart").hostname)
        assertTrue(SettingCheck.domain("shop acme") != null)
        assertEquals(listOf(null, "Start with a slash: /data.", "Use a folder of its own, like /data.", "Use a folder of its own, like /data."), listOf("/data", "data", "//", "/app/../etc").map(SettingCheck::mountPath))
        assertEquals("gitlab", RepoName.provider("https://gitlab.example.com/a/b"))
        assertNull(RepoName.provider("https://git.example.com/a/b"))
        assertEquals(SettingCheck.Address("shop.acme.dev", "8080"), SettingCheck.address("shop.acme.dev:8080"))
        assertEquals(SettingCheck.Address("shop.acme.dev", "8080"), SettingCheck.address("http://shop.acme.dev:8080/cart"))
        assertTrue(SettingCheck.hasScheme("http://shop.acme.dev"))
        assertEquals("*.xn--bcher-kva.example", SettingCheck.address("*.Bücher.example.").hostname)
        assertNotNull(SettingCheck.domain(SettingCheck.address("mü ller.example").hostname))
        assertTrue(SettingCheck.image("https://hub.docker.com/_/nginx") == null && SettingCheck.image("docker pull acme/api:2") == null && SettingCheck.image("UPPER") != null)
        assertTrue(Schedule.said("30 6 * * 1-5") == "Weekdays at 06:30 UTC" && Schedule.said("0 3 * * *") == "Daily at 03:00 UTC")
        assertTrue(Schedule.said("5,7 3 * * *") == null && Schedule.said("@daily") == "Daily at 00:00 UTC" && Schedule.said("@every 90m") == null)
        assertTrue(Schedule.isValid("30 6 * * 1-5") && !Schedule.isValid("61 * * * *"))
    }

    @Test fun readsAnImageFromWhereItWasCopied() {
        assertEquals("nginx", ImageName.read("https://hub.docker.com/_/nginx"))
        assertEquals("acme/api", ImageName.read("hub.docker.com/r/acme/api"))
        assertEquals("acme/api:2", ImageName.read("$ docker pull --quiet acme/api:2"))
        assertEquals("quay.io/acme/api", ImageName.read("https://quay.io/repository/acme/api"))
        assertEquals("nginx", ImageName.read(" nginx "))
        assertNull(ImageName.read("https://github.com/acme/api"))
    }

    @Test fun findsWhatPullsAnImage() {
        val all = read<Registries>("""{"registries":[{"registry":"ghcr.io","username":"a"},{"registry":"ghcr.io/acme","username":"b"},{"registry":"docker.io","username":"c"}]}""")
        assertEquals("b", all.credential("ghcr.io/acme/shop:1.2")?.username)
        assertEquals("a", all.credential("ghcr.io/acmes/shop")?.username)
        assertEquals("c", all.credential("nginx:1")?.username)
        assertNull(all.credential("quay.io/a/b"))
        assertNull(all.credential(""))
    }

    @Test fun saysWhenAnImageIsTaken() {
        assertEquals("Every day, 02:00–05:00 UTC", UpdateWindow().words)
        assertEquals("Weekdays, 22:00–04:00 UTC", UpdateWindow(22, 4, listOf(1, 2, 3, 4, 5)).words)
        assertEquals("Mon–Sat", UpdateWindow(0, 0, listOf(1, 2, 3, 4, 5, 6)).words)
        assertEquals("Mon, Wed, Sun, 02:00–05:00 UTC", UpdateWindow(days = listOf(0, 1, 3)).words)
        val tuesday = Instant.parse("2026-12-22T14:00:00Z")
        assertEquals("Wednesday 02:00 UTC", UpdateWindow().next(tuesday))
        assertEquals("now", UpdateWindow(13, 15).next(tuesday))
        // A window past midnight belongs to the day it began on.
        assertEquals("now", UpdateWindow(22, 4, listOf(1)).next(Instant.parse("2026-12-22T03:00:00Z")))
        assertEquals("Past midnight, into the next day. 01:00–07:00 your time.", UpdateWindow(22, 4).note(ZoneId.of("Europe/Istanbul"), tuesday))
        assertNull(UpdateWindow().note(ZoneOffset.UTC, tuesday))
        assertEquals(listOf(0, 2, 3, 4, 5, 6), UpdateWindow().toggled(1).days.sorted())
        assertEquals(emptyList<Int>(), UpdateWindow().toggled(1).toggled(1).days)
        assertEquals("""{"startHour":2,"endHour":5}""", Json.api.encodeToString(JSONValue.serializer(), UpdateWindow().value))
    }

    private fun domain(more: String) = read<ServiceDomain>("""{"id":"${UUID.randomUUID()}","hostname":"www.acme.dev","kind":"custom",$more}""")

    @Test fun saysWhatADomainNeeds() {
        val record = """"records":[{"type":"A","name":"www","value":"203.0.113.7"}]"""
        assertEquals("Make this DNS record where acme.dev is managed. Servera looks for it by itself.", domain("""$record,"dns":{"state":"missing"}""").advice)
        assertEquals(
            "Change its DNS record to this one in Cloudflare, set to DNS only (grey cloud) until it is live. Servera looks for it by itself.",
            domain("""$record,"dns":{"state":"elsewhere","dnsHost":"Cloudflare"}""").advice,
        )
        assertEquals("Make an A record for www.acme.dev with this server’s address.", domain(""""dns":{"state":"missing"}""").advice)
        assertEquals("The DNS lookup failed: i/o timeout. Servera asks again by itself.", domain(""""dns":{"state":"error","detail":"The DNS lookup failed: read udp 1.2.3.4:5: i/o timeout."}""").advice)
        assertEquals("team only · 1,000/min · port 3000", domain(""""protected":true,"targetPort":3000,"rateLimit":{"requests":1000,"windowSeconds":60}""").facts)
        assertEquals("a.example · b.example", domain(""""dns":{"found":["a.example.","b.example"]}""").found)
    }

    @Test fun tellsHowFarAMoveIs() {
        assertEquals(0.5, moveProgress("Copying the data to mac: 512.0 KB of 1.0 MB")!!, 0.0001)
        assertNull(moveProgress("Stopping"))
        assertNull(moveProgress(null))
        assertEquals("Up to 3", instanceWords(JSONValue.obj()))
        assertEquals("5", instanceWords(JSONValue.parse("""{"minInstances":5}""")))
    }

    @Test fun namesTheServersOfADeployment() {
        val a = UUID.randomUUID(); val b = UUID.randomUUID()
        val servers = read<List<ServerChoice>>("""[{"id":"$a","name":"mac"},{"id":"$b","name":"attic","online":false}]""")
        val d = read<Deployment>("""{"id":"$a","status":"active","nodeId":"$a","replicaNodes":["$b","$a","$b"],"createdAt":"2026-12-22T14:04:00Z"}""")
        assertEquals("attic, mac", ServerChoice.names(d, servers))
        assertEquals("mac", ServerChoice.names(d.copy(replicaNodes = null), servers))
        assertEquals("", ServerChoice.names(null, servers))
        assertEquals(ServerChoice.About("Offline", true), servers[1].about(true))
    }

    @Test fun saysWhatAnAlertWatches() {
        fun alert(more: String) = read<Alert>("""{"id":"${UUID.randomUUID()}",$more}""")
        val cpu = alert(""""metric":"cpu_percent","comparison":"above","threshold":80,"durationMinutes":5,"enabled":true,"name":"cpu_percent above 80"""")
        assertEquals("CPU above 80%", cpu.title)
        assertEquals("for 5 min", cpu.span)
        assertNull(cpu.note())
        val quiet = alert(""""metric":"http_requests","comparison":"below","threshold":1,"durationMinutes":30,"enabled":true,"state":"alerting","lastValue":0,"name":"Shop is quiet"""")
        assertEquals("Shop is quiet", quiet.title)
        assertEquals("in 30 min", quiet.span)
        assertEquals("Fewer than 1 request a minute · 0 a minute now", quiet.note())
        assertEquals("Shop is quiet", quiet.again["name"].string)
        assertTrue(cpu.again["name"].isNull)
    }

    @Test fun offersFoldersUnderTheRootFirst() {
        val tree = read<RepositoryTree>("""{"folders":[{"path":""},{"path":"docs"},{"path":"apps/api","extensions":["go"]}],"truncated":true}""")
        assertEquals(listOf("/apps/api", "/docs"), tree.folders("./apps/api/"))
        assertEquals(listOf("/apps/api/**", "/apps/api/**/*.go", "/docs/**"), tree.patterns("apps"))
        assertEquals(listOf("/apps/api"), RepositoryTree.filter(tree.folders(null), "API", emptyList()))
        assertNotNull(tree.note)
    }

    @Test fun namesARepository() {
        assertEquals("acme/shop", RepoName.of("https://github.com/acme/shop.git/"))
        assertEquals("git.example.com/a/b", RepoName.label("https://git.example.com/a/b.git"))
        assertTrue(RepoName.isRef("acme/shop") && RepoName.isRef("https://git.example.com/a/b") && !RepoName.isRef("shop"))
        assertEquals("https://git.example.com/a/b", RepoName.url("https://git.example.com/a/b.git"))
    }

    /** What this version of the app does not know is still there after a save, and a refused save is made again on what is there then. */
    @Test fun savesOnWhatTheServerHasThen() = runBlocking {
        MockWebServer().use { server ->
            server.start()
            fun has(json: String, state: String) = MockResponse.Builder().addHeader("X-Servera-Settings", state).body(json).build()
            server.enqueue(has("""{"source":{"type":"image","image":"nginx"},"future":{"kept":true}}""", "one"))
            server.enqueue(MockResponse.Builder().code(412).body("""{"error":"changed"}""").build())
            server.enqueue(has("""{"source":{"type":"image","image":"nginx"},"future":{"kept":true},"deploy":{"user":"app"}}""", "two"))
            server.enqueue(MockResponse.Builder().body("{}").build())
            APIClient(server.url("/").toString().trimEnd('/'), "t").changeConfig(UUID.randomUUID(), mapOf("environment" to "e")) {
                SettingRules.written(it.with("deploy.workingDir", Str("/app")), null)
            }
            server.takeRequest(); server.takeRequest(); server.takeRequest()
            val put = server.takeRequest()
            assertEquals("PUT", put.method)
            assertEquals("two", put.headers["X-Servera-Settings"])
            val sent = JSONValue.parse(put.body!!.utf8())
            assertEquals(Bool(true), sent["future.kept"])
            assertEquals("app", sent["deploy.user"].string)
            assertEquals("/app", sent["deploy.workingDir"].string)
        }
    }
}
