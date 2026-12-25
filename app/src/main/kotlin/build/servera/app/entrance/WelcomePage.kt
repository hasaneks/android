package build.servera.app.entrance

import android.Manifest
import android.content.Intent
import android.content.pm.PackageManager
import android.net.Uri
import android.provider.Settings
import androidx.activity.compose.BackHandler
import androidx.activity.compose.LocalActivity
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.tween
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawing
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.layout.boundsInRoot
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.core.content.ContextCompat
import build.servera.app.frame.LicencesDialog
import build.servera.app.frame.Links
import build.servera.app.frame.browse
import build.servera.app.model.LocalApp
import build.servera.core.PairingLink
import build.servera.core.isDemo
import build.servera.design.Button
import build.servera.design.CancelButton
import build.servera.design.Clipboard
import build.servera.design.Dialog
import build.servera.design.DialogFrame
import build.servera.design.DialogSize
import build.servera.design.IconButton
import build.servera.design.Icons
import build.servera.design.Inks
import build.servera.design.Kind
import build.servera.design.LocalDismiss
import build.servera.design.MainButton
import build.servera.design.MotionTokens
import build.servera.design.Scale
import build.servera.design.Semibold
import build.servera.design.Step
import build.servera.design.Text
import build.servera.design.stillMotion

private enum class Asked { Camera, Link, Licences }

