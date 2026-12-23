package build.servera.app.pages.servicesettings

import androidx.compose.runtime.Composable
import androidx.compose.runtime.Stable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import build.servera.app.pages.project.settings.UnreadRow
import build.servera.core.JSONValue
import build.servera.core.Tone
import build.servera.core.servicesettings.ServiceDomain
import build.servera.core.servicesettings.ServicePort
import build.servera.core.words
import build.servera.design.Confirm
import build.servera.design.Skeleton
import java.util.UUID
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.launch

/** The public addresses of a service. Each list has its own failure: one that cannot be read does not hide the other. */
@Stable
class ServiceAddresses(val settings: ServiceSettings) {
    var domains by mutableStateOf<List<ServiceDomain>?>(null)
        private set
    var ports by mutableStateOf<List<ServicePort>?>(null)
        private set
    var domainsFailure by mutableStateOf<String?>(null)
        private set
    var portsFailure by mutableStateOf<String?>(null)
        private set

    val isRead: Boolean get() = (domains != null || domainsFailure != null) && (ports != null || portsFailure != null)
    fun domain(id: UUID): ServiceDomain? = domains?.firstOrNull { it.id == id }

    suspend fun load() {
        // A database has no domains.
        if (!settings.isDatabase) loadDomains()
        loadPorts()
    }

    suspend fun loadDomains() {
        try { domains = settings.client.get("${settings.path}/domains", settings.query); domainsFailure = null
        } catch (e: CancellationException) { throw e } catch (e: Exception) { if (domains == null) domainsFailure = e.words }
    }

    suspend fun loadPorts() {
        try { ports = settings.client.get("${settings.path}/tcp-proxies", settings.query); portsFailure = null
        } catch (e: CancellationException) { throw e } catch (e: Exception) { if (ports == null) portsFailure = e.words }
    }

    /** Puts what the server answered into the list; the service's own address follows. */
    fun put(domain: ServiceDomain) { domains = domains.orEmpty().put(domain) { it.id }; follow() }
    fun put(port: ServicePort) { ports = ports.orEmpty().put(port) { it.id }; follow() }
    fun remove(id: UUID) { domains = domains?.filter { it.id != id }; ports = ports?.filter { it.id != id }; follow() }

    private fun <T> List<T>.put(one: T, id: (T) -> UUID) = if (any { id(it) == id(one) }) map { if (id(it) == id(one)) one else it } else this + one
    private fun follow() { settings.home.scope.launch { settings.project.loadServices() } }

    /** One change to a domain that answers with the domain as it is then. */
    suspend fun change(id: UUID, method: String, path: String = "", body: JSONValue = JSONValue.obj()) =
        put(settings.client.call<ServiceDomain, JSONValue>(method, "/domains/$id$path", body))

    /** A name of one's own, or with none given one under the installation's domain. */
    suspend fun addDomain(body: JSONValue = JSONValue.obj()): ServiceDomain =
        settings.client.call<ServiceDomain, JSONValue>("POST", "${settings.path}/domains", body, settings.query).also(::put)
    suspend fun addPort(body: JSONValue = JSONValue.obj()) = put(settings.client.call<ServicePort, JSONValue>("POST", "${settings.path}/tcp-proxies", body, settings.query))
    suspend fun requireTLS(port: ServicePort, on: Boolean) = put(settings.client.call<ServicePort, Map<String, Boolean>>("PATCH", "/tcp-proxies/${port.id}", body = mapOf("requireTls" to on)))
}

val LocalAddresses = staticCompositionLocalOf<ServiceAddresses> { error("no addresses") }

/** Whether a database is reached from outside: a port of its own on the internet, and what it asks of clients. */
@Composable
fun PublicAccess() {
    val settings = LocalSettings.current
    val addresses = LocalAddresses.current
    var closing by remember { mutableStateOf(false) }
    val failure = addresses.portsFailure
    if (failure != null) return UnreadRow("Public access", failure) { addresses.loadPorts() }
    val port = (addresses.ports ?: return SettingRow("Public access") { Skeleton(36.dp) }).firstOrNull()
    SwitchControlRow("Public access", port != null, "A port of its own on the internet, for clients outside Servera. The variables get its address too.", modifier = Modifier.anchored("public")) {
        if (it) addresses.addPort() else closing = true
    }
    if (port == null) return
    AddressRow("Public address", port.address)
    if (!port.protocol.isNullOrEmpty()) {
        val required = port.requireTls == true
        SwitchControlRow(
            "Require TLS", required, "Clients have to encrypt their connection, with a certificate for ${port.domain} that they can verify.",
            note = if (required) null else "Without it, a client can send its password and data in plain text.", tone = Tone.Warning,
        ) { addresses.requireTLS(port, it) }
    }
    if (closing) Confirm(
        "Close ${settings.name} to the Internet?", "Close", { closing = false },
        "Clients outside Servera lose access. Services that use the public address keep it until they are deployed again.",
    ) {
        settings.client.delete("/tcp-proxies/${port.id}")
        addresses.remove(port.id)
    }
}
