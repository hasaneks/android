package build.servera.app.pages.service

import androidx.compose.runtime.Composable
import build.servera.app.model.ProjectModel
import build.servera.core.CanvasService

// Where a database's page has more than another service's. Each is one composable of the database pages, called
// by the overview in the place it has there.

/** Tables that are gone, with the way back (Database/LostTables.swift). */
@Composable
internal fun LostTablesSlot(project: ProjectModel, item: CanvasService) {}

/** On a database restored beside another one: its data on its way, and who uses the other (Database/RestoredFrom.swift). */
@Composable
internal fun RestoredFromSlot(project: ProjectModel, item: CanvasService) {}

/** The connection string, over the addresses it goes with (Database/ConnectionString.swift). */
@Composable
internal fun ConnectionStringSlot(project: ProjectModel, item: CanvasService, reach: @Composable () -> Unit) = reach()

/** "Connect", beside the state (Database/ConnectButton.swift). */
@Composable
internal fun ConnectButtonSlot(project: ProjectModel, item: CanvasService) {}
