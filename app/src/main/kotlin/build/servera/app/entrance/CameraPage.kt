package build.servera.app.entrance

import androidx.activity.compose.BackHandler
import androidx.annotation.OptIn
import androidx.camera.core.CameraSelector
import androidx.camera.core.CameraState
import androidx.camera.core.ExperimentalGetImage
import androidx.camera.core.ImageAnalysis
import androidx.camera.core.Preview
import androidx.camera.lifecycle.ProcessCameraProvider
import androidx.camera.lifecycle.awaitInstance
import androidx.camera.view.PreviewView
import androidx.compose.animation.Crossfade
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawing
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.graphics.BlendMode
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.CompositingStrategy
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.compose.ui.viewinterop.AndroidView
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.asFlow
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.lifecycle.repeatOnLifecycle
import build.servera.core.PairingLink
import build.servera.design.IconButton
import build.servera.design.Icons
import build.servera.design.Inks
import build.servera.design.Semibold
import build.servera.design.Step
import build.servera.design.Text
import com.google.mlkit.vision.barcode.BarcodeScannerOptions
import com.google.mlkit.vision.barcode.BarcodeScanning
import com.google.mlkit.vision.barcode.common.Barcode
import com.google.mlkit.vision.common.InputImage
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.delay
import java.util.concurrent.Executors
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.map

/** The camera, seen through the hollow of the field: it reads QR codes until one is a pairing link. `done` hears the link, or nothing when it is closed. */
@Composable
fun CameraPage(done: (PairingLink?) -> Unit) {
    var stranger by remember { mutableIntStateOf(0) }
    var found by remember { mutableStateOf<PairingLink?>(null) }
    var foot by remember { mutableIntStateOf(0) }
    val haptics = LocalHapticFeedback.current
    BackHandler { done(null) }
    LaunchedEffect(stranger) { if (stranger > 0) { haptics.performHapticFeedback(HapticFeedbackType.Reject); delay(3000); stranger = 0 } }
    LaunchedEffect(found) { found?.let { haptics.performHapticFeedback(HapticFeedbackType.Confirm); delay(450); done(it) } }
    BoxWithConstraints(Modifier.fillMaxSize().clickable(null, null) { }) {
        val w = maxWidth.value
        val h = maxHeight.value
        val upright = h > w
        val gap = if (upright) 44f else 20f
        // Large type makes the lens smaller.
        val words = (foot / LocalDensity.current.density).coerceAtLeast(56f)
        val bottom = h - gap - words - if (upright) 40 else 24
        val r = minOf(w * 0.43f, h * 0.34f, 300f).coerceAtMost((bottom - if (upright) 110 else 20) / 2).coerceAtLeast(80f)
        val y = minOf(h * 0.44f, bottom - r)
        val lens = Rect(Offset(w / 2, y), r)
        CodeReader({ done(null) }) { text ->
            if (found != null) return@CodeReader
            val link = PairingLink.of(text)
            if (link != null) found = link else if (stranger == 0) stranger = 1
        }
        // The field is one sheet with the lens cut out of it.
        val ground = Inks.Bg.color
        Canvas(Modifier.fillMaxSize().graphicsLayer { compositingStrategy = CompositingStrategy.Offscreen }) {
            drawRect(ground)
            drawCircle(Color.Black, r.dp.toPx(), Offset(lens.center.x.dp.toPx(), y.dp.toPx()), blendMode = BlendMode.Clear)
        }
        LensPicture(lens, y + r + gap, found != null)
        Box(Modifier.fillMaxWidth().offset(y = (y + r + gap).dp), Alignment.TopCenter) {
            Crossfade(stranger > 0, label = "words") { wrong ->
                Text(
                    if (wrong) "This is not a Servera code." else "Point at the code\non your dashboard", Step.Title, Semibold, if (wrong) Inks.Danger else Inks.Fg,
                    Modifier.widthIn(max = 320.dp).onSizeChanged { foot = it.height }, align = TextAlign.Center,
                )
            }
        }
        Box(Modifier.align(Alignment.TopEnd).windowInsetsPadding(WindowInsets.safeDrawing).padding(8.dp)) { IconButton(Icons.X, "Close", 24.dp) { done(null) } }
    }
}

/** How long a camera may take to start, or to come back from another app that took it. */
private const val PATIENCE = 8000L

/** `failed`: the phone has no camera that can be used, whatever the reason. */
@OptIn(ExperimentalGetImage::class)
@Composable
private fun CodeReader(failed: () -> Unit, read: (String) -> Unit) {
    val context = LocalContext.current
    val owner = LocalLifecycleOwner.current
    val latest by rememberUpdatedState(read)
    val fails by rememberUpdatedState(failed)
    val view = remember { PreviewView(context).apply { scaleType = PreviewView.ScaleType.FILL_CENTER; implementationMode = PreviewView.ImplementationMode.COMPATIBLE } }
    val worker = remember { Executors.newSingleThreadExecutor() }
    val scanner = remember { BarcodeScanning.getClient(BarcodeScannerOptions.Builder().setBarcodeFormats(Barcode.FORMAT_QR_CODE).build()) }
    DisposableEffect(Unit) { onDispose { scanner.close(); worker.shutdown() } }
    LaunchedEffect(owner) {
        // A phone may say that it has a camera and still have none that starts.
        val camera = try { ProcessCameraProvider.awaitInstance(context) } catch (e: CancellationException) { throw e } catch (_: Exception) { return@LaunchedEffect fails() }
        val preview = Preview.Builder().build().apply { surfaceProvider = view.surfaceProvider }
        val analysis = ImageAnalysis.Builder().setBackpressureStrategy(ImageAnalysis.STRATEGY_KEEP_ONLY_LATEST).build()
        analysis.setAnalyzer(worker) { frame ->
            val image = frame.image ?: return@setAnalyzer frame.close()
            scanner.process(InputImage.fromMediaImage(image, frame.imageInfo.rotationDegrees))
                .addOnSuccessListener { codes -> codes.forEach { it.rawValue?.let(latest) } }
                .addOnCompleteListener { frame.close() }
        }
        try {
            camera.unbindAll()
            val lens = if (camera.hasCamera(CameraSelector.DEFAULT_BACK_CAMERA)) CameraSelector.DEFAULT_BACK_CAMERA else CameraSelector.DEFAULT_FRONT_CAMERA
            val state = camera.bindToLifecycle(owner, lens, preview, analysis).cameraInfo.cameraState
            // What stops it once it is bound is told here, not thrown.
            owner.repeatOnLifecycle(Lifecycle.State.STARTED) {
                state.asFlow().map { if (it.type == CameraState.Type.OPEN) null else if (it.error?.type == CameraState.ErrorType.CRITICAL) 0 else PATIENCE }
                    .distinctUntilChanged().collectLatest { wait -> if (wait != null) { delay(wait); fails() } }
            }
        } catch (e: CancellationException) { throw e } catch (_: Exception) { fails() } finally { camera.unbind(preview, analysis) }
    }
    AndroidView({ view }, Modifier.fillMaxSize())
}
