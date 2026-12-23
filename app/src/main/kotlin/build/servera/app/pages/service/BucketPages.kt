package build.servera.app.pages.service

import androidx.compose.runtime.Composable
import build.servera.app.model.ProjectModel
import build.servera.core.CanvasService
import build.servera.design.EmptyState
import build.servera.design.Page

@Composable fun BucketOverviewPage(project: ProjectModel, item: CanvasService) = Page { EmptyState("Bucket") }
@Composable fun BucketSettingsPage(project: ProjectModel, item: CanvasService) = Page { EmptyState("Settings") }
