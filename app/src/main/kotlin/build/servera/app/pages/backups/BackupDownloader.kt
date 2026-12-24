package build.servera.app.pages.backups

import android.app.ActivityManager
import android.content.Context
import android.content.Intent
import android.net.Uri
import android.provider.DocumentsContract
import android.provider.OpenableColumns
import androidx.work.CoroutineWorker
import androidx.work.OneTimeWorkRequestBuilder
import androidx.work.OutOfQuotaPolicy
import androidx.work.WorkManager
import androidx.work.WorkerParameters
import androidx.work.await
import androidx.work.workDataOf
import build.servera.app.ServeraApp
import build.servera.app.model.Store
import build.servera.app.model.client
import build.servera.app.push.PushNotices
import build.servera.app.push.inFront
import build.servera.app.push.info
import build.servera.core.APIError
import build.servera.core.Destination
import build.servera.core.Installation
import build.servera.core.backups.BackupFile
import build.servera.core.backups.BackupReason
import build.servera.core.said
import build.servera.core.uuidOrNull
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.onEach
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.io.IOException
import java.util.Collections
import java.util.UUID

/**
 * Brings a backup's file to where its person said. A large one takes longer than anybody looks at the app, so it
 * has a notification of its own that keeps it going; should the system end the app all the same, it begins the
 * file anew.
 */
class BackupDownloader(context: Context, params: WorkerParameters) : CoroutineWorker(context, params) {
    private val uri = Uri.parse(inputData.getString("uri").orEmpty())
    private val link = inputData.getString("link").orEmpty()

    override suspend fun getForegroundInfo() = info(note(0))

    private fun note(share: Int) = PushNotices.download(link).setContentTitle("Downloading a backup").setContentText(if (share > 0) "$share%" else null)
        .setProgress(100, share, share == 0).setOngoing(true).setAutoCancel(false).setOnlyAlertOnce(true).build()

    override suspend fun doWork(): Result {
        val app = withContext(Dispatchers.Main) { (applicationContext as ServeraApp).model }
        val installation = app.installations.firstOrNull { it.id == uuidOrNull(inputData.getString("installation")) }
            ?: return failed("This phone is not connected to its Servera any more.")
        inFront(note(0))
        return try {
            val name = bring(installation)
            end("${name ?: "The backup"} saved", null)
            Result.success(workDataOf("name" to name))
            // Stopped by the system, it is begun anew; whoever cancels it takes the file away.
        } catch (e: CancellationException) { throw e } catch (e: Exception) { failed(words(e)) }
    }

    private suspend fun bring(installation: Installation): String? = coroutineScope {
        val share = MutableStateFlow(0)
        val tells = launch { share.collect { if (it > 0) { setProgress(workDataOf("share" to it)); inFront(note(it)); delay(1000) } } }
        try {
            withContext(Dispatchers.IO) {
                val files = applicationContext.contentResolver
                (files.openOutputStream(uri, "wt") ?: throw IOException("The file could not be opened")).use { out ->
                    BackupFile.download(installation.client(), inputData.getString("path").orEmpty(), progress = { share.value = (it * 100).toInt() }) { bytes, count -> out.write(bytes, 0, count) }
                }
                files.query(uri, arrayOf(OpenableColumns.DISPLAY_NAME), null, null, null)?.use { if (it.moveToFirst()) it.getString(0) else null }
            }
        } finally { tells.cancel() }
    }

    private suspend fun failed(why: String): Result {
        discard(uri)
        end("The backup was not downloaded", why.substringAfter("not downloaded: "))
        return Result.failure(workDataOf("why" to why))
    }

    /** Where no page says it, or nobody looks at the app, a notification says how it ended. */
    private fun end(title: String, why: String?) {
        letGo(uri)
        if (id !in followed || !looked()) PushNotices.show("backup-$id", PushNotices.download(link).setContentTitle(title).setContentText(why).build())
    }

    private fun looked() = ActivityManager.RunningAppProcessInfo().also(ActivityManager::getMyMemoryState).importance <= ActivityManager.RunningAppProcessInfo.IMPORTANCE_FOREGROUND

    companion object {
        class Failed(message: String) : Exception(message)

        /** The ones a page waits for, which says itself how they end. */
        private val followed: MutableSet<UUID> = Collections.synchronizedSet(HashSet())
        private const val MAY = Intent.FLAG_GRANT_WRITE_URI_PERMISSION

        fun words(e: Exception): String =
            if (e is APIError && (e.status == 404 || e.status == 405)) "This installation cannot send its backups yet. Update Servera first." else "The backup was not downloaded: ${BackupReason.of(e.said)}"

        fun remove(uri: Uri) { runCatching { DocumentsContract.deleteDocument(Store.context.contentResolver, uri) } }

        /**
         * Half a backup is none. Android's Downloads still writes down a file for a moment after it was closed, and
         * falls over when it is gone by then, taking the app with it.
         */
        private suspend fun discard(uri: Uri) = withContext(NonCancellable + Dispatchers.IO) { delay(1500); remove(uri) }
        private fun letGo(uri: Uri) { runCatching { Store.context.contentResolver.releasePersistableUriPermission(uri, MAY) } }

        /** Downloads it, and gives the name of the file. Cancelled, nothing of it stays. */
        suspend fun download(uri: Uri, path: String, installation: Installation, project: UUID, progress: (Int) -> Unit): String? {
            // The place was given to the page; it has to be good for as long as this takes.
            runCatching { Store.context.contentResolver.takePersistableUriPermission(uri, MAY) }
            val works = WorkManager.getInstance(Store.context)
            val work = OneTimeWorkRequestBuilder<BackupDownloader>().setExpedited(OutOfQuotaPolicy.RUN_AS_NON_EXPEDITED_WORK_REQUEST)
                .setInputData(workDataOf("uri" to "$uri", "path" to path, "installation" to "${installation.id}", "link" to Destination(installation.id, project).url)).build()
            followed += work.id
            try {
                works.enqueue(work).await()
                val ended = works.getWorkInfoByIdFlow(work.id).onEach { it?.progress?.getInt("share", 0)?.let { share -> if (share > 0) progress(share) } }.first { it == null || it.state.isFinished }
                if (ended?.state != androidx.work.WorkInfo.State.SUCCEEDED) throw Failed(ended?.outputData?.getString("why") ?: "The backup was not downloaded.")
                return ended.outputData.getString("name")
            } catch (e: CancellationException) {
                withContext(NonCancellable + Dispatchers.IO) { works.cancelWorkById(work.id).await() }
                discard(uri)
                letGo(uri)
                throw e
            } finally { followed -= work.id }
        }
    }
}
