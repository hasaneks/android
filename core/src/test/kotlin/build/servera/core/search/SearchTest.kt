package build.servera.core.search

import build.servera.core.CanvasService
import build.servera.core.EnvironmentInfo
import build.servera.core.FullPage
import build.servera.core.HomePlace
import build.servera.core.Installation
import build.servera.core.Json
import build.servera.core.Look
import build.servera.core.Me
import build.servera.core.Place
import build.servera.core.ProjectPane
import build.servera.core.ProjectPlace
import build.servera.core.ProjectSummary
import build.servera.core.ServicePlace
import build.servera.core.SettingsPane
import build.servera.core.search.SearchLine.Lead
import build.servera.core.service.ServiceAction
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.time.Instant
import java.util.UUID

private data class Item(
    override val name: String, override val words: String = "", override val place: String? = null, override val within: String = "", override val of: List<String> = emptyList(), override val kind: String? = null,
    override val part: Boolean = false, override val far: Boolean = false, override val near: Double = 0.0,
) : Findable

/** The order (web/src/features/search/rank.test.ts). */
class SearchRankTest {
    private fun names(query: String, vararg items: Item) = SearchRank.rank(query, items.toList()).map { it.name }
    private fun names(query: String, vararg items: String) = SearchRank.rank(query, items.map { Item(it) }).map { it.name }
    private fun logs(vararg of: String, near: Double = 0.0) = Item("Logs", place = of[0], within = of.getOrNull(1).orEmpty(), of = of.toList(), part = true, near = near)

    @Test fun putsTheExactNameFirst() {
        assertEquals(listOf("api", "api-gateway", "storefront-api", "rapid"), names("api", "rapid", "storefront-api", "api-gateway", "api"))
        assertEquals(listOf("api", "api-gateway"), names("api", Item("api", place = "far"), Item("api-gateway", near = 99.0)))
        assertEquals(listOf("here", "far"), SearchRank.rank("api", listOf(Item("api", place = "far"), Item("api", place = "here", near = 60.0))).map { it.place })
        assertEquals(listOf("postgres", "postgres-replica"), names("post", "postgres-replica", "postgres"))
        assertEquals(listOf("1", "2"), SearchRank.rank("x", listOf(Item("x", place = "1"), Item("x", place = "2"))).map { it.place })
    }

    @Test fun findsByWhatElseItIsCalled() {
        val twoStep = Item("Two-step sign-in", "2fa mfa totp authenticator")
        assertEquals(listOf("2fa-service", "Two-step sign-in"), names("2fa", twoStep, Item("2fa-service")))
        assertEquals(listOf("Two-step sign-in"), names("authen", twoStep))
        assertEquals(listOf("mail-mfa", "Two-step sign-in", "commfa"), names("mfa", twoStep, Item("mail-mfa"), Item("commfa")))
        fun volume(name: String) = Item(name, kind = "volume")
        assertEquals(listOf("pgdata", "uploads", "volume-mounter"), names("volume", volume("uploads"), Item("volume-mounter"), volume("pgdata"), Item("web")))
        assertEquals(listOf("uploads"), names("volume up", volume("uploads"), volume("pgdata")))
        assertEquals(listOf("Deployments", "Redeploy", "Pre-deploy command"), names("deploy", Item("Pre-deploy command"), Item("Redeploy", "deploy restart"), Item("Deployments")))
    }

