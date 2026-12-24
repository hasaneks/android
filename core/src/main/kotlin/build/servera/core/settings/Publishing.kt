package build.servera.core.settings

import build.servera.core.APIClient
import kotlinx.serialization.Serializable

/**
 * Whether the installation is open to the internet, and what opens with it (GET /settings/publish, ADR
 * 0113). One on a computer alone is published through a Cloudflare Tunnel in its owner's account.
 */
@Serializable
data class Publishing(
    val canPublish: Boolean = false, val canStop: Boolean = false, val panel: String = "", val base: String = "", val connected: Boolean = false, val zones: List<Zone> = emptyList(),
    val free: Free? = null, val addresses: List<Address> = emptyList(), val open: Boolean = false, val problem: String? = null,
) {
    /** `problem`: why nothing can be published under it with this token. */
    @Serializable data class Zone(val name: String, val problem: String? = null)
    /** The free name it can be published at, without a domain of one's own; `accounts` could carry it. */
    @Serializable
    data class Free(val name: String, val accounts: List<Account> = emptyList(), val problem: String? = null) {
        @Serializable data class Account(val id: String, val name: String)
    }
    /** `moves`: it is made under the installation's domain, and changes with it; one of the service's own stays. */
    @Serializable data class Address(val service: String, val hostname: String, val moves: Boolean = false, val protected: Boolean = false)
    /** Where it can be published: the free name in one account, or a domain. */
    data class Choice(val name: String, val account: String?, val title: String)
    /** One line of what opens: whose address it is, and the address. */
    data class Line(val name: String, val address: String, val teamOnly: Boolean = false) {
        /** Every name under a wildcard is an address, it is none itself. */
        val url: String? get() = if (address.startsWith("*.")) null else "https://$address"
    }
    enum class Step { Token, Domain, Progress }

    /** Where the dialog begins: with the token while none is of use, then with the domain. */
    val step: Step
        get() = when {
            !canPublish -> Step.Progress
            !connected -> Step.Token
            free != null && free.problem == null -> Step.Domain
            else -> if (zones.all { "token" in it.problem.orEmpty() }) Step.Token else Step.Domain
        }
    /** Why the token that is there is of no use. */
    val tokenProblem: String? get() = if (!connected || step != Step.Token) null else problem ?: free?.problem ?: zones.firstOrNull()?.problem ?: "The token reaches no domains."

    /** The free name first, once for each account that could carry it, then the domains. */
    val usable: List<Choice>
        get() {
            val accounts = free?.takeIf { it.problem == null }?.accounts.orEmpty()
            return accounts.map { Choice(free!!.name, it.id, "${free.name} (${if (accounts.size > 1) it.name else "free"})") } + zones.filter { it.problem == null }.map { Choice(it.name, null, it.name) }
        }
    val unusable: List<Zone> get() = listOfNotNull(free?.problem?.let { Zone(free.name, it) }) + zones.filter { it.problem != null }

    /** What opens: as it is called now, or as it will be under a domain. */
    fun lines(under: String? = null): List<Line> {
        val zone = under.takeIf { it != free?.name } // at the free name everything is called what it is
        return listOf(Line("Dashboard", zone?.let { "servera.$it" } ?: panel)) + addresses.map { a ->
            val moved = zone != null && a.moves && a.hostname.lowercase().endsWith(".$base".lowercase())
            Line(a.service, if (moved) a.hostname.dropLast(base.length) + zone else a.hostname, a.protected)
        }
    }

    companion object {
        /** The free name it was given leads nowhere until then; one of its own is not promised. */
        fun waits(name: String?): Boolean = name != null && name.endsWith(".servera.run")

        /** Cloudflare's form for a token with what publishing needs chosen. */
        val newToken: String = """[{"key":"argotunnel","type":"edit"},{"key":"workers_scripts","type":"edit"},{"key":"page","type":"edit"},{"key":"connectivity_directory","type":"admin"},{"key":"account_settings","type":"read"},{"key":"zone","type":"read"},{"key":"dns","type":"edit"}]"""
            .let { "https://dash.cloudflare.com/profile/api-tokens?permissionGroupKeys=${escaped(it)}&accountId=*&zoneId=all&name=Servera" }
    }
}

/** For the value of a query: everything but letters and digits as its bytes. */
internal fun escaped(text: String): String = text.toByteArray().joinToString("") { b -> b.toInt().toChar().takeIf { it in 'a'..'z' || it in 'A'..'Z' || it in '0'..'9' }?.toString() ?: "%%%02X".format(b.toInt() and 0xff) }

suspend fun APIClient.publish(choice: Publishing.Choice): Publishing = call("POST", "/settings/publish", body = listOfNotNull("domain" to choice.name, choice.account?.let { "account" to it }).toMap())
