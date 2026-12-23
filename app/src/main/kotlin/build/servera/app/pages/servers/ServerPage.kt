package build.servera.app.pages.servers

import androidx.compose.runtime.Composable
import build.servera.design.EmptyState
import build.servera.design.Page
import java.util.UUID

@Composable fun ServerPage(server: UUID) = Page { EmptyState("Server") }
