package build.servera.core.add

import build.servera.core.APIClient
import build.servera.core.APIError
import build.servera.core.CanvasService
import build.servera.core.DomainSummary
import build.servera.core.Json
import build.servera.core.Service
import build.servera.core.ServiceState
import build.servera.core.Tone
import kotlinx.coroutines.runBlocking
import mockwebserver3.MockResponse
import mockwebserver3.MockWebServer
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Assert.fail
import org.junit.Test
import java.time.Duration
import java.time.Instant
import java.util.UUID

/** Every request a piece of work sends, against these answers. */
internal fun requests(vararg answers: Pair<Int, String>, work: suspend (APIClient) -> Unit): List<String> = MockWebServer().use { server ->
    server.start()
    for ((code, body) in answers) server.enqueue(MockResponse.Builder().code(code).body(body).build())
    runBlocking { work(APIClient(server.url("/").toString(), "t")) }
    List(server.requestCount) { server.takeRequest() }.map { "${it.method} ${it.target.removePrefix("/api/v1")} ${it.body?.utf8().orEmpty()}".trim() }
}

/** How the parts of a Compose file are called (features/compose/composeText.test.ts, projectName, values). */
class ComposePlanTest {
    private fun service(name: String = "web", database: String? = null, managed: Boolean = database != null) = ComposeService(name, slug = name, image = "nginx:1.27", database = database, managed = managed)
    private fun without(vararg what: Pair<String, String>) = service().copy(notCarried = what.map { ComposeService.Note(it.first, it.second) })
    private fun without(vararg what: String) = without(*what.map { it to "" }.toTypedArray())

    @Test fun namesACard() {
        fun name(name: String, slug: String) = service().copy(name = name, slug = slug).shownName
        assertEquals(listOf("db", "my_app", "db-2", "web2-2", "worker_2"), listOf(name("db", "db"), name("my_app", "my-app"), name("db", "db-2"), name("web2", "web2-2"), name("worker_2", "worker-2")))
        assertEquals("Shop" to "Bucket", service().copy(title = "Shop").shownName to service("minio", "bucket").shownName)
    }

    @Test fun namesWhatRuns() {
        val postgres = service("db", "postgres").copy(version = "17", image = "postgres:17")
        // Switched off, a database is the file's own image again.
        assertEquals(listOf("nginx:1.27", "PostgreSQL 17", "Bucket", "postgres:17"), listOf(service(), postgres, service("b", "bucket"), postgres.copy(managed = false)).map { it.becomes })
    }

    @Test fun saysWhatStaysBehind() {
        val folders = "a host's directories are not given to services"
        for ((s, text) in listOf(
            service() to null,
            without("container_name", "routing labels", "healthcheck") to null,
            service().copy(build = ComposeService.Build("./web"), image = "", notCarried = listOf(ComposeService.Note("build: ./web", ""))) to "Needs its repository",
            without("image nginx:nope", "port 8443") to "Image not found",
            without("container_name", "port 8443") to "Port 8443 stays behind",
            without("file ./config/nginx.conf") to "nginx.conf stays behind",
            without("env_file") to "env_file stays behind",
            without("devices") to "Devices stay behind",
            without("the Docker socket") to "The Docker socket stays behind",
            without("env_file", "port 53/udp", "the Docker socket") to "3 things stay behind",
            without("host directory ./conf.d" to "$folders; /etc/nginx/conf.d gets a volume instead") to "conf.d stays behind",
            without("host directory /sys" to folders) to "sys stays behind",
            without("volume uploads shared with web") to "uploads is not shared",
            without("directory ./initdb.d") to "initdb.d stays behind",
            without("command: mysqld --skip-ssl") to "Its command stays behind",
            without("S3_HOST=minio") to "S3_HOST needs a new value",
            without("/etc/localtime") to null,
            without("host directory ./data" to "$folders; /var/lib/data gets a volume instead") to null,
        )) assertEquals(ComposeService.Line(text ?: "nginx:1.27", text != null), s.line)
    }

    private fun named(content: String, link: String? = null, vararg services: ComposeService) = ComposePlan(services.toList()).projectName(content, link)

