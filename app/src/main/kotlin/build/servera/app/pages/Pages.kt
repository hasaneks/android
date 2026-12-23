package build.servera.app.pages

import androidx.compose.runtime.Composable
import build.servera.app.model.ProjectModel
import build.servera.app.model.ServiceQuestion
import build.servera.core.CanvasService
import build.servera.core.FullPage
import build.servera.core.ProjectPane
import build.servera.core.SettingsPane
import build.servera.design.DialogFrame
import build.servera.design.EmptyState
import build.servera.design.Page
import java.util.UUID

// The pages that are not written yet. Each leaves this file when its own is.

@Composable private fun Soon(name: String) = Page { EmptyState(name) }
@Composable private fun SoonDialog(name: String) = DialogFrame(name)

@Composable fun MapPage(project: ProjectModel) = Soon("Services")
@Composable fun ProjectLogsPage(project: ProjectModel) = Soon("Logs")
@Composable fun ProjectHealthPage(project: ProjectModel) = Soon("Health")
@Composable fun ProjectSettingsPage(project: ProjectModel, pane: ProjectPane?) = Soon("Settings")
@Composable fun ProjectPanePage(project: ProjectModel, pane: ProjectPane) = Soon(pane.label)
@Composable fun RecentlyDeletedDialog() = SoonDialog("Recently Deleted")
@Composable fun NewEnvironmentDialog(project: ProjectModel) = SoonDialog("New Environment")
@Composable fun SyncDialog(project: ProjectModel) = SoonDialog("Sync")
@Composable fun ReviewChanges(project: ProjectModel) = SoonDialog("Review")

@Composable fun ServiceStage(project: ProjectModel, item: CanvasService, pushed: Boolean = false) = Soon(item.service.name)
@Composable fun VolumeStage(project: ProjectModel, item: CanvasService, volume: UUID) = Soon("Volume")
@Composable fun DeploymentPage(project: ProjectModel, item: CanvasService, deployment: UUID) = Soon("Deployment")
@Composable fun TerminalPage(project: ProjectModel, item: CanvasService) = Soon("Terminal")
@Composable fun ServiceQuestionDialog(question: ServiceQuestion, close: () -> Unit) {}
/** What the page of something open in a database's Data is called. */
fun dataTitle(open: String, section: String?, template: String?): String = open

@Composable fun ServersPage() = Soon("Servers")
@Composable fun ServerPage(server: UUID) = Soon("Server")
@Composable fun AddServerDialog() = SoonDialog("Add Server")
@Composable fun SettingsPage() = Soon("Settings")
@Composable fun SettingsPanePage(pane: SettingsPane) = Soon(pane.label)

@Composable fun FullPageStage(page: FullPage) = Soon("New Project")
@Composable fun AddLayer(project: ProjectModel, start: String, close: () -> Unit) {}
@Composable fun SearchLayer(close: () -> Unit) {}
@Composable fun ApproveDialog(question: UUID, close: () -> Unit) {}
