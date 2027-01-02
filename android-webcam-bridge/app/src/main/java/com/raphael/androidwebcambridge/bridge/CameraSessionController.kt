package com.raphael.androidwebcambridge.bridge

import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.Color
import android.graphics.ImageFormat
import android.graphics.Rect
import android.graphics.YuvImage
import android.hardware.camera2.CameraCaptureSession
import android.hardware.camera2.CameraCharacteristics
import android.hardware.camera2.CameraManager
import android.hardware.camera2.CaptureRequest
import android.hardware.camera2.CaptureResult
import android.hardware.camera2.TotalCaptureResult
import android.hardware.camera2.params.ColorSpaceTransform
import android.hardware.camera2.params.RggbChannelVector
import android.os.SystemClock
import android.util.Log
import android.util.Range
import android.util.Size
import androidx.camera.camera2.interop.Camera2CameraControl
import androidx.camera.camera2.interop.Camera2CameraInfo
import androidx.camera.camera2.interop.Camera2Interop
import androidx.camera.camera2.interop.CaptureRequestOptions
import androidx.camera.camera2.interop.ExperimentalCamera2Interop
import androidx.camera.core.Camera
import androidx.camera.core.CameraSelector
import androidx.camera.core.FocusMeteringAction
import androidx.camera.core.ImageAnalysis
import androidx.camera.core.ImageProxy
import androidx.camera.core.MeteringPointFactory
import androidx.camera.core.Preview
import androidx.camera.lifecycle.ProcessCameraProvider
import androidx.camera.view.PreviewView
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleOwner
import com.google.mlkit.vision.common.InputImage
import com.google.mlkit.vision.face.FaceDetection
import com.google.mlkit.vision.face.FaceDetectorOptions
import java.io.ByteArrayOutputStream
import java.util.concurrent.ExecutorService
import java.util.concurrent.Executors
import kotlin.math.abs

private data class AutoColorCorrection(
    val transform: ColorSpaceTransform,
    val gains: RggbChannelVector,
)

@ExperimentalCamera2Interop
class CameraSessionController(context: Context) {
    private val appContext = context.applicationContext
    private val cameraProviderFuture = ProcessCameraProvider.getInstance(appContext)
    private val analysisExecutor: ExecutorService = Executors.newSingleThreadExecutor()
    private val faceFollowSmoother = FaceFollowSmoother()
    private var faceFollowWasEnabled = false

    // ponytail: detection runs off the analysis thread so a slow ML Kit call never stalls frames
    private val faceDetectionExecutor: ExecutorService = Executors.newSingleThreadExecutor()

    private val detector =
        FaceDetection.getClient(
            FaceDetectorOptions.Builder()
                .setPerformanceMode(FaceDetectorOptions.PERFORMANCE_MODE_FAST)
                .enableTracking()
                .build(),
        )

    @Volatile
    private var autoColorCorrection: AutoColorCorrection? = null

    private val whiteBalanceCaptureCallback =
        object : CameraCaptureSession.CaptureCallback() {
            override fun onCaptureCompleted(
                session: CameraCaptureSession,
                request: CaptureRequest,
                result: TotalCaptureResult,
            ) {
                if (result.get(CaptureResult.CONTROL_AWB_MODE) == CaptureRequest.CONTROL_AWB_MODE_OFF) return
                val transform = result.get(CaptureResult.COLOR_CORRECTION_TRANSFORM) ?: return
                val gains = result.get(CaptureResult.COLOR_CORRECTION_GAINS) ?: return
                val wasMissing = autoColorCorrection == null
                autoColorCorrection = AutoColorCorrection(transform, gains)
                if (wasMissing && activeSettings.whiteBalanceKelvin > 0) {
                    analysisExecutor.execute { applyLiveControls(activeSettings) }
                }
            }
        }

    private var provider: ProcessCameraProvider? = null
    private var camera: Camera? = null
    private var camera2Control: Camera2CameraControl? = null

