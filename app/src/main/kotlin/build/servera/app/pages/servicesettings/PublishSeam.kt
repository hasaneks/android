package build.servera.app.pages.servicesettings

import androidx.compose.runtime.Composable

/**
 * The row that says an installation is closed to the internet, with the way to publish it (GET /settings/publish).
 * It belongs to the Domains of the installation's settings, whose dialog it opens; `published` reads the addresses again.
 */
@Composable
fun PublishSlot(published: suspend () -> Unit) {}
