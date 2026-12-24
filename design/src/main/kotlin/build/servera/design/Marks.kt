package build.servera.design

import android.content.Context
import android.graphics.Bitmap
import android.graphics.Canvas
import android.util.LruCache
import androidx.compose.foundation.Image
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.size
import androidx.compose.runtime.Composable
import androidx.compose.runtime.Stable
import androidx.compose.runtime.mutableStateMapOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.ColorFilter
import androidx.compose.ui.graphics.ColorMatrix
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import build.servera.core.APIClient
import build.servera.core.CanvasService
import build.servera.core.ServicePreview
import build.servera.core.attempt
import com.caverock.androidsvg.PreserveAspectRatio
import com.caverock.androidsvg.SVG
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import kotlinx.serialization.Serializable

/** The marks and logos the app brings with it, drawn from their SVG files at the size they show in. */
object Marks {
    private val drawn = LruCache<String, ImageBitmap>(160)
    private var tinted: Set<String>? = null

    /** One drawn in the colour of the words around it. */
    fun isTinted(context: Context, name: String): Boolean {
        val all = tinted ?: context.assets.open("marks/tinted.txt").use { it.readBytes().decodeToString().lines().toSet() }.also { tinted = it }
        return name in all
    }

    fun image(context: Context, name: String, side: Int): ImageBitmap? {
        drawn.get("$name@$side")?.let { return it }
        val image = try { context.assets.open("marks/$name.svg").use { draw(SVG.getFromInputStream(it), side) } } catch (_: Exception) { null } ?: return null
        drawn.put("$name@$side", image)
        return image
    }

    fun draw(svg: SVG, side: Int): ImageBitmap? {
        // One without a box of its own is as large as it says.
        if (svg.documentViewBox == null) {
            if (svg.documentWidth <= 0 || svg.documentHeight <= 0) return null
            svg.setDocumentViewBox(0f, 0f, svg.documentWidth, svg.documentHeight)
        }
        svg.setDocumentWidth("100%"); svg.setDocumentHeight("100%")
        svg.documentPreserveAspectRatio = PreserveAspectRatio.LETTERBOX
        val bitmap = Bitmap.createBitmap(side, side, Bitmap.Config.ARGB_8888)
        svg.renderToCanvas(Canvas(bitmap))
        return bitmap.asImageBitmap()
    }
}

/** A mark or a logo by its name in the assets. `tint` for one of one colour; without it, the colour of the words around it. */
@Composable
fun MarkImage(name: String, size: Dp, tint: Color? = null, lift: Boolean = false, modifier: Modifier = Modifier, label: String? = null) {
    val context = LocalContext.current
    val side = with(LocalDensity.current) { size.roundToPx() }
    val image = remember(name, side) { Marks.image(context, name, side) } ?: return Box(modifier.size(size))
    val ink = LocalInk.current
    Image(image, label, modifier.size(size), colorFilter = when {
        tint != null -> ColorFilter.tint(tint)
        Marks.isTinted(context, name) -> ColorFilter.tint(ink)
        lift && LocalDark.current -> lifted
        else -> null
    })
}

/** Logos drawn in dark ink are lifted on the dark appearance, or they would disappear. */
private val lifted = ColorFilter.colorMatrix(ColorMatrix().apply { for (row in 0..2) this[row, 4] = 0.28f * 255 })

/**
 * The marks of templates the app does not bring: an installation newer than the app can have templates the app
 * has never seen. Each mark is the installation's own icon.svg, fetched once while the app runs.
 */
@Stable
class RemoteMarks(private val client: APIClient, private val scope: CoroutineScope) {
    class Mark(val key: String, val color: String?, val full: Boolean)
    @Serializable private data class Stack(val key: String, val icon: String, val mark: Drawn? = null) { @Serializable data class Drawn(val color: String? = null, val full: Boolean? = null) }

    private val images = mutableStateMapOf<String, ImageBitmap>()
    private var catalog by mutableStateOf<Map<String, Mark>?>(null)
    private val pending = HashSet<String>()

    /** How a template's mark is drawn, once the installation's list of templates is known; asking the first time reads that list. */
    fun mark(icon: String): Mark? {
        if (catalog == null && pending.add("")) scope.launch {
            val stacks = attempt { client.get<List<Stack>>("/stacks") }.orEmpty()
            catalog = stacks.associate { it.icon to Mark(it.key, it.mark?.color, it.mark?.full == true) }
        }
        return catalog?.get(icon)
    }

    fun image(icon: String): ImageBitmap? {
        images[icon]?.let { return it }
        val mark = catalog?.get(icon) ?: return null
        if (pending.add(icon)) scope.launch {
            val bytes = attempt { client.data("/api/v1/stacks/${mark.key}/icon.svg") } ?: return@launch
            withContext(Dispatchers.Default) { runCatching { Marks.draw(SVG.getFromInputStream(bytes.inputStream()), 128) }.getOrNull() }?.let { images[icon] = it }
        }
        return null
    }
}
val LocalRemoteMarks = staticCompositionLocalOf<RemoteMarks?> { null }