    // ponytail: analysis binds to the process-lifetime owner; preview is detached separately on ON_STOP.
    private var analysisLifecycleOwner: LifecycleOwner? = null
    private var previewUseCase: Preview? = null
    private var previewView: PreviewView? = null
    private var activeSelector: CameraSelector? = null
    private var previewBound = false
    private var previewShouldBeActive = true

    @Volatile
    private var activeSettings: BridgeSettings = BridgeSettings()

    @Volatile
    private var faceFollowPaused = false

    @Volatile
    var focusPeakingEnabled: Boolean = false

    @Volatile
    var focusPeakingBitmap: Bitmap? = null

    @Volatile
    private var activeCamera = true

    @Volatile
    private var faceDetectCounter = 0

    @Volatile
    private var faceDetectionInFlight = false

    internal fun bind(
        previewView: PreviewView,
        analysisLifecycleOwner: LifecycleOwner,
        previewActive: Boolean,
        settings: BridgeSettings,
        onFrame: (ByteArray) -> Unit,
        onFacesDetected: (FaceDetectionResult) -> Unit,
        onStatus: (String) -> Unit,
    ) {
        activeCamera = true
        if (activeSettings.selectedCameraId != settings.selectedCameraId) {
            autoColorCorrection = null
        }
        activeSettings = settings
        faceFollowSmoother.reset(FollowPan(settings.panX, settings.panY))
        faceFollowWasEnabled = false
        faceFollowPaused = false
        provider = cameraProviderFuture.get()

        val targetResolution = Size(settings.resolutionPreset.width, settings.resolutionPreset.height)

        val previewBuilder = Preview.Builder().setTargetResolution(targetResolution)
        val analysisBuilder =
            ImageAnalysis.Builder()
                .setTargetResolution(targetResolution)
                .setBackpressureStrategy(ImageAnalysis.STRATEGY_KEEP_ONLY_LATEST)

        // ponytail: inline extender setup instead of two overloads
        Camera2Interop.Extender(
            previewBuilder,
        ).setCaptureRequestOption(CaptureRequest.CONTROL_AE_TARGET_FPS_RANGE, Range(settings.frameRate, settings.frameRate))
        Camera2Interop.Extender(
            analysisBuilder,
        ).setCaptureRequestOption(CaptureRequest.CONTROL_AE_TARGET_FPS_RANGE, Range(settings.frameRate, settings.frameRate))
        // ponytail: AWB mode via Extender (highest priority) so CameraX can't override
        val awbMode =
            if (settings.whiteBalanceKelvin > 0 && autoColorCorrection != null) {
                CaptureRequest.CONTROL_AWB_MODE_OFF
            } else {
                CaptureRequest.CONTROL_AWB_MODE_AUTO
            }
        Camera2Interop.Extender(previewBuilder).setCaptureRequestOption(CaptureRequest.CONTROL_AWB_MODE, awbMode)
        Camera2Interop.Extender(analysisBuilder).setCaptureRequestOption(CaptureRequest.CONTROL_AWB_MODE, awbMode)
        Camera2Interop.Extender(previewBuilder).setSessionCaptureCallback(whiteBalanceCaptureCallback)
        Camera2Interop.Extender(analysisBuilder).setSessionCaptureCallback(whiteBalanceCaptureCallback)

        val preview = previewBuilder.build()
        val analysis = analysisBuilder.build()

        // Each binding owns its scratch. The single-thread executor finishes JPEG compression
        // before the next frame can overwrite it, even if the camera is rebound mid-encode.
        val scratch = Nv21Scratch()
        analysis.setAnalyzer(analysisExecutor) { imageProxy ->
            processImageProxy(imageProxy, scratch, onFrame, onFacesDetected)
        }

        val selector =
            if (settings.selectedCameraId != null) {
                CameraSelector.Builder()
                    .addCameraFilter { cameras ->
                        cameras.filter { Camera2CameraInfo.from(it).cameraId == settings.selectedCameraId }
                    }
                    .build()
            } else {
                CameraSelector.Builder().requireLensFacing(CameraSelector.LENS_FACING_BACK).build()
            }

        this.previewView = previewView
        this.analysisLifecycleOwner = analysisLifecycleOwner
        this.previewUseCase = preview
        this.activeSelector = selector
        this.previewShouldBeActive = previewActive
        previewBound = false

        provider?.unbindAll()

        // Analysis lives on the process-lifetime owner, so the stream survives Home/screen-off.
        camera = provider?.bindToLifecycle(analysisLifecycleOwner, selector, analysis)
        camera2Control = camera?.cameraControl?.let { Camera2CameraControl.from(it) }

        if (previewActive) {
            attachPreview()
        }
        applyLiveControls(settings, onStatus)
    }

