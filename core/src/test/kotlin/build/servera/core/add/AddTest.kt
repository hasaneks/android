package build.servera.core.add

import build.servera.core.Json
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import java.time.Instant

/** What Add understands, held to the dashboard's own cases (web/src/features/add/ *.test.ts). */
class AddUnderstandTest {
    private fun repo(name: String, branch: String? = null, folder: String? = null) = AddMeaning.Repo(AddRepoRef(name, branch, folder))
    private fun image(name: String) = AddMeaning.Image(name)

    @Test fun readsAnAddressOfARepository() {
        for (text in listOf(
            "https://github.com/acme/shop", "https://github.com/acme/shop/", "https://github.com/acme/shop.git", "http://www.github.com/acme/shop", "github.com/acme/shop",
            "https://github.com/acme/shop/issues/12", "https://github.com/acme/shop/blob/main/README.md", "https://github.com/acme/shop?tab=readme-ov-file#install",
            "git@github.com:acme/shop.git", "ssh://git@github.com/acme/shop.git", "git clone https://github.com/acme/shop.git",
            "$ git clone --depth 1 https://github.com/acme/shop.git my-shop", "gh repo clone acme/shop",
        )) assertTrue(text, repo("acme/shop") in AddUnderstand.read(text))
    }

    @Test fun readsAShape() {
        val file = "name: shop\nservices:\n  web:\n    image: nginx\n"
        for ((text, wanted) in listOf(
            "https://github.com/acme/shop/tree/next" to listOf(repo("acme/shop", "next")),
            "https://github.com/acme/shop/tree/main/apps/web" to listOf(repo("acme/shop", "main", "apps/web")),
            "https://github.com/acme/shop/tree/a%20b+c" to listOf(repo("acme/shop", "a b+c")),
            "https://gitlab.com/acme/platform/api/-/tree/main/cmd" to listOf(repo("https://gitlab.com/acme/platform/api", "main", "cmd")),
            "https://codeberg.org/acme/shop/src/branch/main/web" to listOf(repo("https://codeberg.org/acme/shop", "main", "web")),
            "https://git.example.com/ops/runbooks.git" to listOf(repo("https://git.example.com/ops/runbooks")),
            "http://gitea.lan:3000/ops/runbooks" to listOf(repo("http://gitea.lan:3000/ops/runbooks")),
            "gitlab.com/acme/api" to listOf(repo("https://gitlab.com/acme/api")),
            "git@gitlab.com:acme/platform/api.git" to listOf(repo("https://gitlab.com/acme/platform/api")),
            "traefik/whoami" to listOf(repo("traefik/whoami"), image("traefik/whoami")),
            "Acme/Shop" to listOf(repo("Acme/Shop")),
            "https://hub.docker.com/_/nginx" to listOf(image("nginx")),
            "https://hub.docker.com/r/traefik/whoami/tags" to listOf(image("traefik/whoami")),
            "https://quay.io/repository/acme/api" to listOf(image("quay.io/acme/api")),
            "docker pull nginx:1.27" to listOf(image("nginx:1.27")),
            "$ docker pull --quiet nginx" to listOf(image("nginx")),
            file to listOf(AddMeaning.Compose(file, null)),
            "https://github.com/acme/shop/blob/main/compose.yaml" to listOf(AddMeaning.Compose(null, "https://github.com/acme/shop/blob/main/compose.yaml")),
            "https://example.com/docker-compose.yml" to listOf(AddMeaning.Compose(null, "https://example.com/docker-compose.yml")),
        )) assertEquals(text, wanted, AddUnderstand.read(text))
        for (text in listOf("nginx:1.27", "ghcr.io/acme/api:latest", "registry.lan:5000/acme/api", "traefik/whoami:v1.10", "nginx@sha256:" + "a".repeat(64), "quay.io/acme/api"))
            assertEquals(text, listOf(image(text)), AddUnderstand.read(text))
        for (text in listOf("", "  ", "wordpress", "postgres 16", "a blog with comments", "https://github.com/acme", "line one\nline two", "https://hub.docker.com/")) assertEquals(text, emptyList<AddMeaning>(), AddUnderstand.read(text))
    }

    private fun file(command: String) = AddRun.read(command)?.content.orEmpty()

