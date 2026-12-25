package build.servera.core.add

import java.text.Normalizer
import java.time.Instant
import java.util.concurrent.ConcurrentHashMap
import kotlin.math.abs
import kotlin.math.min

/** The ways to start, in the one order they have everywhere, and what else people call each of them. */
enum class AddChoice(val raw: String, private val said: String, val words: String) {
    Git("git", "Git Repository", "github gitlab gitea forgejo codeberg repo source code push branch app website static dockerfile nextjs next js react vue svelte astro remix nuxt express django flask fastapi rails laravel spring java rust"),
    Folder("folder", "Folder", "directory upload zip archive drop drag local computer files website static html project"),
    Prompt("prompt", "Your AI Agent", "claude cursor codex copilot gemini windsurf mcp vibe prompt"),
    Database("database", "Database", "db data store"),
    Template("template", "Template", "apps catalogue ready made one click self hosted stack"),
    Image("image", "Container Image", "docker registry hub ghcr"),
    Function("function", "Function", "serverless lambda edge worker webhook endpoint api code script"),
    Cron("cron", "Cron Job", "schedule scheduled task timer periodic nightly hourly"),
    Bucket("bucket", "Bucket", "s3 storage object files uploads images minio r2"),
    Compose("compose", "Compose File", "docker yaml yml stack import"),
    Railway("railway", "Move from Railway", "import migrate migration"),
    Dokploy("dokploy", "Move from Dokploy", "import migrate migration"),
    Empty("empty", "Empty Service", "blank nothing scratch");

    /** At home the last way to start with nothing is a project, in a project it is a service. */
    fun name(home: Boolean): String = if (this == Empty && home) "Empty Project" else said
}

/** What a text may mean. */
sealed interface AddFound {
    data class Repo(val ref: AddRepoRef, val known: AddRepo?) : AddFound
    data class Image(val image: String) : AddFound
    data class Compose(val content: String?, val url: String?, val image: String?) : AddFound
    data class Choice(val choice: AddChoice) : AddFound
    data class Database(val database: AddDatabase, val version: String?) : AddFound
    data class Template(val template: AddTemplate) : AddFound
    data class Function(val runtime: AddRuntime) : AddFound
    data object Prompt : AddFound
}

/**
 * Finds what is meant by what is typed, among everything there is to add (web/src/features/add/find.ts, whose
 * cases AddFindTest holds this to).
 */
object AddFind {
    // How well a word fits: the name itself, then how it begins, then a word inside it, then what else it is
    // called, then what is said of it, then what a product of its kind is called elsewhere.
    private const val EXACT = 900.0
    private const val STARTS = 800.0
    private const val WORD = 700.0
    private const val CALLED = 600.0
    private const val ABOUT = 500.0
    private const val KIN = 420.0
    private const val INSIDE = 400.0
    /** A sentence is work for an agent, unless something here answers most of it. */
    private const val SENTENCE = 350.0

    /** Small letters without accents, words apart: "Uptime-Kuma" and "uptime kuma" are one name. */
    fun fold(text: String): String = buildString {
        var gap = false
        Normalizer.normalize(text.lowercase(), Normalizer.Form.NFD).codePoints().forEach { c ->
            when (Character.getType(c).toByte()) {
                Character.NON_SPACING_MARK, Character.COMBINING_SPACING_MARK, Character.ENCLOSING_MARK -> {}
                Character.UPPERCASE_LETTER, Character.LOWERCASE_LETTER, Character.TITLECASE_LETTER, Character.MODIFIER_LETTER, Character.OTHER_LETTER,
                Character.DECIMAL_DIGIT_NUMBER, Character.LETTER_NUMBER, Character.OTHER_NUMBER -> {
                    if (gap && isNotEmpty()) append(' ')
                    gap = false
                    if (c == 'ı'.code) append('i') else appendCodePoint(c)
                }
                else -> gap = true
            }
        }
    }

    /** Words that say nothing about what is wanted. */
    private val saysNothing = (
        "a add alternative an and any app application best build can create deploy for free from get good have host hosted hosting i in install into is it launch lets like make me my need " +
            "new of on open or our place put run self server service set simple site software some something source start system that the this to tool up us use want we where which with your"
        ).split(" ").toSet()