    fun setPreviewActive(active: Boolean) {
        previewShouldBeActive = active
        if (active) attachPreview() else detachPreview()
    }

    fun releasePreview(previewView: PreviewView) {
        if (this.previewView === previewView) {
            detachPreview()
            this.previewView = null
        }
    }

    private fun attachPreview() {
        if (!previewShouldBeActive || previewBound) return
        val provider = provider ?: return
        val preview = previewUseCase ?: return
        val view = previewView ?: return
        val owner = analysisLifecycleOwner ?: return
        val selector = activeSelector ?: return
        if (owner.lifecycle.currentState == Lifecycle.State.DESTROYED) return
        try {
            preview.setSurfaceProvider(view.surfaceProvider)
            val boundCamera = provider.bindToLifecycle(owner, selector, preview)
            val previousCamera = camera
            camera = boundCamera
            if (previousCamera !== boundCamera || camera2Control == null) {
                // re-apply controls if CameraX handed back a different Camera instance
                camera2Control = boundCamera.cameraControl.let { Camera2CameraControl.from(it) }
                applyLiveControls(activeSettings)
            }
            previewBound = true
        } catch (e: Exception) {
            Log.w(TAG, "attachPreview: ${e.message}")
        }
    }

    private fun detachPreview() {
        val provider = provider ?: return
        val preview = previewUseCase ?: return
        if (!previewBound) return
        previewBound = false
        runCatching { provider.unbind(preview) }.onFailure { Log.w(TAG, "detachPreview: ${it.message}") }
        runCatching { preview.setSurfaceProvider(null) }
    }

    @androidx.annotation.OptIn(androidx.camera.core.ExperimentalGetImage::class)
    private fun processImageProxy(
        imageProxy: ImageProxy,
        scratch: Nv21Scratch,
        onFrame: (ByteArray) -> Unit,
        onFacesDetected: (FaceDetectionResult) -> Unit,
    ) {
        val shouldDetect = imageProxy.image != null && activeCamera
        val rotationDegrees = imageProxy.imageInfo.rotationDegrees
        // ponytail: encode + close first; detection then works on the JPEG without holding the proxy
        val frame = finishFrame(imageProxy, scratch, onFrame)
        if (!shouldDetect || frame == null) return
        // Detect every fifth frame; the follow crop is smoothed on every output frame.
        if (++faceDetectCounter % 5 != 0) return
        submitFaceDetection(frame, rotationDegrees, onFacesDetected)
    }

    private fun finishFrame(
        imageProxy: ImageProxy,
        scratch: Nv21Scratch,
        onFrame: (ByteArray) -> Unit,
    ): EncodedFrame? {
        val frame =
            try {
                if (focusPeakingEnabled) {
                    focusPeakingBitmap = computeFocusPeaking(imageProxy)
                }
                imageProxy.toCroppedJpeg(settingsForFrame(activeSettings), scratch)
            } catch (e: Exception) {
                Log.w(TAG, "finishFrame: ${e.message}")
                null
            } finally {
                imageProxy.close()
            }

        if (frame != null) {
            try {
                onFrame(frame.bytes)
            } catch (e: Exception) {
                Log.w(TAG, "onFrame: ${e.message}")
            }
        }
        return frame
    }