    @Test fun findsInAPlace() {
        val api = Item("api", place = "Storefront")
        assertEquals(listOf("storefront-api", "api"), names("storefront api", api, Item("api", place = "Blog"), Item("storefront-api")))
        assertEquals(listOf("api") to emptyList<String>(), names("api store", api) to names("api blog", api))
        val logs = Item("Logs", place = "api", within = "Storefront", part = true)
        assertEquals(listOf("api"), names("api", logs, Item("api")))
        assertEquals(emptyList<String>(), names("storefront", logs))
        assertEquals(listOf("Logs"), names("api logs", logs, Item("Logs", place = "web", within = "Storefront", part = true)))
        assertEquals(listOf("Logs"), names("storefront logs", logs))
        val memory = Item("Memory", place = "api", part = true, far = true)
        assertEquals(listOf("memory-game", "shared-memory", "Memory"), names("memory", memory, Item("memory-game"), Item("shared-memory")))
        assertEquals(listOf("Memory"), names("memory", memory))
        assertEquals(listOf("api", "docs"), SearchRank.rank("api logs", listOf(logs("api-gateway", "shop", near = 80.0), logs("api", "docs")))[0].of)
        assertEquals(listOf("shop"), SearchRank.rank("shop logs", listOf(logs("api", "shop"), logs("shop")))[0].of)
        assertEquals(listOf("api", "Open api-shop.example.com"), names("shop api", Item("Open api-shop.example.com", place = "api", of = listOf("api", "shop"), part = true, near = 80.0), Item("api", place = "shop", of = listOf("shop"), near = 78.0)))
    }

    @Test fun foldsWhatIsTyped() {
        assertEquals("storefront api v2" to "islem igusoc", SearchRank.fold("Storefront_API  v2") to SearchRank.fold("İşlem-ığüşöç"))
        assertEquals(listOf("storefront-api"), names("STOREFRONT API", "storefront-api"))
        assertEquals(listOf("storefront-api"), names("storefrontapi", "storefront-api"))
        assertEquals(listOf("ödeme"), names("odeme", "ödeme"))
        assertEquals(listOf("Two-step sign-in"), names("two step", "Two-step sign-in"))
        assertEquals(emptyList<String>(), names("", "api") + names(" - ", "api"))
        assertEquals(0.0, SearchRank.fit("", Item("api")), 0.0)
    }

    @Test fun guessesOnlyWhenNothingFits() {
        assertEquals(listOf("postgres"), names("pg", "postgres", "web"))
        assertEquals(listOf("storefront-api"), names("sa", "storefront-api", "web"))
        assertEquals(listOf("worker"), names("wrk", "worker", "network"))
        assertEquals(emptyList<String>(), names("cron", "cluster-registry-monitoring-agent"))
        assertEquals(listOf("api", "app", "apex"), names("ap", "api", "app", "apex", "alpha"))
        assertEquals(listOf("postgres"), names("postgers", "postgres", "web"))
        assertEquals(listOf("Limits"), names("memroy", Item("Limits", "memory cpu")))
        assertEquals(listOf("staging"), names("stagging", "staging"))
        assertEquals(emptyList<String>(), names("wbe", "web"))
        assertEquals(listOf(true, true, true, false), listOf("abdc", "abxd", "abd", "dcba").map { SearchRank.oneSlip("abcd", it) })
    }
}

/** What Search finds in a small installation (find.test.ts). */
class SearchIndexTest {
    private fun id(name: String): UUID = UUID.nameUUIDFromBytes(name.toByteArray())
    private val prod = id("e1")
    private val staging = id("e2")

    private class Sv(val name: String, val kind: String = "app", val template: String = "", val source: String = "repo", val repo: String? = null, val volume: String? = null, val state: String = "online")
    private fun project(name: String, vararg services: Sv, environments: List<Pair<UUID, String>> = listOf(prod to "production"), workspace: String = "w1"): ProjectSummary = Json.api.decodeFromString(
        """{"id":"${id("p-$name")}","workspaceId":"${id(workspace)}","name":"$name","favorite":false,"updatedAt":"2026-01-01T00:00:00Z","services":${services.size},"running":1,"failing":0,"deploying":0,
        "environments":[${environments.joinToString { """{"id":"${it.first}","name":"${it.second}","services":1,"running":1,"failing":0,"deploying":0}""" }}],
        "preview":[${services.joinToString { s ->
            val repo = s.repo?.let { ""","repo":"$it"""" }.orEmpty()
            val volume = s.volume?.let { ""","volumes":[{"id":"${id("v-$it")}","name":"$it","environmentId":"$prod"}]""" }.orEmpty()
            """{"id":"${id("$name/${s.name}")}","name":"${s.name}","kind":"${s.kind}","template":"${s.template}","icon":"","sourceType":"${s.source}","state":{"is":"${s.state}"}$repo$volume}"""
        }}]}""",
    )
    private fun service(name: String, project: String = "storefront", kind: String = "app", template: String = "", source: String = """{"type":"repo"}""", more: String = """"domains":[],"volumes":[]"""): CanvasService = Json.api.decodeFromString(
        """{"service":{"id":"${id("$project/$name")}","name":"$name","kind":"$kind","template":"$template"},"config":{"source":$source},"state":{"is":"online"},
        "deployment":{"id":"${id("d-$name")}","status":"active","createdAt":"2026-01-01T00:00:00Z"},$more}""",
    )
    private fun environment(id: UUID, name: String) = EnvironmentInfo(id, name, name, Instant.EPOCH)

