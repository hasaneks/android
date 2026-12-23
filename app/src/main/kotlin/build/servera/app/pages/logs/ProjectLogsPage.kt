package build.servera.app.pages.logs

import androidx.compose.runtime.Composable
import build.servera.app.model.ProjectModel
import build.servera.design.EmptyState
import build.servera.design.Page

@Composable fun ProjectLogsPage(project: ProjectModel) = Page { EmptyState("Logs") }
