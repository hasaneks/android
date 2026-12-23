package build.servera.app.pages.project

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import build.servera.app.frame.mayAdd
import build.servera.app.model.LocalHome
import build.servera.app.model.LocalPlace
import build.servera.app.model.ProjectModel
import build.servera.design.Button
import build.servera.design.Icons
import build.servera.design.Inks
import build.servera.design.Kind
import build.servera.design.Scale
import build.servera.design.Step
import build.servera.design.Text
import build.servera.design.pagePadding

/** What stands on the map of a project with nothing in it: the way to add the first thing. */
@Composable
fun EmptyProject(project: ProjectModel) {
    val home = LocalHome.current
    Box(Modifier.fillMaxSize().padding(pagePadding()), Alignment.Center) {
        Column(horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.spacedBy(20.dp)) {
            Text("Nothing here yet", Step.Lead, ink = Inks.FgMuted)
            if (mayAdd(LocalPlace.current.copy(project = project.id), home.session, home.model)) Button("Add", Kind.Primary, Scale.Tall, Icons.Plus) { home.route.add() }
        }
    }
}
