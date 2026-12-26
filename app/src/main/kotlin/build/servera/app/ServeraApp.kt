package build.servera.app

import build.servera.app.frame.Sharing
import java.io.File
import kotlin.concurrent.thread
import android.app.Application
import android.net.ConnectivityManager
import android.net.NetworkCapabilities
import build.servera.app.model.AppModel
import build.servera.app.model.Store
import build.servera.app.push.DeployFollower
import build.servera.app.push.PushRegistry
import build.servera.app.widget.StatusLook
import build.servera.core.Unread
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch

class ServeraApp : Application() {
    /** Made with the first page, not with the process: a widget or a notification needs none of it. */
    val model: AppModel by lazy { AppModel().apply { changed = { StatusLook.now(this@ServeraApp) }; leaving = { DeployFollower.stop(it.id); PushRegistry.drop(it.id) }; scope.launch(Dispatchers.Default) { StatusLook.preview(this@ServeraApp) } } }

    override fun onCreate() {
        super.onCreate()
        Store.open(this)
        // A folder that was being sent when the system ended the app: nothing sends it any more.
        thread { File(cacheDir, "folders").deleteRecursively(); Sharing.room(this).deleteRecursively() }
        val network = getSystemService(ConnectivityManager::class.java)
        Unread.isOffline = { network.getNetworkCapabilities(network.activeNetwork)?.hasCapability(NetworkCapabilities.NET_CAPABILITY_INTERNET) != true }
    }
}