    private val shop = project(
        "storefront", Sv("api", repo = "https://github.com/acme/backend"), Sv("web"), Sv("worker"), Sv("postgres", "database", "postgres", "image", volume = "pgdata"),
        environments = listOf(prod to "production", staging to "staging"),
    )
    private val analytics = project("analytics", Sv("api"), Sv("ingest", source = "code"), Sv("redis", "database", "redis", "image"))
    private val store = id("p-storefront")
    private val api = id("storefront/api")

    private val home = SearchWorld(
        Installation(id("i"), "https://example.com", id("d"), "Ada", "ada@example.com", "2.0"), admin = true, role = "owner", projects = listOf(shop, analytics), servers = listOf(SearchWorld.Named(id("n1"), "fsn1-a")),
        workspaces = listOf(Me.Workspace(id("w1"), "Acme", role = "owner")), workspace = id("w1"), appearance = "dark", panes = SettingsPane.entries,
    )
    private val map = home.copy(at = Place(project = store), environments = listOf(environment(prod, "production"), environment(staging, "staging")), services = listOf("api", "web", "worker", "postgres").map { service(it) })
    private fun can(vararg what: Pair<ServiceAction, String>) = what.map { SearchWorld.Doing(it.first, it.second) }
    private val inApi = map.copy(at = map.at.copy(service = api), doings = {
        if (it.service != api) emptyList() else can(ServiceAction.Redeploy to "Redeploy", ServiceAction.Terminal to "Terminal", ServiceAction.Stop to "Stop…", ServiceAction.Delete to "Delete Service…")
    })
    private fun SearchWorld.at(change: Place.() -> Place) = copy(at = at.change())

    private fun says(l: SearchLine) = l.place?.let { "${l.name} · $it" } ?: l.name
    private fun find(query: String, w: SearchWorld) = SearchIndex(w).find(query)
    private fun top(query: String, w: SearchWorld, n: Int = 1) = find(query, w).lines.take(n).map(::says)
    private fun all(query: String, w: SearchWorld) = find(query, w).lines.map { it.name }
    private fun first(query: String, w: SearchWorld) = find(query, w).lines.first()
    private fun finds(w: SearchWorld, vararg cases: Pair<String, String>) = cases.forEach { (query, line) -> assertEquals(query, listOf(line), top(query, w)) }
    private fun visit(place: Place) = SearchVisit.of(place, prod)!!

    @Test fun findsThings() {
        finds(home, "storefront" to "storefront", "ingest" to "ingest · analytics", "pgdata" to "pgdata · postgres · storefront", "fsn" to "fsn1-a · Servers", "sql" to "postgres · storefront", "function" to "ingest · analytics",
            "volume" to "pgdata · postgres · storefront", "backend" to "api · storefront")
        assertEquals(Place(project = id("p-analytics"), service = id("analytics/ingest")), first("ingest", home).target)
        assertEquals(Place(home = HomePlace.Servers, server = id("n1")), first("fsn", home).target)
        assertEquals(listOf("postgres · storefront", "redis · analytics", "New Project"), top("database", home, 3))
        assertEquals(listOf("staging · Environments"), top("environment", map))
        assertEquals(listOf("fsn1-a · Servers", "Servers"), top("server", home, 2))
        assertEquals(listOf("worker · storefront", "Workspace · People"), top("work", home, 2))
        val visited = listOf(visit(Place(project = id("p-analytics"), service = id("analytics/api"))))
        assertEquals(listOf("api · analytics", "api · storefront"), top("api", home.copy(visits = visited), 2))
        assertEquals(listOf("api", "api · analytics"), top("api", map.copy(visits = visited), 2))
        assertEquals(listOf("api · analytics"), top("analytics api", map))
        val second = home.copy(projects = home.projects + project("site", workspace = "w2"), workspaces = home.workspaces + Me.Workspace(id("w2"), "Northwind", role = "owner"))
        finds(second, "site" to "site · Northwind", "storefront" to "storefront", "acme storefront" to "storefront")
    }

