package build.servera.app.pages.variables

import androidx.compose.foundation.layout.Box
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import build.servera.app.model.ProjectModel
import build.servera.core.CanvasService
import build.servera.design.Page

/** The variables the service starts with. */
@Composable
fun VariablesPage(project: ProjectModel, item: CanvasService) {
    val watch = remember { PressWatch() }
    // A press on the empty page under the list leaves a field as well.
    Box(Modifier.leavesFields(watch)) { Page { VariablesEditor(project, item.id, watch) } }
}
