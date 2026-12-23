package build.servera.app.frame

import android.graphics.BitmapFactory
import android.util.LruCache
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Text as PlainText
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.TextUnit
import androidx.compose.ui.unit.dp
import build.servera.app.model.LocalHome
import build.servera.core.APIClient
import build.servera.core.attempt
import build.servera.design.Corner
import build.servera.design.Inks
import build.servera.design.Marks
import build.servera.design.Semibold
import com.caverock.androidsvg.SVG
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

/** Pictures the installation keeps (faces, logos), by address: it changes with each upload, so a kept one is never stale. */
object Pictures {
    private val kept = LruCache<String, ImageBitmap>(64)

    fun kept(client: APIClient, address: String): ImageBitmap? = kept.get(client.server + address)
    suspend fun load(client: APIClient, address: String): ImageBitmap? = kept(client, address)
        ?: attempt { client.data(address) }?.let { read(it) }?.also { kept.put(client.server + address, it) }

    /** No larger than it is ever shown: a picture someone uploaded may be a photograph. */
    suspend fun read(data: ByteArray, most: Int = 512): ImageBitmap? = withContext(Dispatchers.Default) {
        val size = BitmapFactory.Options().apply { inJustDecodeBounds = true }
        BitmapFactory.decodeByteArray(data, 0, data.size, size)
        if (size.outWidth <= 0) return@withContext runCatching { Marks.draw(SVG.getFromInputStream(data.inputStream()), 192) }.getOrNull()
        val sample = Integer.highestOneBit((minOf(size.outWidth, size.outHeight) / most).coerceAtLeast(1))
        BitmapFactory.decodeByteArray(data, 0, data.size, BitmapFactory.Options().apply { inSampleSize = sample })?.asImageBitmap()
    }
}

/** The picture at an address of the installation, once it is here. */
@Composable
fun rememberPicture(address: String?): ImageBitmap? {
    val client = LocalHome.current.client
    var picture by remember(address) { mutableStateOf(address?.takeIf { it.isNotEmpty() }?.let { Pictures.kept(client, it) }) }
    LaunchedEffect(address) { if (picture == null && !address.isNullOrEmpty()) picture = Pictures.load(client, address) }
    return picture
}

/** A person: their picture, or the first letters of their name. */
@Composable
fun Avatar(name: String, address: String?, size: Dp = 28.dp, modifier: Modifier = Modifier) {
    val picture = rememberPicture(address)
    val letters = name.split(' ', '@', '.').filter { it.isNotEmpty() }.take(2).joinToString("") { it.take(1) }.uppercase()
    Box(modifier.size(size).clip(CircleShape).background(Inks.Surface3.color).clearAndSetSemantics { }, Alignment.Center) {
        if (picture != null) Image(picture, null, Modifier.fillMaxSize(), contentScale = ContentScale.Crop)
        else PlainText(letters, color = Inks.FgMuted.color, fontSize = with(LocalDensity.current) { (size * 0.44f).toSp() } as TextUnit, fontWeight = Semibold, maxLines = 1)
    }
}

/** A project's or a workspace's own picture; nothing without one. */
@Composable
fun ProjectLogo(address: String?, size: Dp = 32.dp, modifier: Modifier = Modifier) {
    if (address.isNullOrEmpty()) return
    val picture = rememberPicture(address)
    val shape = RoundedCornerShape((if (size >= 32.dp) Corner.Control else Corner.Xs).dp)
    Box(modifier.size(size).clip(shape).then(if (picture == null) Modifier else Modifier.border(1.dp, Inks.Border.color, shape)).clearAndSetSemantics { }) {
        if (picture != null) Image(picture, null, Modifier.fillMaxSize(), contentScale = ContentScale.Crop)
    }
}
