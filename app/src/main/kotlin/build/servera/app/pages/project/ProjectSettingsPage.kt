package build.servera.app.pages.project

import androidx.compose.runtime.Composable
import build.servera.app.model.ProjectModel
import build.servera.core.ProjectPane
import build.servera.design.EmptyState
import build.servera.design.Page

@Composable fun ProjectSettingsPage(project: ProjectModel, pane: ProjectPane?) = Page { EmptyState("Settings") }
@Composable fun ProjectPanePage(project: ProjectModel, pane: ProjectPane) = Page { EmptyState("Settings") }
