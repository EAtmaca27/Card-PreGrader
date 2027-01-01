package de.cardpregrader.app

import android.graphics.Bitmap
import android.graphics.Color
import android.graphics.ImageFormat
import android.hardware.camera2.CameraCharacteristics
import android.os.Build
import android.util.Size
import android.view.Surface
import android.view.TextureView
import androidx.activity.ComponentActivity
import androidx.annotation.OptIn
import androidx.camera.camera2.interop.Camera2CameraInfo
import androidx.camera.camera2.interop.ExperimentalCamera2Interop
import androidx.camera.core.AspectRatio
import androidx.camera.core.Camera
import androidx.camera.core.CameraSelector
import androidx.camera.core.FocusMeteringAction
import androidx.camera.core.ImageAnalysis
import androidx.camera.core.ImageCapture
import androidx.camera.core.ImageCaptureException
import androidx.camera.core.ImageProxy
import androidx.camera.core.Preview
import androidx.camera.core.UseCase
import androidx.camera.core.resolutionselector.AspectRatioStrategy
import androidx.camera.core.resolutionselector.ResolutionSelector
import androidx.camera.core.resolutionselector.ResolutionStrategy
import androidx.camera.lifecycle.ProcessCameraProvider
import androidx.camera.view.PreviewView
import java.util.concurrent.Executors

