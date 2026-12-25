package build.servera.app.model

import android.os.Build
import android.provider.Settings
import androidx.compose.runtime.Stable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.core.content.edit
import build.servera.core.APIClient
import build.servera.core.Demo
import build.servera.core.Destination
import build.servera.core.Installation
import build.servera.core.Json
import build.servera.core.KeptInstallations
import build.servera.core.KeptPlace
import build.servera.core.Pairing
import build.servera.core.PairingLink
import build.servera.core.Place
import build.servera.core.attempt
import build.servera.core.isDemo
import build.servera.core.settings.PasskeyLinks
import build.servera.core.uuidOrNull
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import kotlinx.serialization.builtins.ListSerializer
import java.util.UUID

/** The installation's API, with this phone's token. */
fun Installation.client(): APIClient = APIClient(server, if (isDemo) null else Vault.token(id))

/** The installations this phone is paired with, and which one shows. It lives as long as the process. */
@Stable
class AppModel {
    val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)
    val passkeys = PasskeyLinks()
    var installations by mutableStateOf(emptyList<Installation>())
        private set
    var currentID by mutableStateOf<UUID?>(null)
        private set
    val current: Installation? get() = installations.firstOrNull { it.id == currentID }

    /** "light", "dark" or "automatic". */
    var appearance by mutableStateOf(Store.settings.getString("appearance", null) ?: "automatic")
        private set
    fun look(name: String) { appearance = name; Store.settings.edit { putString("appearance", name) } }

    /** Told whenever the list or the one in view changes: the widgets look again. */
    var changed: () -> Unit = {}
    /** Told before an installation is forgotten: its notifications stop. */
    var leaving: suspend (Installation) -> Unit = {}

    /** A place the app is to go to: set by a notification, a link or a widget, and taken by the installation's page. */
    data class Errand(val installation: UUID, val place: Place, val showsState: Boolean = false)
    var errand by mutableStateOf<Errand?>(null)

    /** A pairing link the camera or another app handed over: it is asked before it connects, as a link can come from anyone. */
    var offered by mutableStateOf<PairingLink?>(null)

    /** What an installation's pages share, kept while the screen turns or the app is away. */
    private var home: InstallationHome? = null
    /** Where the app was when Android ended it. The first installation that shows takes it, if it is the one. */
    private var back: KeptPlace? = null
    /** While the app lives it knows better where it is than what was left of it. */
    fun comeBack(text: String?) { if (home == null) back = KeptPlace.read(text) }
    fun left(): String? = home?.takeIf { it.installation.id == currentID }?.left()?.text
    private val kept: KeptInstallations

    init {
        val saved = Store.settings.getString("installations", null)?.let { runCatching { Json.api.decodeFromString(ListSerializer(Installation.serializer()), it) }.getOrNull() }.orEmpty()
        // One whose token is gone (another phone's backup) is paired no more.
        kept = KeptInstallations(saved, Vault::holdsToken) { Vault.token(it) != null }
        installations = kept.shown
        currentID = uuidOrNull(Store.settings.getString("current", null))?.takeIf { id -> installations.any { it.id == id } } ?: installations.firstOrNull()?.id
    }

    /** Work that changes something, by installation: it goes on while another one shows. */
    private val saving = HashMap<UUID, CoroutineScope>()
    fun saving(on: UUID): CoroutineScope = saving.getOrPut(on) { CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate) }

    fun home(of: Installation): InstallationHome {
        home?.takeIf { it.installation.id == of.id && it.installation.server == of.server }?.let { return it }
        home?.close()
        return InstallationHome(of, this, back?.on(of.id)).also { home = it; back = null }
    }

    /** What went wrong on an installation that does not show any more is said on the one that does. */
    internal fun fail(on: Installation, words: String) {
        val here = home ?: return
        here.toasts.fail(if (here.installation.id == on.id) words else "${on.title}: $words")
    }

    fun open(place: Place, on: UUID, showsState: Boolean = false) {
        if (installations.none { it.id == on }) return
        select(on)
        errand = Errand(on, place, showsState)
    }
    fun open(to: Destination) = open(Place.of(to), to.installationID, to.showsState)

    fun select(id: UUID) {
        currentID = id
        Store.settings.edit { putString("current", id.toString()) }
        changed()
    }

    /** Pairs with the installation a QR code names: the code becomes this phone's device token. */
    suspend fun pair(link: PairingLink) {
        pairing.connect(link, phoneName(), "${Build.MANUFACTURER} ${Build.MODEL}") { connected ->
            val installation = connected.installation
            withContext(Dispatchers.IO) { Vault.saveToken(connected.token, installation.id) }
            installations = installations.filter { it.id != installation.id } + installation
            // Its pages, and what they still save, have the token from before.
            saving.remove(installation.id)?.cancel()
            home?.takeIf { it.installation.id == installation.id }?.let { it.close(); home = null }
            save()
            select(installation.id)
        }
    }

    private val pairing = Pairing()
    /** The question whether to connect is closed: a code that was used, but not to its end, leaves nothing behind. */
    fun leavePairing() { scope.launch { pairing.leave() } }

    /** Opens the demo: an installation that answers from the app itself. It is not kept: the next launch starts where the app was before it. */
    fun startDemo() {
        if (installations.none { it.isDemo }) installations += Demo.installation
        currentID = Demo.installationID
        changed()
    }

    /** Unpairs from an installation: its device token is revoked there, then forgotten here, whoever stopped waiting. */
    suspend fun unpair(installation: Installation) = scope.launch {
        if (!installation.isDemo) attempt { installation.client().delete("/account/devices/${installation.deviceID}") }
        // Paired again meanwhile, it is another device: that one stays.
        if (installations.any { it.id == installation.id && it.deviceID == installation.deviceID }) forget(installation.id)
    }.join()

    /** Forgets an installation whose token stopped working (unpaired from its dashboard). */
    fun forget(id: UUID) {
        val gone = installations.firstOrNull { it.id == id } ?: return
        scope.launch { leaving(gone) }
        saving.remove(id)?.cancel()
        Vault.deleteToken(id)
        // What was kept of it goes too: the statements someone ran may hold what nobody else should read.
        Store.settings.edit { for (key in Store.settings.all.keys) if (id.toString() in key) remove(key) }
        installations = installations.filter { it.id != id }
        if (home?.installation?.id == id) { home?.close(); home = null }
        if (currentID == id) currentID = installations.firstOrNull()?.id
        save()
    }

    /** The installation moved: this phone goes on at its new address, with the token it has. */
    fun follow(id: UUID, to: String) {
        installations = installations.map { if (it.id == id) it.copy(server = to) else it }
        save()
    }

    private fun save() {
        Store.settings.edit {
            putString("installations", Json.api.encodeToString(ListSerializer(Installation.serializer()), kept.toSave(installations)))
            putString("current", currentID?.toString())
        }
        changed()
    }

    /** What the dashboard lists the phone as: the name its owner gave it. */
    private fun phoneName(): String =
        Settings.Global.getString(Store.context.contentResolver, Settings.Global.DEVICE_NAME)?.takeIf { it.isNotBlank() } ?: Build.MODEL
}