    @Test fun namesTheProject() {
        val web = service("web").copy(image = "web")
        assertEquals("my-shop", named("name: my-shop\nservices:\n", null, web))
        assertEquals("My Shop", named("services:\n  web:\n    name: x\nname: \"My Shop\" # ours\n", null, web))
        assertEquals("web", named("name: \${NAME}\nservices:\n", null, web))
        for ((link, name) in mapOf(
            "https://github.com/docker/awesome-compose/blob/master/wordpress-mysql/compose.yaml" to "wordpress-mysql",
            "https://raw.githubusercontent.com/umami-software/umami/master/docker-compose.yml" to "umami",
            "https://github.com/supabase/supabase/blob/master/docker/docker-compose.yml" to "supabase", "https://example.com/compose.yaml" to "web",
        )) assertEquals(link, name, named("services:", link, web))
        val db = service("db", "postgres")
        assertEquals("ghost", named("services:", null, db, service("ghost")))
        assertEquals("db", named("services:", null, db))
        assertEquals("ghost", named("services:", null, db, service("app").copy(image = "docker.io/library/ghost:5")))
        val file = "services:\n  shop:\n    image: acme/shop\n  mail:\n    image: axllent/mailpit\n"
        assertEquals("shop", named(file, null, service("mail"), service("shop")))
        assertEquals("mail", named(file, null, service("mail").copy(public = "domain"), service("shop")))
    }

    private fun secret(name: String) = ComposePlan.Variable(name, secret = true)
    private fun plain(name: String, default: String? = null) = ComposePlan.Variable(name, default == null, default = default)

    @Test fun makesOnlyItsOwnSecrets() {
        for (name in listOf("DB_PASSWORD", "POSTGRES_PASSWORD", "JWT_SECRET", "SECRET_KEY_BASE", "APP_KEY", "MINIO_ROOT_PASSWORD", "ADMIN_TOKEN", "MAILU_SECRET_KEY", "db_pass")) assertTrue(name, ComposeValues.madeHere(secret(name)))
        for (name in listOf("OPENAI_API_KEY", "STRIPE_SECRET_KEY", "SMTP_PASSWORD", "GOOGLE_CLIENT_SECRET", "AWS_SECRET_ACCESS_KEY", "NPM_TOKEN", "BOT_TOKEN", "VAPID_PRIVATE_KEY", "LICENSE_KEY")) assertFalse(name, ComposeValues.madeHere(secret(name)))
        assertFalse(ComposeValues.madeHere(plain("HOSTNAME")) || ComposeValues.madeHere(secret("DB_PASSWORD").copy(required = false, default = "x")))
        val all = listOf(secret("DB_PASSWORD"), secret("OPENAI_API_KEY"), plain("DOMAIN"), plain("TZ", "UTC"))
        assertEquals(listOf("OPENAI_API_KEY", "DOMAIN"), ComposeValues.unanswered(all, emptyMap()).map { it.name })
        assertEquals(listOf("OPENAI_API_KEY"), ComposeValues.unanswered(all, mapOf("DOMAIN" to "example.com", "OPENAI_API_KEY" to "  ")).map { it.name })
        val got = ComposeValues.answers(listOf(secret("DB_PASSWORD"), secret("JWT_SECRET"), plain("TZ", "UTC")), mapOf("JWT_SECRET" to "mine", "TZ" to ""))
        assertEquals(setOf("DB_PASSWORD", "JWT_SECRET"), got.keys)
        assertEquals("mine", got["JWT_SECRET"])
        assertTrue(Regex("[A-Za-z2-9]{32}").matches(got.getValue("DB_PASSWORD")))
    }

    @Test fun takesAnAddressOnlyWhenItStandsAlone() {
        val link = "https://github.com/docker/awesome-compose/blob/master/x/compose.yaml"
        assertEquals(listOf(link, null, null), listOf(" $link\n", "services:\n  web:\n    image: nginx # https://example.com", "").map(ComposeValues::link))
    }
}

/** Each message is one the server really gives for the file beside it (features/compose/problem.test.ts). */
class ComposeProblemTest {
    private fun web(rest: String) = "services:\n  web:\n    image: nginx\n$rest"
    private fun read(file: String, message: String) = ComposeProblem(file).read("this is not a valid Compose file: $message")

