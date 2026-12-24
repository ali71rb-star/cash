package com.abrothers.cashreader

import android.Manifest
import android.content.Intent
import android.content.pm.PackageManager
import android.graphics.Bitmap
import android.graphics.Matrix
import android.graphics.Rect
import android.hardware.camera2.CameraCaptureSession
import android.hardware.camera2.CameraCharacteristics
import android.hardware.camera2.CameraManager
import android.hardware.camera2.CaptureRequest
import android.hardware.camera2.CaptureResult
import android.hardware.camera2.TotalCaptureResult
import android.media.Image
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.os.SystemClock
import android.util.Range
import android.util.Size
import android.view.MotionEvent
import android.view.View
import android.widget.Button
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.TextView
import androidx.activity.ComponentActivity
import androidx.activity.result.contract.ActivityResultContracts
import androidx.camera.camera2.interop.Camera2Interop
import androidx.camera.camera2.interop.ExperimentalCamera2Interop
import androidx.camera.core.Camera
import androidx.camera.core.CameraSelector
import androidx.camera.core.ExtendableBuilder
import androidx.camera.core.FocusMeteringAction
import androidx.camera.core.ImageAnalysis
import androidx.camera.core.AspectRatio
import androidx.camera.core.ImageProxy
import androidx.camera.core.Preview
import androidx.camera.core.resolutionselector.AspectRatioStrategy
import androidx.camera.core.resolutionselector.ResolutionSelector
import androidx.camera.core.resolutionselector.ResolutionStrategy
import androidx.camera.lifecycle.ProcessCameraProvider
import androidx.camera.view.PreviewView
import androidx.core.content.ContextCompat
import androidx.lifecycle.Lifecycle
import com.google.mlkit.vision.common.InputImage
import com.google.mlkit.vision.text.Text
import com.google.mlkit.vision.text.TextRecognition
import com.google.mlkit.vision.text.latin.TextRecognizerOptions
import java.util.concurrent.ExecutorService
import java.util.concurrent.Executors
import java.util.concurrent.TimeUnit

class MainActivity : ComponentActivity() {
    private lateinit var previewView: PreviewView
    private lateinit var statusText: TextView
    private lateinit var resultCard: LinearLayout
    private lateinit var resultImage: ImageView
    private lateinit var resultText: TextView
    private lateinit var flashButton: Button

    private lateinit var settings: AppSettings
    private lateinit var speaker: Speaker
    private lateinit var updates: UpdateManager
    private lateinit var beeper: Beeper
    private lateinit var executor: ExecutorService
    private val handler = Handler(Looper.getMainLooper())
    private val recognizer = TextRecognition.getClient(TextRecognizerOptions.DEFAULT_OPTIONS)

    private var provider: ProcessCameraProvider? = null
    private var camera: Camera? = null
    private var torchOn = false
    private var scanning = false
    private var startAttempts = 0

    private class Vote(val amount: Int, val weight: Int, val source: Char, val at: Long)

    private val votes = ArrayDeque<Vote>()
    private var lastAnnounced: Int? = null
    private var lastFinishedAt = 0L
    private var emptyFrames = 0
    private var lastLogKey = ""
    private var vetoAmount: Int? = null
    private var vetoCount = 0
    private var lastFrameAt = 0L
    @Volatile private var lastColour: ColorClassifier.Result? = null
    private var memThousand = 0L
    private var memFive = 0L
    private var memOne = 0L
    private var memHundred = 0L
    private var memTen = 0L
    private var memTwenty = 0L
    private var oisSupported = false
    @Volatile private var camMeta: CamMeta? = null
    private val reasonCounts = HashMap<String, Int>()
    private var framesSeen = 0
    private val hideResult = Runnable {
        resultCard.visibility = View.GONE
        if (scanning) statusText.text = "Scanning…"
    }
    private var enhIdx = 0
    private var fbClass: ColorClassifier.C? = null
    private var fbCount = 0
    private var lastFallbackAt = 0L
    private var overCount = 0
    private var underCount = 0
    private var expIdx = 0
    private var exposureLowered = false
    private var tiltBusy = false
    private var previewBusy = false
    private var avgFrameMs = 300f
    private var runningTotal = 0
    private var lastHandledAt = 0L
    private var frameCounter = 0
    private val tiltAngles = intArrayOf(-25, 25, -45, 45)
    private var tiltIdx = 0

    private val rotSeq = intArrayOf(0, 180, 0, 90, 0, 270)
    private var rotIdx = 0
    @Volatile private var nullStreak = 0
    private var blindFrames = 0
    private var forcePreview = false
    private var previewNullCount = 0
    private var lastKickAt = 0L
    @Volatile private var noteSeenAt = 0L
    private var torchManual = false
    private var lowLightFrames = 0
    private lateinit var clearButton: Button
    private var lastVoteAt = 0L
    private var noTextFrames = 0
    private var startInfo = ""
    private var startLogged = false