    @Test fun findsSettings() {
        fun at(query: String) = first(query, home).let { "${says(it)} > ${it.target?.pane?.raw ?: it.target?.home?.raw}" }
        for ((query, line) in listOf(
            "2fa" to "Two-step sign-in · You > you", "password" to "Password · You > you", "smtp" to "Email server · Notifications > notifications", "gitlab" to "Git servers · Sources > sources",
            "audit" to "Activity Log · Settings > activity", "settings" to "Settings > settings", "servers" to "Servers > servers",
        )) assertEquals(query, line, at(query))
        // An extension that adds build servers does so for the open project alone.
        assertFalse("Build on a build server" in all("build server", inApi))
        finds(inApi.copy(addsBuildServers = true), "build server" to "Build on a build server · api")
        assertFalse("Build on a build server" in all("build server", home.copy(addsBuildServers = true)))
        finds(inApi, "memory" to "Memory limit · api", "dockerfile" to "Dockerfile path · api", "web logs" to "Logs · web")
        assertEquals(Place(project = store, service = api, servicePlace = ServicePlace.Settings, section = "scale").asking(Look(requests = "deploy.resources.memoryMB")), first("memory", inApi).target)
        assertEquals(listOf("Domains · api", "Domains · Settings"), top("domain", inApi, 2))
        assertEquals(listOf("Settings · api", "Settings · storefront"), top("settings", inApi, 2))
        assertEquals(listOf("Logs · api", "Logs · storefront"), top("logs", inApi, 2))
        finds(map, "settings" to "Settings · storefront", "webhook" to "Webhooks · storefront", "analytics health" to "Health · analytics")
        assertEquals(listOf("Password · postgres · storefront"), top("postgres password", home))
        assertEquals(emptyList<String>(), find("worker", map).lines.filter { it.place == "worker" }.map(::says))
        assertEquals(listOf("api", "web", "worker").map { "Memory limit · $it · storefront" }, top("memory", home, 3))
        assertEquals(listOf("Password · You", "Passwords · Sign-In"), top("password", home, 2))
        val lines = find("s", home.copy(projects = listOf(shop, project("search-tools", Sv("search"))))).lines
        assertTrue(lines.indexOfFirst { it.name == "search" } < lines.indexOfFirst { it.part && it.place?.contains("·") == true }.let { if (it < 0) Int.MAX_VALUE else it })
    }

    @Test fun looksInTheNearestServiceThatHasIt() {
        finds(inApi, "retention" to "Keep for · postgres", "postgis" to "Extensions · postgres", "bun" to "Runtime · ingest · analytics", "connection string" to "Overview · postgres")
        assertEquals(ServicePlace.Backups, first("restore drill", inApi).target?.servicePlace)
        finds(home.copy(projects = listOf(shop, project("media", Sv("uploads", "bucket", "bucket", "")))), "endpoint" to "Overview · uploads · media")
        finds(home.copy(projects = listOf(project("site", Sv("web", source = "image")), shop)), "dockerfile" to "Dockerfile path · api · storefront")
        // Of the thing typed in full, however lately another was open.
        val more = home.copy(projects = listOf(project("shop", Sv("api-gateway"), Sv("api")), project("docs", Sv("site"))), visits = listOf(visit(Place(project = id("p-shop"), service = id("shop/api-gateway")))))
        finds(more, "api logs" to "Logs · api · shop", "api gateway logs" to "Logs · api-gateway · shop", "delete docs" to "Delete Project… · docs", "docs name" to "Project name · docs")
        assertEquals(listOf("Health · docs", "Memory limit · site · docs"), top("docs memory", more.copy(projects = more.projects + analytics + shop), 2))
    }

