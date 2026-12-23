package build.servera.app.pages.variables

import androidx.compose.runtime.Composable
import build.servera.app.model.ProjectModel
import build.servera.core.CanvasService
import build.servera.design.EmptyState
import build.servera.design.Page

@Composable fun VariablesPage(project: ProjectModel, item: CanvasService) = Page { EmptyState("Variables") }