    private fun settingsForFrame(settings: BridgeSettings): BridgeSettings {
        val target = FollowPan(settings.panX, settings.panY)
        if (!settings.faceFollowEnabled) {
            faceFollowSmoother.reset(target)
            faceFollowWasEnabled = false
            faceFollowPaused = false
            return settings
        }

        if (!faceFollowWasEnabled) {
            faceFollowSmoother.reset(target)
            faceFollowWasEnabled = true
        }
        if (faceFollowPaused) {
            val heldPan = faceFollowSmoother.hold()
            return settings.copy(panX = heldPan.x, panY = heldPan.y)
        }
        val pan = faceFollowSmoother.update(target, SystemClock.elapsedRealtime(), settings.faceFollowStrength)
        return settings.copy(panX = pan.x, panY = pan.y)
    }

    internal fun holdFaceFollowPosition(): FollowPan {
        faceFollowPaused = true
        return faceFollowSmoother.hold()
    }

    internal fun resumeFaceFollow() {
        faceFollowPaused = false
    }

    private fun submitFaceDetection(
        frame: EncodedFrame,
        rotationDegrees: Int,
        onFacesDetected: (FaceDetectionResult) -> Unit,
    ) {
        // ponytail: skip instead of queueing when ML Kit is still busy with the previous frame
        if (faceDetectionInFlight) return
        faceDetectionInFlight = true
        try {
            faceDetectionExecutor.execute {
                try {
                    // ponytail: ML Kit 17.2 has no JPEG byte input, so decode the stream JPEG on this thread
                    val bitmap =
                        BitmapFactory.decodeByteArray(frame.bytes, 0, frame.bytes.size)
                            ?: throw IllegalStateException("JPEG decode failed")
                    val inputImage = InputImage.fromBitmap(bitmap, rotationDegrees)
                    detector.process(inputImage)
                        .addOnSuccessListener { faces ->
                            if (!activeCamera) return@addOnSuccessListener
                            val detected =
                                faces.map { face ->
                                    val box = face.boundingBox
                                    FaceFollowMath.mapToSource(
                                        id = face.trackingId ?: 0,
                                        centerX = box.centerX().toFloat(),
                                        centerY = box.centerY().toFloat(),
                                        boxWidth = box.width().toFloat(),
                                        boxHeight = box.height().toFloat(),
                                        frameWidth = frame.width,
                                        frameHeight = frame.height,
                                        rotationDegrees = rotationDegrees,
                                        crop = frame.crop,
                                    )
                                }
                            onFacesDetected(FaceDetectionResult(detected, frame.crop))
                        }
                        .addOnFailureListener { Log.w(TAG, "face detection failed: ${it.message}") }
                        .addOnCompleteListener { faceDetectionInFlight = false }
                } catch (e: Exception) {
                    faceDetectionInFlight = false
                    Log.w(TAG, "face detection: ${e.message}")
                }
            }
        } catch (e: Exception) {
            faceDetectionInFlight = false
            Log.w(TAG, "face detection submit: ${e.message}")
        }
    }

