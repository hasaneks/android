package build.servera.app.pages.logs

import android.content.Context
import android.net.Uri
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.ActivityResultLauncher
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import build.servera.app.model.LocalHome
import build.servera.core.Format
import build.servera.core.Unread
import build.servera.core.logs.LogFormat
import build.servera.core.logs.LogRecord
import build.servera.design.Clipboard
import build.servera.design.DialogFrame
import build.servera.design.Inks
import build.servera.design.Kind
import build.servera.design.LocalDismiss
import build.servera.design.Segmented
import build.servera.design.Step
import build.servera.design.Text
import build.servera.design.WorkButton
import java.io.IOException
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

/** Hands a text to the person as a file: the system asks where it goes. */
class HandedFile(private val context: Context) {
    internal lateinit var launcher: ActivityResultLauncher<String>
    private var asked: CompletableDeferred<Uri?>? = null
    internal fun answered(place: Uri?) { asked?.complete(place) }

    suspend fun give(text: String, name: String): Boolean = give(text.encodeToByteArray(), name)
    /** Whether it was saved; false when the person chose no place for it. */
    suspend fun give(bytes: ByteArray, name: String): Boolean {
        val answer = CompletableDeferred<Uri?>().also { asked = it }
        launcher.launch(name)
        val place = answer.await() ?: return false
        withContext(Dispatchers.IO) { (context.contentResolver.openOutputStream(place, "wt") ?: throw IOException("The file could not be written")).use { it.write(bytes) } }
        return true
    }
}

@Composable
fun rememberHandedFile(): HandedFile {
    val context = LocalContext.current.applicationContext
    val file = remember { HandedFile(context) }
    // Of no kind the system knows, so that it leaves the name's ending as it is.
    file.launcher = rememberLauncherForActivityResult(ActivityResultContracts.CreateDocument("application/octet-stream"), file::answered)
    return file
}

/** The lines of a search as a file, or on the clipboard: all of its span, not only what the list has read. */
@Composable
fun LogDownloadDialog(name: String, feed: LogFeed, /** How many lines there are, once that is known. */ total: Int?) {
    var format by remember { mutableStateOf(LogFormat.Text) }
    var read by remember { mutableStateOf<Int?>(null) }
    var failure by remember { mutableStateOf<String?>(null) }
    val file = rememberHandedFile()
    val dismiss = LocalDismiss.current
    val context = LocalContext.current
    val toasts = LocalHome.current.toasts
    val all = total?.let { minOf(it, LogFormat.MOST) }
    val got = read
    val said = when {
        got != null && all != null && all > 1000 -> "${Format.count(got)} of ${Format.plural(all, "line")}"
        total == null || all == null -> feed.span.name()
        else -> "${if (total > LogFormat.MOST) "The newest ${Format.count(LogFormat.MOST)} of ${Format.count(total)} lines" else Format.plural(all, "line")} · ${feed.span.name()}"
    }

    suspend fun hand(give: suspend (List<LogRecord>, String) -> Unit) {
        failure = null
        read = 0
        try {
            val lines = everyLine(feed) { read = it }
            val how = format
            give(lines, withContext(Dispatchers.Default) { how.written(lines) })
        } catch (e: CancellationException) { throw e } catch (e: Exception) { failure = Unread.why(e) } finally { read = null }
    }

    DialogFrame("Download", actions = listOf(
        {
            WorkButton("Copy", enabled = got == null && total != 0) {
                hand { lines, text -> Clipboard.copy(context, text); dismiss(); toasts.show("${Format.plural(lines.size, "line")} copied") }
            }
        },
        { WorkButton("Download", Kind.Primary, enabled = got == null && total != 0) { hand { _, text -> if (file.give(text, LogFormat.file(name, format.ending))) dismiss() } } },
    )) {
        Column(verticalArrangement = Arrangement.spacedBy(16.dp)) {
            Segmented("Format", format, LogFormat.entries.map { it to it.label }, Modifier.alpha(if (read == null) 1f else 0.5f)) { if (read == null) format = it }
            Text(said, Step.Body, ink = Inks.FgMuted, tabular = true)
            failure?.let { Text(it, Step.Body, ink = Inks.Danger) }
        }
    }
}

/** Every line of the search, oldest first: page by page from the newest. */
private suspend fun everyLine(feed: LogFeed, read: (Int) -> Unit): List<LogRecord> {
    val pages = ArrayList<List<LogRecord>>()
    var before: String? = null
    var n = 0
    while (n < LogFormat.MOST) {
        val page = feed.source.page(feed.q, feed.span, before = before, limit = 1000)
        if (page.lines.isEmpty()) break
        pages += page.lines
        n += page.lines.size
        read(minOf(n, LogFormat.MOST))
        before = page.oldest.takeIf { page.more } ?: break
    }
    return pages.asReversed().flatten().takeLast(LogFormat.MOST)
}