    @Test fun understandsHowOneWouldAsk() {
        finds(inApi, "logs of the api" to "Logs · api", "project settings" to "Settings · storefront", "scale" to "Replicas · api")
        finds(home, "open settings" to "Settings", "change password" to "Password · You", "new service" to "New Project")
        finds(map, "new service" to "Add… · storefront", "restore" to "Backups · postgres")
        finds(home.copy(projects = listOf(project("the-shop"), project("shop"))), "the shop" to "the-shop")
        finds(home.copy(projects = listOf(project("go"))), "go" to "go")
        assertEquals(listOf("Variables · api", "Environments · storefront"), top("env", inApi, 2))
    }

    @Test fun offersWhatMeansSomethingForIt() {
        val elsewhere = home.copy(projects = listOf(project("jobs", Sv("nightly", state = "scheduled"), Sv("resize", source = "code"), Sv("uploads", "bucket", "bucket"))))
        assertEquals(emptyList<String>(), top("nightly replicas", elsewhere) + top("resize replicas", elsewhere))
        finds(elsewhere, "resize scale to zero" to "Scale to zero · resize · jobs", "uploads endpoint" to "Overview · uploads · jobs")
        val resizing = elsewhere.copy(at = Place(project = id("p-jobs")), environments = listOf(environment(prod, "production")), services = listOf(service("resize", "jobs", source = """{"type":"code","mode":"worker"}""")))
        finds(resizing, "resize replicas" to "Replicas · resize")
        assertEquals(emptyList<String>(), top("resize scale to zero", resizing))
    }

    @Test fun findsThePartsOfAVolume() {
        fun of(name: String, kind: String = "app") = map.at { copy(volume = id("v1")) }.copy(services = listOf(service("api"), service(name, kind = kind, template = if (kind == "app") "" else name, more = """"volumes":[{"id":"${id("v1")}","name":"uploads"}]""")))
        finds(of("web"), "mount" to "Mounted at · uploads", "retention" to "Keep for · uploads")
        assertEquals(Place(project = store, volume = id("v1"), servicePlace = ServicePlace.Backups), first("retention", of("web")).target)
        assertFalse("Keep for · uploads" in top("retention", of("postgres", "database"), 9))
    }

    private fun acting(role: String) = inApi.copy(role = role, workspaces = listOf(Me.Workspace(id("w1"), "Acme", role = role)))

    @Test fun offersOnlyWhatThePersonMayDo() {
        val member = home.copy(admin = false, role = "member", servers = emptyList(), panes = listOf(SettingsPane.You, SettingsPane.Sources, SettingsPane.People, SettingsPane.Agents, SettingsPane.Notifications))
        assertEquals(emptyList<String>(), top("smtp", member))
        assertFalse("Servers" in top("servers", member) || "New Workspace…" in top("new workspace", member))
        finds(member, "2fa" to "Two-step sign-in · You")
        fun people(role: String) = SearchSettings.installation.getValue(SettingsPane.People).filter { it.fits(role) }.map { it.name }
        assertTrue("Delete Workspace…" in people("owner") && "Delete Workspace…" !in people("admin"))
        assertEquals(listOf("People", "Members"), people("member"))
        assertEquals(emptyList<String>(), SearchSettings.project.first { it.pane == ProjectPane.General }.entries.filter { it.fits("viewer") }.map { it.name })
        finds(home.copy(twoStep = true), "recovery codes" to "Recovery codes · You")
        assertFalse("Recovery codes · You" in top("recovery codes", home, 9))
        assertTrue("New Environment…" in all("environment", acting("admin")) && "New Environment…" !in all("environment", acting("member")))
        assertTrue("Add…" in all("add", acting("member")) && "Add…" !in all("add", acting("viewer")))
        assertTrue("New Project" !in all("new project", acting("viewer")) && "Data" !in all("postgres data", acting("viewer")))
        assertTrue(all("variables", acting("member")).containsAll(listOf("Variables", "Shared Variables")))
        assertEquals(emptyList<String>(), all("variables", acting("viewer")) + all("compose", acting("viewer")))
        assertEquals(emptyList<SearchService>(), find("stop", acting("viewer")).ask + SearchIndex(acting("viewer")).beginning(9).ask)
    }

