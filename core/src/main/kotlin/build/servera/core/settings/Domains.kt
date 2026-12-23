package build.servera.core.settings

import build.servera.core.APIClient
import build.servera.core.Format
import build.servera.core.Id
import build.servera.core.Tone
import kotlinx.serialization.Serializable

/** Where the installation is, and where it is on its way to (GET /settings/domains, ADR 0095). */
@Serializable
data class InstallationDomains(
    val panel: String, val base: String, val panelUrl: String = "https://$panel", val free: Boolean = false, val fixed: Boolean = false, val tunnel: Boolean = false,
    val freeNameError: String? = null, val signInProviders: Int = 0,
    /** How many people's passkeys stop working when the dashboard moves (ADR 0111). */
    val passkeys: Int? = null,
    val move: Move? = null, val previous: Previous? = null, val todo: List<Todo>? = null,
) {
    @Serializable data class Record(val type: String, val name: String, val value: String)
    @Serializable data class Check(val host: String, val ok: Boolean = false, val detail: String = "")
    @Serializable
    data class Move(
        val panel: String, val base: String, val records: List<Record>? = null, val checks: List<Check>? = null, val proven: Boolean = false, val renames: Int = 0,
        val error: String? = null, val origin: String = "",
    )
    @Serializable data class Previous(val panel: String, val base: String)
    @Serializable
    data class Todo(val id: String, val state: String, val title: String, val detail: String = "", val items: List<String>? = null, val values: List<Value>? = null) {
        @Serializable data class Value(val label: String, val value: String)
    }

    /** A name a move brings, with the records it needs and how it stands. */
    data class NewName(val name: String, val records: List<Record>, val standing: NameStanding)

    /** A name that stays has its records already; it is listed only when it stopped answering, because the move waits for it. */
    val newNames: List<NewName>
        get() = buildList {
            val m = move ?: return@buildList
            fun records(name: String) = m.records.orEmpty().filter { it.name == name }
            val checks = m.checks.orEmpty()
            val panelCheck = checks.firstOrNull { it.host == m.panel }
            if (m.panel != panel) add(NewName(m.panel, records(m.panel), NameStanding.of(panelCheck)))
            else if (panelCheck != null && NameStanding.of(panelCheck).state == NameStanding.State.Wrong) add(NewName(m.panel, emptyList(), NameStanding.of(panelCheck)))
            if (m.base != base) add(NewName("*.${m.base}", records("*.${m.base}"), NameStanding.of(checks.firstOrNull { it.host != m.panel && it.host.endsWith(".${m.base}") })))
        }

    /** The installer asked for the move: it goes by itself once the names are ready, unless sign-in providers must learn the new address first. */
    val movesByItself: Boolean get() = move?.origin == "env" && (move.panel == panel || signInProviders == 0)
    /** It waits for a person: one that moves by itself does only when it could not. */
    val waitsForYou: Boolean get() = if (movesByItself) move?.error != null else move?.proven == true

    /** What the row of an address that is about to change says under it. */
    fun moveNote(services: Boolean): Pair<String, Tone>? {
        val m = move?.takeIf { if (services) it.base != base else it.panel != panel } ?: return null
        val name = if (services) "*.${m.base}" else m.panel
        // One reason for both: it stands under the first of them.
        if (movesByItself && m.error != null) return "Could not move to $name${if (services && m.panel != panel) "" else ": ${m.error}"}" to Tone.Danger
        if (m.proven && !movesByItself) return "Ready to move to $name" to Tone.Warning
        val why = newNames.firstOrNull { it.name == name }?.standing?.why
        return "Moving to $name${why?.let { ": $it" }.orEmpty()}" to Tone.Warning
    }

    val pending: Int get() = todo.orEmpty().count { it.state == "pending" }
    val oldNote: Pair<String, Tone>? get() = pending.takeIf { it > 0 }?.let { "${Format.plural(it, "thing still uses", "things still use")} them" to Tone.Warning }

    /** What the move does, a step each. */
    fun steps(servers: Int): List<String> = buildList {
        val m = move ?: return@buildList
        if (m.panel != panel) {
            val keys = (passkeys ?: 0) > 0
            add("The dashboard moves there, and this app with it. In a browser you sign in once at the new address${if (keys) ", with your password" else ""}.${if (servers > 1) " Your other servers follow by themselves." else ""}")
            if (keys) add("Passkeys made at $panel do not work there.")
        }
        if (m.base != base) add(
            if (m.renames > 0) "${Format.plural(m.renames, "service address changes", "service addresses change")} to ${if (m.renames == 1) "a name" else "names"} under *.${m.base}."
            else "New services get their addresses under *.${m.base}.",
        )
        add("The old addresses keep answering until you retire them, and you can move back.")
    }
}

/** What the server says about two names someone chose. */
@Serializable
data class DomainNamesCheck(val valid: Boolean = false, val problems: List<Wrong>? = null, val renames: List<Renamed>? = null, val certificateWarning: Boolean = false) {
    @Serializable data class Wrong(val field: String, val message: String)
    @Serializable class Renamed
    fun problem(field: String): String? = problems?.firstOrNull { it.field == field }?.message?.asSaid
}

