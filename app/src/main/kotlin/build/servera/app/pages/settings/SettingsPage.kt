package build.servera.app.pages.settings

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.pulltorefresh.PullToRefreshBox
import androidx.compose.material3.pulltorefresh.PullToRefreshDefaults
import androidx.compose.material3.pulltorefresh.rememberPullToRefreshState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.Stable
import androidx.compose.runtime.compositionLocalOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import build.servera.app.model.LocalHome
import build.servera.app.model.LocalPlace
import build.servera.app.model.Session
import build.servera.app.pages.settings.activity.ActivityPane
import build.servera.app.pages.settings.agents.AgentsPane
import build.servera.app.pages.settings.backups.InstallationBackupsPane
import build.servera.app.pages.settings.domains.DomainsPane
import build.servera.app.pages.settings.extensions.ExtensionPage
import build.servera.app.pages.settings.extensions.ExtensionsPane
import build.servera.app.pages.settings.notifications.NotificationsPane
import build.servera.app.pages.settings.people.AdministratorsPane
import build.servera.app.pages.settings.people.PeoplePane
import build.servera.app.pages.settings.signin.SignInPane
import build.servera.app.pages.settings.sources.SourcesPane
import build.servera.app.pages.settings.updates.UpdatesPane
import build.servera.app.pages.settings.you.YouPane
import build.servera.core.SettingsPane
import build.servera.core.extensions.ExtUI
import build.servera.design.Closer
import build.servera.design.EmptyState
import build.servera.design.Inks
import build.servera.design.LocalPageInsets
import build.servera.design.LocalWide
import build.servera.design.Page
import build.servera.design.SettingsFrame
import kotlinx.coroutines.launch

/** The installation's Settings: the words of its panes, and the one in view. On a phone the words are a page, and each pane opens from it. */
@Composable
fun SettingsPage() {
    val home = LocalHome.current
    val place = LocalPlace.current
    val pane = place.pane
    val chosen = if (LocalWide.current) pane?.parent ?: pane else null
    SettingsFrame(panes(home.session).map { it to it.label }, chosen, { home.route.openSettings(it) }, showing = listOf(place.extension, place.extensionPages.lastOrNull())) { shown ->
        // Agents and Tokens open from You, Administrators, Sign-In and the Activity Log from People.
        if (pane != null && pane.parent == shown) Closer(pane.label, { home.route.openSettings(shown) }) { PaneContent(pane) }
        else if (shown == SettingsPane.Extensions && place.extension != null) (place.extensionPages.lastOrNull() ?: ExtUI.FIRST).let { key(place.extension, it) { ExtensionPage(place.extension!!, it) } }
        else PaneContent(shown)
    }
}

/** A pane as a page of its own: a phone's. */
@Composable
fun SettingsPanePage(pane: SettingsPane) = PulledPage { PaneContent(pane) }

/** A page that reads itself again when it is pulled down. */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun PulledPage(content: @Composable () -> Unit) {
    val pull = remember { PullToRead() }
    val state = rememberPullToRefreshState()
    val scope = rememberCoroutineScope()
    var pulls by remember { mutableStateOf(false) }
    PullToRefreshBox(pulls, {
        scope.launch { pulls = true; try { pull.read?.invoke() } finally { pulls = false } }
    }, Modifier.fillMaxSize().background(Inks.Bg.color), state, indicator = {
        PullToRefreshDefaults.Indicator(state, pulls, Modifier.align(Alignment.TopCenter).padding(top = LocalPageInsets.current.calculateTopPadding()), containerColor = Inks.Surface.color, color = Inks.Fg.color)
    }) { CompositionLocalProvider(LocalPull provides pull) { Page { content() } } }
}

/** How the pane in view reads itself again. Only the page around it scrolls, and so only that can be pulled. */
@Stable
class PullToRead { internal var read: (suspend () -> Unit)? = null }
private val LocalPull = compositionLocalOf<PullToRead?> { null }

/** What pulling the page down does. */
@Composable
fun ReadsAgain(read: suspend () -> Unit) {
    val pull = LocalPull.current ?: return
    val latest by rememberUpdatedState(read)
    DisposableEffect(pull) {
        val own: suspend () -> Unit = { latest() }
        pull.read = own
        onDispose { if (pull.read === own) pull.read = null }
    }
}

@Composable
private fun PaneContent(pane: SettingsPane) {
    val session = LocalHome.current.session
    // A link can lead to a pane that is not this person's.
    // An administrator is told what an older server lacks.
    val lacks = pane == SettingsPane.Extensions && session.isAdmin
    if (session.user != null && pane.parent == null && pane !in panes(session) && !lacks) return EmptyState(if (pane == SettingsPane.Sources) "Viewers cannot open this" else "Only administrators can open this")
    when (pane) {
        SettingsPane.You -> YouPane()
        SettingsPane.Notifications -> NotificationsPane()
        SettingsPane.Backups -> InstallationBackupsPane()
        SettingsPane.Domains -> DomainsPane()
        SettingsPane.Sources -> SourcesPane()
        SettingsPane.Extensions -> ExtensionsPane()
        SettingsPane.People -> PeoplePane()
        SettingsPane.Updates -> UpdatesPane()
        SettingsPane.Agents -> AgentsPane()
        SettingsPane.Administrators -> AdministratorsPane()
        SettingsPane.SignIn -> SignInPane()
        SettingsPane.Activity -> ActivityPane()
    }
}

/** The panes this person has something to set in. */
private fun panes(session: Session): List<SettingsPane> = SettingsPane.entries.filter { pane ->
    pane.parent == null && when (pane) {
        SettingsPane.Backups, SettingsPane.Domains, SettingsPane.Updates -> session.isAdmin
        SettingsPane.Extensions -> session.isAdmin && session.knowsExtensions == true
        SettingsPane.Sources -> session.isAdmin || session.workspace != null && session.role != "viewer"
        SettingsPane.People -> session.workspace != null
        else -> true
    }
}