    @Test fun writesACommandAsAFile() {
        val kuma = AddRun.read("docker run -d --restart=always -p 3001:3001 -v uptime-kuma:/app/data --name uptime-kuma louislam/uptime-kuma:1")!!
        assertEquals("louislam/uptime-kuma:1", kuma.image)
        assertEquals("""
            services:
              uptime-kuma:
                image: "louislam/uptime-kuma:1"
                ports:
                  - "3001:3001"
                volumes:
                  - "uptime-kuma:/app/data"
                restart: "always"
            volumes:
              uptime-kuma:

        """.trimIndent(), kuma.content)
        assertEquals("""
            services:
              nginx:
                image: "nginx:1.27"
                command:
                  - "nginx"
                  - "-g"
                  - "daemon off;"
                ports:
                  - "8080:80"
                environment:
                  GREETING: "hello world"
                  PRICE: "$$5"
                  EMPTY: ""
                mem_limit: "1g"

        """.trimIndent(), file("""
            $ sudo docker run -it -dp 8080:80 \
              -e GREETING="hello world" -e 'PRICE=$5' -e EMPTY= \
              --memory 512m -m1g nginx:1.27 nginx -g 'daemon off;'
        """.trimIndent()))
    }

    @Test fun findsTheCommandAmongOtherLines() {
        val block = "# Create the volume\ndocker volume create data\ndocker run -d \\\n  -v data:/data \\\n  acme/app:2\ndocker logs -f app"
        assertEquals("docker run -d -v data:/data acme/app:2", AddRun.line(block))
        assertEquals("acme/app:2", AddRun.read(block)?.image)
        for (rest in listOf("&& docker ps", "; docker logs web", "| tee log", "> /dev/null", "# starts the web server", "&"))
            assertEquals(rest, "services:\n  nginx:\n    image: \"nginx\"\n", file("docker run -d nginx $rest"))
        assertTrue("Q: \"a && b; c\"\n      COLOR: \"#fff\"" in file("""docker run -e "Q=a && b; c" -e COLOR=#fff nginx"""))
    }

    @Test fun asksForWhatOnlyAnotherShellKnows() {
        assertTrue("command:\n      - \"echo\"\n      - \"done\"" in file("docker run alpine echo $(date) done"))
        assertEquals("""
            services:
              app:
                image: "acme/app"
                environment:
                  SECRET_KEY: "${'$'}{SECRET_KEY}"
                  API_KEY: "${'$'}{API_KEY}"
                  URL: "${'$'}URL"

        """.trimIndent(), file("docker run -e SECRET_KEY=$(openssl rand -hex 32) -e API_KEY -e \"URL=\$URL\" --user $(id -u):$(id -g) acme/app"))
        for ((options, wanted) in listOf(
            "-v $(pwd)/html:/usr/share/nginx/html:ro" to listOf("./html:/usr/share/nginx/html:ro"),
            "-v \"\$HOME/data\":/data -v \${PWD}:/app -v /cache -v $(git rev-parse --show-toplevel)/etc:/etc/app" to listOf(".:/data", ".:/app", "/cache", ".:/etc/app"),
            "--mount type=volume,source=db,target=/var/lib/db --mount type=bind,src=/srv,dst=/srv" to listOf("db:/var/lib/db", "/srv:/srv"),
        )) assertTrue(options, "    volumes:\n" + wanted.joinToString("") { "      - \"$it\"\n" } in file("docker run $options nginx"))
    }

    @Test fun namesWhatItCannotCarry() {
        val bare = file("docker run --privileged --network host --cap-add=NET_ADMIN --device /dev/dri --gpus all --init --pull always acme/app")
        for (line in listOf("network_mode: \"host\"", "privileged: true", "- \"NET_ADMIN\"", "- \"/dev/dri\"", "gpus: \"all\"")) assertTrue(line, line in bare)
        for (text in listOf("docker run", "docker run -d", "docker run -p 80:80", "docker ps", "run nginx")) assertEquals(text, emptyList<AddMeaning>(), AddUnderstand.read(text))
        assertEquals("nginx", (AddUnderstand.read("docker run -d nginx").first() as AddMeaning.Compose).image)
    }