    /** The products people know, and how the catalogue speaks of their kind. */
    private val kinds = mapOf(
        "1password" to "password manager", "airtable" to "no code database", "algolia" to "search engine", "asana" to "project management",
        "auth" to "single sign on", "auth0" to "single sign on", "authentication" to "single sign on", "bitly" to "url shortener",
        "chatgpt" to "chat with", "commerce" to "sales", "clerk" to "single sign on", "cms" to "publishing", "confluence" to "wiki",
        "datadog" to "monitoring", "discord" to "team chat", "docusign" to "sign documents", "dropbox" to "files calendars", "ecommerce" to "sales",
        "elasticsearch" to "search engine", "erp" to "sales", "evernote" to "notes", "excel" to "spreadsheet", "feedly" to "feed", "gpt" to "chat with",
        "helpdesk" to "shared inbox", "heroku" to "github", "ifttt" to "automation", "intercom" to "shared inbox", "jira" to "issue tracking",
        "lastpass" to "password manager", "launchdarkly" to "feature flags", "linear" to "project management", "links" to "url shortener",
        "login" to "single sign on", "looker" to "business intelligence", "mailchimp" to "newsletters", "medium" to "blogs", "miro" to "whiteboard",
        "mixpanel" to "web analytics", "notion" to "wiki", "okta" to "single sign on", "pinecone" to "vector database", "pingdom" to "uptime",
        "plausible" to "web analytics", "pocket" to "read it later", "posthog" to "web analytics", "quickbooks" to "invoicing", "scraper" to "crawler",
        "scraping" to "crawler", "shop" to "sales", "shopify" to "sales", "slack" to "team chat", "spotify" to "music", "sso" to "single sign on",
        "statuspage" to "status pages", "store" to "sales", "substack" to "newsletters", "supabase" to "postgres", "support" to "shared inbox",
        "tableau" to "business intelligence", "teams" to "team chat", "todo" to "tasks", "todoist" to "tasks", "trello" to "kanban", "vercel" to "github",
        "weaviate" to "vector database", "zapier" to "automation", "zendesk" to "shared inbox",
    )

    /** What else each database is called, and what it is. */
    private val databaseWords = mapOf(
        "postgres" to ("postgres pg psql" to "sql pgvector postgis timescaledb"),
        "valkey" to ("redis valkey" to "cache queue key value"),
        "redis" to ("redis" to "cache queue key value"),
        "mysql" to ("mysql" to "sql"),
        "mariadb" to ("mariadb" to "sql mysql"),
        "mongo" to ("mongo mongodb" to "nosql document"),
    )
    private val languages = mapOf(
        "bun" to "typescript javascript ts js", "node" to "nodejs typescript javascript ts js", "python" to "py", "deno" to "typescript javascript ts js", "go" to "golang",
    )
    private val every = Regex("""^\s*every(?:\s+\S*){1,3}$""", RegexOption.IGNORE_CASE)
    /** What is said beside a language when a function in it is meant: "python webhook". */
    private const val FUNCTION_WORDS = "function serverless lambda webhook endpoint api cron script handler code"

    /** Images people run by one word. */
    private val knownImages = ("nginx caddy httpd traefik haproxy rabbitmq memcached nats eclipse-mosquitto influxdb elasticsearch neo4j couchdb cassandra clickhouse adminer phpmyadmin drupal joomla " +
        "mediawiki tomcat registry sonarqube vault consul busybox alpine ubuntu debian").split(" ").toSet()

    private class Entry(
        /** What it is called, any of them. */
        val names: List<String>,
        /** What else it is called, or the kind of thing it is. */
        val words: String? = null,
        /** What is said of it. */
        val about: String? = null,
    )

    /** Where a word begins in a text; a word of one or two letters only counts whole ("go" is not "goals"). */
    private fun place(word: String, text: String?): Int? {
        val at = " ${text ?: return null} ".indexOf(if (word.length > 2) " $word" else " ${word.trim()} ")
        return at.takeIf { it >= 0 }
    }
    private fun has(text: String?, word: String) = place(word, text) != null

    /** "blogs" finds "blog", "invoice" finds "invoicing". */
    private fun forms(word: String) = listOf(word) + listOf("s", "e", "es", "ing").filter { word.endsWith(it) && word.length - it.length > 3 }.map { word.dropLast(it.length) }

    private fun fit(word: String, e: Entry): Double {
        if (word in e.names) return EXACT
        if (e.names.any { it.startsWith(word) }) return STARTS
        if (e.names.any { has(it, word) }) return WORD
        val all = forms(word)
        // "docker" is a container image before it is the beginning of "dockerfile".
        if (all.any { has(e.words, it) }) return CALLED + if (has(e.words, "$word ")) 3 else 0
        val within = word.length > 2 && e.names.any { word in it.replace(" ", "") }
        // What stands first in a description is what the thing is for.
        all.mapNotNull { place(it, e.about) }.minOrNull()?.let { return ABOUT - min(60.0, it / 2.0) + if (within) 40 else 0 }
        kinds[word]?.let { kind -> if (has(e.words, kind) || has(e.about, kind)) return KIN - min(10.0, (place(kind, e.about) ?: 0) / 10.0) }
        return if (within) INSIDE else 0.0
    }

