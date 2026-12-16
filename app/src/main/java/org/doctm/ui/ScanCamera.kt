package org.doctm.ui

import android.content.Context
import android.hardware.display.DisplayManager
import android.os.Handler
import android.os.Looper
import android.os.SystemClock
import android.util.Size
import android.view.View
import androidx.camera.core.Camera
import androidx.camera.core.CameraSelector
import androidx.camera.core.ImageAnalysis
import androidx.camera.core.ImageCapture
import androidx.camera.core.ImageCaptureException
import androidx.camera.core.ImageProxy
import androidx.camera.core.Preview
import androidx.camera.core.UseCaseGroup
import androidx.camera.core.resolutionselector.ResolutionSelector
import androidx.camera.core.resolutionselector.ResolutionStrategy
import androidx.camera.lifecycle.ProcessCameraProvider
import androidx.camera.view.PreviewView
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.selection.toggleable
import androidx.compose.material3.Button
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.unit.dp
import androidx.compose.ui.viewinterop.AndroidView
import androidx.core.content.ContextCompat
import androidx.lifecycle.Observer
import androidx.lifecycle.compose.LocalLifecycleOwner
import java.util.concurrent.Executors
import kotlin.math.max
import org.doctm.R
import org.doctm.processing.ScanCorners
import org.doctm.processing.ScanStability
import org.doctm.processing.ScanVision