    /** What a file asks for that Servera answers in its own way needs nobody to look at it. */
    @Test fun looksOnlyAtWhatIsLost() {
        fun looks(what: String, why: String = "") = AddComposePreview.Plan(listOf(AddComposePreview.Service("a", notCarried = listOf(AddComposePreview.Note(what, why))))).needsALook
        assertEquals(listOf(false, false, true, true, false, true), listOf(
            looks("healthcheck"), looks("network_mode: bridge"), looks("network_mode: host"), looks("host directory .", "for /etc/nginx"), looks("host directory .", "for /data"), looks("devices"),
        ))
        assertTrue(AddComposePreview.Plan(variables = listOf(AddComposePreview.Variable("A", true))).needsALook)
    }
}

class AddScheduleTest {
    private fun read(text: String, ahead: Int = 0) = AddSchedule.read(text, ahead)

    @Test fun readsHowPeopleSayIt() {
        for ((text, cron, name) in listOf(
            Triple("every 5 minutes", "*/5 * * * *", "Every 5 minutes"), Triple("10m", "*/10 * * * *", "Every 10 minutes"), Triple("every minute", "* * * * *", "Every minute"),
            Triple("every half hour", "*/30 * * * *", "Every 30 minutes"), Triple("hourly", "0 * * * *", "Hourly"), Triple("every 60 minutes", "0 * * * *", "Hourly"),
            Triple("every 6 hours", "0 */6 * * *", "Every 6 hours"), Triple("daily", "0 3 * * *", "Daily at 03:00"), Triple("every day at 9", "0 9 * * *", "Daily at 09:00"),
            Triple("at 21:45", "45 21 * * *", "Daily at 21:45"), Triple("9:30pm", "30 21 * * *", "Daily at 21:30"), Triple("every night at midnight", "0 0 * * *", "Daily at 00:00"),
            Triple("noon", "0 12 * * *", "Daily at 12:00"), Triple("weekdays at 8.15", "15 8 * * 1-5", "Weekdays at 08:15"), Triple("weekends", "0 3 * * 6,0", "Weekends at 03:00"),
            Triple("every monday at 10 am", "0 10 * * 1", "Mondays at 10:00"), Triple("on fridays", "0 3 * * 5", "Fridays at 03:00"), Triple("weekly", "0 3 * * 1", "Mondays at 03:00"),
            Triple("monthly", "0 3 1 * *", "Monthly on the 1st at 03:00"), Triple("on the 15th of the month at 7", "0 7 15 * *", "Monthly on the 15th at 07:00"),
        )) assertEquals(text, AddSchedule(cron, name), read(text))
        for (text in listOf("", "soon", "every 7 minutes", "every 0 minutes", "61 * * * *", "0 3 * * 7", "0 3 * mon *", "* * * *", "at 25:00", "13pm", "every blue moon", "mongo", "sunflower", "su"))
            assertEquals(text, null, read(text))
        assertEquals(listOf("Every 15 minutes", "Hourly", "Daily at 03:00", "Mondays at 03:00"), AddSchedule.presets(60).map { it.name })
    }

    /** An hour in words is the person's own, and the server's is UTC. */
    @Test fun tellsWhoseHourItIs() {
        for ((text, ahead, cron) in listOf(
            Triple("weekdays at 8", 60, "0 7 * * 1-5"), Triple("weekdays at 8", -300, "0 13 * * 1-5"), Triple("daily at 9", 330, "30 3 * * *"), Triple("weekdays at 0:30", 60, "30 23 * * 0-4"),
            Triple("weekdays at 22", -300, "0 3 * * 2-6"), Triple("weekends at 1", 180, "0 22 * * 5,6"), Triple("weekends at 22", -300, "0 3 * * 0,1"), Triple("sundays at 1", 180, "0 22 * * 6"),
            Triple("on the 15th at 1", 180, "0 22 14 * *"), Triple("on the 15th at 22", -300, "0 3 16 * *"),
        )) assertEquals("$text, $ahead ahead", AddSchedule(cron, read(text)!!.name), read(text, ahead))
        assertEquals(AddSchedule("0 8 * * 1-5", "Weekdays at 08:00", true), read("weekdays at 8 utc", 60))
        assertEquals(AddSchedule("0 1 1 * *", "Monthly on the 1st at 01:00", true), read("on the 1st at 1", 180))
        assertEquals(AddSchedule("0 22 28 * *", "Monthly on the 28th at 22:00", true), read("on the 28th at 22", -300))
        for (cron in listOf("*/15 * * * *", "0 3 * * 1-5", "5,35 8-18 * * mon-fri", "0 0 1 jan *", "0 */2 * * *")) assertEquals(cron to cron, read(cron, 60)?.let { it.cron to it.name })
        assertEquals(listOf(true, false), listOf(read("0 3 * * 1-5", 60)?.utc, read("*/15 * * * *", 60)?.utc))
        assertEquals("0 0 * * *", read("@daily")?.cron)
        val nightly = AddSchedule("0 3 * * *", "", utc = true)
        assertEquals(listOf("06:00", "22:00", "08:30", null), listOf(180, -300, 330, 0).map(nightly::local))
        assertEquals(null, AddSchedule("0 * * * *", "").local(180))
        assertEquals("UTC, 06:00 here" to "UTC", nightly.hint(180) to nightly.hint(0))
    }
}

