package build.servera.core.database

import build.servera.core.Format
import build.servera.core.Id
import build.servera.core.Json
import build.servera.core.Time
import build.servera.core.service.parts
import build.servera.core.service.upper
import kotlinx.serialization.DeserializationStrategy
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.JsonContentPolymorphicSerializer
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.jsonObject
import java.time.Duration
import java.time.Instant
import java.time.LocalDate
import java.time.ZoneId
import java.time.format.DateTimeParseException

/** How long the release a database runs is supported, from the version catalog (ADR 0029). */
@Serializable
data class SupportWindow(val cycle: String = "", val state: String = "unknown", val eol: String? = null) {
    data class Said(val text: String, val ends: Boolean)

    /** How long the release gets security fixes, and whether that is a reason to act: from half a year before the end. */
    val words: Said? get() {
        if (eol == null || state == "unknown") return null
        val date = try { LocalDate.parse(eol.take(10)) } catch (_: DateTimeParseException) { return null }
        val day = Format.date(date.atTime(12, 0).atZone(ZoneId.systemDefault()).toInstant())
        return when (state) {
            "supported" -> Said("Security fixes until $day", false)
            "ended" -> Said("No security fixes since $day", true)
            else -> Said("Security fixes end on $day", true)
        }
    }
}

/** What a running database says it is (GET /services/{id}/database/version): one of five shapes, told apart by their fields. */
@Serializable(DatabaseVersionSerializer::class)
sealed interface DatabaseVersion {
    /** "PostgreSQL 17.12", "Valkey 9.0.1" */
    val name: String
    val image: String?
    val support: SupportWindow?
}

@Serializable
data class PostgresVersion(
    val major: String = "", val version: String = "", override val image: String = "", val serveraImage: Boolean = false, val collation: String = "",
    val codePoint: Boolean = false, val keepLocale: String = "", val sizeBytes: Long = 0, val freeBytes: Long = 0, val needBytes: Long = 0,
    val targets: List<String> = emptyList(), val updateImage: String = "", val rebuild: Rebuild? = null, override val support: SupportWindow? = null,
) : DatabaseVersion {
    override val name: String get() = "PostgreSQL $version"
    /** There is a newer version to go to; else only the image or the sorting can change. */
    val goesUp: Boolean get() = targets.any { it != major }

    /** Why a rebuild cannot begin yet, and the row of the settings where that is seen to. */
    data class Held(val why: String, val show: String)
    fun heldBack(hasStandby: Boolean): Held? = when {
        // Its copy would go on following the old data.
        hasStandby -> Held("Remove its standby first, and add it again after.", "Standby")
        freeBytes in 1 until needBytes -> Held("The volume has ${Format.bytes(freeBytes)} free, and the copy needs ${Format.bytes(needBytes)}.", "Volume")
        else -> null
    }
}

@Serializable
data class RedisVersion(
    val server: String = "", val version: String = "", override val image: String? = null, val modules: List<String> = emptyList(), val updateImage: String = "",
    override val support: SupportWindow? = null,
) : DatabaseVersion {
    override val name: String get() = "${if (server == "redis") "Redis" else "Valkey"} $version"
    /** Valkey's bundle has modules that an older image lacks. */
    val bringsModules: Boolean get() = "bundle" in updateImage && modules.none { it != "ldap" }
}

@Serializable
data class MySQLVersion(
    val flavor: String = "", val version: String = "", override val image: String? = null, val upgrades: List<String> = emptyList(), override val support: SupportWindow? = null,
) : DatabaseVersion {
    val product: String get() = if (flavor == "mariadb") "MariaDB" else "MySQL"
    override val name: String get() = "$product $version"
}

@Serializable
data class MongoVersion(
    val version: String = "", override val image: String? = null,
    /** The release whose format the data is in: older than the server's until its upgrade is finished. */
    val compatibility: String = "",
    val upgrades: List<String> = emptyList(), override val support: SupportWindow? = null,
) : DatabaseVersion {
    override val name: String get() = "MongoDB $version"
    /** "9.0" while the data of a MongoDB 9.0.9 is still in an older format: the upgrade to finish. */
    val unfinished: String? get() = version.split(".").take(2).joinToString(".").takeIf { it != compatibility }
}

/** An upgrade on the data as it is: what it can go to, and what the deploy does after the backup. */
class InPlaceUpgrade private constructor(val product: String, val upgrades: List<String>, private val does: (to: String) -> List<String>) {
    constructor(v: MySQLVersion) : this(v.product, v.upgrades, { listOf("It restarts on ${v.product} $it and converts its data.", "The only way back is that backup, in a new database.") })
    constructor(v: MongoVersion) : this("MongoDB", v.upgrades, { listOf("It restarts on MongoDB $it, with its data as it is.", "You can go back to ${v.compatibility} until you finish the upgrade.") })

    fun steps(to: String): List<String> = listOf("Nothing changes until you deploy it.", "Then it is backed up first.") + does(to)
}

