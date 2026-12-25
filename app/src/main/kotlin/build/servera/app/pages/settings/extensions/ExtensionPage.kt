package build.servera.app.pages.settings.extensions

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.text.selection.SelectionContainer
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import build.servera.app.frame.NotHere
import build.servera.app.frame.WhileSeen
import build.servera.app.frame.browse
import build.servera.app.model.LocalHome
import build.servera.app.pages.settings.ReadsAgain
import build.servera.app.pages.settings.dashboard
import build.servera.app.pages.settings.rememberOpener
import build.servera.core.Format
import build.servera.core.Place
import build.servera.core.SettingsPane
import build.servera.core.Tone
import build.servera.core.extensions.ExtUI
import build.servera.core.extensions.InstalledExtension
import build.servera.design.ActionRow
import build.servera.design.Button
import build.servera.design.Closer
import build.servera.design.Dialog
import build.servera.design.Dot
import build.servera.design.EmptyState
import build.servera.design.Groups
import build.servera.design.Inks
import build.servera.design.Kind
import build.servera.design.Loaded
import build.servera.design.LocalWide
import build.servera.design.Pane
import build.servera.design.Semibold
import build.servera.design.Step
import build.servera.design.Text
import build.servera.design.ink
import build.servera.design.largeType
import build.servera.design.now
import java.time.Duration
import java.time.Instant
import java.util.UUID

/**
 * A page of an extension, drawn from what the server says of it. The frame round it is Servera's, so whose page it is
 * and whether anybody read its code is always said by us.
 */
@Composable
fun ExtensionPage(id: UUID, page: String) {
    val home = LocalHome.current
    val route = home.route
    val context = LocalContext.current
    val wide = LocalWide.current
    val screen = home.keep("extension pages") { ExtensionScreens() }.of(id, page) { ExtensionScreen(id, page, home.client) }
    val isFirst = page == ExtUI.FIRST
    val ext = screen.ext

    /** The page this one goes back to is put under it, without a word. */
    fun lies() {
        val view = screen.view ?: return
        if (route.place.extension != id) return
        val next = route.place.lying(page, view.under)
        if (next == route.place) return
        // On a phone it is one page more in the stack, which the one in view does not come from.
        if (!wide && next.extensionPages != route.place.extensionPages) route.quietly = true
        route.settle { next }
    }
    fun follow(way: ExtUI.Way) = when (way) {
        is ExtUI.Way.Page -> route.go { it.turning(way.name) }
        is ExtUI.Way.Link -> context.browse(way.address)
        is ExtUI.Way.To -> route.follow(way.place)
    }

    DisposableEffect(screen) { screen.appears(); onDispose { screen.leaves() } }
    WhileSeen(screen) { while (true) { screen.load(); screen.ext?.let(route::names); lies(); home.live.wait(10, busy = screen.isWorking) } }
    ReadsAgain(screen::load)

    val unreviewed = !isFirst && ext != null && !ext.isLeaving && !ext.standing.reviewed
    Closer(ext?.name ?: route.names[id] ?: "Extension", { route.go { it.closingExtension() } }, mark = if (unreviewed) ({ StandingMark(false, 18.dp, says = true) }) else null) {
        when {
            screen.isGone -> NotHere(Place::leavingExtension) { EmptyState("This extension is not installed") { Button("All Extensions", Kind.Primary) { route.openSettings(SettingsPane.Extensions) } } }
            ext != null && (ext.isLeaving || screen.isMissing && isFirst) -> Groups { Waits(ext); Manage(ext) }
            screen.isMissing -> NotHere(Place::closingExtension) { EmptyState("This page is not here any more") }
            else -> Loaded(screen.view, screen.failure, screen::load) { view ->
                // How long ago something was goes on while nothing changes.
                val now = now(Duration.ofSeconds(30))
                if (ext != null) Groups {
                    Head(screen, ext, view, isFirst, now, ::follow)
                    for (block in view.blocks) ExtensionBlock(screen, block, now, ::follow)
                    if (isFirst) Manage(ext)
                }
            }
        }
    }
    Dialog(screen.asking, { screen.asking = null }, locked = screen.asking?.let { screen.isWorking(it) && screen.said(it.spot)?.by != it.id } == true) { ExtensionDialog(screen, it, ::follow) }
}