    /** The words that say what is wanted; all of them, when none does. */
    private fun wanted(text: String): List<String> {
        val all = fold(text).split(" ").filter { it.isNotEmpty() }
        val words = all.filter { it.length > 1 || all.size == 1 }
        return words.filter { it !in saysNothing }.ifEmpty { words }
    }

    /** `partly`: it answers only some of what was typed. */
    private class Scored<out T>(val found: T, val score: Double, val partly: Boolean = false) {
        fun lifted(more: Double) = if (score > 0) Scored(found, score + more, partly) else this
    }

    /** How well an entry answers what was typed; with `partly`, also when it answers half of a sentence. */
    private fun <T> fit(found: T, whole: String, words: List<String>, e: Entry, partly: Boolean = false): Scored<T> {
        if (whole in e.names) return Scored(found, EXACT)
        val fits = words.map { fit(it, e) }
        val missed = fits.count { it == 0.0 }
        if (words.isEmpty() || missed > (if (partly) words.size / 2.0 else 0.0)) return Scored(found, 0.0)
        // Of two that answer as much, the one whose name begins so.
        return Scored(found, fits.sum() / words.size + if (e.names.any { it.startsWith(whole) }) 1 else 0, missed > 0)
    }

    /** The best first; what answers everything leaves no room for what answers half of it. */
    private fun <T> best(list: List<Scored<T>>): List<T> {
        val some = list.filter { it.score > 0 }
        val complete = some.any { !it.partly }
        return some.filter { !complete || !it.partly }.sortedByDescending { it.score }.map { it.found }
    }

    private val firstSentence = Regex("""^(.*?)(?:;|\. |$)""", RegexOption.DOT_MATCHES_ALL)
    private val keepsIn = Regex(""",? (?:on|over|with its data in) (?:\w+(?: with \w+)?(?:, | and ))*(?:Postgres|MySQL|MariaDB|MongoDB|SQLite|Redis|Valkey)\b[^,]*$""")

    /** Its first sentence without where it keeps its data: "blog" finds Ghost, "mysql" does not. */
    private fun purpose(description: String) = keepsIn.replace(firstSentence.find(description)?.groupValues?.get(1) ?: description, "")

    // What was folded is kept: the same few hundred descriptions are read with every letter typed.
    private val kept = ConcurrentHashMap<String, Entry>()

    /** The key of a saved one is an ID, which nobody types. */
    private fun named(t: AddTemplate) = listOfNotNull(fold(t.name), if (t.saved == null) fold(t.key) else null)
    private fun entry(t: AddTemplate) = kept.getOrPut("template:${t.key}:${t.name}:${t.description}") { Entry(named(t), fold(t.category), fold(purpose(t.description))) }
    private fun entry(d: AddDatabase) = kept.getOrPut("database:${d.key}") { Entry(listOf(fold(d.name), d.key) + databaseWords[d.key]?.first?.split(" ").orEmpty(), databaseWords[d.key]?.second) }
    private fun entry(r: AddRepo) = kept.getOrPut("repo:${r.fullName}:${r.connection.orEmpty()}") {
        val slash = r.fullName.indexOf('/').coerceAtLeast(0)
        Entry(listOf(fold(r.fullName.substring(slash)), fold(r.fullName)), fold("${r.fullName.substring(0, slash)} ${r.connection.orEmpty()}"))
    }
    private fun entry(c: AddChoice, home: Boolean) = Entry(listOf(fold(c.name(home))), c.words)

    private val version = Regex("""(?:^|[\s:@v])(\d+(?:\.\d+)*)""", RegexOption.IGNORE_CASE)
    private val fromVersion = Regex("""(^|[\s:@])v?\d.*$""", RegexOption.IGNORE_CASE)
    private val versionAfter = Regex("""[\s@]+v?\d.*$""", RegexOption.IGNORE_CASE)

    /** The versions of a database that answer what was typed: all of them, unless one was named. */
    private fun versions(database: AddDatabase, text: String): List<String?> {
        val all = database.versions
        if (all.isNullOrEmpty()) return listOf(null)
        val typed = version.find(text)?.groupValues?.get(1) ?: return all
        return all.filter { it == typed || it.startsWith("$typed.") || typed.startsWith("$it.") }.ifEmpty { all }
    }

