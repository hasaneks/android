package build.servera.app.pages.database

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.text.selection.SelectionContainer
import androidx.compose.runtime.Composable
import androidx.compose.runtime.Stable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import build.servera.app.model.OwnerCheck
import build.servera.app.model.ProjectModel
import build.servera.core.CanvasService
import build.servera.core.DeploymentStatus
import build.servera.core.JSONValue
import build.servera.core.Service
import build.servera.core.attempt
import build.servera.core.database.DatabaseExtension
import build.servera.core.database.DatabasePooling
import build.servera.core.database.DatabaseVersion
import build.servera.core.database.PasswordRotation
import build.servera.core.database.PostgresVersion
import build.servera.core.database.Rebuild
import build.servera.core.database.Standby
import build.servera.core.database.databaseVariables
import build.servera.core.database.engineOf
import build.servera.core.words
import build.servera.design.Inks
import build.servera.design.Spinner
import build.servera.design.Step
import build.servera.design.Text
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.serialization.Serializable

/** Everything the pages of one database read and change. */
@Stable
class DatabaseSettings(val project: ProjectModel, private val held: CanvasService) {
    var version by mutableStateOf<DatabaseVersion?>(null)
        private set
    var versionFailure by mutableStateOf<String?>(null)
        private set
    var extensions by mutableStateOf<List<DatabaseExtension>?>(null)
        private set
    var extensionsFailure by mutableStateOf<String?>(null)
        private set
    var standby by mutableStateOf<Standby?>(null)
        private set
    var standbyFailure by mutableStateOf<String?>(null)
        private set
    var pooling by mutableStateOf<DatabasePooling?>(null)
        private set
    var rotation by mutableStateOf<PasswordRotation?>(null)
        private set
    /** Raised to read the version again, and to follow a reset of the password. */
    private var asks by mutableIntStateOf(0)
    var asked by mutableIntStateOf(0)
        private set

    val item: CanvasService get() = project.item(held.id) ?: held
    val service: Service get() = item.service
    val engine: String? get() = engineOf(service.template)
    val isStandby: Boolean get() = service.standbyOf != null
    val running: Boolean get() = item.deployment?.status == DeploymentStatus.Active
    private val path = "/services/${held.id}"
    private val query = project.query
    private val client get() = project.client

    /** The version is asked again when another deployment runs. */
    val reads: String get() = "${item.deployment?.id} $running $asks"

    /** Another image is chosen, and the database runs the old one until it is deployed. */
    val imageWaits: String? get() {
        val runs = (item.next ?: item.deployment)?.config?.get("source.image")?.string?.ifEmpty { null } ?: return null
        return item.config?.source?.image?.takeIf { it.isNotEmpty() && it != runs }
    }

    // Reading

    fun again() { asks++ }

    /** The version and the extensions, and every two seconds how far a rebuild is. */
    suspend fun follow(): Unit = coroutineScope {
        if (!running || isStandby) return@coroutineScope
        if (engine == "postgres") launch { loadExtensions() }
        while (true) {
            try {
                version = client.get<DatabaseVersion>("$path/database/version", query)
                versionFailure = null
            } catch (e: CancellationException) { throw e } catch (e: Exception) { if (version == null) versionFailure = e.words }
            if ((version as? PostgresVersion)?.rebuild?.isWorking != true) break
            delay(2000)
        }
    }

    suspend fun loadExtensions() {
        try {
            extensions = client.get("$path/database/extensions", query)
            extensionsFailure = null
        } catch (e: CancellationException) { throw e } catch (e: Exception) { if (extensions == null) extensionsFailure = e.words }
    }

    suspend fun followStandby() {
        if (engine != "postgres" || isStandby) return
        while (true) { loadStandby(); delay(5000) }
    }

    suspend fun loadStandby() {
        try {
            standby = client.get("$path/standby", query)
            standbyFailure = null
        } catch (e: CancellationException) { throw e } catch (e: Exception) { if (standby == null) standbyFailure = e.words }
    }

    @Serializable private class Pooled(val pooling: DatabasePooling? = null)
    @Serializable private class Config(val database: Pooled? = null)