    @Test fun saysWhatToMend() {
        for ((file, message, wanted) in listOf(
            Triple(web("    ports: [\"80:80\"]\n   x: 1\n"), "line 5: did not find expected key", 5 to "Line 5 is not indented like the ones above it."),
            Triple(web("      ports: [\"80:80\"]\n"), "line 4: mapping values are not allowed in this context", 4 to "Line 4 is not indented like the ones above it."),
            Triple("services:\n  web:\n\timage: nginx\n", "line 3: found character that cannot start any token", 3 to "Line 3 is indented with a tab: use spaces."),
            Triple("services:\n  web:\n    image nginx\n    ports: [\"80:80\"]\n", "line 4: mapping values are not allowed in this context", 3 to "A “:” is missing on line 3."),
            Triple(web("    ports\n"), "line 5: could not find expected ':'", 4 to "A “:” is missing on line 4."),
            Triple(web("    ports\n      - \"80:80\"\n  api:\n    image: node\n"), "line 6: could not find expected ':'", 4 to "A “:” is missing on line 4."),
            Triple(web("    ports: [\"80:80\"\n    environment:\n      A: b\n"), "line 5: did not find expected ',' or ']'", 4 to "A “]” is missing on line 4."),
            Triple("services: [\n", "line 2: did not find expected node content", 1 to "A “]” is missing on line 1."),
            Triple(web("    environment:\n      - A=1\n      B: 2\n"), "line 6: did not find expected '-' indicator", 6 to "Line 6 is in a list: it starts with “-”."),
            Triple("services:\n  web:\n    image: \"nginx\n    ports: [\"80:80\"]\n", "line 4: did not find expected key", 3 to "A quote is opened on line 3 and not closed."),
            Triple(web("    command: \"abc\n"), "line 5: found unexpected end of stream", 4 to "A quote is opened on line 4 and not closed."),
            Triple(web("    command: echo a: b\n"), "line 4: mapping values are not allowed in this context", 4 to "The value on line 4 has a “:” in it: put it in quotes."),
            Triple(web("    image: redis\n"), "construct errors: line 4: mapping key \"image\" already defined at line 3", 4 to "“image” is here twice: it is already on line 3."),
            Triple("services:\n  web:\n    <<: *common\n    image: nginx\n", "line 3: unknown anchor 'common' referenced", 3 to "“common” is not defined in this file."),
            Triple("services:\n  web:\n    image: @nginx\n", "line 3: found character that cannot start any token", 3 to "A value that starts with “@” goes in quotes."),
            Triple(web("    ports:\n      - \"80:80\"\n     - \"81:81\"\n"), "line 6: did not find expected key", 6 to "Line 6 is not indented like the ones above it."),
            Triple("hello world\n", "construct errors: line 1: cannot construct !!str `hello w...` into map[string]interface {}", 1 to "This is not a Compose file."),
            Triple("apiVersion: v1\n", "it has no services", null to "This file has no services."),
            Triple("services:\n  web: nginx\n", "services.web must be a mapping", 2 to "“web” takes settings below it, not a value."),
            Triple(web("    ports: hello\n"), "validating compose.yaml: services.web.ports must be a array", 4 to "“ports” takes a list."),
            Triple(web("    foo: bar\n"), "validating compose.yaml: services.web.foo false schema", 4 to "Compose does not know “foo”."),
            Triple("services:\n  \"my web\":\n    image: nginx\n", "validating compose.yaml: services additional properties 'my web' not allowed", 2 to "A service cannot be called “my web”."),
            Triple("services:\n  db:\n    image: postgres\n  web:\n    ports: [\"80:80\"]\n", "service \"web\" has neither an image nor a build context specified: invalid compose project", 4 to "“web” needs an image or a build."),
            Triple(web("    depends_on: [db]\n"), "service \"web\" depends on undefined service \"db\": invalid compose project", 4 to "“db” is not a service of this file."),
            Triple(web("    volumes: [\"data:/x\"]\n"), "service \"web\" refers to undefined volume data: invalid compose project", 4 to "“data” is not among the file's volumes."),
            Triple(web("    mem_limit: lots\n"), "decoding failed due to the following error(s):\n\n'services[web].mem_limit' invalid size: 'lots'", 4 to "“mem_limit” cannot be “lots”."),
            Triple(web("    ports: [\"abc:80\"]\n"), "invalid hostPort: abc", 4 to "“abc” is not a port."),
            Triple(web("    ports:\n      - target: x9\n"), "error while interpolating services.web.ports.[].target: failed to cast to expected type: strconv.Atoi: parsing \"x9\": invalid syntax", 5 to "“target” cannot be “x9”."),
            Triple(web("    command: echo \${A\n"), "invalid interpolation format for services.web.command.\nYou may need to escape any $ with another $.\necho \${A (it needs )", 4 to "A “$” that starts no variable is written “$$”."),
            Triple("services:\n  web:\n    extends:\n      file: common.yml\n      service: x\n", "open /common.yml: no such file or directory", 4 to "common.yml is not part of this import: put what it holds in this file."),
        )) assertEquals(message, wanted, read(file, message).let { it.line to it.text })
    }

    @Test fun namesTheVariablesItNeeds() = assertEquals(
        ComposeRemark(4, "Give CPUS and MEM a value first.", listOf("CPUS", "MEM")),
        read(web("    mem_limit: \${MEM}\n    cpus: \${CPUS}\n"), "decoding failed due to the following error(s):\n\n'services[web].mem_limit' invalid size: '' (it needs CPUS, MEM)"),
    )

