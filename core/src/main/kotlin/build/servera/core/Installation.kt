package build.servera.core

import kotlinx.serialization.Serializable
import java.net.URI
import java.net.URLDecoder
import java.net.URLEncoder
import java.util.UUID

/** An installation this phone is paired with. Its token is kept apart, sealed by the Keystore. */
@Serializable
data class Installation(
    val id: Id,
    val server: String,
    val deviceID: Id,
    val userName: String,
    val userEmail: String,
    val version: String,
) {
    /** How the installation is named in the app: its host. */
    val title: String get() = address(server)?.host ?: server

    /** Where its dashboard opens in a browser. */
    val dashboardURL: String get() = server

    /** Where a domain opens. */
    fun url(hostname: String): String = "${if (hostname.endsWith(".localhost")) "http" else "https"}://$hostname"

    /** Whether an address is one of its dashboard's. */
    fun has(url: String): Boolean {
        val a = address(url) ?: return false
        val b = address(server) ?: return false
        fun port(u: URI) = if (u.port >= 0) u.port else if (u.scheme.equals("http", true)) 80 else 443
        return a.scheme?.lowercase() in setOf("http", "https") && a.host != null && a.host.equals(b.host, true) && port(a) == port(b)
    }
}

internal fun address(text: String): URI? = try { URI(text) } catch (_: java.net.URISyntaxException) { null }

/** The names and values of an address's query, decoded, in their order. */
internal fun URI.items(): List<Pair<String, String>> = rawQuery.orEmpty().split("&").filter { it.isNotEmpty() }.map {
    // As URLComponents reads it: a plus is a plus.
    fun plain(s: String) = try { URLDecoder.decode(s.replace("+", "%2B"), "UTF-8") } catch (_: IllegalArgumentException) { s }
    plain(it.substringBefore("=")) to plain(it.substringAfter("=", ""))
}

/**
 * What the dashboard's QR code holds: `servera://pair?url=…&id=…&code=…` (ADR 0075 in servera-build/servera).
 * The installation's address, its id, and a code that works once, for two minutes.
 */
data class PairingLink(val server: String, val installationID: UUID, val code: String) {
    /** The name behind an address without HTTPS, which Android lets the app speak to only on the phone itself; null for any other. */
    val plainHost: String? get() = address(server)?.takeIf { it.scheme == "http" }?.host

    companion object {
        /** A link as scanned, opened or pasted from anywhere. */
        fun of(text: String): PairingLink? {
            val link = address(text.trim()) ?: return null
            if (link.scheme != "servera" || link.host != "pair") return null
            val items = link.items().toMap()
            val server = items["url"]?.let(::address) ?: return null
            if (server.scheme !in setOf("https", "http") || server.host == null || server.rawUserInfo != null) return null
            val id = uuidOrNull(items["id"]) ?: return null
            val code = items["code"]?.takeIf { it.isNotEmpty() } ?: return null
            return PairingLink(items.getValue("url").trimEnd('/'), id, code)
        }
    }
}

/**
 * A place in the app, from the installation down to a deployment of a service:
 * `servera://open?installation=…&project=…&environment=…&service=…&tab=deployments&deployment=…`. A
 * notification carries one, and the app opens what it names; one without a name here goes by its address
 * in the dashboard (`at=/settings/backups`).
 */
data class Destination(
    val installationID: UUID,
    val projectID: UUID? = null,
    val environmentID: UUID? = null,
    val serviceID: UUID? = null,
    val tab: ServicePlace? = null,
    val deploymentID: UUID? = null,
    /** Any other place, by its address in the dashboard ("/settings/backups"). */
    val address: String? = null,
    /** With the list of what needs someone open over it. */
    val showsState: Boolean = false,
) {
    val url: String
        get() = "servera://open?" + listOfNotNull(
            "installation" to installationID.toString(),
            projectID?.let { "project" to it.toString() },
            environmentID?.let { "environment" to it.toString() },
            serviceID?.let { "service" to it.toString() },
            tab?.let { "tab" to it.raw },
            deploymentID?.let { "deployment" to it.toString() },
            address?.let { "at" to it },
            if (showsState) "show" to "state" else null,
        ).joinToString("&") { "${it.first}=${URLEncoder.encode(it.second, "UTF-8").replace("+", "%20")}" }

    companion object {
        fun of(text: String): Destination? {
            val url = address(text) ?: return null
            if (url.scheme != "servera" || url.host != "open") return null
            val items = url.items().toMap()
            fun id(name: String) = uuidOrNull(items[name])
            val deployment = id("deployment")
            return Destination(
                installationID = id("installation") ?: return null,
                projectID = id("project"), environmentID = id("environment"), serviceID = id("service"),
                // A deployment shows in its service's Deployments.
                tab = items["tab"]?.let { ServicePlace.of(it.lowercase()) } ?: if (deployment != null) ServicePlace.Deployments else null,
                deploymentID = deployment, address = items["at"], showsState = items["show"] == "state",
            )
        }
    }
}
