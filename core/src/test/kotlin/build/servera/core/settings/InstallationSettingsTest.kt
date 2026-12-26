package build.servera.core.settings

import build.servera.core.APIClient
import build.servera.core.APIError
import build.servera.core.Demo
import build.servera.core.JSONValue
import build.servera.core.Json
import build.servera.core.Tone
import build.servera.core.add.requests
import build.servera.core.project.ProjectToken
import build.servera.core.said
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.IOException
import java.time.Instant
import java.time.ZoneId
import java.time.ZoneOffset
import java.util.UUID

/** The installation's settings: what its rows say, and what they leave out. */
class InstallationSettingsTest {
    private inline fun <reified T> read(json: String): T = Json.api.decodeFromString(json)

    @Test fun serverAddress() {
        assertEquals("https://git.acme.dev", CodeSource.typed(" git.acme.dev/ "))
        assertEquals("http://git.acme.dev", CodeSource.typed("HTTP://git.acme.dev//"))
        assertEquals("", CodeSource.typed(""))
        assertTrue(CodeSource.tokenHint("gitlab", "https://git.acme.dev").startsWith("[Create one](https://git.acme.dev/-/user_settings/"))
        assertTrue(CodeSource.tokenHint("gitea", "").startsWith("Create one there with repository"))
    }

    @Test fun emailServerInUse() {
        fun channel(kind: String, name: String) = Channel(name, name, kind)
        assertNull(listOf(channel("slack", "ops")).stillSending)
        assertEquals("On call sends its emails through it. Delete that channel first.", listOf(channel("slack", "ops"), channel("email", "On call")).stillSending)
        assertEquals("On call and Alex send their emails through it. Delete those channels first.", listOf(channel("email", "On call"), channel("email", "Alex")).stillSending)
    }

    /** A page that comes back while one is made shows it; one that is over is asked about once. */
    @Test fun ownBackupUnderWay() {
        val began = Instant.ofEpochSecond(1_000)
        assertEquals(OwnBackup.Turn.Runs(began), OwnBackup.next(null, false, began))
        assertEquals(OwnBackup.Turn.None, OwnBackup.next(began, true, null))
        assertEquals(OwnBackup.Turn.Ended, OwnBackup.next(began, false, null))
        assertEquals(OwnBackup.Turn.None, OwnBackup.next(null, false, null))
    }

    private fun upgrade(done: String): UpgradeState = read("""{"available":true,"stale":false,"runningDeploys":0,"nodes":[],"nodesRunning":true,"nodesDone":[$done]}""")

    @Test fun serverThatStayedBehind() {
        assertEquals("b was offline." to Tone.Warning, upgrade("""{"node":"a","ok":true},{"node":"b","ok":false,"detail":"b is offline"}""").leftBehind)
        assertEquals("b was offline. c: No space left." to Tone.Danger, upgrade("""{"node":"b","ok":false,"detail":"b is offline"},{"node":"c","ok":false,"detail":"no space left"}""").leftBehind)
        assertNull(upgrade("""{"node":"a","ok":true}""").leftBehind)
    }

    @Test fun updateWindow() {
        assertEquals("Every day, 02:00–05:00 UTC", AutoHours().words)
        assertEquals("Weekdays", AutoHours(listOf(1, 2, 3, 4, 5), 0, 0).words)
        assertEquals("Mon, Wed, Fri, 22:00–02:00 UTC", AutoHours(listOf(1, 3, 5), 22, 2).words)
        assertEquals("Mon–Sat", AutoHours(listOf(1, 2, 3, 4, 5, 6), 0, 0).words)
        // Friday the 2nd of January 2026, one hour past midnight: still Thursday's window.
        val at = Instant.parse("2026-01-02T01:00:00Z")
        assertNull(AutoHours(listOf(4), 22, 2).next(at))
        assertEquals("Friday", AutoHours(listOf(5), 22, 2).next(at))
        assertEquals("Past midnight, into the next day.", AutoHours(null, 22, 2).note(at, ZoneOffset.UTC))
        assertEquals("03:00–06:00 your time.", AutoHours().note(at, ZoneId.of("Europe/Berlin")))
        assertEquals(6, AutoHours().toggled(1).days?.size)
        assertEquals(listOf(1), AutoHours(listOf(1)).toggled(1).days)
        assertNull(AutoHours(listOf(1, 2, 3, 4, 5, 6)).toggled(0).days)
    }