    @Test fun offersWhatCanBeDone() {
        assertEquals(listOf(api), find("api", inApi).ask.map { it.service })
        assertEquals(emptyList<SearchService>(), find("worker", map).ask)
        assertEquals(listOf(id("storefront/worker")), find("stop worker", map).ask.map { it.service })
        assertEquals(listOf(SearchService(id("p-analytics"), id("analytics/ingest"))), find("restart ingest", home).ask)
        assertEquals(Place(project = store, service = api, terminal = true), first("terminal", inApi).target)
        assertEquals("Terminal", first("shell", inApi).name)
        finds(inApi, "restart" to "Redeploy · api", "delete" to "Delete Service… · api")
        assertEquals(Lead.Does(SearchDeed.Service(SearchService(store, api), ServiceAction.Stop)), first("stop", inApi).leads)
        assertEquals(Lead.Does(SearchDeed.Appearance("dark")), first("dark", home).leads)
        assertEquals(listOf("Light · Appearance", "Dark · Appearance", "Automatic · Appearance"), top("theme", home, 3))
        finds(map, "docker compose" to "Compose File · storefront")
        finds(home, "railway" to "Move from Railway · New Project", "add server" to "Add Server…", "logout" to "Sign Out…", "trash" to "Recently Deleted", "new" to "New Project")
        assertEquals(listOf("New Environment… · storefront", "New Project"), top("new", map, 2))
    }

    @Test fun isNotReadyWhileNothingSaysToWhichService() {
        fun can(vararg names: String, not: List<String> = emptyList()): (SearchService) -> List<SearchWorld.Doing>? {
            val yes = names.map(::id)
            return { if (it.service in yes) can(ServiceAction.Redeploy to "Redeploy", ServiceAction.Stop to "Stop…") else if (it.service in not.map(::id)) emptyList() else null }
        }
        fun ready(query: String, w: SearchWorld) = find(query, w).let { "${it.lines.firstOrNull()?.let(::says).orEmpty()}: ${it.ready}" }
        val some = can("storefront/api", "storefront/web", "storefront/worker", "storefront/postgres", "analytics/api")
        assertEquals("Redeploy · api: true", ready("redeploy", inApi.copy(doings = some)))
        assertEquals("Redeploy · api: false", ready("redeploy", map.copy(doings = some)))
        assertEquals("Redeploy · web: true", ready("redeploy web", map.copy(doings = some)))
        assertEquals("Redeploy · web · storefront: false", ready("redeploy web", home.copy(projects = listOf(shop, project("docs", Sv("web"))), doings = can("storefront/web"))))
        val many = listOf("a", "b", "c", "d", "e").map { project(it, Sv("web")) }
        val one = home.copy(projects = many, doings = can("a/web", not = listOf("b/web", "c/web")))
        assertEquals(List(2) { "Redeploy · web · a: false" }, listOf("redeploy web", "redeploy").map { ready(it, one) })
        // The only one here that can be.
        assertEquals("Redeploy · web: true", ready("redeploy", map.copy(projects = listOf(project("storefront", Sv("web"), Sv("api"))) + many, doings = can("storefront/web", not = listOf("storefront/api")))))
        // The one here is meant, though another project has one too; from outside either may be.
        assertEquals("Redeploy · api: true", ready("redeploy api", map.copy(doings = some)))
        assertEquals("Redeploy · api · storefront: false", ready("redeploy api", home.copy(doings = some)))
        assertEquals("Redeploy · api · analytics: true", ready("redeploy analytics api", home.copy(doings = some)))
        // This one asks first.
        assertEquals("Stop… · api: true", ready("stop", map.copy(doings = some)))
    }