    @Test fun saysWhatItDoesNotKnowAsItCame() {
        assertEquals(ComposeRemark(text = "Could not fetch the file: 404 Not Found."), ComposeProblem("https://example.com/x.yml").read("could not fetch the file: 404 Not Found"))
        assertEquals(ComposeRemark(2, "Something new."), read("a:\n  b\n", "construct errors: line 2: something new"))
    }

    @Test fun findsASettingInItsOwnService() {
        val file = "services:\n  api:\n    ports: [\"1:1\"]\n  # web\n  web:\n    image: nginx\n\n    ports: no\n"
        assertEquals(8, read(file, "validating compose.yaml: services.web.ports must be a array").line)
        // One that the service does not have is marked at the service.
        assertEquals(2, read(file, "services.api.environment must be a mapping").line)
    }

    @Test fun saysWhatIsLeftOut() {
        fun plan(vararg names: String) = ComposePlan(skipped = names.map { ComposePlan.Skipped(it) })
        fun left(file: String, plan: ComposePlan) = ComposeProblem(file).leftOut(plan)
        val file = "services:\n  web:\n    image: nginx\n  adminer:\n    image: adminer\n    profiles: [debug]\n"
        assertEquals(listOf(ComposeRemark(6, "“adminer” is not imported: it has a profile.")), left(file, plan("adminer")))
        assertEquals(listOf("“a” and “b” are not imported: they have a profile.", "3 services are not imported: they have a profile."), listOf(plan("a", "b"), plan("a", "b", "c")).map { left("services:", it)[0].text })
        assertEquals(listOf(ComposeRemark(1, "The files this one includes are not imported.")), left("include:\n  - common.yml\n$file", plan()))
        assertEquals(emptyList<ComposeRemark>(), left(file, plan()))
    }

    @Test fun saysWhyAnImportFailed() {
        assertEquals(List(4) { "Cannot reach Servera." }, listOf(0, 502, 503, 504).map { ImportFailure.says(APIError(it, null)) })
        assertEquals("This project no longer exists.", ImportFailure.says(APIError(404, "not found")))
        assertEquals("No room", ImportFailure.says(APIError(422, "no room")))
    }
}

/** What an import sends, in which order, and that a second try makes nothing twice. */
class ComposeMakerTest {
    private val project = UUID.randomUUID()
    private val environment = UUID.randomUUID()
    private val workspace = UUID.randomUUID()
    private val new = 200 to """{"project":{"id":"$project"},"environment":{"id":"$environment"}}"""
    private val request = ComposeRequest("x", values = mapOf("A" to "1"), choices = mapOf("db" to ComposeChoice(managed = false)))
    private val plan = ComposePlan(variables = listOf(ComposePlan.Variable("A"), ComposePlan.Variable("DB_PASSWORD", secret = true)))
    private val body = Regex("""POST /projects/$project/compose \{"content":"x","values":\{"A":"1","DB_PASSWORD":"[A-Za-z2-9]{32}"\},"choices":\{"db":\{"managed":false\}\}\}""")

    @Test fun makesTheProjectAndThenWhatIsInIt() {
        val sent = requests(new, 200 to "[{}]") { assertEquals(ComposeMaker.Made(project, environment), ComposeMaker(it, null).make(request, plan, mapOf("A" to "1", "B" to ""), "shop", workspace)) }
        assertEquals("""POST /projects {"name":"shop","workspaceId":"$workspace"}""", sent[0])
        assertTrue(sent[1], body.matches(sent[1]))
        assertEquals(2, sent.size)
    }

    @Test fun joinsAProject() {
        val sent = requests(200 to "[]") { ComposeMaker(it, project).make(request.copy(projectId = project), plan, mapOf("A" to "1"), "ignored", workspace) }
        assertTrue(body.matches(sent.single()))
    }

    @Test fun aSecondTryGoesIntoTheSameProject() {
        val refused = 422 to """{"error":"no"}"""
        val sent = requests(new, refused, 200 to "{}", refused, 404 to "{}", new, 200 to "[]") { client ->
            val maker = ComposeMaker(client, null)
            suspend fun again(name: String) = try { maker.make(request, plan, mapOf("A" to "1"), name, null) } catch (_: APIError) { null }
            again("shop"); again("store"); again("store"); again("store")
        }.map { it.substringBefore(" {\"content").replace("$project", "p") }
        // Named anew only when another name was typed, and made anew only once it was gone.
        assertEquals(listOf("""POST /projects {"name":"shop"}""", "POST /projects/p/compose", """PATCH /projects/p {"name":"store"}""", "POST /projects/p/compose", "POST /projects/p/compose",
            """POST /projects {"name":"store"}""", "POST /projects/p/compose"), sent)
    }
}

