package build.servera.app.pages.settings

import androidx.compose.runtime.Composable
import build.servera.app.model.ProjectModel
import build.servera.design.DialogFrame
import java.util.UUID

/**
 * Making a token: its name, what it may do and until when; then the token itself, once. It is for one project,
 * or without `project` for those that are chosen. `lock`: the token is there, which is shown only once, so
 * nothing but its own button ends the dialog.
 */
@Composable fun TokenDialog(project: ProjectModel?, lock: (Boolean) -> Unit, made: (UUID) -> Unit) = DialogFrame("Create Token")
