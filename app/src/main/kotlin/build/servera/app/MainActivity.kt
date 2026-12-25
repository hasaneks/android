package build.servera.app

import android.content.Intent
import android.graphics.Color
import android.os.Build
import android.os.Bundle
import androidx.activity.SystemBarStyle
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.compose.foundation.background
import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.key
import androidx.compose.ui.Modifier
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.testTagsAsResourceId
import androidx.fragment.app.FragmentActivity
import build.servera.app.entrance.ConnectDialog
import build.servera.app.entrance.WelcomePage
import build.servera.app.frame.DebugStart
import build.servera.app.frame.InstallationFrame
import build.servera.app.model.AppModel
import build.servera.app.model.LocalApp
import build.servera.app.model.OwnerCheck
import build.servera.app.push.PushNotices
import build.servera.core.Destination
import build.servera.core.PairingLink
import build.servera.design.Inks
import build.servera.design.ServeraTheme

class MainActivity : FragmentActivity() {
    private val app: AppModel get() = (application as ServeraApp).model

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        OwnerCheck.attach(this)
        PushNotices.attach(this)
        if (BuildConfig.DEBUG && savedInstanceState == null) DebugStart.read(intent, app)
        if (savedInstanceState == null) take(intent) else app.comeBack(savedInstanceState.getString(LEFT))
        setContent {
            val dark = when (app.appearance) { "light" -> false; "dark" -> true; else -> isSystemInDarkTheme() }
            DisposableEffect(dark) {
                val style = if (dark) SystemBarStyle.dark(Color.TRANSPARENT) else SystemBarStyle.light(Color.TRANSPARENT, Color.TRANSPARENT)
                enableEdgeToEdge(style, style)
                if (Build.VERSION.SDK_INT >= 29) window.isNavigationBarContrastEnforced = false
                onDispose { }
            }
            ServeraTheme(dark) { CompositionLocalProvider(LocalApp provides app) { Root(app) } }
        }
    }

    /** Android keeps it for as long as the app is among the recent ones: swiped away, it begins anew. */
    override fun onSaveInstanceState(outState: Bundle) {
        super.onSaveInstanceState(outState)
        app.left()?.let { outState.putString(LEFT, it) }
    }

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        setIntent(intent)
        if (BuildConfig.DEBUG) DebugStart.read(intent, app)
        take(intent)
    }

    /** A link: a code to pair with, which is asked first, or a place in an installation this phone knows. */
    private fun take(intent: Intent?) {
        // Opened from the recent apps, Android hands over the link of that time again: it was followed then.
        if (intent != null && intent.flags and Intent.FLAG_ACTIVITY_LAUNCHED_FROM_HISTORY != 0) return
        val text = intent?.takeIf { it.action == Intent.ACTION_VIEW }?.dataString ?: return
        if (app.passkeys.arrived(text)) return
        PairingLink.of(text)?.let { app.offered = it; return }
        Destination.of(text)?.let(app::open)
    }

    private companion object { const val LEFT = "left" }
}

@Composable
private fun Root(app: AppModel) = Box(Modifier.fillMaxSize().background(Inks.Bg.color).semantics { testTagsAsResourceId = true }) {
    val current = app.current
    if (current == null) WelcomePage(onLink = { app.offered = it }, onDemo = app::startDemo)
    else key(current.id, current.server) { InstallationFrame(app.home(current)) }
    app.offered?.let { link -> key(link) { ConnectDialog(link) { app.offered = null } } }
    OwnerCheck.Host()
}