/** What of a Railway project comes over (features/railway/whatComes.test.ts), and what the import sends. */
class RailwayPlanTest {
    private fun svc(id: String, name: String, kind: String = "app", uses: List<String> = emptyList(), warnings: List<String> = emptyList(), volume: String? = null, copy: Boolean = false) =
        RailwayPlan.Service(id, name, kind, uses = uses, warnings = warnings, volumeMount = volume, dataCopy = copy)
    private fun dom(hostname: String, service: String, environment: String, taken: Boolean = false) = RailwayPlan.Domain(environment, hostname, service, "elsewhere", "Railway", taken)
    private val regions = listOf("Runs in one place, not in several regions")
    private val plan = RailwayPlan("shop", listOf(
        RailwayPlan.Env("prod", "production", listOf(svc("web", "web", uses = listOf("api"), warnings = regions), svc("api", "Api", uses = listOf("db"), volume = "/data"), svc("db", "Postgres", "database", volume = "/data", copy = true))),
        RailwayPlan.Env("dev", "development", listOf(svc("web", "web", uses = listOf("db"), warnings = regions), svc("mail", "mail"))),
    ), listOf(dom("shop.example.com", "web", "production"), dom("api.example.com", "Api", "production"), dom("dev.example.com", "web", "development", true)))
    private fun left(environments: Set<String> = emptySet(), services: Set<String> = emptySet(), domains: Set<String> = emptySet()) = RailwayComing(plan, RailwayChoice(environments, services, domains))
    private fun list(w: RailwayComing) = (w.services + w.databases).map { it.plan.name + (if (it.comes) "" else " stays") + if (it.only.isEmpty()) "" else " (${it.only.joinToString()})" }

    @Test fun hasEachServiceOnce() {
        assertEquals(listOf("Api (production)", "mail (development)", "web", "Postgres (production)"), list(left()))
        assertEquals(listOf("Api", "web", "Postgres"), list(left(setOf("dev"))))
        assertEquals(listOf("dev.example.com"), left(setOf("prod")).domains.map { it.plan.hostname })
        assertEquals(listOf(listOf("The files in /data stay on Railway"), emptyList(), regions), left().services.map { it.remarks })
        assertEquals(emptyList<String>(), left().databases[0].remarks)
    }

    @Test fun saysWhoUsesWhatStays() {
        val one = left(services = setOf("db")).databases[0]
        assertEquals(false to listOf("web", "Api"), one.comes to one.usedBy)
        assertEquals(listOf("web"), left(services = setOf("db", "api")).databases[0].usedBy)
    }

    @Test fun keepsADomainWithItsService() = assertEquals(
        listOf("api.example.com stays", "dev.example.com stays for good", "shop.example.com stays for good"),
        left(services = setOf("web"), domains = setOf("api.example.com")).domains.map { "${it.plan.hostname} ${if (it.comes) "comes" else "stays"}${if (it.fixed) " for good" else ""}" },
    )

    @Test fun leavesOutTheEnvironmentsOfPullRequests() {
        fun project(vararg names: String) = RailwayProject("p", "shop", 1, names.map { RailwayProject.Environment(it, it) })
        assertEquals(setOf("shop-pr-42", "pr-7"), RailwayChoice.of(project("production", "shop-pr-42", "pr-7", "sprint")).environments)
        assertEquals(emptySet<String>(), RailwayChoice.of(project("shop-pr-42")).environments)
        assertEquals(listOf(setOf("a", "b"), setOf("b")), listOf(setOf("a").toggled("b"), setOf("a", "b").toggled("a")))
    }

    @Test fun writesNamesAsASentenceDoes() {
        assertEquals(listOf("", "a", "a and b", "a, b and c", "a, b and 3 more"), listOf("", "a", "ab", "abc", "abcde").map { ImportWords.names(it.map(Char::toString)) })
        assertEquals(listOf("Api", "web", "web-2", "web-10"), listOf("web-10", "web", "Api", "web-2").sortedWith(ImportWords::compare))
    }

    @Test fun sendsWhatWasChosen() {
        val project = UUID.randomUUID(); val environment = UUID.randomUUID(); val workspace = UUID.randomUUID()
        val made = """{"project":{"id":"$project"},"environment":{"id":"$environment"},"plan":{"projectName":"shop","environments":[{"railwayId":"prod","name":"production","services":[
            {"railwayId":"web","name":"web","kind":"app","warnings":["${regions[0]}","No room"]}]}]}}"""
        val sent = requests(200 to "[]", 200 to """{"projectName":"a"}""", 200 to made, 200 to made) { client ->
            val calls = RailwayCalls(client, " secret ")
            calls.projects()
            calls.plan("p")
            val choice = RailwayChoice(setOf("dev"), setOf("mail", "db"), setOf("shop.example.com"))
            assertEquals(RailwayCalls.Made(project, environment, listOf("web: No room")), calls.import("p", plan, choice, deploy = true, copiesData = true, workspace))
            calls.import("p", plan, RailwayChoice(), deploy = true, copiesData = true, null)
        }
        assertEquals(listOf(
            """POST /import/railway/projects {"token":"secret"}""",
            """POST /import/railway/plan {"token":"secret","projectId":"p"}""",
            """POST /import/railway {"token":"secret","projectId":"p","environmentIds":["prod"],"withoutServices":["db"],"withoutDomains":["shop.example.com"],"deploy":true,"copyData":false,"workspaceId":"$workspace"}""",
            """POST /import/railway {"token":"secret","projectId":"p","environmentIds":["prod","dev"],"withoutServices":[],"withoutDomains":["dev.example.com"],"deploy":true,"copyData":true}""",
        ), sent)
    }
}

