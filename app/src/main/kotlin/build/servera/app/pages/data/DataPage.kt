package build.servera.app.pages.data

import androidx.compose.runtime.Composable
import build.servera.app.model.ProjectModel
import build.servera.core.CanvasService
import build.servera.design.EmptyState
import build.servera.design.Page

@Composable fun DataPage(project: ProjectModel, item: CanvasService, pushed: Boolean) = Page { EmptyState("Data") }
/** What the page of something open in a database's Data is called. */
fun dataTitle(open: String, section: String?, template: String?): String = open
