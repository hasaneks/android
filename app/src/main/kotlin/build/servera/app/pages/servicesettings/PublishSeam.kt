package build.servera.app.pages.servicesettings

import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import build.servera.app.pages.settings.domains.PublishDialog
import build.servera.app.pages.settings.domains.PublishRow
import build.servera.core.settings.Publishing
import build.servera.design.Dialog

/**
 * The row that says an installation is closed to the internet, with the way to publish it (GET /settings/publish).
 * It belongs to the Domains of the installation's settings, whose dialog it opens; `published` reads the addresses again.
 */
@Composable
fun PublishSlot(published: suspend () -> Unit) {
    var asked by remember { mutableStateOf<Publishing?>(null) }
    // The row goes once it is published, and its dialog stays until the addresses answer.
    PublishRow { asked = it }
    Dialog(asked, { asked = null }) { PublishDialog(it, published) }
}
