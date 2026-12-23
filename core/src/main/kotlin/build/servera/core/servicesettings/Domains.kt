package build.servera.core.servicesettings

import build.servera.core.Format
import build.servera.core.Id
import build.servera.core.Time
import build.servera.core.Tone
import build.servera.core.service.without
import kotlinx.serialization.Serializable

/** A public domain of a service, with what its DNS says (GET /services/{id}/domains). */
@Serializable
data class ServiceDomain(
    val id: Id, val hostname: String, val kind: String = "", val targetPort: Int? = null, val protected: Boolean? = null, val rateLimit: Limit? = null,
    val records: List<Record>? = null, val dns: DNS? = null, val cloudflare: Cloudflare? = null, val cloudflareZone: String? = null,
    /** Its name on the computer a private installation runs on (ADR 0099), until it is published. */
    val localHostname: String? = null,
) {
    @Serializable
    data class DNS(
        val state: String? = null, val detail: String? = null, val found: List<String>? = null, val checkedAt: Time? = null, val certExpiresAt: Time? = null,
        val provider: String? = null, val dnsHost: String? = null,
    )
    @Serializable data class Record(val type: String, val name: String, val value: String)
    /** A record in Cloudflare's own words: what it is, where it leads, whether the proxy stands before it. */
    @Serializable
    data class ProxiedRecord(val type: String, val content: String, val proxied: Boolean = false) {
        val proxy: String get() = if (proxied) "Proxied" else "DNS only"
    }
    @Serializable
    data class Cloudflare(val appliedAt: Time? = null, val created: List<ProxiedRecord>? = null, val previous: List<ProxiedRecord>? = null) {
        val isProxied: Boolean get() = created.orEmpty().any { it.proxied }
    }
    /** The visitors' limit (ADR 0063). */
    @Serializable
    data class Limit(val requests: Int, val windowSeconds: Int) {
        val words: String get() = "${Format.count(requests)}/${short[windowSeconds] ?: "${windowSeconds}s"}"

        companion object {
            private val short = mapOf(1 to "s", 60 to "min", 3600 to "hr")
            private val windows = listOf(1 to "Second", 60 to "Minute", 3600 to "Hour")
            /** A window set through the API that the list does not offer stays as it is. */
            fun windows(chosen: Int): List<Pair<Int, String>> = if (chosen in short) windows else windows + (chosen to "$chosen seconds")
        }
    }

    data class Condition(val label: String, val tone: Tone, val busy: Boolean = false)

    val state: String get() = dns?.state ?: "unchecked"
    val isProtected: Boolean get() = protected == true
    val shown: String get() = localHostname ?: hostname
    /** Every name under a wildcard is an address, it is none itself (ADR 0061). */
    val isWildcard: Boolean get() = hostname.startsWith("*.")
    /** Its records are not there, or lead somewhere else. */
    val toMake: Boolean get() = state in setOf("missing", "elsewhere", "proxied")
    /** It needs a hand, or some time. */
    val isOff: Boolean get() = state !in setOf("live", "local", "unchecked")
    /** Nothing more is to come of looking again. */
    val isSettled: Boolean get() = state == "live" || state == "local"

    /** How it is, in words: only live is the good state, and local is an address of this computer. */
    val condition: Condition get() = when (state) {
        "live" -> Condition("Live", Tone.Success)
        "local" -> Condition("On this computer only", Tone.Neutral)
        "ready" -> Condition(if (dns?.provider == "Cloudflare") "Waiting for Cloudflare" else "Waiting for certificate", Tone.Warning, true)
        "proxied" -> Condition("Behind Cloudflare proxy", Tone.Warning)
        "elsewhere" -> Condition(dns?.provider?.let { "Points to $it" } ?: "Points elsewhere", Tone.Warning)
        "missing" -> Condition("No DNS record", Tone.Warning)
        "error" -> Condition("Check failed", Tone.Danger)
        else -> Condition("Checking…", Tone.Neutral, true)
    }

    /** What is unusual about it: "team only · 100/min · port 3000". */
    val facts: String get() = listOfNotNull(if (isProtected) "team only" else null, rateLimit?.words, targetPort?.let { "port $it" }).joinToString(" · ")

    /** The zone its records are made in: "acme.dev" for "www.acme.dev" with the record "www". */
    private val zone: String get() {
        val name = records?.firstOrNull()?.name
        return if (name.isNullOrEmpty() || name == "@" || name == hostname) hostname else hostname.drop(name.length + 1)
    }

    /** What is to be done for it, or how it is when nothing is: one or two sentences. */
    val advice: String get() {
        // The resolver's own words, without the addresses of its sockets.
        val detail = dns?.detail.orEmpty()
        if (detail.startsWith("The DNS lookup failed")) return "${detail.removeSuffix(".").replace(Regex(": .*: "), ": ")}. Servera asks again by itself."
        val records = records.orEmpty()
        // The row says already that there is none. On a network of its own nobody told Servera the address.
        if (state == "missing" && records.isEmpty()) return "Make an A record for $hostname with this server’s address."
        if (records.isEmpty() || state !in setOf("missing", "elsewhere", "unchecked")) return detail
        val many = records.size > 1
        val inCloudflare = dns?.dnsHost == "Cloudflare"
        val place = if (inCloudflare) "in Cloudflare" else "where $zone is managed"
        val make = if (state == "elsewhere") "Change its DNS record to ${if (many) "these" else "this one"} $place" else "Make ${if (many) "these DNS records" else "this DNS record"} $place"
        // Behind the proxy its certificate cannot be issued.
        return "$make${if (inCloudflare) ", set to DNS only (grey cloud) until it is live" else ""}. Servera looks for ${if (many) "them" else "it"} by itself."
    }

    /** What to make is known, and not where it leads: nobody told Servera the server's address. */
    val isAddressUnknown: Boolean get() = records.orEmpty().any { " " in it.value }

    /** What a lookup found, without the dots DNS ends its names with. */
    val found: String? get() = dns?.found?.ifEmpty { null }?.joinToString(" · ") { it.without("""\.$""") }
}

/** A port on the internet that leads to one of the service's (GET /services/{id}/tcp-proxies). */
@Serializable
data class ServicePort(
    val id: Id, val domain: String, val publicPort: Int, val applicationPort: Int,
    /** What a database speaks there; nothing for a plain port. */
    val protocol: String? = null, val requireTls: Boolean? = null,
) {
    val address: String get() = "$domain:$publicPort"
}

/** What Servera would change in Cloudflare to set a domain up (ADR 0023). */
@Serializable
data class CloudflarePlan(val changes: List<Change>? = null, val done: Boolean = false, val hash: String = "", val zone: String = "") {
    @Serializable
    data class Change(val action: String, val before: ServiceDomain.ProxiedRecord? = null, val after: ServiceDomain.ProxiedRecord? = null) {
        val word: String get() = when (action) { "create" -> "Add"; "update" -> "Change"; "delete" -> "Remove"; "keep" -> "Keep"; else -> action }
    }

    /** Whether a record that is there goes away or changes. */
    val replaces: Boolean get() = changes.orEmpty().any { it.before != null && it.action != "keep" }
}
