package build.servera.app.pages.servicesettings

import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.relocation.BringIntoViewRequester
import androidx.compose.foundation.relocation.bringIntoViewRequester
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.runtime.snapshotFlow
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.platform.LocalWindowInfo
import androidx.compose.ui.unit.dp
import build.servera.app.model.LocalHome
import build.servera.app.model.LocalPlace
import build.servera.app.model.ProjectModel
import build.servera.core.CanvasService
import build.servera.core.ServicePlace
import build.servera.core.attempt
import build.servera.core.servicesettings.ServicePort
import build.servera.core.servicesettings.SettingPart
import build.servera.design.Groups
import build.servera.design.Inks
import build.servera.design.Page
import build.servera.design.PageError
import build.servera.design.Pane
import build.servera.design.Semibold
import build.servera.design.Size
import build.servera.design.SkeletonRows
import build.servera.design.Step
import build.servera.design.Text
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.collect
import kotlinx.coroutines.flow.drop

/**
 * A service's settings, on one page: what it is called, then its parts under their names. What is saved here
 * waits for a deploy; what applies at once is a domain, a volume, an alert or a name.
 */
@Composable
fun ServiceSettingsPage(project: ProjectModel, item: CanvasService) {
    val home = LocalHome.current
    // Another environment has settings of its own.
    key(item.id, project.environmentID) {
        val settings = remember { ServiceSettings(project, home, item) }
        CompositionLocalProvider(LocalSettings provides settings) { SettingsOfService(item.service.kind == "database") }
    }
}

@Composable
private fun SettingsOfService(database: Boolean) {
    val settings = LocalSettings.current
    val route = settings.home.route
    val place = LocalPlace.current
    val focus = LocalFocusManager.current
    val section = place.section
    val target = place.asked.requests
    LaunchedEffect(settings.version) { settings.load() }
    // The page is led to what the address names, and the address is shorter then.
    LaunchedEffect(section, target) {
        if (section == null && target == null) return@LaunchedEffect
        if (section == "backups" && database && settings.item.service.standbyOf == null) {
            // Where the schedule of a database's backups was before they had a page.
            route.settle { it.copy(servicePlace = ServicePlace.Backups, section = null) }
            return@LaunchedEffect
        }
        val (part, row) = SettingPart.of(settings.item.service.kind, section, target)
        if (row != null) settings.show(row) else if (part != null) settings.show(part)
        if (section != null) route.settle { it.copy(section = null) }
    }
    // Shown once: coming back to this step does not light the row again.
    LaunchedEffect(settings) {
        snapshotFlow { settings.target }.drop(1).collect { if (it == null && route.place.asked.requests != null) route.settle { p -> p.asking(p.asked.copy(requests = null)) } }
    }
    // Pressing beside a field is a way of leaving it.
    Box(Modifier.pointerInput(Unit) { detectTapGestures { focus.clearFocus() } }) {
        Page { if (database) SettingsColumn { DatabaseSettingsPage() } else AppSettings() }
    }
}

/** An app's: its name, its parts, its end. */
@Composable
private fun AppSettings() {
    val settings = LocalSettings.current
    val sends = settings.onlySends
    var ports by remember { mutableStateOf(emptyList<ServicePort>()) }
    LaunchedEffect(settings, sends) { if (sends) attempt { settings.client.get<List<ServicePort>>("${settings.path}/tcp-proxies", settings.query) }?.let { ports = it } }
    // Nothing listens where only a request is sent, so it has no address, unless one was left from before.
    val listens = !sends || !settings.item.domains.isNullOrEmpty() || ports.isNotEmpty() || settings.isSet("networking.port")
    Groups {
        Pane {
            NameSetting()
            IconSetting()
        }
        SettingsColumn { Groups { for (part in SettingPart.entries) if (part != SettingPart.Networking || listens) key(part) { PartOfSettings(part) } } }
        DeleteSetting()
    }
}

/** One part of the page under its name, where an address can lead (?section=networking). */
@Composable
private fun PartOfSettings(part: SettingPart) {
    val settings = LocalSettings.current
    val asked = settings.part == part
    val requester = remember { BringIntoViewRequester() }
    val room = LocalWindowInfo.current.containerSize.height
    LaunchedEffect(asked) {
        if (!asked) return@LaunchedEffect
        // What comes from the server beside it takes its place first. Its name stands a little under the top, not at it.
        repeat(6) { delay(200); requester.bringIntoView(Rect(0f, -room * 0.04f, 1f, room * 0.7f)) }
        settings.shown()
    }
    Column(Modifier.fillMaxWidth().bringIntoViewRequester(requester), Arrangement.spacedBy(10.dp)) {
        Box(Modifier.heightIn(min = Size.Small).padding(horizontal = 4.dp), Alignment.CenterStart) { Text(part.label, Step.Subtitle, Semibold, Inks.Fg, header = true) }
        when (part) {
            SettingPart.Source -> SourceSettings()
            SettingPart.Networking -> NetworkingSettings()
            SettingPart.Deploy -> DeploySettings()
            SettingPart.Scale -> ScaleSettings()
            SettingPart.Alerts -> AlertSettings()
        }
    }
}

/** What waits for the settings themselves, with the column its controls stand in. */
@Composable
private fun SettingsColumn(content: @Composable () -> Unit) {
    val settings = LocalSettings.current
    val density = LocalDensity.current
    var column by remember { mutableStateOf(320.dp) }
    Box(Modifier.fillMaxWidth().onSizeChanged { column = with(density) { it.width.toDp() - 200.dp }.coerceIn(200.dp, 320.dp) }) {
        val failure = settings.failure
        if (settings.config != null) CompositionLocalProvider(LocalSettingColumn provides column, content = content)
        else if (failure != null) PageError(failure) { settings.load() }
        else SkeletonRows(4)
    }
}
