package org.onekash.kashpass.ui.edit

import androidx.activity.compose.BackHandler
import androidx.camera.compose.CameraXViewfinder
import androidx.camera.core.Camera
import androidx.camera.core.CameraInfoUnavailableException
import androidx.camera.core.CameraSelector
import androidx.camera.core.CameraState
import androidx.camera.core.ImageAnalysis
import androidx.camera.core.ImageProxy
import androidx.camera.core.Preview
import androidx.camera.core.SurfaceRequest
import androidx.camera.core.TorchState
import androidx.camera.lifecycle.ProcessCameraProvider
import androidx.camera.lifecycle.awaitInstance
import androidx.camera.viewfinder.core.ImplementationMode
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawingPadding
import androidx.compose.foundation.layout.size
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.FilledTonalIconButton
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.BlendMode
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.CompositingStrategy
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.hapticfeedback.HapticFeedback
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import androidx.core.content.ContextCompat
import androidx.lifecycle.Observer
import androidx.lifecycle.compose.LocalLifecycleOwner
import java.util.concurrent.Executors
import java.util.concurrent.atomic.AtomicBoolean
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.awaitCancellation
import org.onekash.kashpass.R
import org.onekash.kashpass.platform.QrCodeReader

/**
 * Shows the camera full screen, inside the activity's window so its secure flag covers the
 * preview, and decodes QR codes from the frames in memory. Each code's text goes to [onText];
 * once it returns true, decoding stops. [problem] shows under the hint. The camera is bound to
 * the screen's lifecycle, so it stops when the app leaves the foreground, and is unbound when the
 * scanner leaves the screen (Close, Back, a found link, or a lock that closes the editor).
 * [onCameraFailed] runs when no camera opens. Back closes the scanner, not the editor. A camera
 * with a flash gets a flashlight button; the light goes off when the scanner closes. An accepted
 * code gives one confirm vibration ([acceptScan]).
 */
@Composable
fun QrScanner(
    problem: ScanProblem?,
    onText: (String) -> Boolean,
    onCameraFailed: () -> Unit,
    onChooseImage: () -> Unit,
    onClose: () -> Unit,
) {
    BackHandler(onBack = onClose)
    val context = LocalContext.current
    val owner = LocalLifecycleOwner.current
    val currentOnText by rememberUpdatedState(onText)
    val currentOnFailed by rememberUpdatedState(onCameraFailed)
    val currentHaptics by rememberUpdatedState(LocalHapticFeedback.current)
    var surfaceRequest by remember { mutableStateOf<SurfaceRequest?>(null) }
    var bound by remember { mutableStateOf<Camera?>(null) }
    var torchOn by remember { mutableStateOf(false) }
    LaunchedEffect(owner) {
        val provider = try {
            ProcessCameraProvider.awaitInstance(context)
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            currentOnFailed()
            return@LaunchedEffect
        }
        val selector = try {
            when {
                provider.hasCamera(CameraSelector.DEFAULT_BACK_CAMERA) -> CameraSelector.DEFAULT_BACK_CAMERA
                provider.hasCamera(CameraSelector.DEFAULT_FRONT_CAMERA) -> CameraSelector.DEFAULT_FRONT_CAMERA
                else -> null
            }
        } catch (e: CameraInfoUnavailableException) {
            null
        }
        if (selector == null) {
            currentOnFailed()
            return@LaunchedEffect
        }
        val preview = Preview.Builder().build().also { it.surfaceProvider = Preview.SurfaceProvider { request -> surfaceRequest = request } }
        val analysis = ImageAnalysis.Builder().setBackpressureStrategy(ImageAnalysis.STRATEGY_KEEP_ONLY_LATEST).build()
        val executor = Executors.newSingleThreadExecutor()
        val main = ContextCompat.getMainExecutor(context)
        val done = AtomicBoolean(false)
        analysis.setAnalyzer(executor) { image ->
            val text = try {
                if (done.get()) null else readFrame(image)
            } finally {
                image.close()
            }
            if (text != null) main.execute { if (!done.get() && acceptScan(text, currentOnText, currentHaptics)) done.set(true) }
        }
        val camera = try {
            provider.bindToLifecycle(owner, selector, preview, analysis)
        } catch (e: RuntimeException) {
            // IllegalStateException or IllegalArgumentException: the use cases can't be bound.
            executor.shutdown()
            currentOnFailed()
            return@LaunchedEffect
        }
        // A camera that fails to open after binding (in use by another app, disabled by policy)
        // reports it here, not as an exception. A camera in use stays black until the other app
        // lets it go, so it counts as a failure; an error CameraX retries while opening does not.
        val failure = Observer<CameraState> { state ->
            val error = state.error ?: return@Observer
            if (error.code != CameraState.ERROR_OTHER_RECOVERABLE_ERROR && !done.getAndSet(true)) currentOnFailed()
        }
        camera.cameraInfo.cameraState.observe(owner, failure)
        val torch = Observer<Int> { torchOn = it == TorchState.ON }
        camera.cameraInfo.torchState.observe(owner, torch)
        bound = camera
        try {
            awaitCancellation()
        } finally {
            bound = null
            camera.cameraInfo.torchState.removeObserver(torch)
            // Unbinding closes the camera, which turns the light off.
            torchOn = false
            camera.cameraInfo.cameraState.removeObserver(failure)
            done.set(true)
            analysis.clearAnalyzer()
            provider.unbind(preview, analysis)
            executor.shutdown()
            surfaceRequest = null
        }
    }
    Box(Modifier.fillMaxSize().background(Color.Black)) {
        // EMBEDDED draws the preview inside the window, never in a separate surface.
        surfaceRequest?.let { CameraXViewfinder(it, Modifier.fillMaxSize(), implementationMode = ImplementationMode.EMBEDDED) }
        Viewfinder()
        Column(Modifier.fillMaxSize().safeDrawingPadding().padding(16.dp)) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                IconButton(onClick = onClose) {
                    Icon(painterResource(R.drawable.ic_close), stringResource(R.string.otp_scan_close), tint = Color.White)
                }
                Text(
                    stringResource(R.string.otp_scan_title),
                    style = MaterialTheme.typography.titleLarge,
                    color = Color.White,
                    modifier = Modifier.semantics { heading() },
                )
            }
            Box(Modifier.weight(1f))
            // A failed enableTorch (the camera closed meanwhile) leaves the torch state as it is.
            ScannerControls(problem, bound?.cameraInfo?.hasFlashUnit() == true, torchOn, onTorch = { on -> bound?.cameraControl?.enableTorch(on) }, onChooseImage = onChooseImage)
        }
    }
}