/** The steps of a move and the plan of a switch (features/project/migration.test.ts). */
class MoveTest {
    private val ids = HashMap<String, UUID>()
    private fun id(name: String) = ids.getOrPut(name) { UUID.randomUUID() }
    private fun service(name: String, now: String = "online", doing: String? = null, domains: List<Pair<String, String>> = emptyList()) = CanvasService(
        Service(id(name), name, kind = "app"), state = ServiceState(now, doing), domains = domains.map { (host, state) -> DomainSummary(id(host), host, "custom", DomainSummary.DNS(state)) },
    )
    private fun copy(name: String, state: String = "done", counts: List<MoveEnvironment.Count> = emptyList(), end: String = "2026-12-22T10:02:00Z") =
        MoveEnvironment.Copy(id(name), state, Instant.parse("2026-12-22T10:00:00Z"), Instant.parse(end).takeIf { state != "running" }, counts = counts)

    @Test fun `what the panel asks and sends`() {
        val (project, environment, domain) = listOf(id("project"), id("env"), id("host"))
        val moved = 200 to """{"environments":[]}"""
        val plan = SwitchPlan(domains = listOf(
            SwitchPlan.Domain(domain, "shop.com", "cloudflare", plan = SwitchPlan.Changes(hash = "h1")), SwitchPlan.Domain(id("other"), "b.com", "manual"),
        ))
        val sent = requests(404 to """{"error":{"code":"not_found","message":"x"}}""", moved, moved, moved, moved, moved, moved, moved) { client ->
            val calls = MoveCalls(client, project, mapOf("env" to "$environment"))
            assertEquals(null, calls.read())
            calls.copy(id("db"), "t1"); calls.copy(null, null); calls.moveBack("t1"); calls.finish(); calls.plan()
            calls.begin(plan, pause = true, token = "t1"); calls.begin(SwitchPlan(), pause = false, token = null)
        }
        val at = "/projects/$project/migration"
        assertEquals(listOf(
            "GET $at", """POST $at/copy?env=$environment {"serviceId":"${id("db")}","token":"t1"}""", "POST $at/copy?env=$environment {}",
            """POST $at/move-back?env=$environment {"token":"t1"}""", "POST $at/finish?env=$environment {}", "GET $at/cutover?env=$environment",
            """POST $at/cutover?env=$environment {"pause":true,"hashes":{"$domain":"h1"},"token":"t1"}""", """POST $at/cutover?env=$environment {"pause":false,"hashes":{}}""",
        ), sent)
    }

    private val both = listOf(MoveEnvironment.Service(id("web"), "web"), MoveEnvironment.Service(id("db"), "db", "postgres"))
    private fun env(vararg copies: MoveEnvironment.Copy, cutover: MoveEnvironment.Cutover? = null) = MoveEnvironment(id("env"), both, copies.toList(), cutover)
    private fun cutover(state: String, finished: String? = null, domains: List<MoveEnvironment.Cutover.Domain> = emptyList(), steps: List<MoveEnvironment.Cutover.Step> = emptyList(), stopped: List<String> = emptyList()) =
        MoveEnvironment.Cutover(state, finishedAt = finished?.let(Instant::parse), steps = steps, domains = domains, stopped = stopped)

    private val shop = "shop.example.test"
    private val railway = listOf(shop to "elsewhere")
    private val here = listOf(shop to "live")
    private val web = service("web", domains = railway)
    private val db = service("db")
    /** An installation from before the second place does not name it, and one this app was not told about has no steps here. */
    @Test fun knowsWhereItComesFrom() {
        fun read(more: String) = Json.api.decodeFromString<Migration>("""{"environments":[],"hasToken":true,$more}""")
        fun said(m: Migration) = listOf(m.from?.title, m.name, m.address)
        assertEquals(listOf("Railway", "shop", "https://railway.com/project/p%2F1/settings"), said(read(""""railwayProjectId":"p/1","railwayProjectName":"shop" """)))
        assertEquals(listOf("Railway", "shop", "https://railway.com/project/p/settings"), said(read(""""source":"railway","sourceProjectId":"p","sourceProjectName":"shop" """)))
        assertEquals(listOf("Dokploy", "blog", "https://dokploy.example.com"), said(read(""""source":"dokploy","sourceUrl":"https://dokploy.example.com","sourceProjectName":"blog" """)))
        assertEquals(null, read(""""source":"dokploy","sourceUrl":"javascript:x" """).address)
        assertEquals(null, read(""""source":"coolify" """).from)
    }

