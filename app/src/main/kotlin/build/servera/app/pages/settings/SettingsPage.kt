package build.servera.app.pages.settings

import androidx.compose.runtime.Composable
import build.servera.core.SettingsPane
import build.servera.design.EmptyState
import build.servera.design.Page

@Composable fun SettingsPage() = Page { EmptyState("Settings") }
@Composable fun SettingsPanePage(pane: SettingsPane) = Page { EmptyState("Settings") }