@Composable
private fun Manage(ext: InstalledExtension) {
    val home = LocalHome.current
    val open = rememberOpener()
    Pane { ActionRow(if (ext.hasUpdate) "Update in Dashboard" else "Manage in Dashboard", end = { Leaves() }) { open(home.dashboard("extensions/${ext.id}")) } }
}

/** An extension that has not sent its first page yet, as while it starts, or that is being removed: how it is stands there instead. */
@Composable
private fun Waits(ext: InstalledExtension) = Column(Modifier.fillMaxWidth(), Arrangement.spacedBy(16.dp)) {
    StandingLine(ext.standing)
    Headed(ext.tone, ext.busy) { Text(ext.label, Step.Heading, Semibold, Inks.Fg, header = true) }
}

/** Large words with the dot that says how it is, at the middle of their first line. */
@Composable
private fun Headed(tone: Tone?, busy: Boolean, content: @Composable () -> Unit) = Row(Modifier.fillMaxWidth().semantics(mergeDescendants = true) { }, Arrangement.spacedBy(12.dp)) {
    if (tone != null) Box(Modifier.padding(top = 12.dp)) { Dot(tone, busy, 10.dp) }
    Column(Modifier.weight(1f), Arrangement.spacedBy(4.dp)) { content() }
}

/** How the page is, in a line as large as it matters, with its buttons under it. */
@Composable
private fun Head(screen: ExtensionScreen, ext: InstalledExtension, view: ExtUI.Page, isFirst: Boolean, now: Instant, follow: (ExtUI.Way) -> Unit) {
    // The first page is called as its extension, which is said already.
    val words = if (isFirst) view.state?.text else view.title
    val quiet = listOfNotNull(if (isFirst) null else view.state?.text, view.state?.note).filter { it.isNotEmpty() }.joinToString(" · ")
    // Only where it is not simply running.
    val how = if (!ext.answers) ext.heardAt?.let { "Last heard from ${Format.ago(it, now)}" } ?: "Not heard from yet" else if (isFirst && ext.tone != Tone.Success) ext.label else null
    val buttons = view.second != null || view.main != null || view.menu.isNotEmpty()
    val said = screen.said("/").takeIf { screen.asking == null }
    if (!isFirst && how == null && words.isNullOrEmpty() && !buttons && said == null) return
    Column(Modifier.fillMaxWidth(), Arrangement.spacedBy(20.dp)) {
        if (isFirst || how != null) Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
            if (isFirst) StandingLine(ext.standing)
            if (how != null) Row(Modifier.semantics(mergeDescendants = true) { }, Arrangement.spacedBy(8.dp), Alignment.CenterVertically) {
                Box(Modifier.width(20.dp), Alignment.Center) { Dot(if (ext.answers) ext.tone else Tone.Warning, ext.busy) }
                Text(how, Step.Body, ink = Inks.FgMuted)
            }
        }
        val beside = LocalWide.current && !largeType
        @Composable fun heading() {
            if (!words.isNullOrEmpty()) Headed(view.state?.tone, view.state?.busy == true) {
                Text(words, if (words.length > 60) Step.Title else Step.Heading, Semibold, Inks.Fg, header = true)
                if (quiet.isNotEmpty()) Text(quiet, Step.Body, ink = Inks.FgMuted)
            }
        }
        @Composable fun bar() {
            if (buttons) Row(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalAlignment = Alignment.CenterVertically) {
                view.second?.let { ExtensionButton(screen, it, Kind.Secondary, follow = follow) }
                view.main?.let { ExtensionButton(screen, it, Kind.Primary, follow = follow) }
                if (view.menu.isNotEmpty()) ExtensionMenu(screen, view.menu, view.title, follow)
            }
        }
        if (beside) Row(horizontalArrangement = Arrangement.spacedBy(24.dp)) { Box(Modifier.weight(1f)) { heading() }; bar() }
        else if (!words.isNullOrEmpty() || buttons) Column(verticalArrangement = Arrangement.spacedBy(16.dp)) { heading(); bar() }
        if (said != null) SelectionContainer { Text(said.text, Step.Body, ink = said.tone?.ink ?: Inks.FgMuted) }
    }
}
