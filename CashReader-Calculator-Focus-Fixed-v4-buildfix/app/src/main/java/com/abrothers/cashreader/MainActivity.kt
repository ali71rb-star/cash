package com.abrothers.cashreader

import android.Manifest
import android.content.Intent
import android.content.pm.PackageManager
import android.graphics.Bitmap
import android.graphics.Matrix
import android.graphics.Rect
import android.hardware.camera2.CameraCaptureSession
import android.hardware.camera2.CaptureRequest
import android.hardware.camera2.CaptureResult
import android.hardware.camera2.TotalCaptureResult
import android.media.Image
import android.os.Build
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.os.SystemClock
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

class MainActivity : ComponentActivity() {
    private lateinit var previewView: PreviewView
    private lateinit var statusText: TextView
    private lateinit var resultCard: LinearLayout
    private lateinit var resultImage: ImageView
    private lateinit var resultText: TextView
    private lateinit var flashButton: Button
    private lateinit var clearCalculatorButton: Button

    private lateinit var settings: AppSettings
    private lateinit var speaker: Speaker
    private lateinit var beeper: Beeper
    private lateinit var executor: ExecutorService
    private lateinit var updates: UpdateManager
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
    private var currentScannedAmount: Int? = null
    // One calculator entry is allowed for each continuous note-presence session.
    // Repeated frame detections of the same visible note never increase the total.
    private var calculatorNoteActive = false
    private var activeCalculatorAmount: Int? = null
    private var calculatorCommitScheduled = false
    private var activeCalculatorFingerprint: FloatArray? = null
    private var visualChangeFingerprint: FloatArray? = null
    private var visualChangeFrames = 0
    private var latestFrameFingerprint: FloatArray? = null
    private var lastCalculatorSeenAt = 0L
    private var lastCalculatorDiagnosticState = ""
    private val calculatorRepeat = object : Runnable {
        override fun run() {
            if (!scanning || !settings.calculateAllNotesWithTts || !calculatorNoteActive) return
            val amount = activeCalculatorAmount ?: return
            val now = SystemClock.elapsedRealtime()
            if (now - lastCalculatorSeenAt > 2200L) return
            if (speaker.busy) {
                handler.postDelayed(this, 750L)
                return
            }
            speakCalculatorUpdate(amount)
        }
    }
    private val calculatorCommit = object : Runnable {
        override fun run() {
            val amount = currentScannedAmount
            if (!scanning || !settings.calculateAllNotesWithTts || !calculatorNoteActive || amount == null) {
                calculatorCommitScheduled = false
                return
            }
            // Tolerate brief recognition gaps while the camera is still seeing the
            // same note; abandon only after it has genuinely disappeared.
            if (emptyFrames > 0) {
                if (SystemClock.elapsedRealtime() - lastCalculatorSeenAt <= 2200L) {
                    handler.postDelayed(this, 200L)
                    return
                }
                calculatorCommitScheduled = false
                currentScannedAmount = null
                return
            }
            // A newly presented note is kept pending while the previous TTS message
            // is playing. It is committed once speech finishes, without interrupting it.
            if (speaker.busy) {
                handler.postDelayed(this, 250L)
                return
            }
            calculatorCommitScheduled = false
            completeCurrentNote(amount)
        }
    }
    private var cumulativeScannedTotal = 0
    private var cumulativeNoteCount = 0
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
    private var exposureLowered = false
    private var tiltBusy = false
    private var previewBusy = false
    private var avgFrameMs = 300f
    private var lastHandledAt = 0L
    private var frameCounter = 0
    private val tiltAngles = intArrayOf(-25, 25, -45, 45)
    private var tiltIdx = 0

    private val rotSeq = intArrayOf(0, 180, 0, 90, 0, 270)
    private var rotIdx = 0
    @Volatile private var nullStreak = 0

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
        clearCalculatorButton = findViewById(R.id.clearCalculatorButton)

