package build.servera.app.frame

import android.content.ClipData
import android.content.Context
import android.content.Intent
import android.net.Uri
import androidx.core.content.FileProvider
import java.io.File
import java.io.Writer
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

/** Hands a file to another app, which may read it and nothing else. */
object Sharing {
    /** Written here for the time it takes to share it. Nothing tells when the other app has read it, so it goes with the next one, or when the app starts again. */
    fun room(context: Context) = File(context.cacheDir, "shared")

    suspend fun text(context: Context, name: String, write: (Writer) -> Unit) {
        val file = withContext(Dispatchers.IO) {
            val room = room(context).apply { deleteRecursively(); mkdirs() }
            File(room, name.replace('/', '-')).also { it.bufferedWriter().use(write) }
        }
        send(context, FileProvider.getUriForFile(context, "${context.packageName}.shared", file), "text/plain")
    }

    /** `file`: one this app may read, as where something was just saved. */
    fun send(context: Context, file: Uri, type: String) {
        val intent = Intent(Intent.ACTION_SEND).setType(type).putExtra(Intent.EXTRA_STREAM, file).addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
        intent.clipData = ClipData.newRawUri(null, file)
        context.startActivity(Intent.createChooser(intent, null).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
    }
}