    private fun at(e: MoveEnvironment, vararg services: CanvasService) = Move.read(e, services.toList())?.let { "${it.current.id.name.lowercase()} ${it.done}/${it.steps.size}${it.tone?.let { t -> " ${t.name.lowercase()}" }.orEmpty()}" }

    @Test fun standsAtTheFirstStepThatIsNotDone() {
        assertEquals(null, at(env()))
        assertEquals(null, at(env(), service("made-here")))
        assertEquals("data 1/5", at(env(), web, db))
        assertEquals("data 1/5 warning", at(env(copy("db", "running")), web, db))
        assertEquals("data 1/5 danger", at(env(copy("db", "failed")), web, db))
        assertEquals("services 2/5 warning", at(env(copy("db")), service("web", "none", "building"), db))
        assertEquals("services 2/5 danger", at(env(copy("db")), service("web", "down"), db))
        assertEquals("services 2/5", at(env(copy("db")), service("web", "none"), db))
        assertEquals("switch 3/5", at(env(copy("db")), web, db))
        assertEquals("switch 3/5", at(env(copy("db")), service("web", "stopped", domains = railway), db))
        assertEquals("switch 3/5", at(env(copy("db")), service("web", "online", "building", railway), db))
    }

    @Test fun staysAtTheSwitchWhileItActs() {
        val broken = arrayOf(service("web", "down", domains = railway), db)
        fun e(state: String) = env(copy("db", "running"), cutover = cutover(state))
        assertEquals(listOf("switch 3/5 warning", "switch 3/5 danger", "switch 3/5 warning", "data 1/5 warning"), listOf("running", "failed", "moving-back", "moved-back").map { at(e(it), *broken) })
        assertEquals("Move back to Railway", Move.read(e("moving-back"), broken.toList())?.current?.title)
    }

    @Test fun isDoneOnceEveryDomainIsHere() {
        assertEquals("finish 4/5", at(env(copy("db"), cutover = cutover("switched")), service("web", "down", domains = here), db))
        assertEquals("finish 4/5", at(env(copy("db")), service("web", domains = here), db))
        val byHand = env(copy("db"), cutover = cutover("switched", domains = listOf(MoveEnvironment.Cutover.Domain(id(shop), shop, "manual", false))))
        assertEquals("switch 3/5", at(byHand, web, db))
        assertEquals(listOf(shop), Move.read(byHand, listOf(web, db))?.leftByHand?.map { it.domain.hostname })
        assertEquals("finish 4/5", at(byHand, service("web", domains = listOf(shop to "ready")), db))
        val back = env(copy("db"), cutover = cutover("moved-back", "2026-12-22T11:10:00Z"))
        fun then(time: String) = Move.read(back, listOf(service("web", domains = here), db), now = Instant.parse(time))?.current?.id
        assertEquals(Move.Kind.Switch to Move.Kind.Finish, then("2026-12-22T11:10:03Z") to then("2026-12-22T11:20:00Z"))
    }

    @Test fun hasOnlyTheStepsThereIsSomethingFor() {
        val plain = env().copy(services = both.take(1))
        assertEquals(listOf(Move.Kind.Bring, Move.Kind.Services, Move.Kind.Finish), Move.read(plain, listOf(service("web")))?.steps?.map { it.id })
        assertEquals(4, Move.read(plain, listOf(web))?.steps?.size)
        assertEquals("Copy the data a last time", Move.read(env(copy("db")), listOf(service("web"), db))?.current?.title)
    }