    private fun token(name: String, role: String? = null, projects: List<UUID>? = null, asks: Boolean? = null, made: Long = 0, ends: Instant? = null) =
        ProjectToken(id = UUID.randomUUID(), name = name, prefix = "srv_1", role = role, projects = projects, createdAt = Instant.ofEpochSecond(made), expiresAt = ends, asks = asks)

    /** Every sign-in from one computer is one row; one that is for a project alone is another. */
    @Test fun signInsAreOneRow() {
        val rows = AccountKey.all(listOf(token("CLI on studio.local", made = 1), token("CLI on studio", made = 2), token("CLI on studio", projects = listOf(UUID.randomUUID()), made = 3), token("ci", role = "member", made = 4)))
        assertEquals(listOf("ci", "CLI on studio", "CLI on studio"), rows.map { it.name })
        assertEquals(listOf(1, 1, 2), rows.map { it.tokens.size })
        assertEquals("Only shop", rows[1].facts { "shop" }.first())
    }

    @Test fun tokensThatDoNotAsk() {
        assertTrue(token("ci", "member", asks = false).doesNotAsk)
        assertFalse(token("ci", "viewer", asks = false).doesNotAsk)
        assertFalse(token("ci", "member").doesNotAsk)
        assertEquals("Does Not Ask", AccountKey.all(listOf(token("ci", "member", asks = false)))[0].note())
        assertNull(AccountKey.all(listOf(token("ci", "member", asks = false, ends = Instant.now().minusSeconds(5))))[0].note())
        assertNull(AccountKey.all(listOf(token("ci", "viewer", asks = true)))[0].asks)
    }

    @Test fun tokenAccess() {
        assertEquals(listOf("member", "viewer", "admin", ""), TokenRules.access(listOf("owner"), false).map { it.role })
        assertEquals(listOf("member", "viewer"), TokenRules.access(listOf("member"), true).map { it.role })
        assertEquals(listOf("viewer"), TokenRules.access(emptyList(), false).map { it.role })
        assertEquals("export SERVERA_URL=https://a.test\nexport SERVERA_TOKEN=t\nservera status", TokenRules.use("t", "https://a.test", TokenRules.Way.Terminal))
        assertFalse("srv_secret" in "${MadeToken(UUID.randomUUID(), "srv_secret")}")
    }

    @Test fun terminalSignIn() {
        assertEquals("ABCD-1234", WaitingTerminal.neat("abcd 1234x"))
        assertEquals("AB", WaitingTerminal.neat("ab"))
    }

    private fun entry(action: String, kind: String = "user", name: String? = null, data: String = "null"): LogEntry =
        read("""{"id":"${UUID.randomUUID()}","at":"2026-01-02T03:04:05Z","actor":{"kind":"user","name":"Ada"},"action":"$action","targetKind":"$kind","targetName":${name?.let { "\"$it\"" }},"data":$data}""")

    @Test fun entries() {
        assertEquals("created the widget x", LogWords.sentence(entry("widget.create", "widget", "x")))
        assertEquals("Created the widget x", LogWords.alone(entry("widget.create", "widget", "x")))
        assertEquals("Changed the password", LogWords.alone(entry("auth.password.change")))
        assertEquals("deleted an environment", LogWords.sentence(entry("environment.delete", "environment")))
    }