        settings = AppSettings(this)
        speaker = Speaker(this)
        updates = UpdateManager(this)
        if (settings.autoUpdate) updates.check(false)
        beeper = Beeper(this) { scanning && !speaker.busy }
        executor = Executors.newSingleThreadExecutor()
        torchOn = settings.autoFlash
        oisSupported = DeviceInfo.backOisSupported(this)

        flashButton.setOnClickListener { toggleTorch() }
        clearCalculatorButton.setOnClickListener { clearCalculatorResults() }
        updateCalculatorButtonVisibility()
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
        updates.installPendingIfPermitted()
        statusText.text = "Scanning…"
        startAttempts = 0
        speaker.syncEngine()
        updateCalculatorButtonVisibility()
        if (ContextCompat.checkSelfPermission(this, Manifest.permission.CAMERA) == PackageManager.PERMISSION_GRANTED) {
            startCamera()
        } else {
            permissionLauncher.launch(Manifest.permission.CAMERA)
        }
    }

    override fun onPause() {
        super.onPause()
        scanning = false
        handler.removeCallbacksAndMessages(null)
        handler.removeCallbacks(calculatorCommit)
        handler.removeCallbacks(calculatorRepeat)
        calculatorCommitScheduled = false
        calculatorNoteActive = false
        activeCalculatorAmount = null
        activeCalculatorFingerprint = null
        visualChangeFingerprint = null
        visualChangeFrames = 0
        beeper.stop()
        speaker.stop()
        try { provider?.unbindAll() } catch (e: Throwable) { ErrorLog.error(this, "Camera unbind", e) }
        camera = null
        if (framesSeen > 0) {
            ErrorLog.info(this, "Session", "frames=$framesSeen results=$reasonCounts last=${camMeta?.describe()}")
        }
        framesSeen = 0
        reasonCounts.clear()
        ErrorLog.info(this, "Camera", "stopped")
    }

    override fun onDestroy() {
        super.onDestroy()
        updates.close()
        speaker.shutdown()
        try { recognizer.close() } catch (_: Throwable) { }
        executor.shutdown()
    }

    @androidx.annotation.OptIn(ExperimentalCamera2Interop::class)
    private fun <T> tune(builder: ExtendableBuilder<T>, withMeta: Boolean) {
        try {
            val ext = Camera2Interop.Extender(builder)
            ext.setCaptureRequestOption(CaptureRequest.CONTROL_AF_MODE, CaptureRequest.CONTROL_AF_MODE_CONTINUOUS_PICTURE)
            if (oisSupported) {
                ext.setCaptureRequestOption(
                    CaptureRequest.LENS_OPTICAL_STABILIZATION_MODE,
                    CaptureRequest.LENS_OPTICAL_STABILIZATION_MODE_ON
                )
            }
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
                previewView.post {
                    try {
                        if (previewView.width > 0 && previewView.height > 0) {
                            val center = previewView.meteringPointFactory.createPoint(
                                previewView.width * 0.5f, previewView.height * 0.5f
                            )
                            camera?.cameraControl?.startFocusAndMetering(
                                FocusMeteringAction.Builder(center, FocusMeteringAction.FLAG_AF or FocusMeteringAction.FLAG_AE)
                                    .setAutoCancelDuration(3, java.util.concurrent.TimeUnit.SECONDS)
                                    .build()
                            )
                        }
                    } catch (e: Throwable) { ErrorLog.error(this, "Initial focus", e) }
                }
                applyTorch()
                scanning = true
                startAttempts = 0
                votes.clear(); emptyFrames = 0; nullStreak = 0; lastAnnounced = null
                calculatorNoteActive = false; activeCalculatorAmount = null; currentScannedAmount = null
                activeCalculatorFingerprint = null; visualChangeFingerprint = null; visualChangeFrames = 0
                lastCalculatorSeenAt = 0L
                calculatorCommitScheduled = false; handler.removeCallbacks(calculatorCommit); handler.removeCallbacks(calculatorRepeat)
                exposureLowered = false; overCount = 0; fbCount = 0
                memThousand = 0L; memFive = 0L; memOne = 0L; memHundred = 0L; memTen = 0L; memTwenty = 0L
                beeper.start()
                val resolution = try { analysis.resolutionInfo?.resolution?.toString() } catch (e: Throwable) { null }
                ErrorLog.info(this, "Camera", "started analysis=$resolution ois=$oisSupported profile=${DeviceProfile.name()}")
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
            // On most devices a deliberate refocus starts a fresh scan session.
            // Vivo/Android 11 can emit unstable frame fingerprints while the same
            // note remains still, so keep its current session and let the stricter
            // visual-change guard confirm a genuinely replaced note.
            if (settings.calculateAllNotesWithTts && !DeviceProfile.isVivoAndroid11) {
                rearmCalculatorForRefocus()
            } else if (settings.calculateAllNotesWithTts) {
                calculatorLog("refocus-request", "refocus requested at x=${x.toInt()} y=${y.toInt()}; current note remains guarded until a stable visual change")
            }
            ErrorLog.info(this, "Focus", "tap x=${x.toInt()} y=${y.toInt()} device=${DeviceProfile.name()} af=${camMeta?.afName() ?: "unavailable"} focused=${camMeta?.focused() ?: false}")
            val point = previewView.meteringPointFactory.createPoint(x, y)
            cam.cameraControl.startFocusAndMetering(
                FocusMeteringAction.Builder(
                    point,
                    FocusMeteringAction.FLAG_AF or FocusMeteringAction.FLAG_AE
                ).setAutoCancelDuration(2, java.util.concurrent.TimeUnit.SECONDS).build()
            )
        } catch (e: Throwable) {
            ErrorLog.error(this, "Focus", e)
        }
    }

    private fun rearmCalculatorForRefocus() {
        calculatorLog("refocus-rearm", "manual refocus re-armed the next note; previous amount=$activeCalculatorAmount")
        calculatorNoteActive = false
        activeCalculatorAmount = null
        activeCalculatorFingerprint = null
        visualChangeFingerprint = null
        visualChangeFrames = 0
        currentScannedAmount = null
        lastCalculatorSeenAt = 0L
        calculatorCommitScheduled = false
        handler.removeCallbacks(calculatorCommit)
        handler.removeCallbacks(calculatorRepeat)
        votes.clear()
        emptyFrames = 0
        lastAnnounced = null
        // Keep the accumulated total; only the next note is re-armed.
    }

    private fun applyTorch() {
        val cam = camera ?: return
        if (!cam.cameraInfo.hasFlashUnit()) return
        try { cam.cameraControl.enableTorch(torchOn) } catch (e: Throwable) { ErrorLog.error(this, "Torch", e) }
    }

    private fun selectedSpeechLanguage(): String = if (settings.ttsDefault) settings.ttsLang else settings.voiceLang
    private fun pick(en: String, ur: String) = if (selectedSpeechLanguage() == "ur") ur else en

    private fun toggleTorch() {
        val cam = camera
        if (cam == null || !cam.cameraInfo.hasFlashUnit()) {
            statusText.text = pick(Phrases.NO_FLASH_EN, Phrases.NO_FLASH_UR)
            speaker.stop()
            speaker.say(Phrases.NO_FLASH_EN, Phrases.NO_FLASH_UR, selectedSpeechLanguage())
            return
        }
        torchOn = !torchOn
        applyTorch()
        statusText.text = pick(Phrases.flashEn(torchOn), Phrases.flashUr(torchOn))
        flashButton.contentDescription = Phrases.flashEn(torchOn)
        ErrorLog.info(this, "Torch", if (torchOn) "on" else "off")

        speaker.stop()
        speaker.say(Phrases.flashEn(torchOn), Phrases.flashUr(torchOn), selectedSpeechLanguage()) {
            if (scanning) statusText.text = "Scanning…"
        }
    }

    @androidx.annotation.OptIn(androidx.camera.core.ExperimentalGetImage::class)
    private fun analyze(proxy: ImageProxy) {
        val now = SystemClock.elapsedRealtime()
        val media = proxy.image
        if (media == null || !scanning || now - lastFrameAt < (if (nullStreak >= 12) 250 else 120)) {
            proxy.close()
            return
        }
        lastFrameAt = now
        if (DeviceProfile.previewOcr && frameCounter++ % 2 == 1) {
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
            val fingerprint = if (bmp != null) visualFingerprint(bmp) else visualFingerprint(media)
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
                    handleText(text, extra, w, h, noteColour, null, bmp != null, fingerprint)
                }
                .addOnFailureListener { e -> if (settings.calculateAllNotesWithTts) calculatorError("OCR", e) else ErrorLog.error(this, "OCR", e) }
                .addOnCompleteListener {
                    proxy.close()
                    bmp?.recycle()
                }
        } catch (e: Throwable) {
            if (settings.calculateAllNotesWithTts) calculatorError("Analyze", e) else ErrorLog.error(this, "Analyze", e)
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
                    previewBusy = false
                    return@post
                }
                val extra = rotSeq[rotIdx]
                val scale = minOf(1f, 1600f / maxOf(src.width, src.height))
                val bmp = if (scale < 1f) {
                    Bitmap.createScaledBitmap(src, (src.width * scale).toInt().coerceAtLeast(8), (src.height * scale).toInt().coerceAtLeast(8), true)
                } else src
                if (bmp !== src) src.recycle()
                val w = if (extra % 180 == 0) bmp.width else bmp.height
                val h = if (extra % 180 == 0) bmp.height else bmp.width
                val fingerprint = visualFingerprint(bmp)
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
                        handleText(text, extra, w, h, noteColour, null, false, fingerprint)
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
    }

    private fun adjustExposure(lower: Boolean) {
        val cam = camera ?: return
        try {
            val st = cam.cameraInfo.exposureState
            if (!st.isExposureCompensationSupported) return
            val step = st.exposureCompensationStep.toFloat()
            if (step <= 0f) return
            val range = st.exposureCompensationRange
            val idx = if (lower) (-1f / step).toInt().coerceIn(range.lower, range.upper) else 0
            cam.cameraControl.setExposureCompensationIndex(idx)
            exposureLowered = lower
            overCount = 0
            ErrorLog.info(this, "Exposure", "index=$idx")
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

    private fun handleText(text: Text, extra: Int, w: Int, h: Int, colour: ColorClassifier.Result?, tilt: Int?, enhanced: Boolean = false, fingerprint: FloatArray? = null) {
        if (!scanning) return
        if (tilt == null) {
            lastColour = colour
            if (fingerprint != null) latestFrameFingerprint = fingerprint
        }
        val now = SystemClock.elapsedRealtime()
        if (tilt == null) {
            val dt = now - lastHandledAt
            if (lastHandledAt != 0L && dt < 3000L) avgFrameMs = 0.8f * avgFrameMs + 0.2f * dt
            lastHandledAt = now
        }
        val rotLabel = (if (tilt != null) "tilt$tilt" else extra.toString()) + (if (enhanced) "+enh" else "")
        val side = minOf(w, h)
        val pieces = DenominationParser.pieces(text)
        val result = DenominationParser.analyze(pieces, minNumeral = (0.10f * side).toInt())
        val hints = DenominationParser.hints(pieces, minSize = (0.03f * side).toInt().coerceAtLeast(14))
        val dom = if (colour != null && colour.dominant != null && ColorClassifier.reliable(colour.dominant, colour.meanHue)) colour.dominant else null
        val why = if (tilt == null) Diagnosis.why(camMeta, colour, pieces.isEmpty(), hints.context, result.amount != null) else ""
        if (tilt == null && !enhanced) {
            val cat = Diagnosis.category(why)
            reasonCounts[cat] = (reasonCounts[cat] ?: 0) + 1
            framesSeen++
        }
        var amount = result.amount
        val colourFrac = if (dom != null && colour != null) colour.fractionOf(dom) else 0f
        val fresh = ArrayList<Vote>()
        var note = ""

        if (amount != null && !result.confirmed && dom != null && colourFrac >= 0.6f) {
            val fixed = ColorClassifier.resolve(amount, dom)
            if (fixed != null && fixed != amount) {
                note += "colour-corrected($amount->$fixed) "
                amount = fixed
            }
        }

        if (amount != null) {
            var weight = if (result.confirmed) 3 else 1
            if (dom != null) {
                if (ColorClassifier.compatible(amount, dom)) {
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
            if (colour.brightness > 205f) overCount++ else overCount = 0
            if (overCount >= 5 && !exposureLowered) adjustExposure(true)
            else if (exposureLowered && colour.brightness < 110f) adjustExposure(false)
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

        if (ErrorLog.enabled(this)) {
            val key = "${result.amount}|$amount|$dom|$colourAmount|$note|${Diagnosis.category(why)}"
            if (key != lastLogKey) {
                lastLogKey = key
                ErrorLog.info(
                    this, "Scan",
                    "read=${result.amount} used=$amount confirmed=${result.confirmed} rot=$rotLabel colour=${dom ?: "unclear"} " +
                        "mix=[${colour?.describe() ?: "n/a"}] context=${hints.context} colourAmount=$colourAmount " +
                        "note=${note.trim()} device=${DeviceProfile.name()} sdk=${Build.VERSION.SDK_INT} " +
                        "focusState=${camMeta?.afName() ?: "unavailable"} focused=${camMeta?.focused() ?: false} " +
                        "cam=[${camMeta?.describe() ?: "n/a"}] why=$why  text=" +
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
                if (emptyFrames >= 12) {
                    if (settings.calculateAllNotesWithTts && calculatorNoteActive) {
                        calculatorLog("note-left-view", "note disappeared for $emptyFrames frames; previous amount=$activeCalculatorAmount")
                    }
                    // The note has left the camera's recognition area. A later
                    // reappearance (even of the same denomination) is a new note.
                    if (settings.calculateAllNotesWithTts) {
                        calculatorNoteActive = false
                        activeCalculatorAmount = null
                        activeCalculatorFingerprint = null
                        visualChangeFingerprint = null
                        visualChangeFrames = 0
                        currentScannedAmount = null
                        lastCalculatorSeenAt = 0L
                        calculatorCommitScheduled = false
                        handler.removeCallbacks(calculatorCommit)
                        handler.removeCallbacks(calculatorRepeat)
                    }
                    lastAnnounced = null
                    votes.clear()
                    memThousand = 0L; memFive = 0L; memOne = 0L; memHundred = 0L; memTen = 0L; memTwenty = 0L
                }
            }
            return
        }
        emptyFrames = 0
        votes.addAll(fresh)
        while (votes.size > 30) votes.removeFirst()
        try {
            decide()
        } catch (e: Throwable) {
            if (settings.calculateAllNotesWithTts) calculatorError("Decision", e) else ErrorLog.error(this, "Scan decision", e)
        }
    }

    private fun decide() {
        val nowMs = SystemClock.elapsedRealtime()
        val window = maxOf(1500L, (avgFrameMs * 5).toLong()).coerceAtMost(2500L)
        votes.removeAll { nowMs - it.at > window }
        if (votes.isEmpty()) return
        val sums = HashMap<Int, Int>()
        for (v in votes) sums[v.amount] = (sums[v.amount] ?: 0) + v.weight
        val ranked = sums.entries.sortedByDescending { it.value }
        val top = ranked[0]
        val second = if (ranked.size > 1) ranked[1].value else 0

        if (top.value < 3 || top.value <= second) return

        val best = top.key
        val now = SystemClock.elapsedRealtime()

        if (settings.calculateAllNotesWithTts && calculatorNoteActive) {
            if (activeCalculatorAmount == best) {
                lastCalculatorSeenAt = now
                val activeFp = activeCalculatorFingerprint
                val currentFp = latestFrameFingerprint
                val changeThreshold = if (DeviceProfile.isVivoAndroid11) 0.52f else 0.38f
                val stableThreshold = if (DeviceProfile.isVivoAndroid11) 0.08f else 0.10f
                val requiredStableFrames = if (DeviceProfile.isVivoAndroid11) 9 else 6
                val difference = if (activeFp != null && currentFp != null) visualDifference(activeFp, currentFp) else 0f
                if (activeFp != null && currentFp != null && difference >= changeThreshold) {
                    if (visualChangeFingerprint != null && visualDifference(visualChangeFingerprint!!, currentFp) < stableThreshold) {
                        visualChangeFrames++
                    } else {
                        visualChangeFingerprint = currentFp.copyOf()
                        visualChangeFrames = 1
                        calculatorLog("same-denomination-change-candidate", "amount=$best fingerprintDelta=${"%.3f".format(difference)} threshold=$changeThreshold; waiting for $requiredStableFrames stable frames")
                    }
                    if (visualChangeFrames >= requiredStableFrames) {
                        // A different physical note has replaced the previous one, even
                        // when its denomination is identical and no blank frame was seen.
                        calculatorLog("same-denomination-note-replaced", "amount=$best stableFrames=$visualChangeFrames fingerprintDelta=${"%.3f".format(difference)}")
                        calculatorNoteActive = false
                        activeCalculatorAmount = null
                        activeCalculatorFingerprint = null
                        currentScannedAmount = null
                        calculatorCommitScheduled = false
                        handler.removeCallbacks(calculatorCommit)
                        handler.removeCallbacks(calculatorRepeat)
                        visualChangeFingerprint = null
                        visualChangeFrames = 0
                        lastAnnounced = null
                        votes.clear()
                        return
                    }
                } else {
                    visualChangeFingerprint = null
                    visualChangeFrames = 0
                    calculatorLog("same-note-suppressed", "amount=$best; same active note retained, fingerprintDelta=${"%.3f".format(difference)} threshold=$changeThreshold; AF=${camMeta?.afName() ?: "unavailable"}")
                }
                return
            }
            // A denomination change is a new note session without requiring a blank frame.
            calculatorLog("denomination-changed", "old=$activeCalculatorAmount new=$best; starting a new note session")
            calculatorNoteActive = false
            activeCalculatorAmount = null
            activeCalculatorFingerprint = null
            currentScannedAmount = null
            calculatorCommitScheduled = false
            handler.removeCallbacks(calculatorCommit)
            handler.removeCallbacks(calculatorRepeat)
            lastAnnounced = null
        }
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
        if (settings.calculateAllNotesWithTts) {
            calculatorNoteActive = true
            activeCalculatorAmount = best
            lastCalculatorDiagnosticState = ""
            calculatorLog("new-note-accepted", "amount=$best source=$source fingerprintAvailable=${latestFrameFingerprint != null}; focus=${camMeta?.afName() ?: "unavailable"}")
            activeCalculatorFingerprint = latestFrameFingerprint?.copyOf()
            lastCalculatorSeenAt = now
            visualChangeFingerprint = null
            visualChangeFrames = 0
            handler.removeCallbacks(calculatorRepeat)
        }
        announce(best, source)
        lastAnnounced = best
        if (settings.calculateAllNotesWithTts) {
            // Allow focus/exposure to settle briefly before accepting this note.
            calculatorCommitScheduled = true
            handler.removeCallbacks(calculatorCommit)
            handler.postDelayed(calculatorCommit, 1000L)
        }
    }

    private fun announce(amount: Int, source: String) {
        handler.removeCallbacks(hideResult)
        if (settings.calculateAllNotesWithTts) {
            // Keep the denomination pending until the one-second stability gate commits it.
            currentScannedAmount = amount
        } else {
            currentScannedAmount = null
        }
        val text = Phrases.amount(amount, if (settings.ttsDefault) settings.ttsLang else settings.voiceLang)
        statusText.text = text
        resultText.text = if (selectedSpeechLanguage() == "ur") Phrases.amountUr(amount) else "RS $amount"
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
        if (settings.calculateAllNotesWithTts) {
            ErrorLog.info(this, "Cumulative scan", "Stable note=$amount total=$cumulativeScannedTotal notes=$cumulativeNoteCount")
            return
        }
        speaker.speakAmount(amount, settings.ttsDefault, settings.voice) {
            lastFinishedAt = SystemClock.elapsedRealtime()
            handler.removeCallbacks(hideResult)
            handler.postDelayed(hideResult, 3000)
        }
    }

    private fun calculatorError(area: String, error: Throwable) {
        val meta = camMeta
        ErrorLog.add(
            this, "Calculator error: $area",
            android.util.Log.getStackTraceString(error) + "\n" +
                "device=${DeviceProfile.name()} manufacturer=${Build.MANUFACTURER} model=${Build.MODEL} sdk=${Build.VERSION.SDK_INT}; " +
                "focusAvailable=${meta != null} af=${meta?.afName() ?: "unavailable"} focused=${meta?.focused() ?: false}; " +
                "camera=[${meta?.describe() ?: "no capture metadata received"}] active=$calculatorNoteActive " +
                "activeAmount=$activeCalculatorAmount pending=$currentScannedAmount total=$cumulativeScannedTotal notes=$cumulativeNoteCount"
        )
    }

    private fun calculatorLog(state: String, message: String) {
        if (!ErrorLog.enabled(this)) return
        if (state == lastCalculatorDiagnosticState) return
        lastCalculatorDiagnosticState = state
        val meta = camMeta
        ErrorLog.info(
            this, "Calculator [$state]",
            "$message; device=${DeviceProfile.name()} manufacturer=${Build.MANUFACTURER} model=${Build.MODEL} sdk=${Build.VERSION.SDK_INT}; " +
                "focusAvailable=${meta != null} af=${meta?.afName() ?: "unavailable"} focused=${meta?.focused() ?: false}; " +
                "camera=[${meta?.describe() ?: "no capture metadata received"}] total=$cumulativeScannedTotal notes=$cumulativeNoteCount"
        )
    }

    private fun updateCalculatorButtonVisibility() {
        if (!::clearCalculatorButton.isInitialized || !::settings.isInitialized) return
        val enabled = settings.calculateAllNotesWithTts
        clearCalculatorButton.visibility = if (enabled) View.VISIBLE else View.GONE
        clearCalculatorButton.text = if (selectedSpeechLanguage() == "ur") "تمام حساب شدہ نوٹ صاف کریں" else "Clear All Calculated Notes"
    }

    private fun clearCalculatorResults() {
        cumulativeScannedTotal = 0
        cumulativeNoteCount = 0
        currentScannedAmount = null
        calculatorNoteActive = false
        activeCalculatorAmount = null
        activeCalculatorFingerprint = null
        visualChangeFingerprint = null
        visualChangeFrames = 0
        lastCalculatorSeenAt = 0L
        calculatorCommitScheduled = false
        handler.removeCallbacks(calculatorCommit)
        handler.removeCallbacks(calculatorRepeat)
        handler.removeCallbacks(hideResult)
        speaker.stop()
        votes.clear()
        lastAnnounced = null
        emptyFrames = 0
        // Reset the total without leaving a stale "restart" message on screen.
        // The live scan status resumes immediately and the zero total remains visible.
        statusText.text = pick("Scanning…", "اسکیننگ جاری ہے")
        resultText.text = if (selectedSpeechLanguage() == "ur") Phrases.totalUr(0) else "TOTAL: RS 0"
        resultCard.contentDescription = statusText.text
        resultCard.visibility = View.VISIBLE
        updateCalculatorButtonVisibility()
        ErrorLog.info(this, "Calculator", "All calculated notes cleared")
    }

    private fun completeCurrentNote(amount: Int) {
        if (!settings.calculateAllNotesWithTts || !calculatorNoteActive) return
        try {
            cumulativeScannedTotal += amount
            cumulativeNoteCount += 1
            currentScannedAmount = null
            updateCalculatorUi()
            calculatorLog("note-counted", "amount=$amount notes=$cumulativeNoteCount total=$cumulativeScannedTotal")
            ErrorLog.info(this, "Cumulative total", "note=$amount notes=$cumulativeNoteCount total=$cumulativeScannedTotal")
            speakCalculatorUpdate(amount)
        } catch (e: Throwable) {
            calculatorError("Count", e)
        }
    }

    private fun updateCalculatorUi() {
        val language = selectedSpeechLanguage()
        val totalMessage = Phrases.total(cumulativeScannedTotal, language)
        statusText.text = totalMessage
        resultText.text = if (language == "ur") totalMessage else "TOTAL: RS $cumulativeScannedTotal"
        resultCard.contentDescription = totalMessage
        resultCard.visibility = View.VISIBLE
    }

    private fun speakCalculatorUpdate(amount: Int) {
        if (!settings.calculateAllNotesWithTts || !calculatorNoteActive) return
        updateCalculatorUi()
        val totalSnapshot = cumulativeScannedTotal
        try {
            speaker.speakAmount(amount, settings.ttsDefault, settings.voice) {
                speaker.speakTotal(totalSnapshot, settings.ttsDefault) {
                lastFinishedAt = SystemClock.elapsedRealtime()
                handler.removeCallbacks(hideResult)
                handler.postDelayed(hideResult, 3000)
                if (scanning && calculatorNoteActive && activeCalculatorAmount == amount &&
                    SystemClock.elapsedRealtime() - lastCalculatorSeenAt <= 2200L) {
                    handler.removeCallbacks(calculatorRepeat)
                    handler.postDelayed(calculatorRepeat, 15000L)
                }
                }
            }
        } catch (e: Throwable) {
            calculatorError("Speech", e)
        }
    }

    private fun visualDifference(a: FloatArray, b: FloatArray): Float {
        if (a.size != b.size || a.isEmpty()) return 0f
        var sum = 0f
        for (i in a.indices) sum += kotlin.math.abs(a[i] - b[i])
        return sum / a.size
    }

    private fun visualFingerprint(img: Image): FloatArray? {
        if (img.planes.isEmpty()) return null
        val plane = img.planes[0]
        val buffer = plane.buffer
        val grid = 32
        val values = FloatArray(grid * grid)
        var mean = 0f
        var k = 0
        for (gy in 0 until grid) {
            for (gx in 0 until grid) {
                val x = (img.width * (0.12f + 0.76f * (gx + 0.5f) / grid)).toInt().coerceIn(0, img.width - 1)
                val y = (img.height * (0.12f + 0.76f * (gy + 0.5f) / grid)).toInt().coerceIn(0, img.height - 1)
                val index = y * plane.rowStride + x * plane.pixelStride
                val v = if (index < buffer.limit()) (buffer.get(index).toInt() and 0xFF).toFloat() else 0f
                values[k++] = v
                mean += v
            }
        }
        mean /= values.size
        var variance = 0f
        for (v in values) variance += (v - mean) * (v - mean)
        val std = kotlin.math.sqrt(variance / values.size).coerceAtLeast(12f)
        for (i in values.indices) values[i] = (values[i] - mean) / std
        return values
    }

    private fun visualFingerprint(bitmap: Bitmap): FloatArray? {
        if (bitmap.width < 16 || bitmap.height < 16) return null
        val grid = 32
        val values = FloatArray(grid * grid)
        var mean = 0f
        var k = 0
        for (gy in 0 until grid) {
            for (gx in 0 until grid) {
                val x = (bitmap.width * (0.12f + 0.76f * (gx + 0.5f) / grid)).toInt().coerceIn(0, bitmap.width - 1)
                val y = (bitmap.height * (0.12f + 0.76f * (gy + 0.5f) / grid)).toInt().coerceIn(0, bitmap.height - 1)
                val px = bitmap.getPixel(x, y)
                val v = (0.299f * android.graphics.Color.red(px) + 0.587f * android.graphics.Color.green(px) + 0.114f * android.graphics.Color.blue(px))
                values[k++] = v
                mean += v
            }
        }
        mean /= values.size
        var variance = 0f
        for (v in values) variance += (v - mean) * (v - mean)
        val std = kotlin.math.sqrt(variance / values.size).coerceAtLeast(12f)
        for (i in values.indices) values[i] = (values[i] - mean) / std
        return values
    }
}