    // Shortest exposure cap the phone allows (about 1/24 s at worst) so a note moved by hand is not smeared.
    private val fpsRange: Range<Int>? by lazy {
        try {
            val mgr = getSystemService(CAMERA_SERVICE) as CameraManager
            val id = mgr.cameraIdList.firstOrNull {
                mgr.getCameraCharacteristics(it).get(CameraCharacteristics.LENS_FACING) == CameraCharacteristics.LENS_FACING_BACK
            }
            val ranges = id?.let { mgr.getCameraCharacteristics(it).get(CameraCharacteristics.CONTROL_AE_AVAILABLE_TARGET_FPS_RANGES) }
            ranges?.filter { it.upper >= 30 && it.lower >= 24 }?.minByOrNull { it.upper - it.lower }
        } catch (_: Throwable) { null }
    }

    private val permissionLauncher =
        registerForActivityResult(ActivityResultContracts.RequestPermission()) { granted ->
            if (granted) startCamera() else statusText.text = "Camera permission is needed"
        }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        setContentView(R.layout.activity_main)
        previewView = findViewById(R.id.previewView)
        statusText = findViewById(R.id.statusText)
        resultCard = findViewById(R.id.resultCard)
        resultImage = findViewById(R.id.resultImage)
        resultText = findViewById(R.id.resultText)
        flashButton = findViewById(R.id.flashButton)

        settings = AppSettings(this)
        speaker = Speaker(this)
        // Beep only while a note is in front of the camera (seen within the last 1.8 s).
        beeper = Beeper(this) { scanning && !speaker.busy && SystemClock.elapsedRealtime() - noteSeenAt < 1800L }
        executor = Executors.newSingleThreadExecutor()
        updates = UpdateManager(this)
        if (PlayerPrefs(this).bool("autoUpdate")) updates.check(false)
        torchOn = settings.flashMode == 2
        clearButton = findViewById(R.id.clearButton)
        clearButton.setOnClickListener { clearTotal() }
        oisSupported = DeviceInfo.backOisSupported(this)

        flashButton.setOnClickListener { toggleTorch() }
        findViewById<Button>(R.id.settingsButton).setOnClickListener {
            startActivity(Intent(this, SettingsActivity::class.java))
        }