class AddFindTest {
    private val templates: List<AddTemplate> = Json.api.decodeFromString(javaClass.getResource("/catalogue.json")!!.readText())
    private fun at(day: String) = Instant.parse("2026-${day}T00:00:00Z")
    private val all = AddCatalogue(
        listOf(
            AddDatabase("postgres", "PostgreSQL", versions = listOf("18", "17", "16")), AddDatabase("valkey", "Redis (Valkey)", versions = listOf("9", "8")),
            AddDatabase("redis", "Redis", versions = listOf("8.2", "8.12")), AddDatabase("mysql", "MySQL", versions = listOf("9.7", "8.4")),
            AddDatabase("mariadb", "MariaDB", versions = listOf("12.3", "11.8")), AddDatabase("mongo", "MongoDB"),
        ),
        templates,
        listOf(
            AddRepo("acme/api", pushedAt = at("12-01"), provider = "github"), AddRepo("acme/shop", pushedAt = at("12-20"), provider = "github"),
            AddRepo("alexm/shop-theme", pushedAt = at("12-21"), provider = "github"),
            AddRepo("platform/collector", cloneUrl = "https://gitlab.com/platform/collector.git", pushedAt = at("11-01"), provider = "gitlab"),
        ),
        listOf(AddRuntime("node", "Node.js"), AddRuntime("bun", "Bun"), AddRuntime("python", "Python"), AddRuntime("go", "Go")),
    )

    private fun said(f: AddFound) = when (f) {
        is AddFound.Repo -> f.ref.repo
        is AddFound.Image -> f.image
        is AddFound.Compose -> "compose"
        is AddFound.Choice -> "the choice ${f.choice.raw}"
        is AddFound.Database -> listOfNotNull(f.database.key, f.version).joinToString(" ")
        is AddFound.Template -> f.template.key
        is AddFound.Function -> "${f.runtime.key} function"
        AddFound.Prompt -> "prompt"
    }
    private fun answers(text: String) = AddFind.find(text, all, home = false).map(::said)

    @Test fun findsWhatIsMeant() {
        assertTrue("reads the catalogue (${templates.size})", templates.size > 70)
        for ((text, first) in listOf(
            "wordpress" to "wordpress", "Word Press" to "wordpress", "uptime kuma" to "uptime-kuma", "slack" to "mattermost", "sentry" to "glitchtip", "password manager" to "vaultwarden",
            "workflow automation" to "n8n", "worpress" to "wordpress", "postgres" to "postgres 18", "postgres 16" to "postgres 16", "postgres:16" to "postgres 16", "pg" to "postgres 18",
            "mongo" to "mongo", "redis" to "valkey 9", "mysql 8.4" to "mysql 8.4", "s3" to "the choice bucket", "docker compose" to "the choice compose", "github" to "the choice git",
            "cron" to "the choice cron", "railway" to "the choice railway", "dokploy" to "the choice dokploy", "dokp" to "the choice dokploy", "python function" to "python function", "golang" to "go function", "shop" to "acme/shop", "acme/sh" to "acme/shop",
            "collector" to "https://gitlab.com/platform/collector.git", "acme/shop" to "acme/shop", "https://github.com/acme/shop" to "acme/shop", "nginx" to "nginx", "nginx:1.27" to "nginx:1.27",
            "ghcr.io/acme/web" to "ghcr.io/acme/web", "an app where my team votes on lunch" to "prompt", "frobnicator" to "frobnicator", "Frobnicator" to "frobnicator",
            "home-assistant" to "home-assistant", "my-tool" to "my-tool", "postgres-exporter" to "postgres-exporter", "password-manager" to "vaultwarden", "node.js" to "node function",
            "müzik" to "prompt", "weekdays at 8" to "the choice cron",
        )) assertEquals(text, first, answers(text).first())
        assertEquals(listOf("matomo", "metabase", "superset", "umami"), answers("analytics").take(4).sorted())
        assertEquals(listOf("ghost", "wordpress"), answers("a blog").take(2).sorted())
        assertEquals(emptyList<String>(), answers("  "))
    }