/** A MongoDB of a server from before its versions, which says less and offers nothing. */
@Serializable
data class OtherVersion(val version: String = "", override val image: String? = null, override val support: SupportWindow? = null) : DatabaseVersion {
    override val name: String get() = "MongoDB $version"
}

internal object DatabaseVersionSerializer : JsonContentPolymorphicSerializer<DatabaseVersion>(DatabaseVersion::class) {
    override fun selectDeserializer(element: JsonElement): DeserializationStrategy<DatabaseVersion> = element.jsonObject.let {
        when {
            "targets" in it -> PostgresVersion.serializer()
            "flavor" in it -> MySQLVersion.serializer()
            "compatibility" in it -> MongoVersion.serializer()
            "modules" in it -> RedisVersion.serializer()
            else -> OtherVersion.serializer()
        }
    }
}

/** An image of a database in words. */
object DatabaseImage {
    private val names = listOf("valkey" to "Valkey", "redis" to "Redis", "mariadb" to "MariaDB", "mysql" to "MySQL", "mongo" to "MongoDB", "postgres" to "PostgreSQL")

    /** "Valkey 9" from "valkey/valkey-bundle:9-alpine" */
    fun name(image: String): String {
        val split = parts("""^(.*?)(?::([^:/]*))?$""", image.substringBefore("@"))
        val path = split?.get(1).orEmpty()
        val name = names.firstOrNull { it.first in path }?.second ?: return path
        return listOfNotNull(name, split?.get(2)?.let { parts("""^\d+(\.\d+)*""", it)?.get(0) }).joinToString(" ")
    }

    /** "0.9.1 → 0.9.2" from two builds of Servera's image ("servera-postgres:17-0.9.1") */
    fun change(from: String, to: String): String {
        fun build(image: String) = parts(""":\d+-(.+)$""", image.substringBefore("@"))?.get(1)
        val next = build(to) ?: return name(to)
        return build(from)?.let { "$it → $next" } ?: next
    }

    private val modules = mapOf("json" to "JSON", "rejson" to "JSON", "search" to "Search", "bf" to "Bloom filters", "ldap" to "LDAP", "timeseries" to "Time series", "vectorset" to "Vector sets")
    fun module(id: String): String = modules[id.lowercase()] ?: id
}

/** A rebuild of a Postgres into another version, image or sorting (ADR 0027). */
@Serializable
data class Rebuild(
    val id: String? = null, val status: String = "", val step: String = "", val detail: String = "", val doc: Doc = Doc(),
    val switchedAt: Time? = null, val finishedAt: Time? = null,
) {
    @Serializable
    data class Doc(
        val fromMajor: String = "", val fromVersion: String? = null, val toMajor: String = "", val sizeBytes: Long = 0, val tables: Int = 0, val rows: Long = 0,
        /** Why it failed, while the old data takes no writes all the same. */
        val readOnly: String? = null,
    )

    /** The rebuild in words. */
    sealed interface State {
        /** `done`: how many of its steps are behind. */
        data class Running(val title: String, val step: String, val done: Int) : State
        /** It runs on the new data, and the old is kept until someone says that all is well. */
        data class Switched(val title: String, val text: String, val problem: String?) : State
        /** `after`: what it did to the database, where the reason does not say it. */
        data class Failed(val text: String, val why: String, val after: String?) : State
    }

    val upgrades: Boolean get() = doc.fromMajor != doc.toMajor
    /** "upgrade" or "rebuild". */
    val what: String get() = if (upgrades) "upgrade" else "rebuild"
    /** It copies, counts, switches or goes back. */
    val isWorking: Boolean get() = status == "running" || status == "switched" && step.isNotEmpty()

    /** A failure is told for three days; then the database has long been running as before. */
    fun state(now: Instant = Instant.now()): State? {
        if (isWorking) {
            val (done, words) = when (step) {
                "checking" -> 0 to "Checking the image"
                "read-only" -> 0 to "Pausing writes"
                "copying" -> 1 to "Copying every database. Reads work, writes wait."
                "verifying" -> 2 to "Counting the rows on both sides. Reads work, writes wait."
                "switching" -> 3 to "Restarting on the copy"
                "rolling-back" -> 0 to "Restarting on the old data"
                else -> 0 to "Starting"
            }
            return State.Running(if (step == "rolling-back") "Going back" else if (upgrades) "Upgrading to ${doc.toMajor}" else "Rebuilding", words, done)
        }
        if (status == "switched") {
            val rows = if (doc.rows > 0) "All ${rows(doc.rows)} are there. " else ""
            return State.Switched(if (upgrades) "Upgraded from ${doc.fromVersion ?: doc.fromMajor}" else "Rebuilt ${Format.ago(switchedAt, now)}", "${rows}The old data stays until you finish.", detail.ifEmpty { null })
        }
        if (status == "failed" && finishedAt != null && Duration.between(finishedAt, now) < Duration.ofDays(3)) {
            val why = detail.removeSuffix(".")
            // Where it takes no writes yet, or going back failed too, it does not run as before, and the reason says so.
            val after = if (!doc.readOnly.isNullOrEmpty() || "runs as before" in why || "going back failed" in why) null else "The database runs as before."
            return State.Failed(listOfNotNull("The $what failed ${Format.ago(finishedAt, now)}: $why.", after).joinToString(" "), "${upper(why)}.", after)
        }
        return null
    }

    companion object {
        fun rows(n: Long): String = "${Format.count(n)} ${if (n == 1L) "row" else "rows"}"

        /** What a rebuild does, in order. While it does, the same lines tick one after another. */
        fun steps(size: Long, counted: String = "Every table is counted on both sides. If one differs, nothing changes."): List<String> = listOf(
            "Writes wait until it is done; reads keep working.", "Every database is copied (${Format.bytes(size)}), on the same volume.", counted,
            "It restarts on the copy, within seconds.", "The old data stays until you finish, so it can be put back.",
        )
    }
}

