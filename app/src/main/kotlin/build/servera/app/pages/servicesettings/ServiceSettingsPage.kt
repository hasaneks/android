package build.servera.app.pages.servicesettings

import androidx.compose.runtime.Composable
import build.servera.app.model.ProjectModel
import build.servera.core.CanvasService
import build.servera.design.EmptyState
import build.servera.design.Page

@Composable fun ServiceSettingsPage(project: ProjectModel, item: CanvasService) = Page { EmptyState("Settings") }