    fun applyLiveControls(
        settings: BridgeSettings,
        onStatus: (String) -> Unit = {},
    ) {
        activeSettings = settings
        val activeCamera = camera ?: return
        val control = activeCamera.cameraControl
        val c2Control = camera2Control ?: Camera2CameraControl.from(control).also { camera2Control = it }

        // Apply Physical Hardware Zoom
        control.setZoomRatio(settings.physicalZoomRatio)

        val builder = CaptureRequestOptions.Builder()

        if (settings.physicalZoomRatio > 1.1f || settings.zoomRatio > 1.1f) {
            onStatus(String.format(java.util.Locale.US, "Zoom: %.1fx (Digital: %.1fx)", settings.physicalZoomRatio, settings.zoomRatio))
        }

        // Manual Exposure
        if (settings.iso > 0 || settings.shutterSpeedMs > 0) {
            builder.setCaptureRequestOption(CaptureRequest.CONTROL_AE_MODE, CaptureRequest.CONTROL_AE_MODE_OFF)

            // Apply ISO if manual, otherwise default to a mid-range value (e.g., 400) or keep auto?
            // Usually, if we turn AE off, we must provide both.
            // We'll use a sensible default (1/50s and ISO 400) if one is auto.
            val targetIso = if (settings.iso > 0) settings.iso else 400
            val targetShutterMs = if (settings.shutterSpeedMs > 0) settings.shutterSpeedMs else 20

            builder.setCaptureRequestOption(CaptureRequest.SENSOR_SENSITIVITY, targetIso)
            val exposureNs = (targetShutterMs.toLong() * 1_000_000L).coerceIn(100_000L, 1_000_000_000L)
            builder.setCaptureRequestOption(CaptureRequest.SENSOR_EXPOSURE_TIME, exposureNs)

            if (settings.iso > 0 && settings.shutterSpeedMs > 0) {
                onStatus("Manual Exposure: ISO $targetIso, ${targetShutterMs}ms")
            } else if (settings.iso > 0) {
                onStatus("Manual ISO: $targetIso")
            } else {
                onStatus("Manual Shutter: ${targetShutterMs}ms")
            }
        } else {
            builder.setCaptureRequestOption(CaptureRequest.CONTROL_AE_MODE, CaptureRequest.CONTROL_AE_MODE_ON)
            builder.setCaptureRequestOption(CaptureRequest.CONTROL_AE_EXPOSURE_COMPENSATION, settings.exposureCompensation)
        }

        // White Balance
        // ponytail: Kelvin→RGB gains via Planckian approximation, sensor-specific but good enough
        val automaticCorrection = autoColorCorrection
        if (settings.whiteBalanceKelvin > 0 && automaticCorrection != null) {
            builder.setCaptureRequestOption(CaptureRequest.COLOR_CORRECTION_MODE, CaptureRequest.COLOR_CORRECTION_MODE_TRANSFORM_MATRIX)
            builder.setCaptureRequestOption(CaptureRequest.CONTROL_AWB_MODE, CaptureRequest.CONTROL_AWB_MODE_OFF)
            builder.setCaptureRequestOption(CaptureRequest.COLOR_CORRECTION_TRANSFORM, automaticCorrection.transform)
            val automaticGains =
                floatArrayOf(
                    automaticCorrection.gains.red,
                    automaticCorrection.gains.greenEven,
                    automaticCorrection.gains.greenOdd,
                    automaticCorrection.gains.blue,
                )
            val gains = WhiteBalanceMath.gainsForTemperature(settings.whiteBalanceKelvin, automaticGains)
            builder.setCaptureRequestOption(CaptureRequest.COLOR_CORRECTION_GAINS, RggbChannelVector(gains[0], gains[1], gains[2], gains[3]))
        } else {
            builder.setCaptureRequestOption(CaptureRequest.COLOR_CORRECTION_MODE, CaptureRequest.COLOR_CORRECTION_MODE_FAST)
            builder.setCaptureRequestOption(CaptureRequest.CONTROL_AWB_MODE, CaptureRequest.CONTROL_AWB_MODE_AUTO)
        }

        // Manual Focus
        if (!settings.focusAuto) {
            // ponytail: CANCEL stops any active AF sweep before switching to OFF — required by some HALs
            builder.setCaptureRequestOption(CaptureRequest.CONTROL_AF_TRIGGER, CaptureRequest.CONTROL_AF_TRIGGER_CANCEL)
            builder.setCaptureRequestOption(CaptureRequest.CONTROL_AF_MODE, CaptureRequest.CONTROL_AF_MODE_OFF)
            builder.setCaptureRequestOption(CaptureRequest.LENS_FOCUS_DISTANCE, settings.focusDistanceDiopters)
        } else {
            runCatching { activeCamera.cameraControl.cancelFocusAndMetering() }
            builder.setCaptureRequestOption(CaptureRequest.CONTROL_AF_MODE, CaptureRequest.CONTROL_AF_MODE_CONTINUOUS_PICTURE)
            builder.setCaptureRequestOption(CaptureRequest.CONTROL_AF_TRIGGER, CaptureRequest.CONTROL_AF_TRIGGER_IDLE)
        }

        runCatching {
            c2Control.setCaptureRequestOptions(builder.build())
        }.onFailure { Log.w(TAG, "setCaptureRequestOptions: ${it.message}") }
    }