    suspend fun loadPooling() {
        if (engine != "postgres" || isStandby) return
        attempt { client.get<Config>("$path/config", query) }?.let { pooling = it.database?.pooling ?: DatabasePooling() }
    }

    /** The last reset, which is remembered until Servera restarts, and how far one is. */
    suspend fun followPassword() {
        if (isStandby) return
        while (true) {
            attempt { client.get<PasswordRotation>("$path/database/password-rotation", query) }?.let { rotation = it }
            if (rotation?.status != "running") return
            delay(1500)
        }
    }

    suspend fun variables(): Map<String, String> = client.databaseVariables(held.id, query)

    // Changing

    suspend fun setPooling(next: DatabasePooling) {
        val before = pooling
        pooling = next
        try { pooling = client.call("PUT", "$path/pooling", next, query) } catch (e: Throwable) { pooling = before; throw e }
    }

    suspend fun resetPassword() {
        rotation = client.call("POST", "$path/database/reset-password", EMPTY, query)
        asked++
    }

    @Serializable private class Update(val version: String?)

    /** The same database in a newer image, or MySQL and MongoDB in a later version: both wait for a deploy. */
    suspend fun updateImage(to: String? = null) {
        client.send("POST", "$path/database/update-image", Update(to), query)
        project.loadServices()
    }

    /** Moves a MongoDB's data to the format of the release that runs: the one before cannot open it any more. */
    suspend fun finishUpgrade() {
        client.send("POST", "$path/database/actions", mapOf("action" to "finish-upgrade"), query)
        again()
    }

    @Serializable private class Ask(val version: String?, val image: String?, val collation: String)

    suspend fun rebuild(version: String?, image: String?, keep: Boolean): Rebuild {
        val started: Rebuild = client.call("POST", "$path/database/rebuild", Ask(version, image, if (keep) "keep" else "codepoint"), query)
        again()
        return started
    }

    suspend fun endRebuild(back: Boolean) {
        client.call<Rebuild, JSONValue>("POST", "$path/database/rebuild/${if (back) "rollback" else "finish"}", EMPTY, query)
        again()
        project.loadServices()
    }

    @Serializable private class Install(val name: String, val install: Boolean)
    @Serializable private class Installed(val pendingDeploy: Boolean? = null)

    /** Whether it waits for a deploy. */
    suspend fun set(extension: DatabaseExtension, installed: Boolean): Boolean {
        val waits = client.call<Installed, Install>("POST", "$path/database/extensions", Install(extension.name, installed), query).pendingDeploy == true
        loadExtensions()
        if (waits) project.loadServices()
        return waits
    }

    suspend fun addStandby() {
        standby = client.call("POST", "$path/standby", EMPTY, query)
        project.loadServices()
    }

    suspend fun removeStandby() {
        standby = client.call("DELETE", "$path/standby", EMPTY, query)
        project.loadServices()
    }

    @Serializable private class Automatic(val automatic: Boolean)
    suspend fun setTakeover(automatic: Boolean) { standby = client.call("POST", "$path/standby/takeover", Automatic(automatic), query) }

    @Serializable private class Promote(val confirmName: String)
    suspend fun promote() {
        client.send("POST", "$path/standby/promote", Promote(service.name), query)
        loadStandby()
        project.loadServices()
    }

    private companion object { val EMPTY: JSONValue = JSONValue.Obj(emptyMap()) }
}

/** Its owner is asked first (ADR 0075), after the dialog that said what follows. A no leaves everything as it is. */
internal suspend fun owner(reason: String) { if (!OwnerCheck.confirm(reason, asked = true)) throw CancellationException() }

/** Why something in a dialog did not work. */
@Composable
internal fun Trouble(text: String) = SelectionContainer { Text(text, Step.Body, ink = Inks.Danger, modifier = Modifier.fillMaxWidth()) }

/** Something is under way, in a row. */
@Composable
internal fun BusyWords(text: String) = Row(Modifier.semantics(mergeDescendants = true) {}, Arrangement.spacedBy(8.dp), Alignment.CenterVertically) {
    Spinner(14.dp)
    Text(text, Step.Body, ink = Inks.FgMuted, lines = 1)
}