@Composable
internal fun ScanCamera(
    model: ScanViewModel,
    busy: Boolean,
    auto: Boolean,
    changeAuto: (Boolean) -> Unit,
    flash: Int,
    changeFlash: (Int) -> Unit,
) {
    val context = LocalContext.current
    val lifecycle = LocalLifecycleOwner.current
    var session by remember { mutableStateOf<Camera?>(null) }
    var shot by remember { mutableStateOf<ImageCapture?>(null) }
    var boundary by remember { mutableStateOf<ScanCorners?>(null) }
    var analysisAvailable by remember { mutableStateOf(false) }
    var cameraError by remember { mutableStateOf(false) }
    var ready by remember { mutableStateOf(false) }
    var retry by remember { mutableStateOf(0) }
    val currentBusy by rememberUpdatedState(busy)
    val currentAuto by rememberUpdatedState(auto)
    val onAutoChange by rememberUpdatedState(changeAuto)
    val currentFlash by rememberUpdatedState(flash)
    val view = remember(context) {
        PreviewView(context).apply {
            implementationMode = PreviewView.ImplementationMode.COMPATIBLE
            scaleType = PreviewView.ScaleType.FILL_CENTER
        }
    }
    val main = remember(context) { ContextCompat.getMainExecutor(context) }

    fun takePhoto(capture: ImageCapture?) {
        if (!ready || cameraError || capture == null) return
        val file = model.beginCapture() ?: return
        try {
            capture.takePicture(ImageCapture.OutputFileOptions.Builder(file).build(), main,
                object : ImageCapture.OnImageSavedCallback {
                    override fun onImageSaved(output: ImageCapture.OutputFileResults) = model.finishCapture(file, true)
                    override fun onError(exception: ImageCaptureException) {
                        onAutoChange(false)
                        model.finishCapture(file, false)
                    }
                })
        } catch (_: RuntimeException) {
            onAutoChange(false)
            model.finishCapture(file, false)
        }
    }

    DisposableEffect(view, lifecycle, retry) {
        val worker = Executors.newSingleThreadExecutor()
        val providerFuture = ProcessCameraProvider.getInstance(context)
        var provider: ProcessCameraProvider? = null
        var alive = true
        var generation = 0
        var preview: Preview? = null
        var analyzer: ImageAnalysis? = null
        var capture: ImageCapture? = null
        var camera: Camera? = null
        var boundSize: Triple<Int, Int, Int>? = null
        val displayManager = context.getSystemService(Context.DISPLAY_SERVICE) as DisplayManager
        val errorObserver = Observer<androidx.camera.core.CameraState> { cameraError = it.error != null }
        val streamObserver = Observer<PreviewView.StreamState> { ready = it == PreviewView.StreamState.STREAMING }
        view.previewStreamState.observe(lifecycle, streamObserver)

        fun unbind() {
            camera?.cameraInfo?.cameraState?.removeObserver(errorObserver)
            analyzer?.clearAnalyzer()
            provider?.unbind(*listOfNotNull(preview, analyzer, capture).toTypedArray())
            camera = null
        }

        fun bind() {
            val activeProvider = provider ?: return
            val viewport = view.viewPort ?: return
            val rotation = view.display?.rotation ?: return
            val viewSize = Triple(view.width, view.height, rotation)
            if (!alive || viewSize == boundSize) return
            boundSize = viewSize
            ++generation
            val frameGeneration = generation
            unbind()
            ready = false
            val stability = ScanStability()
            boundary = null
            shot = null
            session = null
            cameraError = false
            val newPreview = Preview.Builder().setTargetRotation(rotation).build()
            val newCapture = ImageCapture.Builder()
                .setTargetRotation(rotation)
                .setCaptureMode(ImageCapture.CAPTURE_MODE_MINIMIZE_LATENCY)
                .setJpegQuality(92)
                .build()
            val liveAnalysis = ImageAnalysis.Builder()
                .setTargetRotation(rotation)
                .setBackpressureStrategy(ImageAnalysis.STRATEGY_KEEP_ONLY_LATEST)
                .setResolutionSelector(ResolutionSelector.Builder().setResolutionStrategy(
                    ResolutionStrategy(Size(640, 480), ResolutionStrategy.FALLBACK_RULE_CLOSEST_LOWER_THEN_HIGHER),
                ).build())
                .build()
            var lastFrame = 0L
            var luma = ByteArray(0)
            liveAnalysis.setAnalyzer(worker) { image ->
                val now = SystemClock.elapsedRealtime()
                val corners = try {
                    if (now - lastFrame < 125) return@setAnalyzer
                    lastFrame = now
                    detectFrame(image) { length ->
                        if (luma.size != length) luma = ByteArray(length)
                        luma
                    }
                } catch (_: RuntimeException) {
                    null
                } finally {
                    image.close()
                }
                val visionAvailable = ScanVision.available
                main.execute {
                    if (!alive || generation != frameGeneration || analyzer !== liveAnalysis) return@execute
                    boundary = corners
                    analysisAvailable = visionAvailable
                    if (stability.stable(corners.takeIf { currentAuto && !currentBusy && ready }, now)) {
                        stability.stable(null, now)
                        takePhoto(newCapture)
                    }
                }
            }
            preview = newPreview
            capture = newCapture
            analyzer = liveAnalysis
            fun group(includeAnalysis: Boolean): UseCaseGroup = UseCaseGroup.Builder()
                .setViewPort(viewport)
                .addUseCase(newPreview)
                .addUseCase(newCapture)
                .apply { if (includeAnalysis) addUseCase(liveAnalysis) }
                .build()

            try {
                newPreview.surfaceProvider = view.surfaceProvider
                val bound = try {
                    activeProvider.bindToLifecycle(lifecycle, CameraSelector.DEFAULT_BACK_CAMERA, group(true))
                } catch (_: IllegalArgumentException) {
                    activeProvider.unbind(newPreview, newCapture, liveAnalysis)
                    liveAnalysis.clearAnalyzer()
                    analyzer = null
                    activeProvider.bindToLifecycle(lifecycle, CameraSelector.DEFAULT_BACK_CAMERA, group(false))
                }
                camera = bound
                newCapture.flashMode = if (bound.cameraInfo.hasFlashUnit()) currentFlash else ImageCapture.FLASH_MODE_OFF
                shot = newCapture
                session = bound
                analysisAvailable = false
                bound.cameraInfo.cameraState.observe(lifecycle, errorObserver)
            } catch (_: Exception) {
                unbind()
                analysisAvailable = false
                cameraError = true
            }
        }

        val resizeListener = View.OnLayoutChangeListener { _, _, _, _, _, _, _, _, _ -> bind() }
        val displayListener = object : DisplayManager.DisplayListener {
            override fun onDisplayAdded(displayId: Int) = Unit
            override fun onDisplayRemoved(displayId: Int) = Unit
            override fun onDisplayChanged(displayId: Int) {
                if (view.display?.displayId == displayId) bind()
            }
        }
        view.addOnLayoutChangeListener(resizeListener)
        displayManager.registerDisplayListener(displayListener, Handler(Looper.getMainLooper()))
        providerFuture.addListener({
            if (alive) {
                try {
                    provider = providerFuture.get()
                    bind()
                } catch (_: Exception) {
                    cameraError = true
                }
            }
        }, main)
        onDispose {
            alive = false
            view.removeOnLayoutChangeListener(resizeListener)
            view.previewStreamState.removeObserver(streamObserver)
            displayManager.unregisterDisplayListener(displayListener)
            unbind()
            worker.shutdown()
        }
    }

    Box(Modifier.fillMaxWidth().height(300.dp).background(DocColors.Surface), contentAlignment = Alignment.Center) {
        AndroidView(factory = { view }, modifier = Modifier.fillMaxSize())
        if (ready && !cameraError) {
            Canvas(Modifier.fillMaxSize()) {
                boundary?.let { drawBoundary(it, Offset.Zero, size.width, size.height, handles = false) }
            }
        }
    }
    val status = when {
        cameraError -> R.string.scan_camera_error
        !ready -> R.string.scan_camera_starting
        !analysisAvailable -> R.string.scan_manual_only
        boundary != null -> R.string.scan_edges_found
        else -> R.string.scan_find_edges
    }
    Text(stringResource(status), color = DocColors.Muted, style = MaterialTheme.typography.bodyMedium)
    if (cameraError) {
        OutlinedButton(onClick = { retry++ }, enabled = !busy, modifier = Modifier.heightIn(min = 48.dp)) {
            Text(stringResource(R.string.scan_retry_camera))
        }
    } else {
        ScanSwitch(R.string.scan_auto, auto, ready && analysisAvailable && !busy, changeAuto)
        if (session?.cameraInfo?.hasFlashUnit() == true) {
            val label = when (flash) {
                ImageCapture.FLASH_MODE_ON -> R.string.scan_flash_on
                ImageCapture.FLASH_MODE_AUTO -> R.string.scan_flash_auto
                else -> R.string.scan_flash_off
            }
            OutlinedButton(onClick = {
                val next = when (flash) {
                    ImageCapture.FLASH_MODE_OFF -> ImageCapture.FLASH_MODE_AUTO
                    ImageCapture.FLASH_MODE_AUTO -> ImageCapture.FLASH_MODE_ON
                    else -> ImageCapture.FLASH_MODE_OFF
                }
                changeFlash(next)
                shot?.flashMode = next
            }, enabled = ready && !busy, modifier = Modifier.heightIn(min = 48.dp)) {
                Text(stringResource(label))
            }
        }
        Button(onClick = { takePhoto(shot) }, enabled = ready && shot != null && !busy,
            modifier = Modifier.fillMaxWidth().heightIn(min = 48.dp)) {
            Text(stringResource(R.string.scan_capture))
        }
    }
}