    /** An address that nobody asked for says that it was kept, beside one that was opened. */
    @Test fun addressEntries() {
        assertEquals("kept a.acme.dev open to everyone", LogWords.sentence(entry("domain.keep", "domain", "a.acme.dev", "{}")))
        assertEquals("opened a.acme.dev to everyone", LogWords.sentence(entry("domain.protect", "domain", "a.acme.dev", """{"protected":false}""")))
    }

    @Test fun passkeyEntries() {
        fun says(action: String, data: String) = LogWords.sentence(entry(action, data = data))
        assertEquals("signed in with a passkey", says("auth.login", """{"passkey":"iPhone"}"""))
        assertEquals("noticed that the table users disappeared from postgres", says("database.tables_gone", """{"title":"The table users disappeared from postgres"}"""))
        assertEquals("noticed that 4 tables disappeared from postgres", says("database.tables_gone", """{"title":"4 tables disappeared from postgres"}"""))
        assertEquals("signed in", says("auth.login", "{}"))
        assertEquals("renamed the passkey iPhone to Phone", says("auth.passkey.rename", """{"was":"iPhone","passkey":"Phone"}"""))
        assertEquals("allowed Bot to delete the service api", says("approval.allow", """{"asker":"Bot","what":"delete the service api"}"""))
        assertEquals("saved the project as the template shop", says("template.save", """{"name":"shop"}"""))
        assertEquals("changed their email address from a@x.example to b@x.example", says("auth.email.change", """{"from":"a@x.example","to":"b@x.example"}"""))
        val servers = listOf("""{"buildServer":true}""", """{"buildServer":false}""", """{"buildServer":false,"schedulable":true}""", """{"schedulable":false}""").map { LogWords.sentence(entry("node.update", "node", "fsn1", it)) }
        assertEquals(listOf("made fsn1 a build server", "made fsn1 an ordinary server", "opened fsn1 to new services", "closed fsn1 to new services"), servers)
        assertTrue(LogWords.details(entry("approval.ask", data = """{"asker":"Bot","what":"restart api"}""")).facts.isEmpty())
        assertEquals(listOf("Storefront · Production"), LogWords.details(entry("approval.ask", data = """{"facts":["Storefront","Production"]}""")).facts.map { it.second })
        assertTrue(says("service.public_variable", """{"name":"SITE_KEY","public":true}""").startsWith("said that SITE_KEY of "))
        assertTrue(says("service.public_variable", """{"public":false}""").endsWith(" is a secret again"))
    }

    @Test fun extensionEntries() {
        for ((action, data, says) in listOf(
            Triple("install", """{"version":"0.1.0"}""", "installed the extension Builders 0.1.0"), Triple("install", "{}", "installed the extension Builders"),
            Triple("update", """{"version":"0.2.0"}""", "updated the extension Builders to 0.2.0"), Triple("back", "{}", "went back to the version before of the extension Builders"),
            Triple("change", "{}", "changed the extension Builders"), Triple("leave", "{}", "asked the extension Builders to clean up and leave"), Triple("remove", "{}", "removed the extension Builders"),
            Triple("restore", "{}", "put back the extension Builders"), Triple("purge", "{}", "deleted the extension Builders for good"), Triple("development", "{}", "connected the extension Builders in development"),
            Triple("press", """{"button":"Resolve","row":"TypeError"}""", "pressed Resolve on TypeError in Builders"), Triple("press", """{"button":"Refresh"}""", "pressed Refresh in Builders"),
            Triple("server.add", """{"server":"cx33-1"}""", "added the build server cx33-1 for Builders"), Triple("server.remove", """{"server":"cx33-1"}""", "removed the build server cx33-1 of Builders"),
            Triple("variables", """{"extension":"Errors","key":"DSN"}""", "gave Builders DSN for Errors"), Triple("variables", """{"extension":"Errors","key":"DSN","removed":true}""", "took DSN of Errors out of Builders"),
        )) {
            val entry = entry("extension.$action", "extension", "Builders", data)
            assertEquals(says, LogWords.sentence(entry))
            if (action.startsWith("server")) assertTrue(LogWords.details(entry).facts.isEmpty())
        }
        assertTrue("extension" in LogKind.all.first { it.id == "settings" }.actions.split(","))
    }

