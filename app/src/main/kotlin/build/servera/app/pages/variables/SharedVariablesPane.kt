package build.servera.app.pages.variables

import androidx.compose.runtime.Composable
import build.servera.app.model.ProjectModel

/** The variables every service of the project can use, in the environment in view. */
@Composable
fun SharedVariablesPane(project: ProjectModel) = VariablesEditor(project)
