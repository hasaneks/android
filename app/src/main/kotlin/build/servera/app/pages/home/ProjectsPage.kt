package build.servera.app.pages.home

import androidx.compose.runtime.Composable
import build.servera.app.frame.card
import build.servera.app.frame.Cards
import build.servera.app.model.LocalHome
import build.servera.core.ProjectNote
import build.servera.core.byUse
import build.servera.design.Loaded
import build.servera.design.Page
import build.servera.design.Pane
import build.servera.design.PaneRow
import androidx.compose.ui.Modifier

@Composable
fun ProjectsPage() {
    val home = LocalHome.current
    Page {
        Loaded(home.model.projects(home.session.workspace?.id), home.model.failure, { home.model.load() }) { projects ->
            Pane { for (p in projects.byUse) PaneRow(p.name, note = ProjectNote.of(p).whole, modifier = Modifier.card(Cards.project(p.id)), onClick = { home.route.openProject(p.id) }) }
        }
    }
}
