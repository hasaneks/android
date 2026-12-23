package build.servera.app.pages.service

import androidx.compose.runtime.Composable
import build.servera.app.model.ProjectModel
import build.servera.core.CanvasService
import build.servera.design.EmptyState
import build.servera.design.Page
import java.util.UUID

@Composable fun DeploymentPage(project: ProjectModel, item: CanvasService, deployment: UUID) = Page { EmptyState("Deployment") }