    /** The databases a text names, each in the versions it can have; the newest of each when nothing is typed. */
    fun databases(databases: List<AddDatabase>, text: String): List<AddFound.Database> {
        fun newest(d: AddDatabase) = AddFound.Database(d, d.versions?.firstOrNull())
        if (text.isBlank()) return databases.map(::newest)
        val name = fold(fromVersion.replace(text, ""))
        val scored = databases.map { if (name.isEmpty()) Scored(it, 1.0) else fit(it, name, name.split(" "), entry(it)) }
        // "mysql" is MySQL; MariaDB, which only speaks like it, is for "sql". Which version is asked of the one named.
        val named = scored.filter { it.score >= STARTS }
        if (named.isEmpty()) return best(scored).map(::newest)
        return best(named).flatMap { database -> versions(database, text).map { AddFound.Database(database, it) } }
    }

    private fun byPush(repos: List<AddRepo>) = repos.sortedByDescending { it.pushedAt ?: Instant.MIN }

    /** The repositories whose name, or owner and name, has all that was typed; of equals the one pushed to last. */
    fun repos(repos: List<AddRepo>, text: String): List<AddRepo> {
        val whole = fold(text)
        return if (whole.isEmpty()) byPush(repos) else best(byPush(repos).map { fit(it, whole, whole.split(" "), entry(it)) })
    }

    /** The templates that answer a name or a need; all of them when nothing is typed. */
    fun templates(templates: List<AddTemplate>, text: String): List<AddTemplate> {
        val words = wanted(text)
        val whole = fold(text)
        return if (words.isEmpty()) templates else best(templates.map { fit(it, whole, words, entry(it), partly = true) })
    }

    private fun bare(repo: String) = AddGit.name(repo).removeSuffix(".git").lowercase()
    /** The repository of a connected account that an address or owner/name means. */
    fun known(repos: List<AddRepo>, repo: String): AddRepo? { val sought = bare(repo); return repos.firstOrNull { bare(it.source) == sought } }
    private fun found(r: AddRepo) = AddFound.Repo(AddRepoRef(r.source), r)

    /** Every reading of a repository, an image or a file whose shape was recognised. */
    private fun byShape(meant: List<AddMeaning>, text: String, all: AddCatalogue): List<AddFound> {
        // "postgres:16" is the database, with its backups, before it is an image like any other.
        val first = meant[0]
        val asDatabase = if (first is AddMeaning.Image && "/" !in first.name) databases(all.databases, text) else emptyList()
        // "acme/sh" may be on its way to acme/shop.
        val typed = text.trim().lowercase()
        val onTheWay = if (first is AddMeaning.Repo && ":" !in typed) byPush(all.repos).filter { it.fullName.lowercase().startsWith(typed) && it.fullName.lowercase() != typed }.map(::found) else emptyList()
        val read = meant.map {
            when (it) {
                is AddMeaning.Repo -> AddFound.Repo(it.ref, known(all.repos, it.ref.repo))
                is AddMeaning.Image -> AddFound.Image(it.name)
                is AddMeaning.Compose -> AddFound.Compose(it.content, it.url, it.image)
            }
        }
        if ((read[0] as? AddFound.Repo)?.known != null) return read.take(1) + onTheWay
        return asDatabase + onTheWay + read
    }

    /**
     * What a text may mean, the likeliest first: what its shape says, then what has that name, then what
     * answers the need. The first is what Return does.
     */
    fun find(text: String, all: AddCatalogue, home: Boolean): List<AddFound> {
        if (text.isBlank()) return emptyList()
        val meant = AddUnderstand.read(text)
        if (meant.isNotEmpty()) return byShape(meant, text, all)

        val named = databases(all.databases, text)
        // A database and nothing else: "postgres", "redis 8".
        if (named.isNotEmpty() && fold(versionAfter.replace(text, "")) in entry(named[0].database).names) return named

        // "every ni", "weekdays at 8", "30 2 * * *": what is said is when.
        if (every.containsMatchIn(text) || text.trim().any { it.isWhitespace() } && AddSchedule.read(text) != null) return listOf(AddFound.Choice(AddChoice.Cron))

        val whole = fold(text)
        val typed = whole.split(" ")
        // "home-assistant" is one name: all of it counts, and what answers half of it is not meant.
        val image = text.trim().lowercase()
        val oneName = oneWord.containsMatchIn(image)
        val words = if (oneName) typed else wanted(text)
        val scored: List<Scored<AddFound>> = AddChoice.entries.map { fit(AddFound.Choice(it), whole, words, entry(it, home)).lifted(2.0) } +
            all.templates.map { fit(AddFound.Template(it), whole, words, entry(it), partly = !oneName).lifted(1.0) } +
            named.map { Scored(it, CALLED + 1) } +
            all.runtimes.map { Scored(AddFound.Function(it), function(it, words)) } +
            byPush(all.repos).map { fit(found(it), whole, typed, entry(it)) }
        var results = best(scored).ifEmpty { guesses(words, all) }
        // A sentence, or a wish that nothing answers whole, is work for an agent: before what answers half of it.
        if (!oneName && (typed.size > 3 || words.size > 1 && scored.none { it.score > 0 && !it.partly })) {
            val half = words.size > 2 && scored.all { it.score < SENTENCE }
            results = if (half) listOf(AddFound.Prompt) + results else results + AddFound.Prompt
        }
        if (results.isNotEmpty()) return results
        // One word nothing here is called: an image, before it is a wish.
        if (!oneName) return listOf(AddFound.Prompt)
        return if (image in knownImages) listOf(AddFound.Image(image)) else listOf(AddFound.Image(image), AddFound.Prompt)
    }

