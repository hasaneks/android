package build.servera.app.pages.logs

import androidx.compose.runtime.Composable
import build.servera.app.model.ProjectModel
import build.servera.core.CanvasService
import build.servera.design.EmptyState
import build.servera.design.Page

@Composable fun ServiceLogsPage(project: ProjectModel, item: CanvasService) = Page { EmptyState("Logs") }
