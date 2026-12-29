package splittheline.scanner.camera

import android.util.Size
import androidx.camera.core.CameraSelector
import androidx.camera.core.ImageAnalysis
import androidx.camera.core.ImageProxy
import androidx.camera.core.Preview
import androidx.camera.core.UseCaseGroup
import androidx.camera.core.resolutionselector.AspectRatioStrategy
import androidx.camera.core.resolutionselector.ResolutionSelector
import androidx.camera.core.resolutionselector.ResolutionStrategy
import androidx.camera.lifecycle.ProcessCameraProvider
import androidx.camera.view.PreviewView
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.viewinterop.AndroidView
import androidx.core.content.ContextCompat
import androidx.lifecycle.LifecycleOwner
import androidx.lifecycle.compose.LocalLifecycleOwner
import java.util.concurrent.Executors
import splittheline.core.Bytes
import splittheline.qr.QrReader

/**
 * Shows the rear camera and reports what is in each picture: the bytes of a code, or null. Only what
 * is visible in the view is read, so a code beside it cannot count. Pictures are never stored.
 */
@Composable
fun CameraView(
    onPicture: (Bytes?) -> Unit,
    onUnavailable: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val context = LocalContext.current
    val owner = LocalLifecycleOwner.current
    val report by rememberUpdatedState(onPicture)
    val unavailable by rememberUpdatedState(onUnavailable)
    val view = remember {
        PreviewView(context).apply {
            scaleType = PreviewView.ScaleType.FILL_CENTER
            // The other kind is drawn beside the page and does not stay inside its frame.
            implementationMode = PreviewView.ImplementationMode.COMPATIBLE
        }
    }
    AndroidView(factory = { view }, modifier = modifier)

    DisposableEffect(owner) {
        val main = ContextCompat.getMainExecutor(context)
        val reading = Executors.newSingleThreadExecutor()
        val pending = ProcessCameraProvider.getInstance(context)
        var disposed = false
        pending.addListener({
            // The view port needs the measured size of the view.
            view.post {
                if (disposed) return@post
                try {
                    pending.get().show(owner, view) { picture ->
                        main.execute { if (!disposed) report(picture) }
                    }.also { it.first.setAnalyzer(reading, it.second) }
                } catch (_: Exception) {
                    unavailable()
                }
            }
        }, main)
        onDispose {
            disposed = true
            if (pending.isDone) {
                runCatching { pending.get().unbindAll() }
            }
            reading.shutdown()
        }
    }
}

private fun ProcessCameraProvider.show(
    owner: LifecycleOwner, view: PreviewView, report: (Bytes?) -> Unit,
): Pair<ImageAnalysis, ImageAnalysis.Analyzer> {
    val shape = AspectRatioStrategy.RATIO_16_9_FALLBACK_AUTO_STRATEGY
    val preview = Preview.Builder()
        .setResolutionSelector(ResolutionSelector.Builder().setAspectRatioStrategy(shape).build())
        .build().apply { surfaceProvider = view.surfaceProvider }
    val analysis = ImageAnalysis.Builder()
        .setBackpressureStrategy(ImageAnalysis.STRATEGY_KEEP_ONLY_LATEST)
        .setResolutionSelector(
            ResolutionSelector.Builder().setAspectRatioStrategy(shape).setResolutionStrategy(
                ResolutionStrategy(
                    PICTURE_SIZE, ResolutionStrategy.FALLBACK_RULE_CLOSEST_HIGHER_THEN_LOWER,
                ),
            ).build(),
        )
        .build()
    val group = UseCaseGroup.Builder().addUseCase(preview).addUseCase(analysis)
    view.viewPort?.let(group::setViewPort)
    unbindAll()
    bindToLifecycle(owner, CameraSelector.DEFAULT_BACK_CAMERA, group.build())
    val reader = QrReader()
    return analysis to ImageAnalysis.Analyzer { picture ->
        val seen = picture.use {
            val (width, height) = it.cropRect.width() to it.cropRect.height()
            reader.read(it.visibleBrightness(), width, width, height)
        }
        report(seen?.let(Bytes::of))
    }
}

/** The first plane of a camera picture is its brightness, one byte per pixel, in padded rows. */
private fun ImageProxy.visibleBrightness(): ByteArray {
    val plane = planes[0]
    val crop = cropRect
    val visible = ByteArray(crop.width() * crop.height())
    val buffer = plane.buffer
    for (row in 0 until crop.height()) {
        buffer.position((crop.top + row) * plane.rowStride + crop.left)
        buffer.get(visible, row * crop.width(), crop.width())
    }
    return visible
}

/** The largest handover code is 93 modules wide with its margin. This leaves up to ten pixels for each. */
private val PICTURE_SIZE = Size(1920, 1080)
