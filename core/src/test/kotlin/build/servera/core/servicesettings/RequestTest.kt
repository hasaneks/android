package build.servera.core.servicesettings

import build.servera.core.CanvasService
import build.servera.core.Deployment
import build.servera.core.JSONValue
import build.servera.core.JSONValue.Num
import build.servera.core.JSONValue.Str
import build.servera.core.Json
import build.servera.core.code.Syntax
import build.servera.core.map.CardFace
import build.servera.core.project.ChangeWords
import build.servera.core.service.CronRun
import build.servera.core.service.DeploySetting
import build.servera.core.service.onlyByHand
import build.servera.core.service.problem
import build.servera.core.service.sendsRequest
import build.servera.core.service.settings
import build.servera.core.service.steps
import build.servera.core.service.word
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.util.UUID

/** A cron job that only sends a request (ADR 0118), held to the dashboard's own cases. */
class RequestTest {
    private fun deployment(status: String, detail: String = "", source: String = "{}", config: String = """{"source": {"type": "http"}}""", more: String = "") = Json.api.decodeFromString<Deployment>(
        """{"id": "${UUID.randomUUID()}", "status": "$status", "statusDetail": ${Str(detail).prettyPrinted}, "createdAt": "2026-12-20T10:00:00Z", "source": $source, "config": $config$more}""",
    )
    private fun service(saved: String, deployment: String = "null") = Json.api.decodeFromString<CanvasService>(
        """{"service": {"id": "${UUID.randomUUID()}", "name": "api", "kind": "app"}, "state": {"is": "online"}, "config": {"source": {"type": "$saved"}}, "deployment": $deployment}""",
    )
    private fun config(request: String?, type: String = "http") = JSONValue.parse("""{"source":{"type":"$type","autoDeploy":false${request?.let { ""","request":$it""" }.orEmpty()}},"deploy":{}}""")
    private fun x(n: Int) = "x".repeat(n)

    /** It takes a request as the server does. */
    @Test fun checks() {
        for (url in listOf("https://api.example.com/jobs", "http://api.servera.internal:8080", "\${{URL}}/jobs", "https://a.dev/\${{ KEY }}")) assertNull(url, SettingCheck.requestURL(url))
        for (wrong in listOf("", "api.example.com", "ftp://a.dev", "https://", "https://a.dev/a b", "https://a.dev/a b/\${{KEY}}", "https://a.dev:99999")) assertNotNull(wrong, SettingCheck.requestURL(wrong))
        assertNull(SettingCheck.headers(emptyList()) ?: SettingCheck.headers(listOf("Authorization: Bearer \${{TOKEN}}", "X-Key:1")))
        assertEquals("Write “Bearer abc” as Name: value.", SettingCheck.headers(listOf("X-Key: 1", "Bearer abc")))
        assertNotNull(SettingCheck.headers(listOf("X-Key:")))
        assertTrue(SettingCheck.headers(listOf("a".repeat(900)))!!.length < 80)
        assertNull(SettingCheck.requestSize(JSONValue.obj("url" to Str("https://a.dev"), "body" to Str(x(60_000)))))
        // Bytes, not letters.
        assertNotNull(SettingCheck.requestSize(JSONValue.obj("url" to Str("https://a.dev"), "headers" to JSONValue.Arr(listOf(Str("X-Key: 1"))), "body" to Str("ü".repeat(33_000)))))
        assertEquals(listOf("X-Key: 1", "Accept: text/plain"), SettingCheck.lines("  X-Key: 1 \n\n\tAccept: text/plain\r\n"))
    }

    /** GET and 30 seconds are what none says, and no request is made where there was none. */
    @Test fun defaults() {
        val get = config("""{"url":"https://a.dev","method":"GET"}""")
        val none = config("""{"url":"https://a.dev"}""")
        val post = config("""{"url":"https://a.dev","method":"POST"}""")
        assertTrue(SettingRules.same(get, none, "source.request.method") && !SettingRules.same(post, none, "source.request.method"))
        assertEquals(none, SettingRules.putBack(get, none))
        val image = config(null, "image")
        assertEquals(image, SettingRules.putBack(image, config(null, "image")))
        assertEquals("it ran as a request before", image, SettingRules.putBack(image, get))
        assertFalse(SettingRules.isSet(config("""{"timeoutSeconds":30}"""), "source.request.timeoutSeconds"))
    }

    /** What it is sent with is pulled; a directory deployed over it is built. */
    @Test fun pulled() {
        val item = service("http")
        val more = ""","buildStartedAt": "2026-12-20T10:00:01Z""""
        val sent = deployment("building", more = more)
        val built = deployment("building", source = """{"upload": "u1"}""", more = more)
        assertEquals(listOf("Deploying", "Pull"), listOf(sent.word(item).label, sent.steps(emptyList()).first().label))
        assertEquals(listOf("Building", "Build"), listOf(built.word(item).label, built.steps(emptyList()).first().label))
    }

    /** A request in a preview waits for a person. What runs counts, not what is saved. */
    @Test fun previews() {
        fun runs(type: String, source: String = "{}") = """{"id": "${UUID.randomUUID()}", "status": "active", "createdAt": "2026-12-20T10:00:00Z", "source": $source, "config": {"source": {"type": "$type"}}}"""
        assertTrue(service("http", runs("http")).onlyByHand(true) && service("http").onlyByHand(true))
        assertFalse(service("http", runs("http")).onlyByHand(false))
        assertFalse(service("http", runs("http", """{"upload": "u1"}""")).onlyByHand(true))
        assertFalse(service("http", runs("repo")).onlyByHand(true))
        assertTrue(service("repo", runs("http")).sendsRequest)
    }