    @Test fun deploysWhatWaits() {
        val waiting = map.copy(services = listOf(service("api", more = """"variablesChanged":true,"changes":2"""), service("web", more = """"settingsChanged":true"""), service("worker")))
        assertEquals("Deploy 3 Changes" to Lead.Does(SearchDeed.Deploy(listOf(api, id("storefront/web")))), first("deploy", waiting).let { it.name to it.leads })
        finds(waiting.at { copy(service = id("storefront/web")) }, "deploy" to "Deploy 3 Changes · storefront")
        assertFalse("Change" in top("deploy", map).joinToString())
        assertEquals(Place(project = store, environment = staging, service = api, servicePlace = ServicePlace.Logs), first("staging", inApi.at { copy(servicePlace = ServicePlace.Logs) }).target)
        val there = inApi.at { copy(environment = staging) }
        assertEquals(Place(project = store, service = api), first("production", there).target)
        assertEquals("Sync staging From…", first("sync", there).name)
    }

    private val visits = listOf(
        Place(project = store, service = api), Place(project = store), Place(home = HomePlace.Settings, pane = SettingsPane.Backups), Place(project = store, service = id("storefront/web"), environment = staging),
        Place(project = store, service = id("gone")), Place(home = HomePlace.Servers, server = id("n1")),
    ).map(::visit)

    @Test fun beginsWithWhatWasOpened() {
        fun recent(w: SearchWorld) = SearchIndex(w).beginning(9).let { found -> found.lines.takeWhile { it.id != found.doings }.map(::says) }
        assertEquals(listOf("api · storefront", "storefront", "Backups · Settings", "web · storefront · staging", "fsn1-a · Servers"), recent(home.copy(visits = visits)).take(5))
        assertEquals(listOf("Backups · Settings", "web · staging", "fsn1-a · Servers"), recent(inApi.copy(visits = visits)).take(3))
        assertFalse("Backups · Settings" in recent(home.copy(at = Place(home = HomePlace.Settings, pane = SettingsPane.Backups), visits = visits)))
        val lines = SearchIndex(map.at { copy(environment = staging) }.copy(visits = listOf(visits[3], visits[0]))).beginning(9).lines.take(2)
        assertEquals(listOf("web", "api · production"), lines.map(::says))
        assertEquals(listOf(Place(project = store, environment = staging, service = id("storefront/web")), Place(project = store, service = api)), lines.map { it.target })
        val back = SearchIndex(map.at { copy(environment = staging) }.copy(visits = listOf(visit(Place(project = store))))).beginning(9).lines.map(::says)
        assertEquals("storefront · production", back[0])
        assertFalse("production · Environments" in back)
        for (w in listOf(home, map, inApi, home.copy(visits = visits))) assertTrue(SearchIndex(w).beginning(9).lines.size <= 9)
        assertEquals(listOf("New Project", "Servers", "Settings"), SearchIndex(home.copy(projects = emptyList())).beginning(9).lines.map { it.name })
    }

    @Test fun saysWhatCanBeDoneHere() {
        fun here(w: SearchWorld) = SearchIndex(w).beginning(9).let { found -> found.lines.dropWhile { it.id != found.doings }.map { it.name } }
        assertEquals(listOf("New Project"), here(home))
        assertEquals(listOf("Add…", "Arrange", "Show Everything", "staging"), here(map))
        assertEquals(emptyList<String>(), here(home.copy(at = Place(home = HomePlace.Settings, pane = SettingsPane.You))))
        val changed = service("api", more = """"variablesChanged":true,"domains":[{"id":"${id("d1")}","hostname":"api.example.com","kind":"custom","dns":{"state":"live"}}]""")
        assertEquals(listOf("Deploy 1 Change", "Open api.example.com", "Redeploy", "Terminal", "Stop…"), here(inApi.copy(services = listOf(changed))))
    }

