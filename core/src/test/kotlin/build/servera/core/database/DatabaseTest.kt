package build.servera.core.database

import build.servera.core.Json
import build.servera.core.Service
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.time.Instant
import java.util.UUID

/** What a database's service says of itself: how it is reached, what it runs, and what stands in for it. */
class DatabaseTest {
    private inline fun <reified T> read(json: String): T = Json.api.decodeFromString(json)
    private val now = Instant.parse("2026-12-22T14:00:00Z")

    private fun failure(detail: String, readOnly: String? = null): String {
        val doc = Rebuild.Doc("16", null, "17", 1, 1, 1, readOnly)
        return (Rebuild(status = "failed", detail = detail, doc = doc, finishedAt = now.minusSeconds(7200)).state(now) as Rebuild.State.Failed).text
    }

    /** A rebuild that was broken off leaves the database without writes until it can be reached. */
    @Test fun doesNotSayThatADatabaseWithoutWritesRunsAsBefore() {
        assertTrue(failure("agent disconnected; the database takes no writes until it can be reached", "agent disconnected").endsWith("takes no writes until it can be reached."))
        assertTrue(failure("agent disconnected").endsWith("agent disconnected. The database runs as before."))
        assertNull(Rebuild(status = "failed", finishedAt = now.minusSeconds(4 * 86_400)).state(now))
    }

    @Test fun tellsHowFarARebuildIs() {
        val doc = Rebuild.Doc("16", "16.4", "17", 1, 1, 1200)
        assertEquals(Rebuild.State.Running("Upgrading to 17", "Counting the rows on both sides. Reads work, writes wait.", 2), Rebuild(status = "running", step = "verifying", doc = doc).state(now))
        assertEquals(Rebuild.State.Running("Going back", "Restarting on the old data", 0), Rebuild(status = "switched", step = "rolling-back", doc = doc).state(now))
        assertEquals(Rebuild.State.Switched("Upgraded from 16.4", "All 1,200 rows are there. The old data stays until you finish.", null), Rebuild(status = "switched", doc = doc).state(now))
    }

    /** A MongoDB keeps its data in the older format until its upgrade is finished. An older server says nothing of that. */
    @Test fun mongoKeepsItsFormat() {
        fun mongo(version: String, compatibility: String) = read<DatabaseVersion>("""{"version": "$version", "image": "mongo:8.0", "compatibility": "$compatibility", "upgrades": []}""") as MongoVersion
        assertEquals(listOf("8.0", null, "9.0"), listOf(mongo("8.0.29", "7.0"), mongo("8.0.29", "8.0"), mongo("9.0.9", "8.3")).map { it.unfinished })
        assertEquals("MongoDB 8.0.29", mongo("8.0.29", "8.0").name)
        val old = read<DatabaseVersion>("""{"version": "8.3.18", "image": "mongo:8"}""")
        assertTrue(old is OtherVersion && old.name == "MongoDB 8.3.18")
    }

    /** The way back is not the same: MySQL converts its data, MongoDB leaves it until it is told. */
    @Test fun whatAnUpgradeDoes() {
        val first = listOf("Nothing changes until you deploy it.", "Then it is backed up first.")
        assertEquals(
            first + listOf("It restarts on MongoDB 9.0, with its data as it is.", "You can go back to 8.0 until you finish the upgrade."),
            InPlaceUpgrade(MongoVersion("8.0.29", compatibility = "8.0", upgrades = listOf("9.0", "8.3"))).steps("9.0"),
        )
        assertEquals(
            first + listOf("It restarts on MySQL 9.7 and converts its data.", "The only way back is that backup, in a new database."),
            InPlaceUpgrade(MySQLVersion("mysql", "8.4.9", upgrades = listOf("9.7"))).steps("9.7"),
        )
    }

    @Test fun tellsTheVersionsApart() {
        val postgres = read<DatabaseVersion>("""{"major":"17","version":"17.2","targets":["18","17"],"freeBytes":100,"needBytes":200,"support":{"state":"ending","eol":"2029-11-08"}}""")
        assertTrue(postgres is PostgresVersion && postgres.goesUp && postgres.name == "PostgreSQL 17.2")
        assertEquals(SupportWindow.Said("Security fixes end on 8 Nov 2029", true), postgres.support?.words)
        postgres as PostgresVersion
        assertEquals("Volume", postgres.heldBack(false)?.show)
        assertEquals("Standby", postgres.heldBack(true)?.show)
        assertNull(postgres.copy(freeBytes = 0).heldBack(false))
        assertEquals("Valkey 9.0.1", read<DatabaseVersion>("""{"server":"valkey","version":"9.0.1","modules":[]}""").name)
        assertEquals("MariaDB 11.4", read<DatabaseVersion>("""{"flavor":"mariadb","version":"11.4","upgrades":["11.8"]}""").name)
        assertEquals("MongoDB 8", read<DatabaseVersion>("""{"version":"8"}""").name)
    }