    /** The sentences of the server's requestCommand and wrongURL: they lead to its variables. */
    @Test fun cannotBeSent() {
        for (why in listOf(
            "the header Authorization uses \${{TOKEN}}, which has a line break in it: a header is one line",
            "the request uses \${{NOPE}}, which is not a variable of this service: add one under Variables and write \${{NAME}}",
            "the request uses \${{BASE}} and \${{PATH}} in its URL, which is no http:// or https:// address once filled in",
            "the request is too long once its variables are filled in: 140 KiB, and at most 127 KiB can be sent (each ' in it counts as four characters)",
            "the header X-Key is empty once its variables are filled in",
        )) {
            val problem = deployment("failed", why).problem!!
            assertEquals(listOf("The request cannot be sent", "T${why.drop(1)}.", "Edit Variables"), listOf(problem.title, problem.detail, problem.fix?.label))
            assertEquals("The request cannot be sent", CardFace.reason(why))
        }
    }

    /** The image it is sent with is named nowhere in its settings. */
    @Test fun image() {
        val why = "pull image: curlimages/curl:8 is private or does not exist"
        assertNull(deployment("failed", why).problem!!.fix)
        assertNotNull(deployment("failed", why, config = """{"source": {"type": "image", "image": "curlimages/curl:8"}}""").problem!!.fix)
    }

    /** A body as long as a file is not listed whole. */
    @Test fun settingsUsed() {
        fun ran(body: String) = deployment("active", config = """{"source": {"type": "http", "request": {"url": "https://a.dev", "headers": ["A: 1", "B: 2"], "timeoutSeconds": 60, "body": "$body"}}}""")
        val body = ran(x(5000))
        val longer = ran(x(5000) + "y")
        fun said(name: String, list: List<DeploySetting>) = list.firstOrNull { it.name == name }
        assertEquals(301, said("Body", body.settings(null))?.value?.length)
        assertEquals(DeploySetting("Body", "…${x(20)}y", "…${x(20)}", Syntax.Lang.Value), said("Body", longer.settings(body.config)))
        assertEquals(DeploySetting("Headers", "A: 1, B: 2", lang = Syntax.Lang.HeaderList), said("Headers", body.settings(null)))
        assertEquals("60 s", said("Timeout", body.settings(null))?.value)
        val command = "echo a && ".repeat(50)
        assertEquals(command, said("Start command", deployment("active", config = """{"deploy": {"startCommand": "$command"}}""").settings(null))?.value)
    }

    /** Only the end of a long answer is kept: from a line's beginning, or from within a long one. */
    @Test fun printed() {
        fun run(output: String?) = CronRun(UUID.randomUUID(), output = output, startedAt = java.time.Instant.EPOCH).printed
        assertEquals("ok\n\nHTTP 200 in 0.1 s" to false, run("ok\n\nHTTP 200 in 0.1 s"))
        assertEquals("last line\n" to true, run("…\nlast line\n"))
        assertEquals("…end of it\n\nHTTP 200 in 0.1 s" to true, run("…end of it\n\nHTTP 200 in 0.1 s"))
        assertEquals("" to false, run(null))
    }

    @Test fun words() {
        assertEquals("Request", ChangeWords.value("source.type", Str("http")))
        assertEquals(listOf("URL", "Method", "Headers", "Body", "Retries", "Timeout"), listOf("url", "method", "headers", "body", "retries", "timeoutSeconds").map { ChangeWords.label("source.request.$it") })
        assertEquals(listOf("GET", "None", "None", "0", "30 s"), listOf("method", "headers", "body", "retries", "timeoutSeconds").map { ChangeWords.unset("source.request.$it") })
        assertEquals("60 s", ChangeWords.value("source.request.timeoutSeconds", Num(60.0)))
    }

    /** A long one is cut, and beside another it begins shortly before they differ. */
    @Test fun brief() {
        val path = "source.request.body"
        assertEquals(x(300) + "…", ChangeWords.value(path, Str(x(5000))))
        assertEquals(301, ChangeWords.value("source.request.headers", JSONValue.Arr(listOf(Str("X-Key: 1"), Str(x(5000)))))?.length)
        assertEquals(x(5000), ChangeWords.value("deploy.startCommand", Str(x(5000))))
        fun body(n: Int) = Str(x(500) + "$n" + "y".repeat(500))
        val rest = "y".repeat(279)
        assertEquals("…${x(20)}1$rest…" to "…${x(20)}2$rest…", ChangeWords.values(path, body(1), body(2)))
        assertEquals("…${x(20)}" to "…${x(140)}", ChangeWords.values(path, Str(x(280)), Str(x(400))))
        assertEquals("1${x(299)}…" to "2${x(299)}…", ChangeWords.values(path, Str("1" + x(400)), Str("2" + x(400))))
        assertEquals(null to x(300) + "…", ChangeWords.values(path, null, body(1)))
        // No half of a letter.
        assertEquals(x(299) + "😀…", ChangeWords.value(path, Str(x(299) + "😀" + x(9))))
    }
}
