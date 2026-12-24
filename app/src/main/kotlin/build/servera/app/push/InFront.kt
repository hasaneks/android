package build.servera.app.push

import android.app.Notification
import android.content.pm.ServiceInfo
import android.os.Build
import androidx.work.CoroutineWorker
import androidx.work.ForegroundInfo
import build.servera.core.push.WorkNote
import kotlinx.coroutines.CancellationException

internal fun CoroutineWorker.info(note: Notification): ForegroundInfo =
    if (Build.VERSION.SDK_INT >= 29) ForegroundInfo(WorkNote.number(id), note, ServiceInfo.FOREGROUND_SERVICE_TYPE_DATA_SYNC) else ForegroundInfo(WorkNote.number(id), note)

/** Shows the work's notification, which keeps the app running. Work the system began again by itself may not have one: it goes on without. */
internal suspend fun CoroutineWorker.inFront(note: Notification) {
    try { setForeground(info(note)) } catch (e: CancellationException) { throw e } catch (_: IllegalStateException) { }
}
