package build.servera.app.pages.settings

import android.net.Uri
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.PickVisualMediaRequest
import androidx.activity.result.contract.ActivityResultContracts.OpenDocument
import androidx.activity.result.contract.ActivityResultContracts.PickVisualMedia
import androidx.compose.runtime.Composable
import build.servera.design.MenuItem
import build.servera.design.MenuPopup

/** Where a picture is chosen from: the photos, or the files with whatever clouds the phone has there. */
@Composable
fun PictureMenu(open: Boolean, close: () -> Unit, chosen: (Uri) -> Unit) {
    val photos = rememberLauncherForActivityResult(PickVisualMedia()) { if (it != null) chosen(it) }
    val files = rememberLauncherForActivityResult(OpenDocument()) { if (it != null) chosen(it) }
    MenuPopup(open, close) {
        MenuItem("Photos") { photos.launch(PickVisualMediaRequest(PickVisualMedia.ImageOnly)) }
        MenuItem("Files") { files.launch(arrayOf("image/*")) }
    }
}
