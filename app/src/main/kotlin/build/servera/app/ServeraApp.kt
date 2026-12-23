package build.servera.app

import android.app.Application
import android.net.ConnectivityManager
import android.net.NetworkCapabilities
import build.servera.app.model.AppModel
import build.servera.app.model.Store
import build.servera.core.Unread

class ServeraApp : Application() {
    /** Made with the first page, not with the process: a widget or a notification needs none of it. */
    val model: AppModel by lazy { AppModel() }

    override fun onCreate() {
        super.onCreate()
        Store.open(this)
        val network = getSystemService(ConnectivityManager::class.java)
        Unread.isOffline = { network.getNetworkCapabilities(network.activeNetwork)?.hasCapability(NetworkCapabilities.NET_CAPABILITY_INTERNET) != true }
    }
}