@Composable
internal fun ScanSwitch(label: Int, checked: Boolean, enabled: Boolean, change: (Boolean) -> Unit) {
    Row(
        Modifier.fillMaxWidth().heightIn(min = 48.dp).toggleable(checked, enabled = enabled, role = Role.Switch, onValueChange = change),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        Text(stringResource(label), Modifier.weight(1f))
        Switch(checked, onCheckedChange = null, enabled = enabled)
    }
}

private fun detectFrame(image: ImageProxy, bufferFor: (Int) -> ByteArray): ScanCorners? {
    val crop = image.cropRect
    val step = max(1, (max(crop.width(), crop.height()) + 639) / 640)
    val width = crop.width() / step
    val height = crop.height() / step
    if (width < 24 || height < 24) return null
    val plane = image.planes[0]
    val buffer = plane.buffer
    val luma = bufferFor(width * height)
    for (y in 0 until height) {
        val row = (crop.top + y * step) * plane.rowStride
        for (x in 0 until width) {
            luma[y * width + x] = buffer.get(row + (crop.left + x * step) * plane.pixelStride)
        }
    }
    return ScanVision.detectLuma(luma, width, height, image.imageInfo.rotationDegrees)
}

internal fun DrawScope.drawBoundary(corners: ScanCorners, origin: Offset, width: Float, height: Float, handles: Boolean) {
    val points = corners.points.map { origin + Offset(it.x * width, it.y * height) }
    val outline = Path().apply {
        moveTo(points[0].x, points[0].y)
        points.drop(1).forEach { lineTo(it.x, it.y) }
        close()
    }
    drawPath(outline, DocColors.Pink.copy(alpha = .13f))
    drawPath(outline, DocColors.Pink, style = Stroke(2.dp.toPx()))
    if (handles) points.forEach {
        drawCircle(DocColors.Background, 9.dp.toPx(), it)
        drawCircle(DocColors.Lime, 7.dp.toPx(), it)
    }
}