    @Test fun findsAmongMany() {
        val w = home.copy(projects = List(30) { p -> project("project-$p", *Array(10) { Sv("service-$p-$it") }) })
        finds(w, "service-29-9" to "service-29-9 · project-29")
        assertTrue("project-7" in top("project-7 logs", w)[0])
        assertEquals(emptyList<String>(), top("zzzz", w))
    }

    /** settings.test.ts. */
    @Test fun knowsWhatEachKindOfServiceHas() {
        fun section(word: String, kind: SearchSettings.Kind) = SearchSettings.service.filter { it.fits(kind) && " $word" in " ${it.entry.name} ${it.entry.words}".lowercase() }.map { it.section }.distinct()
        fun kind(kind: String, template: String = "", source: String = "") = SearchSettings.Kind(kind, template, source)
        val repo = kind("app", source = "repo"); val image = kind("app", source = "image"); val code = kind("app", source = "code"); val request = kind("app", source = "http"); val postgres = kind("database", "postgres", "image")
        assertEquals(SettingsPane.entries.toSet(), SearchSettings.installation.keys)
        assertEquals(ProjectPane.entries.toSet(), SearchSettings.project.map { it.pane }.toSet())
        assertEquals(ServicePlace.entries.toSet(), SearchSettings.places.keys)
        assertEquals(ProjectPlace.entries.toSet(), SearchSettings.projectPlaces.keys)
        for ((word, of, sections) in listOf(
            Triple("dockerfile", repo, "source"), Triple("domain", repo, "networking"), Triple("ram", repo, "scale"), Triple("pgvector", postgres, "database"), Triple("dockerfile", image, ""), Triple("replicas", postgres, ""),
            Triple("bun", code, "source"), Triple("failover", kind("database", "mysql", "image"), ""), Triple("password", postgres.copy(standby = true), ""),
            Triple("webhook", request, "source"), Triple("webhook", image, ""), Triple("entrypoint", request, ""), Triple("chromium", request, ""), Triple("workdir", request, ""),
            // A function starts its code itself, and nothing that runs on a schedule keeps running.
            Triple("entrypoint", code, ""), Triple("entrypoint", postgres, "deploy"), Triple("crash", image.copy(cron = true), ""), Triple("sigterm", image.copy(cron = true), ""),
        )) assertEquals(word, sections, section(word, of).joinToString())
        assertEquals(listOf("Name", "Browser access (CORS)", "Keys"), SearchSettings.service.filter { it.fits(kind("bucket", "bucket")) }.map { it.entry.name })
    }

    /** visits.test.ts. */
    @Test fun remembersWhatWasOpened() {
        for (place in listOf(Place(), Place(home = HomePlace.Servers), Place(page = FullPage.NewProject))) assertNull(SearchVisit.of(place))
        assertEquals(SearchVisit.Kind.server, SearchVisit.of(Place(home = HomePlace.Servers, server = id("n1")))?.kind)
        assertEquals(staging, SearchVisit.of(Place(project = store, environment = staging, projectPlace = ProjectPlace.Logs))?.environment)
        assertNull(SearchVisit.of(Place(project = store, environment = prod), prod)?.environment)
        assertEquals(SearchVisit.Kind.volume, SearchVisit.of(Place(project = store, volume = id("v1")))?.kind)
        val a = visit(Place(project = store, service = id("a")))
        val b = visit(Place(project = store, service = id("b")))
        assertEquals(listOf(b, a), SearchVisit.with(b, listOf(a, b)))
        val many = (0 until 60).fold(emptyList<SearchVisit>()) { list, i -> SearchVisit.with(visit(Place(project = store, service = id("s$i"))), list) }
        assertEquals(24, many.size)
        // Only ids are written down.
        assertEquals("""[{"kind":"service","id":"${id("a")}","project":"$store"}]""", SearchVisit.write(listOf(a)))
        assertEquals(many to emptyList<SearchVisit>(), SearchVisit.read(SearchVisit.write(many)) to SearchVisit.read("no list"))
    }
}
