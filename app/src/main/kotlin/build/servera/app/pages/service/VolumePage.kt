package build.servera.app.pages.service

import androidx.compose.runtime.Composable
import build.servera.app.model.ProjectModel
import build.servera.core.CanvasService
import build.servera.core.VolumeSummary
import build.servera.design.EmptyState
import build.servera.design.Page

@Composable fun VolumePage(project: ProjectModel, item: CanvasService, volume: VolumeSummary) = Page { EmptyState("Volume") }