private fun hex(text: String?): Color? = text?.takeIf { it.length == 7 && it[0] == '#' }?.drop(1)?.toIntOrNull(16)?.let { Color(it or (0xFF shl 24)) }

/** A template's mark: one colour (the template's, or the words') on its shape, or a full-colour logo. One nobody knows is a stack. */
@Composable
fun TemplateMark(icon: String?, size: Dp = 26.dp, modifier: Modifier = Modifier) {
    val own = icon?.let { TemplateMarks.all[it] }
    val remote = LocalRemoteMarks.current
    if (own != null) return MarkImage("mark-$icon", size, if (own.full) null else hex(own.color) ?: Inks.Fg.color, own.full, modifier)
    val far = icon?.let { remote?.mark(it) }
    val image = if (far == null) null else remote?.image(icon)
    if (far != null && image != null) Image(image, null, modifier.size(size), colorFilter = if (!far.full) ColorFilter.tint(hex(far.color) ?: Inks.Fg.color) else if (LocalDark.current) lifted else null)
    else Glyph(Icons.Layers, size, Inks.FgMuted, modifier)
}

@Composable
private fun Glyph(icon: Icons, size: Dp, ink: Ink, modifier: Modifier) = Box(modifier.size(size), Alignment.Center) { Icon(icon, size * 0.75f, ink) }

private val logos = linkedMapOf(
    "postgres" to ("logo-postgresql" to false), "redis" to ("logo-redis" to false), "valkey" to ("logo-redis" to false), "mysql" to ("logo-mysql" to true),
    "mariadb" to ("logo-mariadb" to true), "mongo" to ("logo-mongodb" to false), "nginx" to ("logo-nginx" to false), "rabbitmq" to ("logo-rabbitmq" to false),
    "adminer" to ("logo-adminer" to true),
)

/** The logo for an image's name: postgres:18, bitnami/redis, … */
private fun logoOf(image: String?): Pair<String, Boolean>? {
    val bare = image.orEmpty().lowercase().substringBefore('@').substringBefore(':').split("/")
    return logos.entries.firstOrNull { (key, _) -> bare.any { key in it } }?.value
}

/**
 * A service's mark: a database's logo, then the logo of a known image, then what its source is (a repository,
 * an image, code). Bare, never on a tile of its own.
 */
@Composable
fun ServiceIcon(
    kind: String, template: String?, icon: String?, sourceType: String?, repo: String?, image: String?, size: Dp = 28.dp, modifier: Modifier = Modifier,
) {
    @Composable fun logo(it: Pair<String, Boolean>) = MarkImage(it.first, size, lift = it.second, modifier = modifier)
    @Composable fun host(name: String) = Box(modifier.size(size), Alignment.Center) { MarkImage(name, size * 0.82f, Inks.Fg.color) }
    if (kind == "bucket") return Glyph(Icons.Archive, size, Inks.Fg, modifier)
    (logos[template.orEmpty()] ?: logos[icon.orEmpty()])?.let { return logo(it) }
    // The mark of the template an app came from.
    if (!icon.isNullOrEmpty() && (icon in TemplateMarks.all || LocalRemoteMarks.current?.mark(icon) != null)) return TemplateMark(icon, size, modifier)
    if (sourceType == "image") logoOf(image)?.let { return logo(it) }
    if (kind == "database") return Glyph(Icons.Database, size, Inks.Fg, modifier)
    when (sourceType) {
        "repo" -> {
            // A bare "owner/name" is GitHub's; a server nobody knows is a branch.
            val at = repo.orEmpty().lowercase()
            if ("gitlab" in at) host("brand-gitlab") else if ("://" in at && "github" !in at) Glyph(Icons.GitBranch, size, Inks.Fg, modifier) else host("logo-github")
        }
        "image" -> logo("logo-docker" to false)
        "code" -> Glyph(Icons.Braces, size, Inks.Fg, modifier)
        else -> Glyph(Icons.Box, size, Inks.Fg, modifier)
    }
}

@Composable
fun ServiceIcon(of: ServicePreview, size: Dp = 28.dp, modifier: Modifier = Modifier) = ServiceIcon(of.kind, of.template, of.icon, of.sourceType, of.repo, of.image, size, modifier)

@Composable
fun ServiceIcon(of: CanvasService, size: Dp = 28.dp, modifier: Modifier = Modifier) =
    ServiceIcon(of.service.kind, of.service.template, of.service.icon, of.config?.source?.type, of.config?.source?.repo, of.config?.source?.image, size, modifier)
