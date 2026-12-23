package build.servera.app.pages.health

import androidx.compose.runtime.Composable
import build.servera.app.model.ProjectModel
import build.servera.design.EmptyState
import build.servera.design.Page

@Composable fun ProjectHealthPage(project: ProjectModel) = Page { EmptyState("Health") }