class CameraController(
    private val activity: ComponentActivity,
    private val view: PreviewView,
    private val onError: (Throwable) -> Unit,
) {
    private val main = activity.mainExecutor
    private val worker = Executors.newSingleThreadExecutor()
    private var provider: ProcessCameraProvider? = null
    private var camera: Camera? = null
    private var capture: ImageCapture? = null
    private var analysis: ImageAnalysis? = null

    /** Wird im Hintergrund mit jedem Livebild aufgerufen; der Empfänger schließt es. */
    @Volatile
    var onFrame: ((ImageProxy) -> Unit)? = null

    fun bind(live: Boolean, onReady: (maxZoom: Float) -> Unit) {
        val future = ProcessCameraProvider.getInstance(activity)
        future.addListener({
            try {
                provider = future.get()
                bindNow(live)
                onReady(camera?.cameraInfo?.zoomState?.value?.maxZoomRatio ?: 1f)
            } catch (e: Exception) {
                onError(e)
            }
        }, main)
    }

    private fun bindNow(live: Boolean) {
        val p = provider ?: return
        p.unbindAll()
        capture = null
        analysis = null
        val ratio = AspectRatioStrategy(AspectRatio.RATIO_4_3, AspectRatioStrategy.FALLBACK_RULE_AUTO)
        val preview = Preview.Builder()
            .setTargetRotation(Surface.ROTATION_0)
            .setResolutionSelector(ResolutionSelector.Builder().setAspectRatioStrategy(ratio).build())
            .build()
        preview.surfaceProvider = view.surfaceProvider
        val second: UseCase = if (live) {
            ImageAnalysis.Builder()
                .setTargetRotation(Surface.ROTATION_0)
                .setBackpressureStrategy(ImageAnalysis.STRATEGY_KEEP_ONLY_LATEST)
                .setResolutionSelector(
                    ResolutionSelector.Builder()
                        .setAspectRatioStrategy(ratio)
                        // Höher bringt live nichts, weil dann die Bildrate einbricht.
                        .setResolutionStrategy(ResolutionStrategy(Size(2560, 1920), ResolutionStrategy.FALLBACK_RULE_CLOSEST_LOWER_THEN_HIGHER))
                        .build(),
                )
                .build()
                .also { a ->
                    a.setAnalyzer(worker) { img -> onFrame?.invoke(img) ?: img.close() }
                    analysis = a
                }
        } else {
            ImageCapture.Builder()
                .setTargetRotation(Surface.ROTATION_0)
                .setCaptureMode(ImageCapture.CAPTURE_MODE_MAXIMIZE_QUALITY)
                .setJpegQuality(100)
                .setResolutionSelector(
                    ResolutionSelector.Builder()
                        .setAspectRatioStrategy(ratio)
                        .setResolutionStrategy(ResolutionStrategy.HIGHEST_AVAILABLE_STRATEGY)
                        .setAllowedResolutionMode(ResolutionSelector.PREFER_HIGHER_RESOLUTION_OVER_CAPTURE_RATE)
                        .build(),
                )
                .build()
                .also { capture = it }
        }
        camera = p.bindToLifecycle(activity, CameraSelector.DEFAULT_BACK_CAMERA, preview, second)
    }

    fun setZoom(ratio: Float) {
        val s = camera?.cameraInfo?.zoomState?.value ?: return
        camera?.cameraControl?.setZoomRatio(ratio.coerceIn(s.minZoomRatio, s.maxZoomRatio))
    }

    fun zoom() = camera?.cameraInfo?.zoomState?.value?.zoomRatio ?: 1f

    private var small: Bitmap? = null

    /** Small grey copy of the preview; null while there is no image. */
    fun peek(width: Int, height: Int): IntArray? {
        val texture = view.getChildAt(0) as? TextureView ?: return null
        if (!texture.isAvailable) return null
        val b = small ?: Bitmap.createBitmap(width, height, Bitmap.Config.ARGB_8888).also { small = it }
        texture.getBitmap(b)
        val px = IntArray(width * height)
        b.getPixels(px, 0, width, 0, 0, width, height)
        for (i in px.indices) px[i] = (Color.red(px[i]) * 77 + Color.green(px[i]) * 150 + Color.blue(px[i]) * 29) shr 8
        return px
    }

    fun setTorch(on: Boolean) {
        camera?.cameraControl?.enableTorch(on)
    }

    /** Fokus bleibt danach stehen, damit sich der Bildausschnitt während der Messung nicht ändert. */
    fun focus(x: Float, y: Float) {
        val point = view.meteringPointFactory.createPoint(x, y)
        camera?.cameraControl?.startFocusAndMetering(FocusMeteringAction.Builder(point).disableAutoCancel().build())
    }

    /** Gibt die Kamera frei; das Licht geht dabei aus. */
    fun unbind() {
        provider?.unbindAll()
        camera = null
        capture = null
        analysis = null
    }

    /** [onJpeg] läuft im Hintergrund. */
    fun takePhoto(onJpeg: (ByteArray, Int) -> Unit) {
        val c = capture ?: return onError(IllegalStateException("Kamera noch nicht bereit"))
        c.takePicture(worker, object : ImageCapture.OnImageCapturedCallback() {
            override fun onCaptureSuccess(image: ImageProxy) {
                try {
                    val rotation = image.imageInfo.rotationDegrees
                    val bytes = image.use {
                        val buf = it.planes[0].buffer
                        ByteArray(buf.remaining()).also(buf::get)
                    }
                    onJpeg(bytes, rotation)
                } catch (e: Throwable) {
                    main.execute { onError(e) }
                }
            }

            override fun onError(e: ImageCaptureException) = main.execute { this@CameraController.onError(e) }
        })
    }

    /** Welche Auflösungen das Gerät anderen Apps überhaupt anbietet. */
    @OptIn(ExperimentalCamera2Interop::class)
    fun describe(): String {
        val cam = camera ?: return "Kamera nicht bereit"
        val info = Camera2CameraInfo.from(cam.cameraInfo)
        val map = info.getCameraCharacteristic(CameraCharacteristics.SCALER_STREAM_CONFIGURATION_MAP)
        fun top(s: Array<Size>?) = s?.sortedByDescending { it.width.toLong() * it.height }?.take(3)
            ?.joinToString { "${it.width}×${it.height}" }?.ifEmpty { null } ?: "keine"
        return buildString {
            appendLine("${Build.MANUFACTURER} ${Build.MODEL}, Android ${Build.VERSION.RELEASE}")
            appendLine("Kamera ${info.cameraId}, Zoom ${"%.1f".format(zoom())}×")
            capture?.resolutionInfo?.let { appendLine("Foto genutzt: ${it.resolution}") }
            analysis?.resolutionInfo?.let { appendLine("Live genutzt: ${it.resolution}") }
            appendLine("JPEG normal: ${top(map?.getOutputSizes(ImageFormat.JPEG))}")
            appendLine("JPEG hochauflösend: ${top(map?.getHighResolutionOutputSizes(ImageFormat.JPEG))}")
            if (Build.VERSION.SDK_INT >= 31) {
                val max = info.getCameraCharacteristic(CameraCharacteristics.SCALER_STREAM_CONFIGURATION_MAP_MAXIMUM_RESOLUTION)
                appendLine("JPEG Sensor-Maximum: ${top(max?.getOutputSizes(ImageFormat.JPEG))}")
            }
            val near = info.getCameraCharacteristic(CameraCharacteristics.LENS_INFO_MINIMUM_FOCUS_DISTANCE) ?: 0f
            if (near > 0) append("Naheinstellgrenze: ${"%.0f".format(100 / near)} cm")
        }
    }

    fun close() {
        onFrame = null
        worker.shutdown()
    }
}
