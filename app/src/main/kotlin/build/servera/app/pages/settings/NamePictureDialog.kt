package build.servera.app.pages.settings

import android.content.Context
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.ImageDecoder
import android.graphics.Paint
import android.net.Uri
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.PickVisualMediaRequest
import androidx.activity.result.contract.ActivityResultContracts.PickVisualMedia
import androidx.compose.foundation.Image
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.unit.dp
import build.servera.app.frame.Avatar
import build.servera.app.frame.ProjectLogo
import build.servera.core.APIError
import build.servera.design.Button
import build.servera.design.CancelButton
import build.servera.design.Corner
import build.servera.design.DialogFrame
import build.servera.design.Field
import build.servera.design.FormField
import build.servera.design.Kind
import build.servera.design.LocalDismiss
import build.servera.design.Scale
import build.servera.design.WorkButton
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.io.ByteArrayOutputStream
import java.io.IOException
import kotlin.math.max
import kotlin.math.roundToInt

/** What becomes of a picture: it stays, it goes, or this takes its place. */
sealed interface NewPicture {
    data object Kept : NewPicture
    data object Gone : NewPicture
    class New(val data: ByteArray, val image: ImageBitmap) : NewPicture
}

/**
 * The name and the picture of a person or a workspace. Nothing changes before Save. A `person` is a circle, and
 * has initials without a picture. `save` is given the name when it is another one.
 */
@Composable
fun NamePictureDialog(name: String, address: String?, person: Boolean, longest: Int, save: suspend (name: String?, picture: NewPicture) -> Unit) {
    var typed by remember { mutableStateOf(name) }
    var picture by remember { mutableStateOf<NewPicture>(NewPicture.Kept) }
    var failure by remember { mutableStateOf<Throwable?>(null) }
    val dismiss = LocalDismiss.current
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val pick = rememberLauncherForActivityResult(PickVisualMedia()) { uri ->
        if (uri != null) scope.launch {
            failure = null
            val square = squarePicture(context, uri, person)
            if (square != null) picture = square else failure = APIError(0, "This picture cannot be read. Choose a PNG, JPEG or HEIC.")
        }
    }
    fun choose() = pick.launch(PickVisualMediaRequest(PickVisualMedia.ImageOnly))
    val now = picture
    val stored = address?.takeIf { it.isNotEmpty() && now == NewPicture.Kept }
    val has = stored != null || now is NewPicture.New
    val called = typed.trim()
    DialogFrame("Name and Picture", actions = listOf(
        { CancelButton() },
        {
            WorkButton("Save", Kind.Primary) {
                if (called == name && now == NewPicture.Kept) return@WorkButton dismiss()
                failure = null
                try { save(called.takeIf { it != name }, now); dismiss() } catch (e: CancellationException) { throw e } catch (e: Exception) { failure = e }
            }
        },
    )) {
        Column(verticalArrangement = Arrangement.spacedBy(20.dp)) {
            Row(horizontalArrangement = Arrangement.spacedBy(20.dp), verticalAlignment = Alignment.CenterVertically) {
                val shape = if (person) CircleShape else RoundedCornerShape(Corner.Card.dp)
                Box(Modifier.size(80.dp).clip(shape).clickable { choose() }.clearAndSetSemantics { }) {
                    if (now is NewPicture.New) Image(now.image, null, Modifier.size(80.dp))
                    else if (person) Avatar(called.ifEmpty { name }, stored, 80.dp) else ProjectLogo(stored, 80.dp)
                }
                Column(verticalArrangement = Arrangement.spacedBy(2.dp)) {
                    Button(if (has) "Change Picture…" else "Choose Picture…", scale = Scale.Small) { choose() }
                    if (has) Button("Remove", Kind.Ghost, Scale.Small) { picture = if (address.isNullOrEmpty()) NewPicture.Kept else NewPicture.Gone }
                }
            }
            FormField("Name", wants = if (called.isEmpty()) "Enter a name" else null) { Field("Name", typed, { typed = it.take(longest) }) }
            ProblemNote(failure)
        }
    }
}

/** The middle of a picture as a square of 256 pixels: what the installation keeps. */
private suspend fun squarePicture(context: Context, uri: Uri, person: Boolean): NewPicture.New? = withContext(Dispatchers.IO) {
    val side = 256
    val whole = try {
        ImageDecoder.decodeBitmap(ImageDecoder.createSource(context.contentResolver, uri)) { decoder, info, _ ->
            val scale = side.toFloat() / minOf(info.size.width, info.size.height)
            decoder.setTargetSize(max(side, (info.size.width * scale).roundToInt()), max(side, (info.size.height * scale).roundToInt()))
            decoder.allocator = ImageDecoder.ALLOCATOR_SOFTWARE
        }
    } catch (_: IOException) { return@withContext null }
    val square = Bitmap.createBitmap(side, side, Bitmap.Config.ARGB_8888)
    Canvas(square).run {
        // A photograph has no see-through parts: what has some stands on white.
        if (person) drawColor(Color.WHITE)
        drawBitmap(whole, (side - whole.width) / 2f, (side - whole.height) / 2f, Paint(Paint.FILTER_BITMAP_FLAG))
    }
    val out = ByteArrayOutputStream()
    if (person) square.compress(Bitmap.CompressFormat.JPEG, 90, out) else square.compress(Bitmap.CompressFormat.PNG, 100, out)
    NewPicture.New(out.toByteArray(), square.asImageBitmap())
}