    @Test fun namesAnImage() {
        assertEquals("Valkey 9", DatabaseImage.name("valkey/valkey-bundle:9-alpine"))
        assertEquals("PostgreSQL 17", DatabaseImage.name("ghcr.io/servera-build/servera-postgres:17-0.9.1@sha256:abc"))
        assertEquals("ghcr.io/acme/db", DatabaseImage.name("ghcr.io/acme/db:1"))
        assertEquals("0.9.1 → 0.9.2", DatabaseImage.change("servera-postgres:17-0.9.1", "servera-postgres:17-0.9.2"))
    }

    private fun service(more: String = "") = read<Service>("""{"id":"${UUID.randomUUID()}","name":"db","slug":"db","kind":"database","template":"postgres"$more}""")

    @Test fun findsTheWaysToADatabase() {
        val variables = mapOf(
            "POSTGRES_USER" to "app", "POSTGRES_PASSWORD" to "p@ss:/w", "POSTGRES_DB" to "shop", "DATABASE_URL" to "postgresql://app:x@db.servera.internal:5432/shop",
            "DATABASE_POOL_URL" to "postgresql://app:p@ss:/w@db-pool.servera.internal:6432/shop", "SERVERA_TCP_PROXY_DOMAIN" to "tcp.example.com", "SERVERA_TCP_PROXY_PORT" to "30001",
        )
        val ways = DatabaseWay.all(service(), variables)
        assertEquals(listOf("Private", "Pooled", "Public"), ways.map { it.kind.label })
        assertEquals("db-pool.servera.internal" to "6432", ways[1].let { it.host to it.port })
        assertEquals("\${{db.DATABASE_URL}}", ways[0].reference)
        // A standby makes its address of the database's credentials, and is no variable of another service.
        val standby = DatabaseWay.all(service(""","standbyOf":"${UUID.randomUUID()}""""), variables - "DATABASE_URL")[0]
        assertEquals("postgresql://app:p%40ss%3A%2Fw@db.servera.internal:5432/shop", standby.url)
        assertNull(standby.reference)
        // Sealed: neither the password nor an address with it.
        val sealed = DatabaseWay.all(service(), emptyMap())[0]
        assertTrue(sealed.url == null && sealed.password == null && sealed.user == "postgres")
        assertEquals("postgresql://app:•••@db-pool.servera.internal:6432/shop", DatabaseWay.masked(variables.getValue("DATABASE_POOL_URL")))
    }

    @Test fun shelvesTheExtensions() {
        fun e(name: String, category: String = "Security", installed: String? = null) = DatabaseExtension(name, "1", installed, category = category)
        val all = listOf(e("plpgsql", installed = "1"), e("zeta", "Mine"), e("pgcrypto"), e("vector", "AI & search", "0.8"), e("pgaudit"))
        val shelves = DatabaseExtension.shelves(all, setOf("vector"), "")
        assertEquals(listOf("Installed" to listOf("vector"), "Popular" to listOf("pgcrypto"), "Security" to listOf("pgaudit"), "Other" to listOf("zeta")), shelves.map { it.title to it.items.map { e -> e.name } })
        assertEquals(listOf("Security"), DatabaseExtension.shelves(all, setOf("vector"), "pgc").map { it.title })
        assertEquals(listOf("Installed"), DatabaseExtension.shelves(all, setOf("vector"), "PGVECTOR").map { it.title })
        assertFalse(all[0].chosen)
        assertEquals("vector and 2 more", DatabaseExtension.inShort(listOf(e("pgaudit"), e("vector"), e("a")), true))
        assertEquals("3", DatabaseExtension.inShort(listOf(e("pgaudit"), e("vector"), e("a")), false))
        assertEquals("None", DatabaseExtension.inShort(emptyList(), false))
    }

    @Test fun saysHowTheStandbyIs() {
        assertEquals("In sync on attic", Standby("streaming", node = "attic", sync = "sync").says.value)
        assertTrue(Standby("streaming", node = "attic", lagBytes = 1024).says.let { it.busy && it.value == "Catching up on attic · 1 KB behind" })
        val away = Standby.Takeover(automatic = true, fresh = true, mode = "sync", voters = listOf(Standby.Voter(name = "a", voting = true), Standby.Voter(name = "b"), Standby.Voter(name = "c")))
        assertEquals(Standby.Takeover.Said("b and c cannot vote.", true), away.says(now))
        assertEquals("a, b and c decide together that the server is lost.", away.decides)
        assertEquals(Standby.Takeover.Said("Needs three servers.", false), Standby.Takeover(reason = "needs three servers").says(now))
        assertEquals("Most of the servers that decide cannot be reached from here for 5 min. They still decide among themselves.", away.copy(fresh = false, readAt = now.minusSeconds(300)).says(now)?.text)
    }

    @Test fun stepsAPoolByFives() {
        assertEquals(listOf(25, 25, 15, 20, 1, 1000), listOf(DatabasePooling.moved(20, true), DatabasePooling.moved(23, true), DatabasePooling.moved(20, false), DatabasePooling.moved(23, false), DatabasePooling.moved(3, false), DatabasePooling.moved(1000, true)))
    }
}