    @Test fun passkeys() {
        fun key(name: String, usable: Boolean) = """{"id":"${UUID.randomUUID()}","name":"$name","host":"a.example.com","usable":$usable,"createdAt":"2026-01-02T03:04:05Z"}"""
        assertFalse(read<AccountPasskeys>("""{"passkeys":[]}""").shown)
        assertTrue(read<AccountPasskeys>("""{"origin":"https://a.example.com","passkeys":[]}""").shown)
        assertEquals("2", read<AccountPasskeys>("""{"passkeys":[${key("a", true)},${key("b", true)}]}""").count)
        val half = read<AccountPasskeys>("""{"passkeys":[${key("a", true)},${key("b", false)}]}""")
        assertTrue(half.shown)
        assertEquals("1 of 2 work here", half.count)
        assertEquals("Made at a.example.com. It does not work here.", half.passkeys[1].note)
        assertNull(half.passkeys[0].note)
    }

    @Test fun saidWithoutAnAnswer() {
        assertEquals("Cannot reach Servera. Try again in a moment.", IOException().said)
        assertEquals("Cannot reach Servera. Try again in a moment.", APIError(502, null).said())
        assertEquals("Hz-2 does not answer", APIError(503, "hz-2 does not answer").said())
        assertEquals("The password is not right", APIError(403, "the password is not right").said())
    }
    /** What the person is told, not the field of the same name. */
    private fun Throwable.said(): String = said

    @Test fun cloudflare() {
        val place = """"projectId":"0b7c1a52-6f0e-4a53-9a9b-3c0f6b8b7a01","projectName":"shop","environmentId":"0b7c1a52-6f0e-4a53-9a9b-3c0f6b8b7a02","environmentName":"staging","serviceId":"0b7c1a52-6f0e-4a53-9a9b-3c0f6b8b7a03","serviceName":"web""""
        val found: Cloudflare = read("""{"connected":true,"zones":["acme.dev"],"domains":[{"hostname":"a.acme.dev","zone":"acme.dev","dnsState":"proxied","setUpByServera":true,$place},{"hostname":"b.acme.dev","zone":"acme.dev","dnsState":"elsewhere","setUpByServera":false,$place}]}""")
        assertEquals("acme.dev", found.value)
        assertEquals("shop / web · staging", found.domains!![0].place)
        assertEquals(listOf(null, "Points elsewhere"), found.domains.map { it.note })
    }

    @Test fun domains() {
        assertEquals(DomainNames("servera.acme.dev", "apps.acme.dev"), DomainNames.under("https://Acme.dev/"))
        assertEquals("acme.dev", DomainNames.shared(listOf("servera.acme.dev", "*.apps.acme.dev")))
        assertEquals("acme.dev", DomainNames.shared(listOf("servera.acme.dev")))
        assertNull(DomainNames.shared(listOf("a.dev", "b.app")))
        val d = InstallationDomains("old.dev", "apps.old.dev", move = InstallationDomains.Move("new.dev", "apps.old.dev", checks = listOf(InstallationDomains.Check("new.dev", detail = "new.dev does not resolve"))))
        assertEquals("Moving to new.dev: no DNS record yet" to Tone.Warning, d.moveNote(false))
        assertNull(d.moveNote(true))
        assertFalse(d.waitsForYou)
    }

    @Test fun publishing() {
        val p = Publishing(canPublish = true, base = "x.servera.run", panel = "x.servera.run", connected = true, zones = listOf(Publishing.Zone("acme.dev"), Publishing.Zone("b.dev", "the token cannot")), addresses = listOf(Publishing.Address("web", "web.x.servera.run", moves = true), Publishing.Address("own", "shop.com")))
        assertEquals(Publishing.Step.Domain, p.step)
        assertEquals(listOf("servera.acme.dev", "web.acme.dev", "shop.com"), p.lines("acme.dev").map { it.address })
        assertEquals("%5B%7B%22a%22%3A1%7D%5D", escaped("""[{"a":1}]"""))
        assertEquals("The token cannot", p.copy(zones = p.zones.drop(1)).tokenProblem?.asSaid)
    }