// Problems the scanner shows itself; the others show in the editor once it closes.
private val SCANNER_PROBLEMS = setOf(ScanProblem.NOT_A_SETUP_LINK, ScanProblem.HOTP_LINK, ScanProblem.STEAM_LINK, ScanProblem.LINK_SETTINGS)

/**
 * Shows the scanner's hint, [problem] when the code can't be used, a flashlight button
 * when [hasFlash] (calling [onTorch] with the state to switch to) and Choose image instead.
 */
@Composable
internal fun ScannerControls(problem: ScanProblem?, hasFlash: Boolean, torchOn: Boolean, onTorch: (Boolean) -> Unit, onChooseImage: () -> Unit) {
    Column(Modifier.fillMaxWidth(), horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.spacedBy(12.dp)) {
        Text(stringResource(R.string.otp_scan_hint), style = MaterialTheme.typography.bodyLarge, color = Color.White)
        if (problem != null && problem in SCANNER_PROBLEMS) {
            Text(stringResource(scanMessage(problem)), style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.errorContainer)
        }
        if (hasFlash) {
            FilledTonalIconButton(onClick = { onTorch(!torchOn) }, modifier = Modifier.size(56.dp)) {
                Icon(
                    painterResource(if (torchOn) R.drawable.ic_flashlight_on else R.drawable.ic_flashlight_off),
                    stringResource(if (torchOn) R.string.otp_flashlight_off else R.string.otp_flashlight_on),
                )
            }
        }
        FilledTonalButton(onClick = onChooseImage) { Text(stringResource(R.string.otp_choose_image_instead)) }
    }
}

/**
 * Passes a decoded [text] to [onText] and returns its answer; an accepted setup link gives one
 * confirm vibration through [haptics], which needs no permission.
 */
internal fun acceptScan(text: String, onText: (String) -> Boolean, haptics: HapticFeedback): Boolean {
    val accepted = onText(text)
    if (accepted) haptics.performHapticFeedback(HapticFeedbackType.Confirm)
    return accepted
}

// Dims the preview outside a square cutout in the middle.
@Composable
private fun Viewfinder() {
    Canvas(Modifier.fillMaxSize().graphicsLayer { compositingStrategy = CompositingStrategy.Offscreen }) {
        val side = minOf(size.width, size.height) * 0.7f
        val topLeft = Offset((size.width - side) / 2, (size.height - side) / 2)
        val radius = CornerRadius(16.dp.toPx())
        drawRect(Color.Black.copy(alpha = 0.55f))
        drawRoundRect(Color.Transparent, topLeft, Size(side, side), radius, blendMode = BlendMode.Clear)
        drawRoundRect(Color.White, topLeft, Size(side, side), radius, style = Stroke(width = 3.dp.toPx()))
    }
}

// Decodes a QR code from the frame's luma plane, copied into memory and wiped after.
private fun readFrame(image: ImageProxy): String? {
    val plane = image.planes.firstOrNull() ?: return null
    val buffer = plane.buffer
    val bytes = ByteArray(plane.rowStride * image.height)
    val count = minOf(buffer.remaining(), bytes.size)
    buffer.get(bytes, 0, count)
    return try {
        QrCodeReader.decodeLuma(bytes, image.width, image.height, plane.rowStride)
    } catch (e: IllegalArgumentException) {
        null
    } finally {
        bytes.fill(0)
    }
}