    private val oneWord = Regex("^[a-z0-9][a-z0-9._-]*$")

    /**
     * Whether the first answer stays the first, whatever repositories there are: what a text is by its shape or
     * its name does, what only answers to it does not.
     */
    fun isCertain(text: String, first: AddFound?): Boolean {
        val typed = fold(text)
        return when (first) {
            null -> false
            is AddFound.Template -> named(first.template).any { it.startsWith(typed) }
            is AddFound.Choice -> fold(first.choice.name(false)).startsWith(typed) || AddSchedule.read(text) != null
            AddFound.Prompt -> typed.split(" ").size > 3
            else -> true
        }
    }

    /** A function needs its language said; words like "api" beside it only make it surer. */
    private fun function(r: AddRuntime, words: List<String>): Double {
        val names = listOf(r.key) + languages[r.key]?.split(" ").orEmpty()
        val language = words.firstOrNull { w -> w in names || w.length > 3 && names.any { it.startsWith(w) } } ?: return 0.0
        if (words.any { it != language && it !in names && !has(FUNCTION_WORDS, it) }) return 0.0
        return if (r.key == language) EXACT else CALLED
    }

    /** For words that found nothing: what is spelled almost so. */
    private fun guesses(words: List<String>, all: AddCatalogue): List<AddFound> {
        fun near(names: List<String>) = words.all { w -> w.length > 3 && names.any { n -> (w.length - 1..w.length + 1).any { it <= n.length && oneSlip(w, n.take(it)) } } }
        return all.databases.filter { near(entry(it).names) }.map { AddFound.Database(it, it.versions?.firstOrNull()) } +
            all.templates.filter { near(entry(it).names) }.map { AddFound.Template(it) } +
            AddChoice.entries.filter { near(fold(it.name(false)).split(" ")) }.map { AddFound.Choice(it) }
    }

    /** The same word but for one wrong, missing, doubled or swapped letter. */
    private fun oneSlip(a: String, b: String): Boolean {
        if (abs(a.length - b.length) > 1) return false
        val same = a.commonPrefixWith(b).length
        val x = a.substring(same); val y = b.substring(same)
        if (x.drop(1) == y.drop(1) || x == y.drop(1) || x.drop(1) == y) return true
        return x.length > 1 && y.length > 1 && x[0] == y[1] && x[1] == y[0] && x.drop(2) == y.drop(2)
    }

    /** As much as fits beside a name on one line. */
    private const val SHORT = 56
    private val brackets = Regex(""" \([^)]*\)""")
    private val article = Regex("^(?:An?|The) (.)")
    private val addsOn = Regex("""^(?:a|an|and|as|behind|edited|for|in|on|over|signing|so|synced|that|the|to|where|with)\b""")
    private val keepsAt = Regex(" (?:on|over) (?:Postgres|MySQL)$")
    private val cut = Regex(" (?:across|as|by|for|in|on|over|that|with) ")

    /** A template's description in the few words that stand beside its name; its category, when there are none. */
    fun inShort(t: AddTemplate): String {
        var said = brackets.replace(purpose(t.description), "").substringBefore(':').removeSuffix(".")
        article.find(said)?.let { said = it.groupValues[1].uppercase() + said.drop(it.value.length) }
        val parts = said.split(", ")
        // The first clause with the whole of its list: "Scan, OCR, tag and search …", but not "…, with a form builder".
        val list = parts.drop(1).takeWhile { !addsOn.containsMatchIn(it) }
        val clause = keepsAt.replace((parts.take(1) + list).joinToString(", "), "")
        if (clause.length <= SHORT) return clause
        return cut.findAll(clause).lastOrNull { it.range.first <= SHORT }?.let { clause.substring(0, it.range.first) } ?: t.category
    }
}
