package build.servera.core.backups

import build.servera.core.service.has
import build.servera.core.service.parts
import build.servera.core.service.upper
import build.servera.core.service.without

/**
 * Why a backup, a restore or an import failed, in words a person can act on. The server passes on what the
 * database's own tools printed; what nobody has put into words yet stays as they wrote it. The same words as
 * the dashboard's (web/src/features/backups/reasons.ts).
 */
object BackupReason {
    private class Known(val pattern: String, val says: (List<String?>) -> String)

    private fun known(pattern: String, says: (List<String?>) -> String) = Known("(?i)$pattern", says)

    private const val REFUSED = "password authentication failed|access denied for user|authentication failed|WRONGPASS|NOAUTH"

    /** The database itself, and the server it stands on. */
    private val here = listOf(
        known("no space left on device") { "The server’s disk is full. Make room on it, then try again." },
        known(REFUSED) { "The database refuses the password in its variables: it was changed in only one of the two places." },
        known("system is starting up") { "The database was still starting." },
        known("system is shutting down") { "The database was stopping." },
        known("system is in recovery mode") { "The database had crashed and was recovering." },
        known("""no such container|container \S+ is not running""") { "It was stopped or deployed again meanwhile." },
        known("connection refused|can't connect to|could not connect") { "The database did not answer." },
        known("""extension "([^"]+)" is not available|could not access file "(?:\${'$'}libdir/)?([^"]+)"""") {
            "The extension ${it[1] ?: it[2].orEmpty()} is missing in the database’s image."
        },
        known("""exit(?:ed with code)? 137\b""") { "It was stopped from outside, most likely for lack of memory." },
        known("dump produced no data") { "It came out empty." },
        known("deadline exceeded") { "It took too long and was stopped." },
        known("^node is offline$") { "Its server is offline." },
    )

    /** The database elsewhere that an import reads from. While it cannot be read, nothing here changes. */
    private val there = listOf(
        known("""translate host name "([^"]+)"|server host '([^']+)'|lookup (\S+?)(?: on \S+)?: no such host| at (\S+):\d+: name (?:does not resolve|or service not known)""") {
            "There is no server named ${it.drop(1).firstNotNullOfOrNull { name -> name }.orEmpty()}."
        },
        known(REFUSED) { "The other database refuses this user or password." },
        known("""database "([^"]+)" does not exist""") { "There is no database named ${it[1].orEmpty()} there." },
        known("""server version: (\d+)[^;]*; pg_dump version: (\d+)""") {
            "The other database is PostgreSQL ${it[1].orEmpty()}, this one ${it[2].orEmpty()}. It can only be copied into one that is as new."
        },
        known("""connection refused|can't connect to .*\((?:61|111)\)""") { "The other database refuses the connection. Check its address and its port." },
        known("time(?:d )?out|deadline exceeded|no route to host|network is unreachable|can't connect to|could not connect") {
            "The other database does not answer. Check its address, and that it lets this server in."
        },
    )

    private fun find(known: List<Known>, text: String): String? = known.firstNotNullOfOrNull { k -> parts(k.pattern, text)?.let(k.says) }

    /** Without what wraps a tool's own words: how it was called, and the number it ended with. */
    private fun bare(text: String) =
        text.without("""(?i)^(?:(?:(?:dump|restore|the archiver) exited with code \d+|restore failed|exit \d+|pg_\w+: error): *)+""")

    /** Why something failed. */
    fun of(text: String?): String {
        var error = text.orEmpty().trim()
        // MySQL's log is read like a backup, file by file.
        parts("""^replay the binary log: \S+\.\d+: the backup's (file|copy)""", error)?.let {
            error = (if (it[1] == "file") "a file of the log" else "the log's copy") + error.drop(it[0]!!.length)
        }
        parts("""^(.*elsewhere (?:could not|cannot) be read: )([\s\S]+)$""", error)?.let { (_, before, answer) ->
            return sentence(before + StorageProblem.reason(answer!!).replace(Regex("^The storage"), "the storage"))
        }
        find(here, error)?.let { return it }
        return sentence(StorageProblem.withoutFiles(bare(error))).ifEmpty { "The server gave no reason." }
    }