    @Test fun saysWhatCountingFound() {
        fun said(vararg counts: Triple<String, Long, Long>, state: String? = null) =
            Move.read(env(copy("db", counts = counts.map { MoveEnvironment.Count(it.first, it.second, it.third) }), cutover = state?.let { cutover(it) }), listOf(web, db))?.steps?.first { it.id == Move.Kind.Data }?.result
        val at = Instant.parse("2026-12-22T10:02:00Z")
        assertEquals(Move.Result("Same as on Railway", detail = listOf("db: 1,201 rows in 2 tables")), said(Triple("public.orders", 1200, 1200), Triple("carts", 1, 1)))
        // Railway goes on writing, so a difference means nothing until its apps were switched.
        assertEquals(Move.Result(at = at, detail = listOf("db: 3 rows in 1 table")), said(Triple("public.orders", 5, 3)))
        assertEquals(Move.Result("orders differs", warns = true, detail = listOf("orders: 5 on Railway, 3 here")), said(Triple("public.orders", 5, 3), state = "switched"))
        assertEquals("a and 2 more differ", said(Triple("a", 1, 2), Triple("b", 1, 2), Triple("c", 1, 2), state = "switched")?.text)
        assertEquals(Move.Result(at = at, detail = listOf("db: 3 rows in 1 table")), said(Triple("public.orders", -1, 3)))
        assertEquals(Move.Result(at = at), said())
    }

    @Test fun knowsWhatNeedsALookAndTheWayBack() {
        val domain = MoveEnvironment.Cutover.Domain(id(shop), shop, "cloudflare", true, true)
        val failed = listOf(MoveEnvironment.Cutover.Step("proxy", state = "failed"))
        fun without(steps: List<MoveEnvironment.Cutover.Step>, state: String) = Move.read(env(cutover = cutover("switched", domains = listOf(domain), steps = steps)), listOf(service("web", domains = listOf(shop to state))))!!.withoutProxy.size
        assertEquals(listOf(1, 0, 0), listOf(without(failed, "live"), without(emptyList(), "live"), without(failed, "proxied")))
        val move = Move.read(env(), listOf(service("web", "none"), service("db", "none", "deploying")))!!
        assertEquals(listOf(2, 0, listOf("web")), listOf(move.all, move.well, move.problems.map { it.service.name }))
        assertEquals(listOf(true, true, false, false), listOf(
            cutover("switched", domains = listOf(domain)), cutover("failed", stopped = listOf("x")), cutover("failed", domains = listOf(domain.copy(switched = false))), cutover("running", stopped = listOf("x")),
        ).map { it.canMoveBack })
    }

    private fun domain(name: String, mode: String, proxy: Boolean = false) = SwitchPlan.Domain(id(name), name, mode, proxy, plan = if (mode == "cloudflare") SwitchPlan.Changes(hash = "#$name") else null)
    private val plan = SwitchPlan(listOf("web"), listOf("db"), listOf(domain("a", "cloudflare")), hasToken = true)
    private fun note(p: SwitchPlan, pause: Boolean = true, took: Duration? = null) = p.steps(pause, took)[0].note

    @Test fun listsWhatASwitchDoes() {
        val many = plan.copy(domains = listOf(domain("a", "cloudflare", true), domain("b", "cloudflare"), domain("c", "manual"), domain("d", "here")))
        assertEquals(listOf(
            SwitchPlan.Kind.Pause to "No downtime, but what is written there meanwhile is left behind", SwitchPlan.Kind.Copy to "db, with a backup of what is here first",
            SwitchPlan.Kind.Dns to "a,b", SwitchPlan.Kind.Certificate to "", SwitchPlan.Kind.Proxy to "a", SwitchPlan.Kind.Hand to "c",
        ), many.steps(false, null).map { it.id to (it.note ?: it.domains.joinToString(",") { d -> d.hostname }) })
        assertEquals("Down for about 12 minutes, so that nothing written there is lost", note(plan, took = Duration.ofMinutes(11)))
        assertEquals("Down for about 2 minutes, so that nothing written there is lost", note(plan))
        assertEquals("Down for about a minute" to "No downtime", plan.copy(databases = emptyList()).let { note(it) to note(it, false) })
        assertEquals("Down until you have changed the records below", note(plan.copy(domains = listOf(domain("c", "manual"))), took = Duration.ofSeconds(1)))
        assertEquals("Change these records yourself", plan.copy(apps = emptyList(), databases = emptyList(), domains = listOf(domain("c", "manual"))).steps(true, null).single().title)
    }

    @Test fun pausesOnlyWhereThatSavesData() {
        assertEquals(listOf(true, false, false), listOf(plan, plan.copy(databases = emptyList()), plan.copy(domains = listOf(domain("c", "manual")))).map { it.pausesAtFirst() })
        assertEquals(mapOf("${id("a")}" to "#a"), plan.copy(domains = plan.domains + domain("c", "manual")).reviewed)
        assertEquals(Duration.ofMinutes(2), env(copy("db"), copy("x", "failed", end = "2026-12-22T12:00:00Z")).lastCopyTook(MoveSource.Railway))
        assertEquals(listOf("about a minute", "about 2 minutes", "about 89 minutes", "about 3 hours"), listOf(1L, 90, 89 * 60, 170 * 60).map { SwitchPlan.about(Duration.ofSeconds(it)) })
    }
}