    @Test fun channelNames() {
        val settings = NotificationSettings(listOf(Channel("1", "ops@a.dev", "email", target = "ops@a.dev", events = listOf("x"))), listOf("x", "y", "z"), listOf("x"), listOf("y"))
        val change = ChannelDraft(ChannelKind.Email, settings.channels[0], settings)
        assertEquals("on@a.dev", change.name(ChannelTarget(email = "on@a.dev")))
        assertTrue(change.changes(ChannelTarget(), null, ChannelScope.Problems).isEmpty())
        assertEquals("ops@a.dev 2", ChannelDraft(ChannelKind.Email, null, settings).name(ChannelTarget(email = "ops@a.dev")))
        assertEquals("example.com:81", ChannelKind.Webhook.name(ChannelTarget(url = "https://example.com:81/a"), emptyList()))
    }

    @Test fun coverage() {
        val now = Instant.parse("2026-01-10T12:00:00Z")
        val fine = BackedUp("database", "p", "shop", name = "postgres", schedule = "0 3 * * *", running = true, lastAt = Instant.parse("2026-01-10T03:00:00Z"), elsewhere = true)
        val rows = Covered.all(listOf(fine, fine.copy(kind = "volume", name = "files", error = "pg_dump: error: x FATAL:  the disk is full"), fine.copy(name = "old", lastAt = Instant.parse("2026-01-02T03:00:00Z"))), true, now)
        assertEquals(listOf("files", "old", "postgres"), rows.map { it.item.name })
        assertEquals("The disk is full", rows[0].note)
        assertEquals(CoverageSummary("Databases and volumes", "All 3", "The last backup of files in shop failed", Tone.Danger), CoverageSummary.of(rows))
    }

    @Test fun news() {
        val notes = "## Added\n\n- **Functions.** A service can be\n  a function. See [docs](docs/a.md).\n- Short one\n\n## Security\n- **A hole:** closed.\n\n## Upgrade notes\n- Nothing to do.\n- Back up `x` first."
        val news = ReleaseNews.of(listOf(Release("v1.0.0", notes, url = "https://github.com/a/b/releases/tag/v1.0.0")))
        assertEquals(listOf("A hole", "Functions", "Short one"), news.items.map { it.title })
        assertEquals("A service can be a function. See [docs](https://github.com/a/b/blob/v1.0.0/docs/a.md).", news.items[1].text)
        assertEquals(listOf("Back up `x` first."), news.before)
        assertTrue(news.items[0].security)
    }

    @Test fun standing() {
        val v = RunningVersion("v1.0.0", checkEnabled = true, checkedAt = Instant.EPOCH)
        assertEquals(UpgradeStanding.Current, UpgradeStanding.of(v, UpgradeState()))
        val failed = UpgradeState(status = UpgradeState.Status("rolled-back", "v1.1.0", "v1.0.0", log = "x"))
        assertEquals(UpgradeStanding.Failed("v1.1.0", "It did not start, so Servera went back to 1.0.0 by itself. Nothing is lost.", "x"), UpgradeStanding.of(v, failed))
        assertEquals(UpgradeStanding.Upgrading("v1.1.0", false), UpgradeStanding.of(v, UpgradeState(plan = UpgradeState.Plan("servera", "v1.1.0", startedAt = Instant.now()))))
        assertEquals(UpgradeStep.Backup, UpgradeStep.of(UpgradeState(status = UpgradeState.Status("running", step = "backing up")), false, "v1.1.0"))
    }