        previewView.setOnTouchListener { v, ev ->
            if (ev.action == MotionEvent.ACTION_UP) { focusAt(ev.x, ev.y); v.performClick() }
            true
        }
    }

    override fun onResume() {
        super.onResume()
        statusText.text = "Scanning…"
        startAttempts = 0
        torchOn = settings.flashMode == 2
        torchManual = false
        lowLightFrames = 0
        clearButton.visibility = if (settings.calculate) View.VISIBLE else View.GONE
        // The on-screen flashlight button is only for manual use: hidden while the setting is Automatic or Always on.
        flashButton.visibility = if (settings.flashMode == 0) View.VISIBLE else View.GONE
        updates.attach()
        updates.installPendingIfPermitted()
        speaker.syncEngine()
        if (ContextCompat.checkSelfPermission(this, Manifest.permission.CAMERA) == PackageManager.PERMISSION_GRANTED) {
            startCamera()
        } else {
            permissionLauncher.launch(Manifest.permission.CAMERA)
        }
    }

    override fun onPause() {
        super.onPause()
        scanning = false
        updates.detach()
        runningTotal = 0
        handler.removeCallbacksAndMessages(null)
        beeper.stop()
        speaker.stop()
        try { provider?.unbindAll() } catch (e: Throwable) { ErrorLog.error(this, "Camera unbind", e) }
        camera = null
        if (startLogged && framesSeen > 0) {
            ErrorLog.info(this, "Session", "frames=$framesSeen results=$reasonCounts last=${camMeta?.describe()}")
        }
        framesSeen = 0
        reasonCounts.clear()
    }

    override fun onDestroy() {
        super.onDestroy()
        if (!::updates.isInitialized) return
        updates.close()
        speaker.shutdown()
        try { recognizer.close() } catch (_: Throwable) { }
        executor.shutdown()
    }

    @androidx.annotation.OptIn(ExperimentalCamera2Interop::class)
    private fun <T> tune(builder: ExtendableBuilder<T>, withMeta: Boolean) {
        try {
            val ext = Camera2Interop.Extender(builder)
            if (oisSupported) {
                ext.setCaptureRequestOption(
                    CaptureRequest.LENS_OPTICAL_STABILIZATION_MODE,
                    CaptureRequest.LENS_OPTICAL_STABILIZATION_MODE_ON
                )
            }
            fpsRange?.let { ext.setCaptureRequestOption(CaptureRequest.CONTROL_AE_TARGET_FPS_RANGE, it) }
            if (withMeta) {
                ext.setSessionCaptureCallback(object : CameraCaptureSession.CaptureCallback() {
                    override fun onCaptureCompleted(session: CameraCaptureSession, request: CaptureRequest, result: TotalCaptureResult) {
                        camMeta = CamMeta(
                            result.get(CaptureResult.LENS_FOCUS_DISTANCE) ?: -1f,
                            result.get(CaptureResult.CONTROL_AF_STATE) ?: -1,
                            result.get(CaptureResult.SENSOR_SENSITIVITY) ?: -1,
                            result.get(CaptureResult.SENSOR_EXPOSURE_TIME) ?: -1L,
                            result.get(CaptureResult.LENS_APERTURE) ?: -1f,
                            result.get(CaptureResult.CONTROL_AE_STATE) ?: -1
                        )
                    }
                })
            }
        } catch (e: Throwable) {
            ErrorLog.error(this, "Camera tune", e)
        }
    }

    private fun startCamera() {
        val future = ProcessCameraProvider.getInstance(this)
        future.addListener({
            try {
                val p = future.get()
                provider = p
                val previewBuilder = Preview.Builder()
                val selector = ResolutionSelector.Builder()
                    .setAspectRatioStrategy(AspectRatioStrategy(AspectRatio.RATIO_4_3, AspectRatioStrategy.FALLBACK_RULE_AUTO))
                    .setResolutionStrategy(
                        ResolutionStrategy(DeviceProfile.analysisBound(), ResolutionStrategy.FALLBACK_RULE_CLOSEST_LOWER_THEN_HIGHER)
                    )
                    .build()
                val analysisBuilder = ImageAnalysis.Builder()
                    .setResolutionSelector(selector)
                    .setBackpressureStrategy(ImageAnalysis.STRATEGY_KEEP_ONLY_LATEST)
                tune(previewBuilder, false)
                tune(analysisBuilder, true)
                val preview = previewBuilder.build().also { it.setSurfaceProvider(previewView.surfaceProvider) }
                val analysis = analysisBuilder.build()
                analysis.setAnalyzer(executor) { proxy -> analyze(proxy) }
                p.unbindAll()
                camera = p.bindToLifecycle(this, CameraSelector.DEFAULT_BACK_CAMERA, preview, analysis)
                applyTorch()
                scanning = true
                startAttempts = 0
                votes.clear(); emptyFrames = 0; nullStreak = 0; lastAnnounced = null
                blindFrames = 0; forcePreview = false; previewNullCount = 0
                exposureLowered = false; overCount = 0; underCount = 0; expIdx = 0; fbCount = 0
                memThousand = 0L; memFive = 0L; memOne = 0L; memHundred = 0L; memTen = 0L; memTwenty = 0L
                beeper.start()
                val resolution = try { analysis.resolutionInfo?.resolution?.toString() } catch (e: Throwable) { null }
                startInfo = "started analysis=$resolution ois=$oisSupported fps=$fpsRange profile=${DeviceProfile.name()}"
                startLogged = false
            } catch (e: Throwable) {
                ErrorLog.error(this, "Camera start", e)
                if (startAttempts < 3) {
                    startAttempts++
                    handler.postDelayed({
                        if (!isFinishing && lifecycle.currentState.isAtLeast(Lifecycle.State.RESUMED)) startCamera()
                    }, 1000)
                } else {
                    statusText.text = "Camera error - see About > Error Log"
                }
            }
        }, ContextCompat.getMainExecutor(this))
    }

    private fun focusAt(x: Float, y: Float) {
        val cam = camera ?: return
        try {
            val point = previewView.meteringPointFactory.createPoint(x, y)
            cam.cameraControl.startFocusAndMetering(FocusMeteringAction.Builder(point, FocusMeteringAction.FLAG_AF).build())
        } catch (e: Throwable) {
            ErrorLog.error(this, "Focus", e)
        }
    }

    private fun kickFocus() {
        val cam = camera ?: return
        val now = SystemClock.elapsedRealtime()
        if (now - lastKickAt < 2500L) return
        lastKickAt = now
        runOnUiThread {
            try {
                if (previewView.width == 0 || previewView.height == 0) return@runOnUiThread
                val point = previewView.meteringPointFactory.createPoint(previewView.width / 2f, previewView.height / 2f)
                val action = FocusMeteringAction.Builder(point, FocusMeteringAction.FLAG_AF or FocusMeteringAction.FLAG_AE)
                    .setAutoCancelDuration(3, TimeUnit.SECONDS)
                    .build()
                cam.cameraControl.startFocusAndMetering(action)
            } catch (e: Throwable) {
                ErrorLog.error(this, "Focus kick", e)
            }
        }
    }

    private fun applyTorch() {
        val cam = camera ?: return
        if (!cam.cameraInfo.hasFlashUnit()) return
        try { cam.cameraControl.enableTorch(torchOn) } catch (e: Throwable) { ErrorLog.error(this, "Torch", e) }
    }

    private fun pick(en: String, ur: String) = if (settings.ttsLang == "ur" || settings.ttsLang == "pa") ur else en

    private fun clearTotal() {
        runningTotal = 0
        resultCard.visibility = View.GONE
        statusText.text = "Scanning…"
        ErrorLog.info(this, "Total", "cleared by user")
        speaker.say(Phrases.CLEARED_EN, Phrases.CLEARED_UR, null, null, Phrases.CLEARED_PA, blocking = false)
    }

    private fun toggleTorch() {
        val cam = camera
        if (cam == null || !cam.cameraInfo.hasFlashUnit()) {
            speaker.say(Phrases.NO_FLASH_EN, Phrases.NO_FLASH_UR, null, null, Phrases.NO_FLASH_PA, blocking = false)
            return
        }
        torchOn = !torchOn
        torchManual = true
        applyTorch()
        flashButton.contentDescription = Phrases.flashEn(torchOn)
        // Voice only: no text on screen and no pause of scanning (the old version locked the status text and
        // waited for the speech to finish).
        speaker.say(Phrases.flashEn(torchOn), Phrases.flashUr(torchOn), null, null, Phrases.flashPa(torchOn), blocking = false)
    }

    @androidx.annotation.OptIn(androidx.camera.core.ExperimentalGetImage::class)
    private fun analyze(proxy: ImageProxy) {
        val now = SystemClock.elapsedRealtime()
        val media = proxy.image
        if (media == null || !scanning || speaker.busy || now - lastFrameAt < (if (nullStreak >= 12) maxOf(250L, DeviceProfile.frameGapMs) else DeviceProfile.frameGapMs)) {
            proxy.close()
            return
        }
        lastFrameAt = now
        if ((DeviceProfile.previewOcr || forcePreview) && previewNullCount < 10 && frameCounter++ % 2 == 1) {
            val centre = try { ColorClassifier.analyze(media) } catch (e: Throwable) { ErrorLog.error(this, "Colour", e); null }
            proxy.close()
            runPreviewOcr(centre)
            return
        }
        try {
            val extra = rotSeq[rotIdx]
            val total = (proxy.imageInfo.rotationDegrees + extra) % 360
            val enhanced = nullStreak >= 3 && nullStreak % 3 == 0
            val bmp: Bitmap? = if (enhanced) enhancedBitmap(media, enhIdx++ % 2 == 1) else null
            val rawW = bmp?.width ?: media.width
            val rawH = bmp?.height ?: media.height
            val w = if (total % 180 == 0) rawW else rawH
            val h = if (total % 180 == 0) rawH else rawW
            val colour = try { ColorClassifier.analyze(media) } catch (e: Throwable) {
                ErrorLog.error(this, "Colour", e); null
            }
            val input = if (bmp != null) InputImage.fromBitmap(bmp, total) else InputImage.fromMediaImage(media, total)
            recognizer.process(input)
                .addOnSuccessListener { text ->
                    var noteColour = colour
                    if (bmp == null) {
                        try {
                            val box = DenominationParser.bounds(text)
                            if (box != null) {
                                val region = rawRegion(box, total, media.width, media.height)
                                if (region != null) ColorClassifier.analyze(media, region)?.let { noteColour = it }
                            }
                        } catch (e: Throwable) {
                            ErrorLog.error(this, "Colour region", e)
                        }
                    }
                    handleText(text, extra, w, h, noteColour, null, bmp != null)
                }
                .addOnFailureListener { e -> ErrorLog.error(this, "OCR", e) }
                .addOnCompleteListener {
                    proxy.close()
                    bmp?.recycle()
                }
        } catch (e: Throwable) {
            ErrorLog.error(this, "Analyze", e)
            proxy.close()
        }
    }

    private fun runPreviewOcr(centre: ColorClassifier.Result?) {
        if (previewBusy) return
        previewBusy = true
        handler.post {
            try {
                if (!scanning) {
                    previewBusy = false
                    return@post
                }
                val src: Bitmap? = previewView.bitmap
                if (src == null) {
                    previewNullCount++
                    previewBusy = false
                    return@post
                }
                previewNullCount = 0
                val extra = rotSeq[rotIdx]
                val scale = minOf(1f, 1600f / maxOf(src.width, src.height))
                val bmp = if (scale < 1f) {
                    Bitmap.createScaledBitmap(src, (src.width * scale).toInt().coerceAtLeast(8), (src.height * scale).toInt().coerceAtLeast(8), true)
                } else src
                if (bmp !== src) src.recycle()
                val w = if (extra % 180 == 0) bmp.width else bmp.height
                val h = if (extra % 180 == 0) bmp.height else bmp.width
                recognizer.process(InputImage.fromBitmap(bmp, extra))
                    .addOnSuccessListener { text ->
                        var noteColour = centre
                        try {
                            val box = DenominationParser.bounds(text)
                            if (box != null) {
                                val region = rawRegion(box, extra, bmp.width, bmp.height)
                                if (region != null) ColorClassifier.analyzeBitmap(bmp, region)?.let { noteColour = it }
                            }
                        } catch (e: Throwable) {
                            ErrorLog.error(this, "Colour region (preview)", e)
                        }
                        handleText(text, extra, w, h, noteColour, null, false)
                    }
                    .addOnFailureListener { e -> ErrorLog.error(this, "OCR preview", e) }
                    .addOnCompleteListener {
                        previewBusy = false
                        bmp.recycle()
                    }
            } catch (e: Throwable) {
                previewBusy = false
                ErrorLog.error(this, "Preview OCR", e)
            }
        }
    }

    private fun fallbackAmount(c: ColorClassifier.C, hue: Float): Int? = when (c) {
        ColorClassifier.C.BLUE -> 1000
        ColorClassifier.C.PURPLE -> 50
        ColorClassifier.C.RED -> 100
        ColorClassifier.C.ORANGE -> if (hue in 24f..50f) 5000 else null
        ColorClassifier.C.GREEN -> null
        ColorClassifier.C.OLIVE -> null
    }

    private fun nudgeExposure(direction: Int) {
        val cam = camera ?: return
        try {
            val st = cam.cameraInfo.exposureState
            if (!st.isExposureCompensationSupported) return
            val step = st.exposureCompensationStep.toFloat()
            if (step <= 0f) return
            val range = st.exposureCompensationRange
            val perEv = (1f / step).toInt().coerceAtLeast(1)
            val delta = maxOf(1, perEv / 2)
            val lowest = maxOf(range.lower, -3 * perEv)
            val newIdx = (expIdx + direction * delta).coerceIn(lowest, minOf(0, range.upper))
            if (newIdx == expIdx) return
            cam.cameraControl.setExposureCompensationIndex(newIdx)
            expIdx = newIdx
            exposureLowered = expIdx < 0
            if (startLogged) ErrorLog.info(this, "Exposure", "index=$newIdx")
        } catch (e: Throwable) {
            ErrorLog.error(this, "Exposure", e)
        }
    }

    private fun enhancedBitmap(img: Image, invert: Boolean): Bitmap? {
        if (img.planes.isEmpty()) return null
        val plane = img.planes[0]
        val buf = plane.buffer
        val w = img.width
        val h = img.height
        val x0 = (w * 0.1f).toInt()
        val x1 = (w * 0.9f).toInt()
        val y0 = (h * 0.1f).toInt()
        val y1 = (h * 0.9f).toInt()
        val cw = x1 - x0
        val ch = y1 - y0
        if (cw < 64 || ch < 64) return null
        val hist = IntArray(256)
        var counted = 0
        var yy = y0
        while (yy < y1) {
            var xx = x0
            while (xx < x1) {
                val idx = yy * plane.rowStride + xx * plane.pixelStride
                if (idx < buf.limit()) {
                    hist[buf.get(idx).toInt() and 0xFF]++
                    counted++
                }
                xx += 4
            }
            yy += 4
        }
        if (counted == 0) return null
        var lo = 0
        var acc = 0
        while (lo < 255 && acc + hist[lo] < counted * 0.02f) { acc += hist[lo]; lo++ }
        var hi = 255
        acc = 0
        while (hi > 0 && acc + hist[hi] < counted * 0.02f) { acc += hist[hi]; hi-- }
        val range = (hi - lo).coerceAtLeast(20)
        val pixels = IntArray(cw * ch)
        var k = 0
        for (y in y0 until y1) {
            val row = y * plane.rowStride
            for (x in x0 until x1) {
                val idx = row + x * plane.pixelStride
                var v = if (idx < buf.limit()) ((buf.get(idx).toInt() and 0xFF) - lo) * 255 / range else 0
                v = v.coerceIn(0, 255)
                if (invert) v = 255 - v
                pixels[k++] = (0xFF shl 24) or (v shl 16) or (v shl 8) or v
            }
        }
        return Bitmap.createBitmap(pixels, cw, ch, Bitmap.Config.ARGB_8888)
    }

    private fun toRaw(x: Float, y: Float, t: Int, w0: Int, h0: Int): Pair<Float, Float> = when (t) {
        90 -> y to (h0 - 1 - x)
        180 -> (w0 - 1 - x) to (h0 - 1 - y)
        270 -> (w0 - 1 - y) to x
        else -> x to y
    }

    private fun rawRegion(r: Rect, t: Int, w0: Int, h0: Int): IntArray? {
        val corners = arrayOf(
            r.left.toFloat() to r.top.toFloat(), r.right.toFloat() to r.top.toFloat(),
            r.left.toFloat() to r.bottom.toFloat(), r.right.toFloat() to r.bottom.toFloat()
        )
        var minX = Float.MAX_VALUE
        var minY = Float.MAX_VALUE
        var maxX = -Float.MAX_VALUE
        var maxY = -Float.MAX_VALUE
        for (c in corners) {
            val p = toRaw(c.first, c.second, t, w0, h0)
            if (p.first < minX) minX = p.first
            if (p.first > maxX) maxX = p.first
            if (p.second < minY) minY = p.second
            if (p.second > maxY) maxY = p.second
        }
        val padX = (maxX - minX) * 0.1f
        val padY = (maxY - minY) * 0.1f
        val left = (minX - padX).toInt().coerceIn(0, w0 - 1)
        val right = (maxX + padX).toInt().coerceIn(0, w0 - 1)
        val top = (minY - padY).toInt().coerceIn(0, h0 - 1)
        val bottom = (maxY + padY).toInt().coerceIn(0, h0 - 1)
        if (right - left < 40 || bottom - top < 40) return null
        return intArrayOf(left, top, right, bottom)
    }

    private fun tryTilt(colour: ColorClassifier.Result?) {
        if (tiltBusy || !scanning || speaker.busy) return
        val bmp: Bitmap = (try { previewView.bitmap } catch (e: Throwable) { null }) ?: return
        val angle = tiltAngles[tiltIdx]
        tiltIdx = (tiltIdx + 1) % tiltAngles.size
        tiltBusy = true
        try {
            val scale = 1000f / maxOf(bmp.width, bmp.height)
            val m = Matrix()
            if (scale < 1f) m.postScale(scale, scale)
            m.postRotate(angle.toFloat())
            val rotated = Bitmap.createBitmap(bmp, 0, 0, bmp.width, bmp.height, m, true)
            if (rotated !== bmp) bmp.recycle()
            recognizer.process(InputImage.fromBitmap(rotated, 0))
                .addOnSuccessListener { text -> handleText(text, 0, rotated.width, rotated.height, colour, angle) }
                .addOnFailureListener { e -> ErrorLog.error(this, "OCR tilt", e) }
                .addOnCompleteListener {
                    tiltBusy = false
                    rotated.recycle()
                }
        } catch (e: Throwable) {
            tiltBusy = false
            ErrorLog.error(this, "Tilt", e)
        }
    }

    private fun handleText(text: Text, extra: Int, w: Int, h: Int, colour: ColorClassifier.Result?, tilt: Int?, enhanced: Boolean = false) {
        if (!scanning) return
        if (tilt == null) lastColour = colour
        val now = SystemClock.elapsedRealtime()
        if (tilt == null) {
            val dt = now - lastHandledAt
            if (lastHandledAt != 0L && dt < 3000L) avgFrameMs = 0.8f * avgFrameMs + 0.2f * dt
            lastHandledAt = now
        }
        val rotLabel = (if (tilt != null) "tilt$tilt" else extra.toString()) + (if (enhanced) "+enh" else "")
        val side = minOf(w, h)
        val pieces = DenominationParser.pieces(text)
        val hints = DenominationParser.hints(pieces, minSize = (0.03f * side).toInt().coerceAtLeast(14))
        // Front of a note (serial number visible) has no English words, so the big numeral is the only clue and
        // it is often smaller than 10% of the frame when the note is held at a normal distance: accept 5%.
        val numeralFrac = if (hints.serial) 0.05f else 0.10f
        val result = DenominationParser.analyze(pieces, minNumeral = (numeralFrac * side).toInt().coerceAtLeast(18))
        if (tilt == null) {
            val wasBlind = blindFrames
            if (pieces.isEmpty()) blindFrames++ else blindFrames = 0
            if (blindFrames >= 30 && !forcePreview && !DeviceProfile.previewOcr) {
                forcePreview = true
            }
            if (pieces.isEmpty()) noTextFrames++ else noTextFrames = 0
            if (hints.context || result.amount != null || result.fuzzy.isNotEmpty()) {
                noteSeenAt = now
                beeper.poke()
            }
            if (settings.flashMode == 1 && !torchOn && !torchManual) {
                val lux = camMeta?.lux()
                if (lux != null && lux < 60) lowLightFrames++ else lowLightFrames = 0
                if (lowLightFrames >= 8) {
                    lowLightFrames = 0
                    torchOn = true
                    runOnUiThread { applyTorch() }
                    ErrorLog.info(this, "Torch", "on (automatic, low light lux~$lux)")
                }
            }
            // A note has just come into view (or the lens is hunting / the torch glares): re-focus and re-meter
            // exposure on the centre of the picture, at most every 2.5 seconds.
            if (pieces.isNotEmpty()) {
                val unfocused = camMeta?.let { it.afState >= 0 && !it.focused() } ?: false
                val glare = colour != null && (colour.brightness > 215f || colour.brightness < 60f)
                if (wasBlind >= 6 || unfocused || glare) kickFocus()
            }
        }
        val dom = if (colour != null && colour.dominant != null && ColorClassifier.reliable(colour.dominant, colour.meanHue)) colour.dominant else null
        val why = if (tilt == null) Diagnosis.why(camMeta, colour, pieces.isEmpty(), hints.context, result.amount != null) else ""
        if (tilt == null && !enhanced) {
            val cat = Diagnosis.category(why)
            reasonCounts[cat] = (reasonCounts[cat] ?: 0) + 1
            framesSeen++
        }
        var amount = result.amount
        var fuzzyUsed = false
        val colourFrac = if (dom != null && colour != null) colour.fractionOf(dom) else 0f
        val fresh = ArrayList<Vote>()
        var note = ""

        if (amount != null && !result.confirmed && dom != null && colourFrac >= 0.5f) {
            val fixed = ColorClassifier.resolve(amount, dom)
            if (fixed != null && fixed != amount) {
                note += "colour-corrected($amount->$fixed) "
                amount = fixed
            }
        }

        // Big numeral read badly (e.g. "1900", "A000", "000"): accept it only when the note colour clearly points
        // to exactly one of the possible denominations.
        if (amount == null && result.fuzzy.isNotEmpty() && hints.context && colour != null) {
            val ranked = result.fuzzy.map { it to ColorClassifier.support(it, colour) }.sortedByDescending { it.second }
            val best = ranked[0]
            val next = if (ranked.size > 1) ranked[1].second else 0f
            if (best.second >= 0.40f && best.second - next >= 0.10f) {
                amount = best.first
                fuzzyUsed = true
                note += "fuzzy "
            }
        }

        if (amount != null) {
            var weight = if (result.confirmed) 3 else 1
            if (dom != null && colour != null) {
                if (ColorClassifier.compatibleMix(amount, colour, dom)) {
                    weight += 1
                    vetoAmount = null; vetoCount = 0
                    note += "colour-agrees "
                } else {

                    if (vetoAmount == amount) vetoCount++ else { vetoAmount = amount; vetoCount = 1 }
                    weight = if (result.confirmed) 3 else if (vetoCount >= 3) 1 else 0
                    note += "colour-conflict(x$vetoCount) "
                }
            } else {
                vetoAmount = null; vetoCount = 0
            }
            if (weight > 0) fresh.add(Vote(amount, weight, 'N', now))
        }

        var colourAmount: Int? = null
        if (colour != null && dom != null && hints.context) {
            val ca = ColorClassifier.amountFor(dom, hints, colourFrac)
            if (ca != null) {
                colourAmount = ca.first
                fresh.add(Vote(ca.first, ca.second, 'C', now))
            }
        }

        // Front of a note: the serial number is read but the big numeral often is not (bright light, glare).
        // The note colour alone then points to one denomination.
        if (colourAmount == null && hints.serial && colour != null && dom != null &&
            colourFrac >= 0.6f && ColorClassifier.reliable(dom, colour.meanHue)
        ) {
            val fa = when (dom) {
                ColorClassifier.C.BLUE -> 1000
                ColorClassifier.C.GREEN -> 500
                ColorClassifier.C.PURPLE -> 50
                ColorClassifier.C.RED -> 100
                ColorClassifier.C.OLIVE -> 10
                else -> null
            }
            if (fa != null && (result.amount == null || result.amount == fa)) {
                colourAmount = fa
                fresh.add(Vote(fa, 1, 'C', now))
                note += "front-colour "
            }
        }

        if (hints.thousand) memThousand = now
        if (hints.five) memFive = now
        if (hints.one) memOne = now
        if (hints.hundred) memHundred = now
        if (hints.ten) memTen = now
        if (hints.twenty) memTwenty = now
        if (hints.thousand || hints.five || hints.one || hints.hundred || hints.ten || hints.twenty) {
            val win = 3500L
            val t = now - memThousand < win
            val f = now - memFive < win
            val o = now - memOne < win
            val hu = now - memHundred < win
            val tn = now - memTen < win
            val tw = now - memTwenty < win
            val wordAmount: Int? = when {
                t && f && !o -> 5000
                t && o && !f -> 1000
                hu && f && !o -> 500
                hu && o && !f -> 100
                tn && !t && !hu -> 10
                tw && !t && !hu -> 20
                else -> null
            }
            if (wordAmount != null) {
                val wgt = if (dom != null && !ColorClassifier.compatible(wordAmount, dom)) 1 else 2
                fresh.add(Vote(wordAmount, wgt, 'W', now))
                note += "words "
            }
        }

        if (tilt == null && colour != null) {
            // Torch glare / sunlight wash the note out (colours and the big numeral disappear): step the exposure
            // down in small steps (up to about -3 EV) as soon as the picture is too bright, and back up when dark.
            val tooBright = colour.brightness > (if (torchOn) 170f else 195f)
            if (tooBright) overCount++ else overCount = 0
            if (overCount >= 3) {
                overCount = 0; underCount = 0
                nudgeExposure(-1)
            } else if (exposureLowered && colour.brightness < 100f) {
                underCount++
                if (underCount >= 4) { underCount = 0; nudgeExposure(+1) }
            } else underCount = 0
        }

        if (tilt == null) {
            if (colour != null && dom != null && colourFrac >= 0.8f && colour.coloured >= 0.35f &&
                result.amount == null && pieces.isNotEmpty() && votes.isEmpty()
            ) {
                if (dom == fbClass) fbCount++ else { fbClass = dom; fbCount = 1 }
                if (fbCount >= 8) {
                    val fa = fallbackAmount(dom, colour.meanHue)
                    if (fa != null && now - lastFallbackAt > 4000) {
                        lastFallbackAt = now
                        fbCount = 0
                        note += "colour-fallback "
                        fresh.add(Vote(fa, 3, 'F', now))
                    }
                }
            } else {
                fbClass = null
                fbCount = 0
            }
        }

        if (ErrorLog.enabled(this) && pieces.isNotEmpty()) {
            val key = "${result.amount}|$amount|$dom|$colourAmount|$note|${Diagnosis.category(why)}"
            if (key != lastLogKey) {
                lastLogKey = key
                if (!startLogged) {
                    startLogged = true
                    ErrorLog.info(this, "Camera", startInfo)
                }
                ErrorLog.info(
                    this, "Scan",
                    "read=${result.amount} used=$amount confirmed=${result.confirmed} rot=$rotLabel colour=${dom ?: "unclear"} " +
                        "mix=[${colour?.describe() ?: "n/a"}] context=${hints.context} colourAmount=$colourAmount " +
                        "note=${note.trim()} cam=[${camMeta?.describe() ?: "n/a"}] why=$why  text=" +
                        pieces.take(14).joinToString { "${it.text}(${it.size};r=${"%.1f".format(it.ratio)})" }
                )
            }
        }

        if (tilt == null) {
            if (result.amount != null) nullStreak = 0 else {
                nullStreak++
                if (nullStreak % 2 == 0) rotIdx = (rotIdx + 1) % rotSeq.size
                if (nullStreak >= 2 && nullStreak % 3 == 2) tryTilt(colour)
            }
        }

        if (fresh.isEmpty()) {
            if (tilt == null) {
                emptyFrames++
                // Note removed: nothing readable for 6 frames. Note still in view but sparse reads (dark room,
                // blur): keep the old votes for 3.5 s instead of throwing them away after 6 frames.
                if (noTextFrames >= 6 || (emptyFrames >= 6 && now - lastVoteAt > 3500L)) {
                    lastAnnounced = null
                    votes.clear()
                    memThousand = 0L; memFive = 0L; memOne = 0L; memHundred = 0L; memTen = 0L; memTwenty = 0L
                }
            }
            return
        }
        emptyFrames = 0
        lastVoteAt = now
        votes.addAll(fresh)
        while (votes.size > 30) votes.removeFirst()
        decide()
    }

    private fun decide() {
        val nowMs = SystemClock.elapsedRealtime()
        val window = if (lastAnnounced != null) 4000L else maxOf(1500L, (avgFrameMs * 5).toLong()).coerceAtMost(2500L)
        votes.removeAll { nowMs - it.at > window }
        if (votes.isEmpty()) return
        val sums = HashMap<Int, Int>()
        for (v in votes) sums[v.amount] = (sums[v.amount] ?: 0) + v.weight
        val ranked = sums.entries.sortedByDescending { it.value }
        val top = ranked[0]
        val second = if (ranked.size > 1) ranked[1].value else 0

        // The same note that was just announced needs less evidence than a new one.
        // A plain number read with no words, no colour agreement and no second kind of evidence (e.g. "100" that
        // is really the first three zeros of 1000) needs one more vote before it is spoken.
        val corroborated = votes.any { it.amount == top.key && (it.source != 'N' || it.weight >= 2) }
        val need = (if (top.key == lastAnnounced) 2 else 3) + (if (corroborated) 0 else 1)
        if (top.value < need || top.value <= second) return

        val best = top.key
        val now = SystemClock.elapsedRealtime()

        if (best == lastAnnounced && now - lastFinishedAt < 2000) return
        val fromNumber = votes.any { it.amount == best && (it.source == 'N' || it.source == 'W') }
        val fromColour = votes.any { it.amount == best && it.source == 'C' }
        val fromFallback = votes.any { it.amount == best && it.source == 'F' }
        val source = when {
            fromNumber && fromColour -> "number+colour"
            fromFallback && !fromNumber -> "colour-fallback"
            fromColour -> "colour"
            else -> "number"
        }
        votes.clear()
        memThousand = 0L; memFive = 0L; memOne = 0L; memHundred = 0L; memTen = 0L; memTwenty = 0L
        val isNewNote = best != lastAnnounced
        announce(best, source, isNewNote)
        lastAnnounced = best
    }

    private fun announce(amount: Int, source: String, isNewNote: Boolean) {
        handler.removeCallbacks(hideResult)
        if (settings.calculate && isNewNote) runningTotal += amount
        val text = Phrases.amount(amount, if (settings.ttsDefault) settings.ttsLang else settings.voiceLang)
        statusText.text = text
        resultText.text = "Rs $amount"
        resultCard.contentDescription = text
        try {
            val bmp: Bitmap? = previewView.bitmap
            if (bmp != null) {
                val small = Bitmap.createScaledBitmap(bmp, (bmp.width / 4).coerceAtLeast(1), (bmp.height / 4).coerceAtLeast(1), true)
                resultImage.setImageBitmap(small)
                if (small !== bmp) bmp.recycle()
            }
        } catch (e: Throwable) {
            ErrorLog.error(this, "Snapshot", e)
        }
        resultCard.visibility = View.VISIBLE
        ErrorLog.info(
            this, "Announce",
            "amount=$amount source=$source tts=${settings.ttsDefault} voice=${settings.voice}/${settings.voiceLang} speed=${if (settings.ttsDefault) settings.ttsSpeed else settings.voiceSpeed} lang=${settings.ttsLang} cam=[${camMeta?.describe() ?: "n/a"}]"
        )
        lastFinishedAt = SystemClock.elapsedRealtime()
        val finish = {
            lastFinishedAt = SystemClock.elapsedRealtime()
            handler.removeCallbacks(hideResult)
            handler.postDelayed(hideResult, 3000)
        }
        speaker.speakAmount(amount, settings.ttsDefault, settings.voice) {
            if (settings.calculate && scanning) {
                val total = runningTotal
                val totalLang = if (settings.ttsDefault) settings.ttsLang else settings.voiceLang
                statusText.text = Phrases.total(total, totalLang)
                resultText.text = "Rs $total"
                ErrorLog.info(this, "Total", "total=$total")
                speaker.say(Phrases.totalEn(total), Phrases.totalUr(total), { finish() }, totalLang, Phrases.totalPa(total))
            } else {
                finish()
            }
        }
    }
}