    @Test fun offersTheVersionsOfADatabase() {
        val every = listOf("postgres 18", "postgres 17", "postgres 16")
        assertEquals(every, answers("postgres"))
        assertEquals(listOf("postgres 16"), answers("postgres 16"))
        assertEquals(every, answers("postgres 12"))
        assertEquals(listOf("18", "9", "8.2", "9.7", "12.3", null), AddFind.databases(all.databases, "").map { it.version })
    }

    @Test fun knowsTheRepositoriesOfAnAccount() {
        for (text in listOf("acme/shop", "https://github.com/acme/shop.git", "git@github.com:acme/shop.git"))
            assertEquals(text, "acme/shop", (AddFind.find(text, all, false)[0] as AddFound.Repo).known?.fullName)
        assertEquals(AddFound.Repo(AddRepoRef("acme/unknown"), null), AddFind.find("acme/unknown", all, false)[0])
        assertEquals(listOf("alexm/shop-theme", "acme/shop", "acme/api", "platform/collector"), AddFind.repos(all.repos, "").map { it.fullName })
        assertEquals(listOf("acme/shop", "acme/api"), AddFind.repos(all.repos, "acme").map { it.fullName })
    }

    @Test fun knowsWhatAProductIsCalledElsewhere() {
        for ((product, template) in mapOf("notion" to "outline", "airtable" to "baserow", "zapier" to "activepieces", "trello" to "kanboard", "1password" to "vaultwarden", "mailchimp" to "listmonk", "bitly" to "shlink", "supabase" to "directus"))
            assertTrue(product, AddFind.templates(templates, product).any { it.key == template })
    }

    @Test fun saysATemplateInShort() {
        val line = Regex("""^[\p{Lu}\d].*[^,.:;]$""")
        for (t in templates) AddFind.inShort(t).let { assertTrue("${t.key}: $it", it.length <= 56 && line.containsMatchIn(it)) }
    }

    @Test fun namesWhatIsMade() {
        assertEquals(listOf("shop", "collector", "web"), listOf(AddNames.code("acme/shop"), AddNames.code("https://gitlab.com/acme/ops/collector.git"), AddNames.code("acme/platform", "apps/web")))
        assertEquals(listOf("nginx", "web", "web"), listOf("nginx", "ghcr.io/acme/web:1.2", "localhost:5000/web@sha256:0123").map(AddNames::image))
        assertEquals(listOf("api", "api-3", "MySQL 2"), listOf(AddNames.free("api", listOf("web")), AddNames.free("api", listOf("Api", "api-2")), AddNames.free("MySQL", listOf("MySQL"))))
        // The number has to fit in what the server takes.
        val long = "a".repeat(64)
        assertEquals(listOf(long, "${"a".repeat(62)}-2", "a".repeat(64)), listOf(AddNames.free(long, emptyList()), AddNames.free(long, listOf(long)), AddNames.free("a".repeat(70), emptyList())))
        val origin = "https://servera.example.com"
        assertTrue("deploy it on Servera ($origin): a page that counts days\n" in AddPrompt.text(" a page that counts days ", origin))
        assertTrue("open the project \"Storefront\"" in AddPrompt.text("", origin, "Storefront"))
        assertTrue("deploy this directory" in AddPrompt.text("", origin))
    }
}