    @Test fun storage() {
        val b2 = StorageTarget(JSONValue.parse("""{"type":"s3","prefix":"servera","s3":{"endpoint":"s3.eu-central-003.backblazeb2.com","bucket":"b","accessKey":"a","secretKey":"********"}}"""))
        assertEquals("Backblaze B2", b2.name)
        assertEquals("b/servera", b2.detail)
        val draft = StorageDraft.of(b2)
        assertEquals("eu-central-003", draft.place)
        assertTrue(draft.keepsSecret(b2) && !draft.moves(b2) && !draft.needsTrust)
        assertTrue(draft.copy(bucket = "c").moves(b2))
        assertEquals("u1", StorageDraft().host("u1.your-storagebox.de").user)
        assertEquals(true, StorageDraft(StorageProvider.S3).endpoint("http://minio:9000/").insecure)
        assertFalse("hunter2" in "${StorageDraft(password = "hunter2")}")
    }

    @Test fun kit() {
        val text = RecoveryKey("AGE-SECRET-KEY-1", "age1x").kit(null, "a.dev", Instant.parse("2026-01-02T03:04:05Z"))
        assertTrue(text.startsWith("SERVERA RECOVERY KIT\na.dev · made 2026-01-02\n\nKeep"))
        assertTrue("\nAGE-SECRET-KEY-1\n" in text && "\n   Public key: age1x\n" in text)
        assertFalse("AGE" in "${RecoveryKey("AGE-SECRET-KEY-1", "x")}")
    }

    // Administrators

    /** One who has to stay says why. */
    @Test fun administratorsWhoStay() {
        fun person(name: String, more: String = "") = """{"userId":"${UUID.randomUUID()}","name":"$name","email":"${name.lowercase()}@example.com"$more}"""
        val all = Json.api.decodeFromString<Administrators>("""{"administrators":[${person("Ada", ""","needed":true""")},${person("Bob", ""","disabled":true""")}],"people":[${person("")}]}""")
        assertEquals(listOf("Nobody else has a password or a passkey", null), all.administrators.map { PeopleRules.kept(it, 2) })
        assertEquals("The only administrator", PeopleRules.kept(all.administrators[0], 1))
        assertEquals(true to "@example.com", all.administrators[1].disabled to all.people[0].who)
    }

    @Test fun demoHasTwoAdministrators() = runBlocking {
        val all = APIClient(Demo.SERVER, null).administrators()
        assertEquals(2 to 1, all.administrators.size to all.people.size)
    }

    @Test fun asksForOneAdministrator() {
        val id = UUID(0, 7)
        val sent = requests(204 to "", 404 to """{"error":"no"}""", 409 to """{"error":"an administrator who can sign in has to remain"}""") { client ->
            client.addAdministrator(id)
            // Somebody else was quicker: it is as it was asked for.
            client.removeAdministrator(id)
            assertEquals(409, (runCatching { client.removeAdministrator(id) }.exceptionOrNull() as APIError).status)
        }
        assertEquals(listOf("PUT /settings/administrators/$id {}") + List(2) { "DELETE /settings/administrators/$id" }, sent)
    }

    @Test fun saysWhoAdministers() {
        val (ada, bob) = UUID(0, 1) to UUID(0, 2)
        fun says(action: String, whom: UUID, person: String) = LogWords.sentence(Json.api.decodeFromString(
            """{"id":"${UUID.randomUUID()}","at":"2026-01-02T03:04:05Z","actor":{"id":"$ada","kind":"user","name":"Ada"},"action":"signin.administrator.$action","targetKind":"user","targetId":"$whom","person":"$person"}""",
        ))
        assertEquals("made Bob an administrator of the installation", says("add", bob, "Bob"))
        assertEquals("made someone an administrator of the installation", says("add", bob, ""))
        assertEquals("removed Bob as an administrator of the installation", says("remove", bob, "Bob"))
        assertEquals("stopped being an administrator of the installation", says("remove", ada, "Ada"))
    }
}
