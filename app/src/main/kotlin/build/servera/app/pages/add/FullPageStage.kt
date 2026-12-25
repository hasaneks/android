package build.servera.app.pages.add

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.widthIn
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import build.servera.app.model.LocalHome
import build.servera.core.FullPage
import build.servera.design.Corner
import build.servera.design.Inks
import build.servera.design.LocalPageInsets
import build.servera.design.LocalWide
import build.servera.design.Semibold
import build.servera.design.Step
import build.servera.design.Text
import build.servera.design.onPane

/** A page that takes the whole window for a while: making a project, or bringing one in. */
@Composable
fun FullPageStage(page: FullPage) = when (page) {
    FullPage.NewProject -> NewProjectPage()
    is FullPage.ImportCompose -> ComposeImportPage(page.project)
    FullPage.ImportRailway -> RailwayImportPage()
    // It is asked over the place one is at (Frames).
    is FullPage.Question -> {}
}

/** A new project: whatever is chosen starts one of its own. */
@Composable
private fun NewProjectPage() {
    val route = LocalHome.current.route
    val insets = LocalPageInsets.current
    if (!LocalWide.current) return Column(Modifier.fillMaxSize().padding(top = insets.calculateTopPadding(), bottom = insets.calculateBottomPadding())) {
        ImportHead(route::farther) { Text("New Project", Step.Subtitle, Semibold, Inks.Fg, header = true) }
        AddSurface(null, modifier = Modifier.weight(1f), page = true, leave = route::farther)
    }
    BoxWithConstraints(Modifier.fillMaxSize().padding(top = insets.calculateTopPadding(), bottom = insets.calculateBottomPadding()).imePadding(), Alignment.TopCenter) {
        // As far down as on the dashboard, or as high as a small window needs it.
        val top = maxOf(16.dp, minOf(40.dp + maxHeight * 0.04f, maxHeight - ADD_HEIGHT - 24.dp))
        Box(Modifier.padding(start = 24.dp, end = 24.dp, top = top, bottom = 24.dp).widthIn(max = 640.dp).fillMaxWidth().onPane(Corner.Dialog)) { AddSurface(null, page = true, leave = route::farther) }
    }
}