    /** Why data was not brought back, and whether what was there is certainly as it was. */
    data class Failure(val reason: String, val unchanged: Boolean)

    /** The safety backup, or the first look at the other database, failed: nothing was touched. */
    private const val UNTOUCHED = "^(nothing was changed|safety backup failed, nothing was copied|safety backup before restore failed, restore aborted|the backup of the current contents failed, so nothing was restored): "

    /** `kind` is backup, moment or import. */
    fun restore(kind: String, error: String): Failure {
        val begins = parts(UNTOUCHED, error)
        val text = error.drop(begins?.get(0).orEmpty().length)
        if (begins != null && begins[1] != "nothing was changed") return Failure("What it holds now could not be backed up first. ${of(text)}", true)
        // Its own address is this one's: what failed there is on the side that is written to.
        val other = if (kind == "import" && "\"127.0.0.1\"" !in text) find(there, text) else null
        return Failure(other ?: of(text), begins != null || other != null)
    }

    /** What keeps a copy from the storage elsewhere: most often the storage, else what is read here to copy it. */
    fun elsewhere(error: String): String = if (StorageProblem.of(error) == null) of(error) else StorageProblem.reason(error)

    private val schemes = mapOf(
        "postgres" to listOf("postgresql", "postgres"), "mysql" to listOf("mysql", "mariadb"),
        "mongo" to listOf("mongodb", "mongodb+srv"), "redis" to listOf("redis", "rediss", "valkey"),
    )

    /** What is wrong with the address of a database to import from, where that can be seen before it is asked. */
    fun address(address: String, engine: String, railway: String? = null): String? {
        val known = schemes[engine] ?: schemes.getValue("postgres")
        val (_, scheme, rest) = parts("""^([a-z+]+)://(.+)$""", address) ?: return "It begins with ${known[0]}://"
        if (scheme !in known) return "It begins with ${known[0]}://"
        val host = parts("""^(?:[^/?#]*@)?(\[[^\]]*\]|[^:/?#,]*)""", rest!!)?.get(1).orEmpty()
        return when {
            host.isEmpty() -> "It names no server"
            has("""(?i)^(localhost|127\.[\d.]+|\[::1\])$""", host) -> "$host is this database itself: enter an address its server can reach"
            has("""(?i)\.railway\.internal$""", host) -> "$host only works inside Railway${railway?.let { ": use $it" }.orEmpty()}"
            else -> null
        }
    }

    /**
     * The words the server's messages begin with when they do not begin with a name. A message that begins with
     * one of a service, a host or a field keeps it as it is written.
     */
    private const val OPENERS = """^(a|actor|add|already|an|another|approve|at|automatic|base|before|between|block|branch|cancel|cannot|category|change|check|checksum|choose|collection|commit|connect|connection|copy|could|cross-origin|databases|deploy|deployment|device|each|email|enter|environment|every|filters|final|from|give|grant|high|internal|invalid|it|its|joining|key|kind|login|missing|mode|name|names|no|not|nothing|one|only|paste|plain|point-in-time|previews|public|put|query|read|rebuilds|repo|requiring|restore|role|rows|say|send|set|setup|some|start|step|stop|streaming|table|test|that|the|there|these|this|threshold|token|too|traffic|turn|two-step|type|unknown|unreadable|until|update|upload|variable|wait|you|your)(?=[\s,:'’]|$)"""

    /** The server's message as a sentence on the screen (web/src/lib/sentence.ts). */
    fun sentence(message: String): String {
        val text = message.replace(Regex("""(?<=\p{L})'(?=\p{L})"""), "’")
        return if (has(OPENERS, text)) upper(text) else text
    }
}