/** An extension the image of a Postgres has (ADR 0027). */
@Serializable
data class DatabaseExtension(
    val name: String, val version: String = "", val installed: String? = null, val comment: String? = null, val category: String = "",
    val preload: Boolean = false, val declared: Boolean = false,
) {
    /** Someone chose it, and it is there or comes with the next deploy. Every database has PL/pgSQL, and it cannot go. */
    val chosen: Boolean get() = (installed != null || declared) && name != "plpgsql"

    data class Shelf(val title: String, val items: List<DatabaseExtension>)

    companion object {
        /** What some are called by everyone but PostgreSQL. */
        private val also = mapOf("vector" to "pgvector", "age" to "cypher", "pg_trgm" to "trigram fuzzy", "timescaledb" to "timescale")
        /** What most databases reach for first. */
        private val popular = listOf("vector", "postgis", "pg_cron", "timescaledb", "pg_trgm", "pgcrypto", "uuid-ossp", "pg_stat_statements")
        /** The order categories are read in; what an image has beyond Servera's comes last, as Other. */
        private val categories = listOf(
            "AI & search", "Geography", "Time series & analytics", "Graph", "Jobs & partitions", "Monitoring & tuning", "Security", "Foreign data",
            "Languages & development", "Data types", "Other",
        )

        /** "vector and 3 more": whose names are worth the room, the popular ones first. */
        fun inShort(mine: List<DatabaseExtension>, wide: Boolean): String {
            if (!wide && mine.size > 1) return "${mine.size}"
            val names = mine.sortedWith(compareBy({ popular.indexOf(it.name).let { i -> if (i < 0) popular.size else i } }, { it.name })).map { it.name }
            return if (names.size > 2) "${names[0]} and ${names.size - 1} more" else names.joinToString(", ").ifEmpty { "None" }
        }

        /**
         * The list under its headings: those in `first`, then the popular ones, then the rest by category. A
         * search leaves the popular ones where they belong.
         */
        fun shelves(all: List<DatabaseExtension>, first: Set<String>, text: String): List<Shelf> {
            val wanted = text.trim().lowercase()
            val found = all.filter { e ->
                e.name != "plpgsql" && (wanted.isEmpty() || listOf(e.name, e.comment.orEmpty(), e.category, also[e.name].orEmpty()).any { wanted in it.lowercase() })
            }
            val (mine, rest) = found.partition { it.name in first }
            val best = if (wanted.isEmpty()) popular.mapNotNull { name -> rest.firstOrNull { it.name == name } } else emptyList()
            // A name that starts with what is typed is most likely the one that is meant.
            fun ordered(some: List<DatabaseExtension>) = some.sortedWith(compareBy({ wanted.isEmpty() || !it.name.startsWith(wanted) }, { it.name }))
            val others = (rest - best.toSet()).groupBy { if (it.category in categories) it.category else "Other" }
            return (listOf(Shelf("Installed", ordered(mine)), Shelf("Popular", best)) + categories.map { Shelf(it, ordered(others[it].orEmpty())) }).filter { it.items.isNotEmpty() }
        }
    }
}

/** A reset of a database's password, as far as it is (GET /services/{id}/database/password-rotation). */
@Serializable
data class PasswordRotation(val status: String = "", val steps: List<String>? = null, val error: String? = null, val startedAt: Time? = null, val finishedAt: Time? = null)

/** PgBouncer beside a Postgres (ADR 0062). */
@Serializable
data class DatabasePooling(val enabled: Boolean = false, val poolSize: Int? = null) {
    val size: Int get() = poolSize?.takeIf { it > 0 } ?: USUAL

    companion object {
        const val USUAL = 20
        val range = 1..1000
        /** By fives, on fives: 20, 25, 30. */
        fun moved(now: Int, up: Boolean): Int = (if (up) now / 5 * 5 + 5 else (now - 1) / 5 * 5).coerceIn(range)
    }
}