/** The first screen, until an installation is connected: the mark is cast out of the field of dots, and the code the dashboard shows is one tap away. */
@Composable
fun WelcomePage(onLink: (PairingLink) -> Unit, onDemo: () -> Unit, onClose: (() -> Unit)? = null) {
    val app = LocalApp.current
    val context = LocalContext.current
    val density = LocalDensity.current.density
    var scanning by remember { mutableStateOf(false) }
    var asking by remember { mutableStateOf<Asked?>(null) }
    var room by remember { mutableStateOf(Rect.Zero) }
    var words by remember { mutableStateOf(Rect.Zero) }
    val hasCamera = remember { context.packageManager.hasSystemFeature(PackageManager.FEATURE_CAMERA_ANY) }
    val permission = rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) { if (it) scanning = true else asking = Asked.Camera }
    fun scan() { if (ContextCompat.checkSelfPermission(context, Manifest.permission.CAMERA) == PackageManager.PERMISSION_GRANTED) scanning = true else permission.launch(Manifest.permission.CAMERA) }
    fun paste() { Clipboard.text(context)?.let(PairingLink::of)?.let(onLink) ?: run { asking = Asked.Link } }
    fun Rect.inDp() = Rect(left / density, top / density, right / density, bottom / density)

    if (onClose != null) BackHandler(onBack = onClose)
    BoxWithConstraints(Modifier.fillMaxSize().background(Inks.Bg.color)) {
        // A window wider than it is tall has the words beside the mark.
        val beside = maxWidth > maxHeight * 1.15f
        WelcomePicture(room, words, covered = scanning)
        val content = @Composable {
            Column(
                Modifier.onGloballyPositioned { words = it.boundsInRoot().inDp() }.fillMaxWidth().verticalScroll(rememberScrollState()).padding(horizontal = 24.dp, vertical = 8.dp),
                horizontalAlignment = Alignment.CenterHorizontally,
            ) {
                Column(Modifier.widthIn(max = 360.dp), horizontalAlignment = Alignment.CenterHorizontally) {
                    Text("Connect to Servera", Step.Display, Semibold, Inks.Fg, Modifier.rise(0), align = TextAlign.Center, header = true)
                    Text("In your dashboard’s Settings,\nchoose Connect iPhone or Mac.", Step.Subtitle, ink = Inks.FgMuted, modifier = Modifier.padding(top = 10.dp).rise(1), align = TextAlign.Center)
                    Column(Modifier.padding(top = 32.dp), Arrangement.spacedBy(10.dp)) {
                        if (hasCamera) Button("Scan Code", Kind.Primary, Scale.Tall, Icons.Camera, fill = true, modifier = Modifier.rise(2).testTag("scan-code"), onClick = ::scan)
                        Button("Paste Link", if (hasCamera) Kind.Secondary else Kind.Primary, Scale.Tall, fill = true, modifier = Modifier.rise(3), onClick = ::paste)
                    }
                    if (app.installations.none { it.isDemo }) QuietWord("Try the Demo", Modifier.padding(top = 10.dp).rise(4).testTag("try-demo"), onDemo)
                    Row(Modifier.padding(top = 10.dp).rise(5), Arrangement.spacedBy(18.dp)) {
                        Text("Privacy", Step.Caption, ink = Inks.FgSubtle, modifier = Modifier.clickable { context.browse(Links.PRIVACY) }.padding(vertical = 6.dp))
                        Text("Support", Step.Caption, ink = Inks.FgSubtle, modifier = Modifier.clickable { context.browse(Links.SUPPORT) }.padding(vertical = 6.dp))
                        Text("Licences", Step.Caption, ink = Inks.FgSubtle, modifier = Modifier.clickable { asking = Asked.Licences }.padding(vertical = 6.dp))
                    }
                }
            }
        }
        // The mark's room: what the words leave.
        val mark = @Composable { m: Modifier -> Spacer(m.onGloballyPositioned { room = it.boundsInRoot().inDp() }) }
        val safe = Modifier.fillMaxSize().windowInsetsPadding(WindowInsets.safeDrawing)
        if (beside) Row(safe, verticalAlignment = Alignment.CenterVertically) { mark(Modifier.weight(1f).fillMaxHeight()); Box(Modifier.weight(1f), Alignment.Center) { content() } }
        else Column(safe) { mark(Modifier.weight(1f).fillMaxWidth().heightIn(min = 120.dp)); content() }
        if (onClose != null) Box(Modifier.align(Alignment.TopEnd).windowInsetsPadding(WindowInsets.safeDrawing).padding(8.dp)) { IconButton(Icons.X, "Close", 24.dp, onClick = onClose) }
    }
    if (scanning) CameraPage { link -> scanning = false; if (link != null) onLink(link) }
    when (asking) {
        null -> {}
        Asked.Camera -> Dialog({ asking = null }, DialogSize.Small) {
            val dismiss = LocalDismiss.current
            val activity = LocalActivity.current
            DialogFrame("The camera is off", "Turn it on for Servera in Settings, or paste the link instead.", actions = listOf({ CancelButton() }, {
                MainButton("Open Settings") { dismiss(); activity?.startActivity(Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS, Uri.fromParts("package", context.packageName, null))) }
            }))
        }
        Asked.Licences -> Dialog({ asking = null }, DialogSize.Large, scrolls = false) { LicencesDialog() }
        Asked.Link -> Dialog({ asking = null }, DialogSize.Small) {
            DialogFrame("No link to paste", "Copy the link under the code on your dashboard, then paste it here.", actions = listOf({ MainButton("OK", leaves = true) {} }))
        }
    }
}

/** The words rise one after another. */
@Composable
private fun Modifier.rise(order: Int): Modifier {
    val still = stillMotion
    val up = remember { Animatable(0f) }
    LaunchedEffect(Unit) { up.animateTo(1f, tween(700, if (still) 200 else 1300 + order * 60, MotionTokens.EaseOutSoft)) }
    return graphicsLayer { alpha = up.value; translationY = if (still) 0f else (1 - up.value) * 12.dp.toPx() }
}

/** A word that can be pressed. */
@Composable
private fun QuietWord(text: String, modifier: Modifier, action: () -> Unit) =
    Box(modifier.clickable(null, null, onClick = action).heightIn(min = 44.dp).padding(horizontal = 6.dp), Alignment.Center) { Text(text, Step.Lead, ink = Inks.FgMuted) }