@Serializable
data class DomainNames(val panel: String, val base: String) {
    companion object {
        private val scheme = Regex("^https?://")
        private val rest = Regex("""[/:?#].*$""")
        private val star = Regex("""^\*\.""")

        /** The names under a domain a person types: the dashboard at servera.<it>, services under apps.<it>. */
        fun under(domain: String): DomainNames {
            val d = name(domain).removePrefix(".").removeSuffix(".")
            return if (d.isEmpty()) DomainNames("", "") else DomainNames("servera.$d", "apps.$d")
        }
        fun typed(panel: String, base: String) = DomainNames(name(panel), name(base))

        /** A name as it is typed or pasted: "https://Servera.Acme.dev/" and "*.apps.acme.dev" are names too. */
        private fun name(typed: String) = typed.trim().lowercase().replace(scheme, "").replace(rest, "").replace(star, "")

        /** The domain that names are managed under: "acme.dev" for servera.acme.dev and *.apps.acme.dev. */
        fun shared(names: List<String>): String? {
            val parts = names.map { it.replace(star, "").split('.').filter(String::isNotEmpty).reversed() }
            val first = parts.firstOrNull() ?: return null
            // One name alone is managed one step up: its own record is made there.
            val n = if (parts.size == 1) maxOf(2, first.size - 1) else first.indices.takeWhile { i -> parts.all { it.getOrNull(i) == first[i] } }.size
            return if (n >= 2) first.take(n).reversed().joinToString(".") else null
        }
    }
}

/** How one new name stands, from what the server found when it asked it. */
data class NameStanding(
    val state: State,
    /** In a few words, beside the name. */
    val says: String,
    /** The same in the middle of a sentence. */
    val why: String? = null,
    /** What to do about it. */
    val fix: String? = null,
) {
    enum class State { Ready, Waiting, Wrong }

    companion object {
        fun of(check: InstallationDomains.Check?): NameStanding {
            if (check?.ok == true) return NameStanding(State.Ready, "Ready")
            val found = check?.detail?.replace(check.host, "")?.trim().orEmpty()
            return when {
                found.isEmpty() || found == "Checking…" -> NameStanding(State.Waiting, "Looking…")
                found.startsWith("does not resolve") -> NameStanding(State.Waiting, "No record yet", "no DNS record yet")
                found.startsWith("points here") -> NameStanding(State.Waiting, "Waiting for certificate", "waiting for its certificate")
                found.startsWith("does not answer") -> NameStanding(State.Wrong, "Does not answer", "it does not answer", "Compare the record, and check that a firewall leaves ports 80 and 443 open.")
                found.startsWith("answers") -> NameStanding(State.Wrong, "Points elsewhere", "it points elsewhere", "Another server answers there. Change the record to the value above.")
                else -> NameStanding(State.Wrong, "Could not be checked", "it could not be checked", found.replace(Regex("""^:\s*"""), "").asSaid)
            }
        }
    }
}

@Serializable private data class Commit(val password: String, val code: String, val signInReady: Boolean)
@Serializable private data class Leaving(val password: String, val code: String, val to: String?, val name: String?)

suspend fun APIClient.commitMove(proof: Identity, signInReady: Boolean): InstallationDomains =
    call("POST", "/settings/domains/move/commit", proof.trimmed.let { Commit(it.password, it.code, signInReady) })
suspend fun APIClient.moveBack(proof: Identity, name: String): InstallationDomains = call("POST", "/settings/domains/move-back", proof.trimmed.let { Leaving(it.password, it.code, name, null) })
suspend fun APIClient.retireAddresses(proof: Identity, name: String): InstallationDomains = call("POST", "/settings/domains/retire", proof.trimmed.let { Leaving(it.password, it.code, null, name) })

/** GET /settings/cloudflare: the account whose DNS Servera sets up (ADR 0023). */
@Serializable
data class Cloudflare(val connected: Boolean = false, val zones: List<String> = emptyList(), val domains: List<Domain>? = null, val error: String? = null) {
    @Serializable
    data class Domain(
        val hostname: String, val projectId: build.servera.core.Id, val projectName: String = "", val environmentId: build.servera.core.Id, val environmentName: String = "",
        val serviceId: build.servera.core.Id, val serviceName: String = "", val zone: String? = null, val setUpByServera: Boolean = false, val dnsState: String = "",
    ) {
        /** Visitors reach the service through it. */
        val live: Boolean get() = dnsState in setOf("live", "ready", "proxied")
        val place: String get() = "$projectName / $serviceName${if (environmentName == "production") "" else " · $environmentName"}"
        val note: String? get() = if (live) null else if (setUpByServera) "Set up by Servera, waiting for DNS" else when (dnsState) {
            "elsewhere" -> "Points elsewhere"
            "missing" -> "No DNS record yet"
            "error" -> "Could not be checked"
            else -> "Not checked yet"
        }
    }

    val value: String get() = if (!connected) "Not connected" else when (zones.size) {
        0 -> "Connected"
        1 -> zones[0]
        else -> "${zones[0]} and ${zones.size - 1} more"
    }

    companion object {
        /** Cloudflare's form for a token with Zone Read and DNS Edit chosen. */
        const val NEW_TOKEN = "https://dash.cloudflare.com/profile/api-tokens?permissionGroupKeys=%5B%7B%22key%22%3A%22zone%22%2C%22type%22%3A%22read%22%7D%2C%7B%22key%22%3A%22dns%22%2C%22type%22%3A%22edit%22%7D%5D&accountId=*&zoneId=all&name=Servera"
    }
}

suspend fun APIClient.saveCloudflare(token: String): Cloudflare = call("PUT", "/settings/cloudflare", body = mapOf("token" to token.trim()))
