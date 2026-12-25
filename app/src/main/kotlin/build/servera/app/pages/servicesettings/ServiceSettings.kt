package build.servera.app.pages.servicesettings

import androidx.compose.animation.core.Animatable
import androidx.compose.foundation.relocation.BringIntoViewRequester
import androidx.compose.foundation.relocation.bringIntoViewRequester
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.Stable
import androidx.compose.runtime.compositionLocalOf
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.platform.LocalWindowInfo
import androidx.compose.ui.unit.dp
import build.servera.app.model.InstallationHome
import build.servera.app.model.ProjectModel
import build.servera.app.model.Saving
import build.servera.core.APIClient
import build.servera.core.CanvasService
import build.servera.core.DeploymentStatus
import build.servera.core.JSONValue
import build.servera.core.service.onlyByHand
import build.servera.core.servicesettings.SettingPart
import build.servera.core.servicesettings.SettingRules
import build.servera.core.words
import build.servera.design.Inks
import build.servera.design.Motion
import java.util.UUID
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock

/**
 * A service's settings in one environment: what is saved, what is being saved, and what of it is not deployed
 * yet. The rows read and write it by path, as the server names a setting in a change ("deploy.resources.memoryMB").
 */
@Stable
class ServiceSettings(val project: ProjectModel, val home: InstallationHome, private val held: CanvasService) {
    val service: UUID = held.id
    /** The environment these are of: a save goes there, wherever the app is by then. */
    val query = project.query
    /** The row an address led to, until it was shown. */
    var target by mutableStateOf<String?>(null)
        private set
    /** The part an address led to, where it named no row. */
    var part by mutableStateOf<SettingPart?>(null)
        private set
    var failure by mutableStateOf<String?>(null)
        private set

    private class Edit(val change: (JSONValue) -> JSONValue)
    private var saved by mutableStateOf<JSONValue?>(null)
    private var edits by mutableStateOf(emptyList<Edit>())
    /** Those who save stand in line: each waits for the ones before it. */
    private val turn = Mutex()

    fun show(row: String) { target = row; part = null }
    fun show(part: SettingPart) { this.part = part; target = null }
    fun shown() { target = null; part = null }

    val client: APIClient get() = project.client
    val item: CanvasService get() = project.item(service) ?: held
    val path = "/services/$service"
    val name: String get() = item.service.name
    val isDatabase: Boolean get() = item.service.kind == "database"

    /** Someone who may only look sees what the settings are. */
    val canEdit: Boolean get() = home.session.role != "viewer"
    val isAdmin: Boolean get() = home.session.isWorkspaceAdmin

    /** The settings as saved, with what is being saved now already in them. */
    val config: JSONValue? by derivedStateOf { saved?.let { edits.fold(it) { config, edit -> edit.change(config) } } }
    operator fun get(path: String): JSONValue = config?.get(path) ?: JSONValue.Null

    /** Those of the running deployment, or of the one on its way; none before the first. */
    val deployed: JSONValue? get() = (item.next ?: item.deployment)?.takeIf { it.status != DeploymentStatus.Removed }?.config

    /** Read again whenever these change: someone else saved something, or a deployment took over. */
    val version: List<Any?> get() = item.let { listOf(it.deployment?.id, it.next?.id, it.changes ?: 0, it.settingsChanged == true) }

    suspend fun load() {
        try {
            val config: JSONValue = client.get("$path/config", query)
            if (edits.isEmpty()) saved = config
            failure = null
        } catch (e: CancellationException) { throw e
        } catch (e: Exception) { if (saved == null) failure = e.words }
    }

    /**
     * Saves one change. The settings are stored whole, so changes are saved one after another, each on what the
     * server has then, also when somebody else saves another one at that moment.
     */
    suspend fun save(change: (JSONValue) -> JSONValue) {
        val edit = Edit(change)
        edits += edit
        try {
            Saving.hold(home.installation.id) { turn.withLock { saved = client.changeConfig(service, query) { SettingRules.written(change(it), deployed) } } }
        } finally { edits -= edit }
        project.edited += service
        home.scope.launch { project.loadServices() }
    }
    suspend fun save(path: String, value: JSONValue) = save { it.with(path, value) }

    /** A cron job that only sends a request. */
    val onlySends: Boolean get() = config?.let { SettingRules.onlySends(it, item.deployment) } == true

    /** These times start nothing here: a preview sends no request by itself. */
    val onlyByHand: Boolean get() = item.onlyByHand(project.environment?.preview != null)

    /** Whether a setting has a value of its own: a default someone wrote down is not one. */
    fun isSet(path: String): Boolean = config?.let { SettingRules.isSet(it, path) } == true
    /** For settings that are saved and not deployed yet, what the mark beside them says. */
    fun waiting(vararg paths: String): String? = SettingRules.waiting(config, deployed, *paths)
}

val LocalSettings = staticCompositionLocalOf<ServiceSettings> { error("no settings") }
/** How wide the column is that the controls of a pane stand in. */
val LocalSettingColumn = compositionLocalOf { 320.dp }

/** The name an address has for this row (?target=): it comes into view and is lit for a moment. */
@Composable
fun Modifier.anchored(row: String): Modifier {
    val settings = LocalSettings.current
    val asked = settings.target == row
    val requester = remember { BringIntoViewRequester() }
    val lit = remember { Animatable(0f) }
    val room = LocalWindowInfo.current.containerSize.height * 0.3f
    LaunchedEffect(asked) {
        if (!asked) { lit.snapTo(0f); return@LaunchedEffect }
        // What unfolds with it, or comes from the server beside it, takes its place first.
        delay(250)
        requester.bringIntoView(Rect(0f, -room, 1f, room))
        lit.animateTo(1f, Motion.panel())
        delay(1400)
        lit.animateTo(0f, Motion.panel())
        settings.shown()
    }
    val ground = Inks.Surface2.color
    return bringIntoViewRequester(requester).drawBehind { if (lit.value > 0) drawRect(ground, alpha = lit.value) }
}