    private fun computeFocusPeaking(image: ImageProxy): Bitmap? {
        val plane = image.planes[0]
        plane.buffer.rewind()
        val imgW = image.width
        val imgH = image.height
        val rowStride = plane.rowStride
        val pxStride = plane.pixelStride
        val step = maxOf(1, imgW / 160, imgH / 90)
        val outW = imgW / step
        val outH = imgH / step
        if (outW < 3 || outH < 3) return null
        val ys = IntArray(outW * outH)
        val row = ByteArray(rowStride)
        for (sy in 0 until outH) {
            plane.buffer.position(sy * step * rowStride)
            plane.buffer.get(row, 0, rowStride)
            for (sx in 0 until outW) ys[sy * outW + sx] = row[sx * step * pxStride].toInt() and 0xFF
        }
        val pixels = IntArray(outW * outH)
        for (y in 1 until outH - 1) {
            for (x in 1 until outW - 1) {
                val p5 = ys[y * outW + x]
                val edge =
                    abs(p5 - ys[y * outW + x - 1]) + abs(p5 - ys[y * outW + x + 1]) +
                        abs(p5 - ys[(y - 1) * outW + x]) + abs(p5 - ys[(y + 1) * outW + x])
                if (edge > 80) pixels[y * outW + x] = Color.argb(0x99, 0xFF, 0x00, 0x00)
            }
        }
        val bmp = Bitmap.createBitmap(outW, outH, Bitmap.Config.ARGB_8888)
        bmp.setPixels(pixels, 0, outW, 0, 0, outW, outH)
        return bmp
    }

    private fun ImageProxy.toCroppedJpeg(
        settings: BridgeSettings,
        scratch: Nv21Scratch,
    ): EncodedFrame {
        val nv21 = scratch.pack(planes[0].buffer, planes[2].buffer)
        val yuvImage = YuvImage(nv21, ImageFormat.NV21, width, height, null)

        // 1. Calculate the base 16:9 crop area
        val targetAspect = 16f / 9f
        val sensorAspect = width.toFloat() / height.toFloat()

        val baseW = if (sensorAspect > targetAspect) height * targetAspect else width.toFloat()

        // 2. Calculate crop dimensions with grid-snapping
        val zoom = settings.zoomRatio.coerceAtLeast(1.0f)
        var cw = ((baseW / zoom).toInt() / 16) * 16
        var ch = (cw * 9) / 16

        // ponytail: clamp degenerate crops (tiny source / odd presets) so the Rect below stays valid
        if (cw <= 0 || ch <= 0 || cw > width || ch > height) {
            cw = ((minOf(width, (height * 16) / 9).coerceAtLeast(16)) / 16) * 16
            ch = (cw * 9) / 16
        }
        if (cw <= 0 || ch <= 0 || cw > width || ch > height) {
            cw = width
            ch = height
        }

        // 3. Apply pan/tilt
        val maxScrollX = (width - cw) / 2
        val maxScrollY = (height - ch) / 2

        val offsetX = (settings.panX.coerceIn(-1f, 1f) * maxScrollX).toInt()
        val offsetY = (settings.panY.coerceIn(-1f, 1f) * maxScrollY).toInt()

        val left = (width - cw) / 2 + offsetX
        val top = (height - ch) / 2 + offsetY

        val cropRect =
            Rect(
                left.coerceIn(0, width - cw),
                top.coerceIn(0, height - ch),
                (left + cw).coerceIn(cw, width),
                (top + ch).coerceIn(ch, height),
            )

        val streamOutput = ByteArrayOutputStream()
        yuvImage.compressToJpeg(cropRect, settings.jpegQuality.coerceIn(20, 100), streamOutput)
        // ponytail: one encode per frame — OBS Browser Source scales the cropped JPEG itself
        return EncodedFrame(
            bytes = streamOutput.toByteArray(),
            width = cw,
            height = ch,
            crop =
                CropWindow(
                    sourceWidth = width,
                    sourceHeight = height,
                    left = cropRect.left,
                    top = cropRect.top,
                    width = cropRect.width(),
                    height = cropRect.height(),
                ),
        )
    }

    // ponytail: JPEG plus its real dimensions so detection never needs the closed ImageProxy
    private data class EncodedFrame(
        val bytes: ByteArray,
        val width: Int,
        val height: Int,
        val crop: CropWindow,
    )

    fun focusAt(
        x: Float,
        y: Float,
        factory: MeteringPointFactory,
        onComplete: () -> Unit = {},
    ) {
        try {
            // ponytail: startFocusAndMetering works regardless of AF mode, no need to clobber AE/WB
            val point = factory.createPoint(x, y)
            val future = camera?.cameraControl?.startFocusAndMetering(FocusMeteringAction.Builder(point).build())
            future?.addListener(onComplete, analysisExecutor)
        } catch (e: Exception) {
            Log.w(TAG, "focusAt: ${e.message}")
        }
    }

    fun close() {
        activeCamera = false
        previewBound = false
        previewShouldBeActive = false
        try {
            provider?.unbindAll()
            camera?.cameraControl?.cancelFocusAndMetering()
        } catch (e: Exception) {
            Log.w(TAG, "close: ${e.message}")
        }
        camera = null
        camera2Control = null
        previewUseCase = null
        previewView = null
        analysisLifecycleOwner = null
        activeSelector = null
        runCatching { detector.close() }
        analysisExecutor.shutdownNow()
        faceDetectionExecutor.shutdownNow()
    }

    companion object {
        private const val TAG = "CameraSession"

        fun discoverCameras(context: Context): List<LensInfo> {
            val manager = context.getSystemService(Context.CAMERA_SERVICE) as CameraManager
            val raw = manager.cameraIdList.map { id -> id to manager.getCameraCharacteristics(id) }
            val front = raw.filter { (_, c) -> c.get(CameraCharacteristics.LENS_FACING) == CameraCharacteristics.LENS_FACING_FRONT }
            val back = raw.filter { (_, c) -> c.get(CameraCharacteristics.LENS_FACING) != CameraCharacteristics.LENS_FACING_FRONT }
            val sortedBack = back.sortedBy { (_, c) -> c.get(CameraCharacteristics.LENS_INFO_AVAILABLE_FOCAL_LENGTHS)?.firstOrNull() ?: 0f }

            fun build(
                cameraId: String,
                chars: CameraCharacteristics,
                label: String,
            ): LensInfo {
                val pixelSize = chars.get(CameraCharacteristics.SENSOR_INFO_PIXEL_ARRAY_SIZE)
                val mp = if (pixelSize != null) (pixelSize.width * pixelSize.height) / 1_000_000 else 0
                val fl = chars.get(CameraCharacteristics.LENS_INFO_AVAILABLE_FOCAL_LENGTHS)?.firstOrNull() ?: 0f
                val ap = chars.get(CameraCharacteristics.LENS_INFO_AVAILABLE_APERTURES)?.firstOrNull()
                val maxZoom = chars.get(CameraCharacteristics.SCALER_AVAILABLE_MAX_DIGITAL_ZOOM)?.toFloat() ?: 1.0f
                return LensInfo(
                    cameraId,
                    label,
                    chars.get(CameraCharacteristics.LENS_FACING) ?: CameraCharacteristics.LENS_FACING_BACK,
                    mp,
                    fl,
                    ap,
                    maxZoom,
                )
            }

            val lenses = mutableListOf<LensInfo>()
            sortedBack.forEachIndexed { i, (id, chars) ->
                val label =
                    when {
                        sortedBack.size == 1 -> "Main"
                        i == 0 -> "Ultra Wide"
                        i == sortedBack.size - 1 -> "Telephoto"
                        else -> "Main"
                    }
                lenses.add(build(id, chars, label))
            }
            front.forEach { (id, chars) -> lenses.add(build(id, chars, "Front")) }
            return lenses
        }
    }
}
