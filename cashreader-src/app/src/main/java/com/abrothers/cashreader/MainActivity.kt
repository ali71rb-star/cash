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
import androidx.camera.core.TorchState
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
import kotlin.math.roundToInt

class MainActivity : ComponentActivity() {
    private lateinit var previewView: PreviewView
    private lateinit var statusText: TextView
    private lateinit var resultCard: LinearLayout
    private lateinit var resultImage: ImageView
    private lateinit var resultText: TextView
    private lateinit var flashButton: Button
    private lateinit var clearCalculatorButton: Button
    @Volatile private var reverseScannerEnabled = false
    private val reverseSupportedAmounts = setOf(10, 20, 50, 100, 500, 1000, 5000)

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
    @Volatile private var torchReady = true
    private var scanning = false
    // Keep the camera preview alive while recognition is paused between banknotes.
    @Volatile private var noteInView = false
    private var notePresenceFrames = 0
    private var noteAbsenceFrames = 0
    // Keep a confirmed note active through short OCR/colour dropouts caused by movement.
    private var lastBanknoteEvidenceAt = 0L
    private var startAttempts = 0

    private class Vote(val amount: Int, val weight: Int, val source: Char, val at: Long)

    private val votes = ArrayDeque<Vote>()
    private var lastAnnounced: Int? = null
    private var lastFinishedAt = 0L
    private var emptyFrames = 0
    private var lastLogKey = ""
    private var lastDecisionLogKey = ""
    private var lastDecisionLogAt = 0L
    private var vetoAmount: Int? = null
    private var vetoCount = 0
    private var lastFrameAt = 0L
    @Volatile private var analysisWidth = 1280
    @Volatile private var analysisHeight = 960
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
        if (scanning) statusText.text = if (noteInView) "Scanning…" else "Show a banknote to scan"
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
    private var currentScannedAmount: Int? = null
    private var cumulativeScannedTotal = 0
    private var cumulativeNoteCount = 0
    private var lastHandledAt = 0L
    @Volatile private var lastTemplateAt = 0L
    // Keep face candidates separate. Reverse changes use repeated English print;
    // front changes use a front-only template plus denomination/colour evidence.
    private var pendingFrontSideAmount: Int? = null
    private var pendingFrontSideFrames = 0
    private var pendingFrontSideAt = 0L
    // A same-note front serial is a stable face cue even when the template's
    // denomination estimate jitters between nearby classes (e.g. 500/100/5000).
    // Track face evidence independently from the estimated denomination.
    private var pendingFrontSerialFrames = 0
    private var pendingFrontSerialAt = 0L
    private var pendingReverseSideFrames = 0
    private var pendingReverseSideAt = 0L
    private var pendingVisualReverseAmount: Int? = null
    private var pendingVisualReverseFrames = 0
    private var pendingVisualReverseAt = 0L
    // Keep the selected reverse face stable when OCR briefly misses its English heading.
    private var lastReverseFaceTextAt = 0L
    // Visual continuity is tracked independently from OCR text so a missed text frame
    // cannot stop an otherwise visible reverse-side note.
    private var lastReverseVisualAt = 0L
    private var lastOcrFailureKey = ""
    private var firstOcrSuccessLogged = false
    private var lastPrefilterLogAt = 0L
    // Low-performance OEM cameras may fail the quick colour/template gate. Probe
    // with OCR periodically while idle so a note is not permanently filtered out.
    private var lastLowLoadProbeAt = 0L
    // When a recognised reverse face is briefly removed to turn the same note over,
    // retain its denomination for a short front-face serial-number confirmation.
    private var removedReverseAmountForFront: Int? = null
    private var removedReverseAmountAt = 0L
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
        ErrorLog.setBanknotePresent(false)
        setContentView(R.layout.activity_main)
        previewView = findViewById(R.id.previewView)
        statusText = findViewById(R.id.statusText)
        resultCard = findViewById(R.id.resultCard)
        resultImage = findViewById(R.id.resultImage)
        resultText = findViewById(R.id.resultText)
        flashButton = findViewById(R.id.flashButton)

        settings = AppSettings(this)
        speaker = Speaker(this)
        // The scan beep is played immediately before each confirmed amount announcement.
        beeper = Beeper(this)
        executor = Executors.newSingleThreadExecutor()
        updates = UpdateManager(this)
        if (PlayerPrefs(this).bool("autoUpdate")) updates.check(false)
        torchOn = settings.autoFlash
        oisSupported = DeviceInfo.backOisSupported(this)

        flashButton.setOnClickListener { toggleTorch() }
        clearCalculatorButton = findViewById(R.id.clearCalculatorButton)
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
        ErrorLog.setBanknotePresent(false)
        statusText.text = "Show a banknote to scan"
        startAttempts = 0
        updates.attach()
        updates.installPendingIfPermitted()
        speaker.syncEngine()
        updateCalculatorButtonVisibility()
        if (!settings.calculateAllNotesWithTts) {
            cumulativeScannedTotal = 0
            cumulativeNoteCount = 0
            currentScannedAmount = null
            resultCard.visibility = View.GONE
        }
        if (ContextCompat.checkSelfPermission(this, Manifest.permission.CAMERA) == PackageManager.PERMISSION_GRANTED) {
            startCamera()
        } else {
            permissionLauncher.launch(Manifest.permission.CAMERA)
        }
    }

    override fun onPause() {
        super.onPause()
        scanning = false
        // Keep diagnostic recording enabled through the final active-note session line.
        if (!noteInView) ErrorLog.setBanknotePresent(false)
        noteInView = false
        notePresenceFrames = 0
        noteAbsenceFrames = 0
        lastBanknoteEvidenceAt = 0L
        lastReverseVisualAt = 0L
        updates.detach()
        handler.removeCallbacksAndMessages(null)
        beeper.stop()
        speaker.stop()
        try { provider?.unbindAll() } catch (e: Throwable) { ErrorLog.error(this, "Camera unbind", e) }
        camera = null
        if (framesSeen > 0) {
            ErrorLog.info(this, "Session", "frames=$framesSeen results=$reasonCounts finalNoteSide=${noteSide()} reverseMode=$reverseScannerEnabled last=${camMeta?.describe()}")
        }
        ErrorLog.setBanknotePresent(false)
        framesSeen = 0
        reasonCounts.clear()
        ErrorLog.info(this, "Camera", "stopped")
    }

    override fun onDestroy() {
        ErrorLog.setBanknotePresent(false)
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
            // Keep the rear camera in continuous-picture autofocus while scanning.
            // This avoids relying on a one-time AF lock that can drift as the note moves.
            ext.setCaptureRequestOption(
                CaptureRequest.CONTROL_AF_MODE,
                CaptureRequest.CONTROL_AF_MODE_CONTINUOUS_PICTURE
            )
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
                val analysis = bindCameraWithFallback(p)
                applyTorch()
                scanning = true
                // Do not carry a face-selection mode from a previous camera
                // session. Every new session starts neutral on the front face;
                // the normal live evidence can switch to reverse when it appears.
                reverseScannerEnabled = false
                noteInView = false
                ErrorLog.setBanknotePresent(false)
                notePresenceFrames = 0
                noteAbsenceFrames = 0
                lastDecisionLogKey = ""
                lastDecisionLogAt = 0L
                lastBanknoteEvidenceAt = 0L
                lastReverseVisualAt = 0L
                lastOcrFailureKey = ""
                firstOcrSuccessLogged = false
                lastPrefilterLogAt = 0L
                lastLowLoadProbeAt = 0L
                statusText.text = "Show a banknote to scan"
                startAttempts = 0
                votes.clear(); emptyFrames = 0; nullStreak = 0; lastAnnounced = null
                lastTemplateAt = 0L
                exposureLowered = false; overCount = 0; fbCount = 0
                memThousand = 0L; memFive = 0L; memOne = 0L; memHundred = 0L; memTen = 0L; memTwenty = 0L
                // The beep is started when a banknote is actually confirmed in view.
                val actualResolution = try { analysis.resolutionInfo?.resolution } catch (_: Throwable) { null }
                if (actualResolution != null) {
                    analysisWidth = actualResolution.width
                    analysisHeight = actualResolution.height
                }
                val resolution = actualResolution?.toString() ?: "unknown"
                ErrorLog.info(this, "Camera", "started id=0 facing=back analysis=$resolution ois=$oisSupported profile=${DeviceProfile.name(this)} noteSide=${noteSide()} templateCoverage=${NoteImageMatcher.coverage(this)} ocr=bundled-latin")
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

    /** Bind using camera-advertised analysis streams, retrying smaller sizes when an OEM
     * camera cannot run the first preview + analysis stream combination. */
    private fun bindCameraWithFallback(p: ProcessCameraProvider): ImageAnalysis {
        val candidates = DeviceProfile.analysisCandidates(this)
        var lastError: Throwable? = null
        for ((index, requestedSize) in candidates.withIndex()) {
            try {
                p.unbindAll()
                val previewBuilder = Preview.Builder()
                val selector = ResolutionSelector.Builder()
                    .setAspectRatioStrategy(AspectRatioStrategy(AspectRatio.RATIO_4_3, AspectRatioStrategy.FALLBACK_RULE_AUTO))
                    .setResolutionStrategy(
                        ResolutionStrategy(requestedSize, ResolutionStrategy.FALLBACK_RULE_CLOSEST_LOWER_THEN_HIGHER)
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
                val boundCamera = p.bindToLifecycle(this, CameraSelector.DEFAULT_BACK_CAMERA, preview, analysis)
                camera = boundCamera
                val actual = try { analysis.resolutionInfo?.resolution } catch (_: Throwable) { null }
                if (actual != null) {
                    analysisWidth = actual.width
                    analysisHeight = actual.height
                }
                previewView.post {
                    if (camera === boundCamera && previewView.width > 0 && previewView.height > 0) {
                        focusAt(previewView.width / 2f, previewView.height / 2f)
                    }
                }
                if (index > 0) {
                    ErrorLog.info(this, "Camera fallback", "selected=${actual ?: requestedSize} afterAttempts=$index candidates=${candidates.joinToString()}")
                }
                return analysis
            } catch (e: Throwable) {
                lastError = e
                try { p.unbindAll() } catch (_: Throwable) { }
                ErrorLog.error(this, "Camera bind attempt", RuntimeException("requested=$requestedSize attempt=${index + 1}/${candidates.size}", e))
            }
        }
        throw IllegalStateException("Unable to bind rear camera with available analysis sizes: ${candidates.joinToString()}", lastError)
    }

    private fun focusAt(x: Float, y: Float) {
        val cam = camera ?: return
        try {
            val point = previewView.meteringPointFactory.createPoint(x, y)
            cam.cameraControl.startFocusAndMetering(
                FocusMeteringAction.Builder(
                    point,
                    FocusMeteringAction.FLAG_AF or FocusMeteringAction.FLAG_AE
                // Briefly meter the note, then release the AF/AE lock so the
                // camera's CONTINUOUS_PICTURE autofocus can track the next side.
                // A long metering lock made Xiaomi keep the old focus distance
                // until the user tapped/refocused manually.
                ).setAutoCancelDuration(1, java.util.concurrent.TimeUnit.SECONDS).build()
            )
        } catch (e: Throwable) {
            ErrorLog.error(this, "Focus", e)
        }
    }

    private fun applyTorch() {
        val cam = camera ?: return
        if (!cam.cameraInfo.hasFlashUnit()) {
            torchReady = !torchOn
            ErrorLog.info(this, "Torch", "unavailable; requested=$torchOn")
            return
        }
        // CameraX applies torch changes asynchronously. Do not analyse frames as if
        // the LED were already on; wait for the camera request to complete first.
        torchReady = !torchOn
        try {
            val requested = torchOn
            val future = cam.cameraControl.enableTorch(requested)
            future.addListener({
                try {
                    future.get()
                    val actual = cam.cameraInfo.torchState.value == TorchState.ON
                    torchReady = !requested || actual
                    ErrorLog.info(this, "Torch", "request=$requested state=${cam.cameraInfo.torchState.value} ready=$torchReady")
                    if (requested && !actual) {
                        runOnUiThread { statusText.text = "Flashlight could not be enabled. Please try again." }
                    }
                } catch (e: Throwable) {
                    torchReady = !requested
                    ErrorLog.error(this, "Torch apply", e)
                    if (requested) runOnUiThread { statusText.text = "Flashlight could not be enabled. Please try again." }
                }
            }, ContextCompat.getMainExecutor(this))
        } catch (e: Throwable) {
            torchReady = !torchOn
            ErrorLog.error(this, "Torch", e)
        }
    }

    private fun pick(en: String, ur: String) = if (settings.ttsLang == "ur") ur else en

    private fun toggleTorch() {
        val cam = camera
        if (cam == null || !cam.cameraInfo.hasFlashUnit()) {
            statusText.text = pick(Phrases.NO_FLASH_EN, Phrases.NO_FLASH_UR)
            speaker.stop()
            speaker.say(Phrases.NO_FLASH_EN, Phrases.NO_FLASH_UR)
            return
        }
        torchOn = !torchOn
        applyTorch()
        statusText.text = pick(Phrases.flashEn(torchOn), Phrases.flashUr(torchOn))
        flashButton.contentDescription = Phrases.flashEn(torchOn)
        ErrorLog.info(this, "Torch", if (torchOn) "on" else "off")

        speaker.stop()
        speaker.say(Phrases.flashEn(torchOn), Phrases.flashUr(torchOn), finished = {
            if (scanning) statusText.text = "Scanning…"
        })
    }

    private fun isOcrModelPreparing(error: Throwable): Boolean {
        var current: Throwable? = error
        repeat(5) {
            val message = current?.message?.lowercase().orEmpty()
            if ((message.contains("text recognition") || message.contains("ocr") || message.contains("ml kit")) &&
                (message.contains("download") || message.contains("module") || message.contains("not available") || message.contains("unavailable"))) {
                return true
            }
            current = current?.cause
        }
        return false
    }

    private fun showOcrModelPreparing(error: Throwable): Boolean {
        if (!isOcrModelPreparing(error)) return false
        runOnUiThread {
            if (scanning) statusText.text = "Preparing text recognition model. Please keep internet on."
        }
        return true
    }

    /**
     * Cheap pre-OCR gate for an empty preview. OCR is only submitted when the
     * centre frame has banknote-like colour/texture and a plausible side template,
     * or when a strong coloured, detailed banknote-sized surface is present.
     * It avoids treating arbitrary background text as a scan and saves CPU on
     * every phone while keeping the OCR path available for notes with sparse
     * reverse templates (for example older Rs. 20 samples).
     */
    private fun shouldInspectForBanknote(
        colour: ColorClassifier.Result?,
        faces: NoteImageMatcher.FaceMatches?
    ): Boolean {
        if (noteInView) return true
        val lowLoad = DeviceProfile.isLowPerformancePlatform
        if (lowLoad) {
            val now = SystemClock.elapsedRealtime()
            if (now - lastLowLoadProbeAt >= 1200L) {
                lastLowLoadProbeAt = now
                return true
            }
        }
        // Use the more permissive camera thresholds for the pre-OCR gate on all
        // devices. This gate only decides whether OCR gets a chance to inspect a
        // frame; denomination confirmation still uses the normal evidence rules.
        val minBrightness = 18f
        val minColoured = 0.13f
        val minCoverage = 0.08f
        val minSharpness = 3.8f
        val dominant = colour?.dominant?.takeIf { ColorClassifier.reliable(it, colour.meanHue) }
        val candidates = listOfNotNull(faces?.front, faces?.reverse)
        val templateCandidate = candidates.any { candidate ->
            candidate.confidence >= 0.90f && candidate.margin > -0.005f
        }
        // Template evidence may disagree with a noisy/dim colour estimate. Since
        // this only submits OCR (and never announces), let OCR arbitrate the frame.
        if (templateCandidate && (colour == null ||
                (colour.brightness >= 8f && colour.sharpness >= 2.5f))) {
            return true
        }
        if (colour == null || colour.brightness < minBrightness || colour.coloured < minColoured ||
            colour.dominantCoverage < minCoverage || colour.sharpness < minSharpness) return false

        // A lower-cost camera may have softer frames and less stable colour coverage.
        // This gate only allows OCR to inspect a frame; denomination confirmation still
        // goes through the normal text/colour/template voting safeguards.
        return dominant != null && colour.coloured >= 0.22f &&
            colour.dominantCoverage >= 0.15f &&
            colour.sharpness >= 5.0f
    }

    @androidx.annotation.OptIn(androidx.camera.core.ExperimentalGetImage::class)
    private fun analyze(proxy: ImageProxy) {
        val now = SystemClock.elapsedRealtime()
        val media = proxy.image
        val fastDevice = DeviceProfile.isFastDevice(this)
        val highDetailStream = analysisWidth.toLong() * analysisHeight >= 2_200_000L
        val minimumFrameGap = when {
            !noteInView -> if (fastDevice && !highDetailStream) 200L else 260L
            nullStreak >= 12 -> if (fastDevice && !highDetailStream) 170L else 220L
            else -> if (fastDevice && !highDetailStream) 130L else 170L
        }
        if (media == null || !scanning || (torchOn && !torchReady) || speaker.busy || beeper.busy || now - lastFrameAt < minimumFrameGap) {
            proxy.close()
            return
        }
        lastFrameAt = now
        if (DeviceProfile.previewOcr && frameCounter++ % 2 == 1) {
            val centre = try { ColorClassifier.analyze(media) } catch (e: Throwable) {
                if (noteInView) ErrorLog.error(this, "Colour", e)
                null
            }
            proxy.close()
            if (noteInView || shouldInspectForBanknote(centre, null)) runPreviewOcr(centre)
            return
        }
        try {
            val extra = rotSeq[rotIdx]
            val total = (proxy.imageInfo.rotationDegrees + extra) % 360
            // Do not spend an enhanced/rotated pass on the first frame after an
            // empty preview; the first banknote frame should use its clean colour
            // and original camera pixels.
            val enhanced = noteInView && nullStreak >= 3 && nullStreak % 3 == 0
            val bmp: Bitmap? = if (enhanced) enhancedBitmap(media, enhIdx++ % 2 == 1) else null
            val rawW = bmp?.width ?: media.width
            val rawH = bmp?.height ?: media.height
            val w = if (total % 180 == 0) rawW else rawH
            val h = if (total % 180 == 0) rawH else rawW
            val colour = try { ColorClassifier.analyze(media) } catch (e: Throwable) {
                if (noteInView) ErrorLog.error(this, "Colour", e)
                null
            }
            val imageMatch = if (now - lastTemplateAt >= 180L) {
                lastTemplateAt = now
                try { matchSelectedSide(media, total) }
                catch (e: Throwable) {
                    if (noteInView) ErrorLog.error(this, "Note image match", e)
                    null
                }
            } else null
            if (!shouldInspectForBanknote(colour, imageMatch)) {
                if (ErrorLog.enabled(this) && now - lastPrefilterLogAt >= 5000L) {
                    lastPrefilterLogAt = now
                    val frontText = imageMatch?.front?.let { "${it.amount}@${"%.3f".format(it.confidence)}" } ?: "none"
                    val reverseText = imageMatch?.reverse?.let { "${it.amount}@${"%.3f".format(it.confidence)}" } ?: "none"
                    ErrorLog.info(this, "Scan gate", "OCR not submitted size=${media.width}x${media.height} colour=${colour?.describe() ?: "null"} front=$frontText reverse=$reverseText lowLoad=${DeviceProfile.isLowPerformancePlatform}")
                }
                // A single suspicious frame must not be combined with another
                // candidate several seconds later to create a false banknote.
                if (!noteInView && lastBanknoteEvidenceAt != 0L &&
                    now - lastBanknoteEvidenceAt > 900L) {
                    notePresenceFrames = 0
                    lastBanknoteEvidenceAt = 0L
                }
                nullStreak = (nullStreak + 1).coerceAtMost(100)
                if (nullStreak % 3 == 0) rotIdx = (rotIdx + 1) % rotSeq.size
                proxy.close()
                bmp?.recycle()
                return
            }
            val input = if (bmp != null) InputImage.fromBitmap(bmp, total) else InputImage.fromMediaImage(media, total)
            recognizer.process(input)
                .addOnSuccessListener { text ->
                    if (!firstOcrSuccessLogged) {
                        firstOcrSuccessLogged = true
                        ErrorLog.info(this, "OCR pipeline", "first successful frame size=${media.width}x${media.height} rotation=$total")
                    }
                    lastOcrFailureKey = ""
                    var noteColour = colour
                    if (bmp == null) {
                        try {
                            val box = DenominationParser.bounds(text)
                            if (box != null) {
                                val region = rawRegion(box, total, media.width, media.height)
                                if (region != null) ColorClassifier.analyze(media, region)?.let { noteColour = it }
                            }
                        } catch (e: Throwable) {
                            if (noteInView) ErrorLog.error(this, "Colour region", e)
                        }
                    }
                    handleText(text, extra, w, h, noteColour, null, bmp != null, imageMatch)
                }
                .addOnFailureListener { e ->
                    // OCR can fail on an otherwise recognisable banknote frame. Keep
                    // the side detector alive; a later text-bearing frame can confirm it.
                    val modelPreparing = showOcrModelPreparing(e)
                    if (!modelPreparing) {
                        val failureKey = "${e.javaClass.name}:${e.message}"
                        if (failureKey != lastOcrFailureKey) {
                            lastOcrFailureKey = failureKey
                            ErrorLog.error(this, "OCR", RuntimeException("noteInView=$noteInView noteSide=${noteSide()} size=${media.width}x${media.height} extraRotation=$extra totalRotation=$total camera=back OCR failed", e))
                        }
                    } else if (lastOcrFailureKey != "model-preparing") {
                        lastOcrFailureKey = "model-preparing"
                        ErrorLog.info(this, "OCR", "text model is preparing; visual fallback remains active")
                    }
                    handleVisualOnlyFrame(imageMatch, colour)
                }
                .addOnCompleteListener {
                    proxy.close()
                    bmp?.recycle()
                }
        } catch (e: Throwable) {
            if (noteInView) ErrorLog.error(this, "Analyze", e)
            proxy.close()
        }
    }

    /**
     * Keep the scan usable if ML Kit cannot return text on a particular OEM frame.
     * A new face needs a strong, colour-compatible template for repeated frames;
     * after reverse mode has already been text-confirmed, weaker same-face matches
     * may preserve continuity and vote only for the previously selected amount.
     */
    private fun handleVisualOnlyFrame(
        faces: NoteImageMatcher.FaceMatches?,
        colour: ColorClassifier.Result?
    ) {
        if (!scanning || faces == null || colour == null) return
        val dominant = colour.dominant?.takeIf { ColorClassifier.reliable(it, colour.meanHue) } ?: return
        val now = SystemClock.elapsedRealtime()
        val reverse = faces.reverse
        val front = faces.front

        if (reverseScannerEnabled) {
            val lastAmount = lastAnnounced
            val selectedReverse = reverse ?: return
            val sameAnnouncedReverse = lastAmount != null &&
                selectedReverse.amount == lastAmount && selectedReverse.side == "reverse" &&
                selectedReverse.confidence >= 0.92f &&
                (ColorClassifier.compatible(lastAmount, dominant) || selectedReverse.confidence >= 0.965f)
            val currentReverseIsTrusted = selectedReverse.side == "reverse" &&
                selectedReverse.amount in reverseSupportedAmounts && selectedReverse.confidence >= 0.94f &&
                ColorClassifier.compatible(selectedReverse.amount, dominant)
            if (!sameAnnouncedReverse && !currentReverseIsTrusted) return
            if (sameAnnouncedReverse || currentReverseIsTrusted) lastReverseVisualAt = now
            markVisualBanknotePresent(now)
            val amount = lastAmount ?: selectedReverse.amount
            votes.add(Vote(amount, if (sameAnnouncedReverse) 2 else 3, 'I', now))
            while (votes.size > 30) votes.removeFirst()
            decide()
            return
        }

        val reverseCandidate = reverse?.takeIf {
            it.side == "reverse" && it.strong && it.amount in reverseSupportedAmounts &&
                ColorClassifier.compatible(it.amount, dominant) &&
                (front == null || it.confidence >= front.confidence + 0.018f)
        }
        if (reverseCandidate != null) {
            if (pendingVisualReverseAmount == reverseCandidate.amount &&
                now - pendingVisualReverseAt in 250L..4000L) {
                pendingVisualReverseFrames++
            } else {
                pendingVisualReverseAmount = reverseCandidate.amount
                pendingVisualReverseFrames = 1
            }
            pendingVisualReverseAt = now
            if (pendingVisualReverseFrames < 3) return
            switchScannerSide(true, "reverse-template-and-colour-confirmed-over-3-frames", reverseCandidate)
            lastReverseVisualAt = now
            pendingVisualReverseAmount = null
            pendingVisualReverseFrames = 0
            pendingVisualReverseAt = 0L
            markVisualBanknotePresent(now)
            votes.add(Vote(reverseCandidate.amount, 3, 'I', now))
            return
        } else {
            pendingVisualReverseAmount = null
            pendingVisualReverseFrames = 0
            pendingVisualReverseAt = 0L
        }

        // If the reverse template is still a competitive, colour-compatible
        // candidate, do not let a close-scoring front template announce the wrong
        // side while OCR is unavailable. Wait for clearer front/reverse evidence.
        val reverseIsCompetitive = reverse != null && reverse.confidence >= 0.90f &&
            ColorClassifier.compatible(reverse.amount, dominant)
        if (reverseIsCompetitive && (front == null ||
                front.confidence < reverse.confidence + 0.018f)) return

        val selectedFront = front ?: return
        if (selectedFront.side != "front" || !selectedFront.strong ||
            !ColorClassifier.compatible(selectedFront.amount, dominant)) return
        markVisualBanknotePresent(now)
        votes.add(Vote(selectedFront.amount, 3, 'I', now))
        while (votes.size > 30) votes.removeFirst()
        decide()
    }

    private fun markVisualBanknotePresent(now: Long) {
        lastBanknoteEvidenceAt = now
        noteAbsenceFrames = 0
        notePresenceFrames++
        if (noteInView) return
        noteInView = true
        ErrorLog.setBanknotePresent(true)
        statusText.text = "Scanning…"
        runOnUiThread {
            if (noteInView && previewView.width > 0 && previewView.height > 0) {
                focusAt(previewView.width / 2f, previewView.height / 2f)
            }
        }
        ErrorLog.info(this, "Scan state", "banknote detected by visual fallback; scanning resumed")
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
                val now = SystemClock.elapsedRealtime()
                val imageMatch = if (now - lastTemplateAt >= 180L) {
                    lastTemplateAt = now
                    matchSelectedSide(bmp, extra)
                } else null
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
                            if (noteInView) ErrorLog.error(this, "Colour region (preview)", e)
                        }
                        handleText(text, extra, w, h, noteColour, null, false, imageMatch)
                    }
                    .addOnFailureListener { e ->
                        if (!showOcrModelPreparing(e) && noteInView) ErrorLog.error(this, "OCR preview", e)
                    }
                    .addOnCompleteListener {
                        previewBusy = false
                        bmp.recycle()
                    }
            } catch (e: Throwable) {
                previewBusy = false
                if (noteInView) ErrorLog.error(this, "Preview OCR", e)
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
            val targetEv = when {
                lower && !torchOn -> -1f
                torchOn -> 1f
                else -> 0f
            }
            val idx = (targetEv / step).roundToInt().coerceIn(range.lower, range.upper)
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
            val now = SystemClock.elapsedRealtime()
            val imageMatch = if (now - lastTemplateAt >= 180L) {
                lastTemplateAt = now
                matchSelectedSide(rotated, 0)
            } else null
            recognizer.process(InputImage.fromBitmap(rotated, 0))
                .addOnSuccessListener { text -> handleText(text, 0, rotated.width, rotated.height, colour, angle, faceMatches = imageMatch) }
                .addOnFailureListener { e ->
                    if (!showOcrModelPreparing(e) && noteInView) ErrorLog.error(this, "OCR tilt", e)
                }
                .addOnCompleteListener {
                    tiltBusy = false
                    rotated.recycle()
                }
        } catch (e: Throwable) {
            tiltBusy = false
            if (noteInView) ErrorLog.error(this, "Tilt", e)
        }
    }

    private fun noteSide(): String = if (reverseScannerEnabled) "reverse-side" else "front-side"

    /** Change the active face and clear evidence collected for the previous face. */
    private fun switchScannerSide(
        reverse: Boolean,
        reason: String,
        match: NoteImageMatcher.Match? = null
    ): Boolean {
        if (reverse == reverseScannerEnabled) return false
        if (!reverse && reverseScannerEnabled) {
            // Preserve the just-confirmed denomination while the same note is
            // turned over. The front face may show a serial instead of a readable
            // amount, so the prior reverse-face result is a short-lived cue.
            val carryAmount = lastAnnounced ?: removedReverseAmountForFront
            if (carryAmount != null) {
                removedReverseAmountForFront = carryAmount
                removedReverseAmountAt = SystemClock.elapsedRealtime()
            }
        } else if (reverse) {
            // The same-note cue has served its purpose once the reverse face
            // is reacquired; do not let it affect a later, different note.
            removedReverseAmountForFront = null
            removedReverseAmountAt = 0L
        }
        reverseScannerEnabled = reverse
        lastReverseVisualAt = 0L
        pendingVisualReverseAmount = null
        pendingVisualReverseFrames = 0
        pendingVisualReverseAt = 0L
        votes.clear()
        lastAnnounced = null
        emptyFrames = 0
        nullStreak = 0
        rotIdx = 0
        tiltIdx = 0
        vetoAmount = null
        vetoCount = 0
        fbClass = null
        fbCount = 0
        pendingFrontSideAmount = null
        pendingFrontSideFrames = 0
        pendingFrontSideAt = 0L
        pendingFrontSerialFrames = 0
        pendingFrontSerialAt = 0L
        pendingReverseSideFrames = 0
        pendingReverseSideAt = 0L
        memThousand = 0L; memFive = 0L; memOne = 0L
        memHundred = 0L; memTen = 0L; memTwenty = 0L
        ErrorLog.info(
            this,
            "Scanner mode",
            "switched=${noteSide()} reason=$reason " +
                "amount=${match?.amount ?: "ocr-text"} confidence=${match?.let { "%.3f".format(it.confidence) } ?: "n/a"} " +
                "margin=${match?.let { "%.3f".format(it.margin) } ?: "n/a"} rescan=next-frame"
        )
        return true
    }

    /** Detect the mixed letter/digit serial printed on the front of Pakistani notes. */
    private fun hasFrontSerialEvidence(pieces: List<DenominationParser.Piece>): Boolean {
        fun serialLike(raw: String): Boolean {
            val token = raw.uppercase().filter { it.isLetterOrDigit() }
            if (token.length !in 7..12) return false
            val letters = token.count { it in 'A'..'Z' && it !in "OQDISL" }
            val digitLike = token.count { it.isDigit() || it in "OQDISL" }
            return letters in 1..3 && digitLike >= 5
        }

        val tokens = pieces.map { it.text.uppercase().filter { ch -> ch.isLetterOrDigit() } }
        if (tokens.any(::serialLike)) return true
        // ML Kit may split a serial into a short alphabetic prefix and a numeric part.
        for (i in 0 until tokens.lastIndex) {
            val prefix = tokens[i]
            val number = tokens[i + 1]
            if (prefix.length in 1..3 && prefix.all { it in 'A'..'Z' } &&
                number.length in 5..9 && number.all { it.isDigit() }) return true
        }
        return false
    }

    private fun recentRemovedReverseAmount(dominant: ColorClassifier.C?): Int? {
        val amount = removedReverseAmountForFront ?: return null
        val age = SystemClock.elapsedRealtime() - removedReverseAmountAt
        if (age !in 0L..25_000L) {
            removedReverseAmountForFront = null
            removedReverseAmountAt = 0L
            return null
        }
        if (dominant != null && !ColorClassifier.compatible(amount, dominant)) return null
        return amount
    }

    /**
     * A brief same-note cue allows the reverse face to be reacquired after the
     * user turns the already-recognised banknote back over. Keep this window
     * shorter than the front-serial reuse window to avoid affecting later notes.
     */
    private fun recentFlipAmountForReverse(dominant: ColorClassifier.C?): Int? {
        val amount = removedReverseAmountForFront ?: return null
        val age = SystemClock.elapsedRealtime() - removedReverseAmountAt
        if (age !in 0L..12_000L) return null
        if (dominant != null && !ColorClassifier.compatible(amount, dominant)) return null
        return amount
    }

    /**
     * A front template must remain stable before changing away from reverse mode.
     * A front-side serial is additional face-specific evidence because it is printed
     * on the front, while the reverse side uses English landmark/heading text.
     */
    private fun confirmFrontSideFromEvidence(
        frontMatch: NoteImageMatcher.Match?,
        reverseMatch: NoteImageMatcher.Match?,
        ocrAmount: Int?,
        dominant: ColorClassifier.C?,
        hasNoteContext: Boolean,
        frontSerialEvidence: Boolean
    ): Boolean {
        if (!reverseScannerEnabled) {
            pendingFrontSideAmount = null
            pendingFrontSideFrames = 0
            pendingFrontSideAt = 0L
            pendingFrontSerialFrames = 0
            pendingFrontSerialAt = 0L
            return false
        }

        val now = SystemClock.elapsedRealtime()
        val front = frontMatch
        val frontColourAgrees = front != null && dominant != null &&
            ColorClassifier.compatible(front.amount, dominant)
        // A short-lived reverse-face result is useful when the same note is
        // turned over and its front face exposes only a serial number.
        val knownReverseAmount = if (reverseScannerEnabled) {
            lastAnnounced ?: recentRemovedReverseAmount(dominant)
        } else null
        val frontTemplateHasSeparation = front != null && front.margin >= 0.025f
        // A weak front-template denomination must not override a different,
        // stronger reverse candidate. A previously confirmed same-note amount
        // lets the serial identify the face even when template classes are close.
        val serialFrontTemplateUsable = front != null &&
            (frontTemplateHasSeparation || (knownReverseAmount != null && front.margin > -0.005f))
        // A Latin OCR serial is printed on the front but not on the reverse.
        // Pair it with a credible front template; temporarily missing colour must
        // not trap the scanner in reverse mode. A clearly incompatible colour
        // remains a veto, and two separate OCR frames are still required.
        val serialConfirmsFront = frontSerialEvidence && front != null &&
            front.confidence >= 0.94f && serialFrontTemplateUsable &&
            (frontColourAgrees || dominant == null)

        // On Xiaomi, the face classifier can correctly keep returning "front" while
        // its denomination estimate jitters (for example 500 -> 100 -> 5000).
        // Do not key same-note face confirmation to that unstable amount: the
        // already-announced reverse amount is the denomination authority. Require
        // two serial-bearing frames with a credible front-face match and reject only
        // a reliable colour that contradicts the previously announced amount.
        val serialSameNoteFaceCandidate = serialConfirmsFront && knownReverseAmount != null &&
            front != null && front.side == "front" &&
            front.amount in reverseSupportedAmounts && front.confidence >= 0.94f &&
            front.margin > -0.005f &&
            (dominant == null || ColorClassifier.compatible(knownReverseAmount, dominant))
        if (serialSameNoteFaceCandidate) {
            if (pendingFrontSerialAt != 0L &&
                now - pendingFrontSerialAt in 250L..4500L) {
                pendingFrontSerialFrames++
            } else {
                pendingFrontSerialFrames = 1
            }
            pendingFrontSerialAt = now
            if (pendingFrontSerialFrames >= 2) {
                pendingFrontSerialFrames = 0
                pendingFrontSerialAt = 0L
                return switchScannerSide(
                    false,
                    "front-serial-same-note-confirmed-over-2-frames",
                    front
                )
            }
        } else {
            pendingFrontSerialFrames = 0
            pendingFrontSerialAt = 0L
        }

        // Normally protect a text-confirmed reverse face against brief OCR gaps.
        // But do not apply that delay when the front serial and front template
        // independently identify that the user has actually turned the note over.
        val reverseProtectionAt = maxOf(lastReverseFaceTextAt, lastReverseVisualAt)
        if (!serialConfirmsFront && reverseProtectionAt != 0L &&
            now - reverseProtectionAt < 8000L) {
            pendingFrontSideAmount = null
            pendingFrontSideFrames = 0
            pendingFrontSideAt = 0L
            return false
        }

        val reverseScore = reverseMatch?.confidence ?: 0f
        val minimumFrontScore = if (serialConfirmsFront) 0.94f else 0.95f
        if (!hasNoteContext || front == null || front.side != "front" ||
            front.confidence < minimumFrontScore || front.amount !in reverseSupportedAmounts ||
            (dominant != null && !ColorClassifier.compatible(front.amount, dominant)) ||
            (frontSerialEvidence && !serialConfirmsFront)) {
            pendingFrontSideAmount = null
            pendingFrontSideFrames = 0
            pendingFrontSideAt = 0L
            return false
        }

        // Without a front serial, retain the stricter face-score advantage.
        // A serial plus a matching front template and colour can override a
        // colour-incompatible reverse candidate or a near-tied generic match.
        val faceAdvantage = front.confidence - reverseScore
        if (reverseMatch != null && faceAdvantage < 0.018f && !serialConfirmsFront) {
            pendingFrontSideAmount = null
            pendingFrontSideFrames = 0
            pendingFrontSideAt = 0L
            return false
        }

        // When OCR does return a denomination, it must agree with this front
        // candidate (including the existing colour-based OCR correction). A serial
        // or reverse-side numeral must not authorize a switch to an unrelated face.
        val amountAgrees = (serialConfirmsFront && knownReverseAmount != null) ||
            ocrAmount == null || ocrAmount == front.amount ||
            (dominant != null && ColorClassifier.resolve(ocrAmount, dominant) == front.amount)
        if (!amountAgrees) {
            pendingFrontSideAmount = null
            pendingFrontSideFrames = 0
            pendingFrontSideAt = 0L
            return false
        }

        if (pendingFrontSideAmount == front.amount &&
            now - pendingFrontSideAt in 250L..4000L) {
            pendingFrontSideFrames++
        } else {
            pendingFrontSideAmount = front.amount
            pendingFrontSideFrames = 1
        }
        pendingFrontSideAt = now

        // Front serials are a face-specific cue. Two consecutive frames are
        // sufficient when serial + front-template + colour all agree; otherwise
        // retain the three-frame confirmation for generic template-only evidence.
        val requiredFrames = if (serialConfirmsFront) 2 else 3
        if (pendingFrontSideFrames < requiredFrames) return false
        return switchScannerSide(
            false,
            if (serialConfirmsFront && knownReverseAmount != null)
                "front-serial-same-note-confirmed-over-2-frames"
            else "front-template-dominates-reverse-over-3-frames",
            front
        )
    }

    /**
     * Switch as soon as one OCR frame contains the complete reverse-face signature
     * or a unique SBP reverse-landmark cue. Requiring a second successful OCR frame
     * made real notes stall because CameraX uses KEEP_ONLY_LATEST and can drop
     * intervening frames while OCR runs.
     */
    private fun confirmReverseSideFromTemplate(
        reverseMatch: NoteImageMatcher.Match?,
        frontMatch: NoteImageMatcher.Match?,
        dominant: ColorClassifier.C?,
        sameNoteAmount: Int? = null
    ): Boolean {
        if (reverseScannerEnabled) return false
        val candidate = reverseMatch?.takeIf { match ->
            val returningSameNote = sameNoteAmount != null && match.amount == sameNoteAmount
            val templateIsUsable = match.strong ||
                (returningSameNote && match.confidence >= 0.94f && match.margin >= -0.005f)
            val faceAdvantage = if (returningSameNote) 0.010f else 0.018f
            match.side == "reverse" && templateIsUsable && match.amount in reverseSupportedAmounts &&
                dominant != null && ColorClassifier.compatible(match.amount, dominant) &&
                (frontMatch == null || match.confidence >= frontMatch.confidence + faceAdvantage)
        }
        if (candidate == null) {
            pendingVisualReverseAmount = null
            pendingVisualReverseFrames = 0
            pendingVisualReverseAt = 0L
            return false
        }
        val now = SystemClock.elapsedRealtime()
        if (pendingVisualReverseAmount == candidate.amount &&
            now - pendingVisualReverseAt in 250L..4000L) {
            pendingVisualReverseFrames++
        } else {
            pendingVisualReverseAmount = candidate.amount
            pendingVisualReverseFrames = 1
        }
        pendingVisualReverseAt = now
        if (pendingVisualReverseFrames < 3) return false
        pendingVisualReverseAmount = null
        pendingVisualReverseFrames = 0
        pendingVisualReverseAt = 0L
        val reason = if (sameNoteAmount == candidate.amount) {
            "reverse-template-same-note-return-confirmed-over-3-frames"
        } else {
            "reverse-template-and-colour-confirmed-over-3-frames"
        }
        val switched = switchScannerSide(true, reason, candidate)
        if (switched) lastReverseVisualAt = now
        return switched
    }

    private fun confirmReverseSideFromText(
        hasReverseFaceText: Boolean,
        match: NoteImageMatcher.Match?
    ): Boolean {
        if (!hasReverseFaceText) {
            pendingReverseSideFrames = 0
            pendingReverseSideAt = 0L
            return false
        }
        val now = SystemClock.elapsedRealtime()
        lastReverseFaceTextAt = now
        if (reverseScannerEnabled) return false
        pendingReverseSideFrames = 1
        pendingReverseSideAt = now
        return switchScannerSide(true, "complete-reverse-face-print-markers", match)
    }

    private fun hasReverseFaceText(
        pieces: List<DenominationParser.Piece>,
        hints: DenominationParser.Hints,
        amount: Int?,
        imageMatch: NoteImageMatcher.Match?,
        referenceMatch: BanknoteReferenceData.Match? = null,
        dominant: ColorClassifier.C? = null,
        colour: ColorClassifier.Result? = null
    ): Boolean {
        // These multi-word landmark names are specific reverse-face print cues from
        // SBP's official banknote descriptions and can confirm the reverse face even
        // when the generic heading is partially missed by OCR.
        if (referenceMatch?.side == "reverse") return true
        val words = pieces.map { it.text.uppercase().filter { ch -> ch.isLetter() } }
        val hasBank = words.any { it.contains("BANK") || it.endsWith("ANK") }
        val hasPakistan = words.any { it.contains("PAKISTAN") || it.contains("ISTAN") || it.contains("KISTAN") }
        val hasRupees = words.any { it.contains("RUPEE") || it.contains("UPEES") || it.contains("UPEE") }
        val hasState = words.any { it.contains("STATE") || it.contains("TATE") || it.contains("STAT") }
        val denominationWords = hints.thousand || hints.hundred || hints.five || hints.one || hints.twenty || hints.ten ||
            words.any { it.contains("FIFTY") || it.contains("TWENTY") || it == "TEN" || it.contains("FIVE") || it.contains("ONE") }
        val hasDenomination = denominationWords || amount != null

        // The reverse face prints "STATE BANK OF PAKISTAN" and the amount in
        // English. On Redmi/Xiaomi frames OCR often drops BANK while still reading
        // STATE, PAKISTAN, the denomination words and RUPEES. Treat that complete
        // combination as reverse-face evidence; otherwise the scanner remains in
        // front mode and appears to stop when the note is turned over.
        val reverseHeading = hasPakistan && (hasState || hasBank)
        val reverseTextCore = hasPakistan && hasRupees && hasDenomination
        if (reverseTextCore && (hasState || hasBank)) return true

        // A partially read heading can be enough one frame earlier when it is
        // corroborated by a reverse-face sample, a compatible colour, and an
        // amount that agrees with the visual candidate. This helps reverse scans
        // announce promptly without trusting serial numbers or a near-tied sample.
        val goodColour = colour != null && colour.coloured >= 0.22f &&
            colour.dominantCoverage >= 0.14f && colour.brightness >= 24f &&
            colour.sharpness >= 5.5f
        val sampleAgrees = imageMatch?.side == "reverse" && imageMatch.confidence >= 0.94f &&
            imageMatch.margin > 0f && dominant != null &&
            ColorClassifier.compatible(imageMatch.amount, dominant) &&
            (amount == imageMatch.amount ||
                (amount != null && ColorClassifier.resolve(amount, dominant) == imageMatch.amount))
        if (reverseHeading && hasDenomination && goodColour && sampleAgrees) return true

        // If a reverse template corroborates the entire country/currency/value
        // signature, tolerate a missed word from the heading.
        return reverseTextCore && imageMatch?.side == "reverse" &&
            imageMatch.confidence >= 0.90f &&
            (dominant == null || ColorClassifier.compatible(imageMatch.amount, dominant))
    }

    private fun looksLikeBanknote(
        hints: DenominationParser.Hints,
        amount: Int?,
        dominant: ColorClassifier.C?,
        imageMatch: NoteImageMatcher.Match?,
        colour: ColorClassifier.Result?
    ): Boolean {
        val denominationWords = hints.thousand || hints.hundred || hints.five || hints.one || hints.twenty || hints.ten
        val templateIsStrong = imageMatch?.strong == true
        val templateMatchesColour = templateIsStrong && dominant != null &&
            ColorClassifier.compatible(imageMatch!!.amount, dominant)
        val goodColourSample = colour != null && colour.coloured >= 0.22f &&
            colour.dominantCoverage >= 0.16f && colour.brightness >= 28f

        // Text context plus a strong matching template is reliable enough to start.
        val textAndTemplateAgree = hints.context && denominationWords && amount != null &&
            imageMatch != null && amount == imageMatch.amount && templateIsStrong &&
            (dominant == null || ColorClassifier.compatible(amount, dominant))

        // The front side is Urdu-heavy, so Latin OCR may miss the wording. Use a
        // strict strong-template + note-colour combination, not a loose 0.90 match.
        val frontTemplateAndColour = imageMatch?.side == "front" && templateMatchesColour && goodColourSample
        val reverseTemplateAndColour = imageMatch?.side == "reverse" && templateMatchesColour && goodColourSample
        // Do not let words printed on unrelated objects plus a matching colour
        // activate the scanner. Banknote text must have a strong, denomination-
        // matching visual template; reverse text signatures are handled separately.
        return textAndTemplateAgree || frontTemplateAndColour || reverseTemplateAndColour
    }

    private fun clearNoteRecognitionState() {
        votes.clear()
        emptyFrames = 0
        lastBanknoteEvidenceAt = 0L
        lastAnnounced = null
        vetoAmount = null
        vetoCount = 0
        fbClass = null
        fbCount = 0
        nullStreak = 0
        rotIdx = 0
        tiltIdx = 0
        memThousand = 0L; memFive = 0L; memOne = 0L
        memHundred = 0L; memTen = 0L; memTwenty = 0L
        pendingFrontSideAmount = null
        pendingFrontSideFrames = 0
        pendingFrontSideAt = 0L
        pendingFrontSerialFrames = 0
        pendingFrontSerialAt = 0L
        pendingReverseSideFrames = 0
        pendingReverseSideAt = 0L
        pendingVisualReverseAmount = null
        pendingVisualReverseFrames = 0
        pendingVisualReverseAt = 0L
        lastReverseFaceTextAt = 0L
        lastReverseVisualAt = 0L
        resultCard.visibility = View.GONE
    }

    // Keep both face candidates through OCR processing; do not let a slightly
    // higher wrong-face score hide a useful candidate for the opposite face.
    private fun matchSelectedSide(image: Image, rotationDegrees: Int): NoteImageMatcher.FaceMatches? =
        NoteImageMatcher.matchBothFaces(this, image, rotationDegrees)

    private fun matchSelectedSide(bitmap: Bitmap, rotationDegrees: Int): NoteImageMatcher.FaceMatches =
        NoteImageMatcher.matchBothFaces(this, bitmap, rotationDegrees)

    private fun handleText(
        text: Text,
        extra: Int,
        w: Int,
        h: Int,
        colour: ColorClassifier.Result?,
        tilt: Int?,
        enhanced: Boolean = false,
        faceMatches: NoteImageMatcher.FaceMatches? = null
    ) {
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
        val result = DenominationParser.analyze(pieces, minNumeral = (0.10f * side).toInt())
        val hints = DenominationParser.hints(pieces, minSize = (0.03f * side).toInt().coerceAtLeast(14))
        val referenceMatch = BanknoteReferenceData.match(this, pieces)
        // Official SBP landmark data takes priority when OCR sees a unique reverse-side
        // landmark. The original templates remain a fallback when no data cue matches.
        val scanAmount = referenceMatch?.amount ?: result.amount
        val dom = if (colour != null && colour.dominant != null && ColorClassifier.reliable(colour.dominant, colour.meanHue)) colour.dominant else null
        val frontMatch = faceMatches?.front
        val reverseMatch = faceMatches?.reverse
        // Reverse has a distinctive English heading, denomination words, or an
        // official SBP landmark cue. Front has Urdu printing.
        val reverseFaceText = hasReverseFaceText(pieces, hints, scanAmount, reverseMatch, referenceMatch, dom, colour)
        // A serial-looking OCR token can occur on the wrong face or in background text.
        // A front serial must be paired with a credible front template and matching
        // note colour. Do not require that template to outscore the reverse template:
        // some devices produce near-tied face scores for a correctly presented front.
        val rawFrontSerialEvidence = !reverseFaceText && hasFrontSerialEvidence(pieces)
        val frontBeatsReverse = frontMatch != null &&
            (reverseMatch == null || frontMatch.confidence >= reverseMatch.confidence + 0.018f)
        val frontSerialEvidence = rawFrontSerialEvidence && frontMatch != null &&
            frontMatch.confidence >= 0.94f &&
            // A readable serial is front-face-specific. If colour is temporarily
            // unavailable, retain it only with a high-confidence front template;
            // a clear incompatible colour still vetoes the face change.
            (dom == null || ColorClassifier.compatible(frontMatch.amount, dom))

        // Do not let an incorrect OCR numeral suppress face switching. In particular,
        // a front-side serial can be misread as a denomination (for example 500),
        // while the reverse template still identifies the same note as 5,000.
        // A readable front serial blocks this path; otherwise template + colour
        // evidence is checked over three separate frames before changing the mode.
        if (tilt == null && !reverseScannerEnabled && !reverseFaceText && !frontSerialEvidence) {
            confirmReverseSideFromTemplate(
                reverseMatch,
                frontMatch,
                dom,
                recentFlipAmountForReverse(dom)
            )
        }

        // Keep both candidates alive. Never let a weak template from the opposite face
        // activate scanning while a different face is selected.
        val imageMatch = when {
            reverseFaceText -> reverseMatch ?: frontMatch
            reverseScannerEnabled -> reverseMatch
            else -> frontMatch
        }
        // If a reverse face was just read successfully, a brief OCR miss and a
        // temporary colour shift must not make the same note disappear. Require
        // the reverse visual candidate to match the last announced denomination;
        // this continuity signal keeps scanning alive but does not create a new
        // amount vote by itself.
        val announcedReverseAmount = lastAnnounced
        val reverseVisualStillMatchesLastNote = reverseScannerEnabled &&
            announcedReverseAmount != null && reverseMatch != null && reverseMatch.side == "reverse" &&
            reverseMatch.amount == announcedReverseAmount && reverseMatch.confidence >= 0.92f &&
            (dom == null || ColorClassifier.compatible(announcedReverseAmount, dom) || reverseMatch.confidence >= 0.965f)
        if (reverseVisualStillMatchesLastNote) lastReverseVisualAt = now
        val recentSameReverseNoteVisual = reverseScannerEnabled &&
            announcedReverseAmount != null && lastReverseVisualAt != 0L && now - lastReverseVisualAt in 0L..7500L &&
            reverseMatch != null && reverseMatch.side == "reverse" &&
            reverseMatch.amount == announcedReverseAmount && reverseMatch.confidence >= 0.90f &&
            (dom == null || ColorClassifier.compatible(announcedReverseAmount, dom) || reverseMatch.confidence >= 0.965f)

        val activeFaceMatch = if (reverseScannerEnabled) reverseMatch else if (frontBeatsReverse) frontMatch else null
        val reverseVisualCandidate = !reverseScannerEnabled && reverseMatch?.strong == true &&
            scanAmount != null && scanAmount == reverseMatch.amount &&
            dom != null && ColorClassifier.compatible(reverseMatch.amount, dom)
        val reliableFrontSerial = frontSerialEvidence && frontMatch != null &&
            frontMatch.confidence >= 0.94f && frontMatch.amount in reverseSupportedAmounts

        val banknoteEvidence = reverseFaceText || recentSameReverseNoteVisual ||
            reliableFrontSerial || reverseVisualCandidate ||
            looksLikeBanknote(hints, scanAmount, dom, activeFaceMatch, colour)

        // A full reverse-side signature or a serial plus a credible front template
        // is sufficient to start scanning immediately. Template-only evidence still
        // needs a genuinely strong match.
        val strongBanknoteEvidence = reverseFaceText || reliableFrontSerial || (scanAmount != null && imageMatch != null &&
            scanAmount == imageMatch.amount && imageMatch.strong &&
            dom != null && ColorClassifier.compatible(scanAmount, dom))
        if (banknoteEvidence) {
            if (!noteInView && lastBanknoteEvidenceAt != 0L &&
                now - lastBanknoteEvidenceAt > 900L) notePresenceFrames = 0
            notePresenceFrames++
            noteAbsenceFrames = 0
            lastBanknoteEvidenceAt = now
            nullStreak = 0
            if (!noteInView && (strongBanknoteEvidence || notePresenceFrames >= 2)) {
                noteInView = true
                ErrorLog.setBanknotePresent(true)
                statusText.text = "Scanning…"
                // Re-meter focus and exposure on the banknote as soon as it is
                // confirmed. The camera-start focus lock may have targeted the
                // background before the user placed the note in view.
                runOnUiThread {
                    if (noteInView && previewView.width > 0 && previewView.height > 0) {
                        focusAt(previewView.width / 2f, previewView.height / 2f)
                    }
                }
                ErrorLog.info(this, "Scan state", "banknote detected; scanning resumed")
            }
        } else if (tilt == null) {
            noteAbsenceFrames++
            if (!noteInView && noteAbsenceFrames >= 3) notePresenceFrames = 0
            nullStreak++
            if (nullStreak % 2 == 0) rotIdx = (rotIdx + 1) % rotSeq.size
            // Extra tilt OCR is expensive and can create noise on an empty view.
            // Start assisted rotations only after a banknote has been established.
            if (noteInView && nullStreak >= 2 && nullStreak % 3 == 2) tryTilt(colour)
            // Camera motion can briefly move the note outside the OCR/color crop.
            // Require a continuous no-evidence interval before clearing the active
            // note, while still allowing a new note to resume scanning immediately.
            val reverseGraceMs = if (reverseScannerEnabled) 7500L else 3000L
            val requiredAbsenceFrames = if (reverseScannerEnabled) 5 else 3
            val noEvidenceLongEnough = lastBanknoteEvidenceAt != 0L &&
                now - lastBanknoteEvidenceAt >= reverseGraceMs
            if (noteInView && noteAbsenceFrames >= requiredAbsenceFrames && noEvidenceLongEnough) {
                if (reverseScannerEnabled && lastAnnounced != null) {
                    removedReverseAmountForFront = lastAnnounced
                    removedReverseAmountAt = SystemClock.elapsedRealtime()
                }
                noteInView = false
                ErrorLog.setBanknotePresent(false)
                beeper.stop()
                clearNoteRecognitionState()
                notePresenceFrames = 0
                noteAbsenceFrames = 0
                lastLogKey = ""
                lastDecisionLogKey = ""
                lastDecisionLogAt = 0L
                statusText.text = "Show a banknote to scan"
                ErrorLog.info(this, "Scan state", "banknote removed; scanning paused")
                if (settings.calculateAllNotesWithTts && currentScannedAmount != null) {
                    completeCurrentNote(after = {
                        if (scanning && !noteInView) statusText.text = "Show a banknote to scan"
                        handler.postDelayed(hideResult, 3000)
                    })
                }
            }
            // Keep the camera preview alive to detect a returning note, but do not
            // process, announce, or log other objects and unrelated text.
            return
        } else if (!banknoteEvidence) {
            // Tilt OCR is auxiliary; it must not re-enable processing for a frame
            // that does not itself contain banknote evidence.
            return
        }
        if (!noteInView) return

        if (tilt == null && confirmReverseSideFromText(reverseFaceText || reverseVisualCandidate, reverseMatch)) return
        if (tilt == null && !reverseFaceText && confirmFrontSideFromEvidence(
                frontMatch, reverseMatch, if (frontSerialEvidence) null else scanAmount,
                dom, banknoteEvidence, frontSerialEvidence
            )) return
        val why = if (tilt == null) Diagnosis.why(camMeta, colour, pieces.isEmpty(), hints.context, scanAmount != null) else ""
        if (tilt == null && !enhanced) {
            val cat = Diagnosis.category(why)
            reasonCounts[cat] = (reasonCounts[cat] ?: 0) + 1
            framesSeen++
        }
        var note = if (frontSerialEvidence) "front-serial-evidence " else ""
        if (recentSameReverseNoteVisual) note += "same-reverse-note-continuity "
        if (referenceMatch != null) {
            note += "sbp-reference(${referenceMatch.amount};${referenceMatch.landmark};${referenceMatch.cue}) "
        }
        var amount = scanAmount
        val carriedFlipAmount = if (!reverseScannerEnabled && frontSerialEvidence) {
            recentRemovedReverseAmount(dom)
        } else null
        if (carriedFlipAmount != null) {
            // The same note was just recognised from its reverse face. The front
            // serial confirms the face change; reuse that note's denomination instead
            // of treating serial digits such as 500 as a new denomination.
            amount = carriedFlipAmount
            note += "front-side-flip-reuse($carriedFlipAmount) "
        }
        if (reverseScannerEnabled && (amount == null || amount !in reverseSupportedAmounts)) amount = null
        val colourFrac = if (dom != null && colour != null) colour.fractionOf(dom) else 0f
        val fresh = ArrayList<Vote>()
        // A standalone, exact denomination numeral can be trusted from one frame
        // only when a separate banknote-face cue has already validated the note
        // (reverse-face print signature or front serial + face template) and the
        // note colour independently agrees. This covers Urdu-heavy front faces
        // where ML Kit may read the value but miss all English denomination words.
        val amountBeforeColourCorrection = amount
        val standaloneAmountNumeral = amountBeforeColourCorrection != null && pieces.any { piece ->
            piece.size >= (0.10f * side).toInt() &&
                piece.text.trim().all { it.isDigit() || it == ',' || it == '.' } &&
                piece.text.filter { it.isDigit() } == amountBeforeColourCorrection.toString()
        }
        val strongColourForAmount = amountBeforeColourCorrection != null && dom != null && colour != null &&
            ColorClassifier.compatible(amountBeforeColourCorrection, dom) && colour.coloured >= 0.20f &&
            colour.brightness >= 50f && colour.sharpness >= 6f
        val singleFrameNoteBackedNumber = !result.confirmed && standaloneAmountNumeral &&
            (reverseFaceText || reliableFrontSerial || recentSameReverseNoteVisual) &&
            strongColourForAmount
        if (carriedFlipAmount != null) {
            // One confirmed reverse-face result plus the front serial forms a
            // same-note continuity cue. It still needs a second camera frame.
            fresh.add(Vote(carriedFlipAmount, 2, 'P', now))
        }

        if (amount != null && !result.confirmed && dom != null && colourFrac >= 0.6f) {
            val fixed = ColorClassifier.resolve(amount, dom)
            if (fixed != null && fixed != amount) {
                note += "colour-corrected($amount->$fixed) "
                amount = fixed
            }
        }

        // A strong, colour-compatible visual template can overrule a conflicting
        // OCR numeral. OCR sometimes reads decorative digits/serial numbers as the
        // denomination, especially on Redmi camera frames.
        val sideDecision = when {
            imageMatch == null -> "no-template-candidate"
            imageMatch.strong -> "strong-${imageMatch.side}-candidate"
            else -> "${imageMatch.side}-candidate-awaiting-temporal-confirmation"
        }
        val strongImageAmount = imageMatch?.takeIf {
            it.strong && dom != null && ColorClassifier.compatible(it.amount, dom) &&
                (!reverseScannerEnabled || (it.side == "reverse" && it.amount in reverseSupportedAmounts))
        }?.amount
        if (strongImageAmount != null && amount != null && amount != strongImageAmount && referenceMatch == null) {
            note += "image-overruled-ocr($amount->$strongImageAmount) "
            amount = null
            vetoAmount = null
            vetoCount = 0
        }

        if (amount != null) {
            // ML Kit OCR returns much less frequently than the reference app's
            // on-device TFLite classifier. A confirmed denomination accompanied
            // by banknote wording (BANK / PAKISTAN / RUPEES / THOUSAND) is a
            // complete OCR result and may be announced without waiting for a
            // second slow OCR callback.
            val contextConfirmsAmount = result.confirmed && hints.context &&
                (dom == null || ColorClassifier.compatible(amount, dom))
            var weight = when {
                contextConfirmsAmount || singleFrameNoteBackedNumber -> 4
                result.confirmed -> 3
                else -> 1
            }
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
            if (contextConfirmsAmount || singleFrameNoteBackedNumber) {
                fresh.add(Vote(amount, 1, 'X', now))
                if (singleFrameNoteBackedNumber) note += "single-frame-number+face+colour "
            }
        }

        var colourAmount: Int? = null
        if (colour != null && dom != null && hints.context) {
            val ca = ColorClassifier.amountFor(dom, hints, colourFrac)
            if (ca != null && (!reverseScannerEnabled || ca.first in reverseSupportedAmounts)) {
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
            if (wordAmount != null && (!reverseScannerEnabled || wordAmount in reverseSupportedAmounts)) {
                val wordContextConfirmsAmount = hints.context &&
                    (dom == null || ColorClassifier.compatible(wordAmount, dom))
                val wgt = when {
                    wordContextConfirmsAmount -> 3
                    dom != null && !ColorClassifier.compatible(wordAmount, dom) -> 1
                    else -> 2
                }
                fresh.add(Vote(wordAmount, wgt, 'W', now))
                if (wordContextConfirmsAmount) fresh.add(Vote(wordAmount, 1, 'X', now))
                note += "words "
            }
        }

        if (tilt == null && colour != null) {
            if (colour.brightness > 205f) overCount++ else overCount = 0
            if (!torchOn && overCount >= 5 && !exposureLowered) adjustExposure(true)
            else if (exposureLowered && colour.brightness < 110f) adjustExposure(false)
        }

        // Do not announce a denomination from colour alone. Similar banknote colours,
        // lighting and camera white-balance can otherwise create false positives.
        fbClass = null
        fbCount = 0


        if (imageMatch?.strong == true &&
            dom != null && ColorClassifier.compatible(imageMatch.amount, dom) &&
            (referenceMatch == null || referenceMatch.amount == imageMatch.amount) &&
            (!reverseScannerEnabled || (imageMatch.side == "reverse" && imageMatch.amount in reverseSupportedAmounts))
        ) {
            // Keep image evidence independent from OCR: a conflicting OCR reading
            // must not discard a strong match. decide() still requires confirmation
            // across distinct camera-analysis frames before speaking.
            fresh.add(Vote(imageMatch.amount, 3, 'I', now))
            note += "image-template(${imageMatch.amount};${imageMatch.side};${"%.2f".format(imageMatch.confidence)}) "
        }
        // Once OCR has identified a reverse-side denomination, use repeated
        // same-note template matches plus matching banknote colour as a continuity
        // vote. This lets a stable reverse face be re-announced when OCR misses a
        // few text frames; it cannot establish a new amount on its own.
        if (reverseVisualStillMatchesLastNote && dom != null && colour != null &&
            colour.brightness >= 18f && colour.coloured >= 0.16f &&
            ColorClassifier.compatible(lastAnnounced!!, dom)) {
            fresh.add(Vote(lastAnnounced!!, 2, 'I', now))
            note += "reverse-same-note-visual-vote(${lastAnnounced}) "
        }

        if (referenceMatch != null &&
            (!reverseScannerEnabled || referenceMatch.amount in reverseSupportedAmounts) &&
            (dom == null || ColorClassifier.compatible(referenceMatch.amount, dom))) {
            // The reference-data vote is primary; templates are retained only as a
            // corroborating fallback when they agree with the official cue.
            fresh.add(Vote(referenceMatch.amount, 3, 'D', now))
        }

        if (ErrorLog.enabled(this)) {
            val key = "${noteSide()}|$scanAmount|$amount|$dom|$colourAmount|$note|${imageMatch?.side}|${imageMatch?.confidence}|${Diagnosis.category(why)}"
            if (key != lastLogKey) {
                lastLogKey = key
                ErrorLog.info(
                    this, "Scan",
                    "read=${result.amount} used=$amount confirmed=${result.confirmed} rot=$rotLabel colour=${dom ?: "unclear"} " +
                        "mix=[${colour?.describe() ?: "n/a"}] context=${hints.context} colourAmount=$colourAmount " +
                        "noteSide=${noteSide()} reverseMode=$reverseScannerEnabled sideDecision=$sideDecision sideConfirm=high-confidence+note-evidence " +
                        "candidate=${imageMatch?.let { "${it.amount}/${it.side}@${"%.3f".format(it.confidence)} margin=${"%.3f".format(it.margin)} strong=${it.strong}" } ?: "none"} " +
                        "faces=[front=${frontMatch?.let { "${it.amount}@${"%.3f".format(it.confidence)}" } ?: "none"};" +
                        "reverse=${reverseMatch?.let { "${it.amount}@${"%.3f".format(it.confidence)}" } ?: "none"}] " +
                        "note=${note.trim()} cam=[${camMeta?.describe() ?: "n/a"}] why=$why  text=" +
                        pieces.take(14).joinToString { "${it.text}(${it.size};r=${"%.1f".format(it.ratio)})" }
                )
            }
        }

        if (tilt == null) {
            if (scanAmount != null) nullStreak = 0 else {
                nullStreak++
                if (nullStreak % 2 == 0) rotIdx = (rotIdx + 1) % rotSeq.size
                // Extra tilt OCR is expensive and can create noise on an empty view.
            // Start assisted rotations only after a banknote has been established.
            if (noteInView && nullStreak >= 2 && nullStreak % 3 == 2) tryTilt(colour)
            }
        }

        if (fresh.isEmpty()) {
            if (tilt == null) {
                emptyFrames++
                if (emptyFrames == 6 && settings.calculateAllNotesWithTts) completeCurrentNote()
                if (emptyFrames >= 6) {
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
        decide()
    }

    private fun logDecisionWait(key: String, message: String) {
        if (!noteInView || !ErrorLog.enabled(this)) return
        val now = SystemClock.elapsedRealtime()
        if (key == lastDecisionLogKey && now - lastDecisionLogAt < 1800L) return
        lastDecisionLogKey = key
        lastDecisionLogAt = now
        ErrorLog.info(this, "Decision", message)
    }

    private fun decide() {
        val nowMs = SystemClock.elapsedRealtime()
        // The reference SDK can classify camera frames with TFLite in a 500ms
        // buffer. This app currently uses ML Kit OCR, whose callback cadence is
        // slower; applying the same 500-800ms window drops otherwise valid votes
        // before a second OCR frame can confirm them. Keep weaker readings briefly
        // across realistic OCR intervals; number+banknote-word, word+context, or
        // exact-number+independent-face+colour results can be announced from one frame.
        val window = maxOf(3500L, (avgFrameMs * 6).toLong()).coerceAtMost(8000L)
        votes.removeAll { nowMs - it.at > window }
        if (votes.isEmpty()) return
        val sums = HashMap<Int, Int>()
        for (v in votes) sums[v.amount] = (sums[v.amount] ?: 0) + v.weight
        val ranked = sums.entries.sortedByDescending { it.value }
        val top = ranked[0]
        val second = if (ranked.size > 1) ranked[1].value else 0

        if (top.value < 3 || top.value <= second) {
            logDecisionWait("weak:${top.key}:${top.value}:$second", "waiting amount=${top.key} score=${top.value} runnerUp=$second reason=insufficient-or-tied-votes")
            return
        }

        val best = top.key
        // Require the same candidate in at least two distinct camera-analysis frames.
        // Multiple signals extracted from one frame are not independent confirmation.
        val bestVotes = votes.filter { it.amount == best }
        val supportingFrames = bestVotes.asSequence()
            .filter { it.source != 'F' }
            .map { it.at }
            .distinct()
            .count()
        // A fully confirmed OCR amount (weight 4 means strong numeral plus matching
        // banknote colour) can be announced from one frame when another independent
        // cue for that same amount is present in that exact frame. We still require
        // two frames for weaker or single-source readings.
        val strongNumberFrames = bestVotes.asSequence()
            .filter { it.source == 'N' && it.weight >= 4 }
            .map { it.at }
            .toSet()
        val corroboratingFrames = bestVotes.asSequence()
            .filter { it.source == 'C' || it.source == 'D' || it.source == 'I' || it.source == 'P' || it.source == 'X' }
            .map { it.at }
            .toSet()
        val strongWordFrames = bestVotes.asSequence()
            .filter { it.source == 'W' && it.weight >= 3 }
            .map { it.at }
            .toSet()
        val strongSingleFrameConsensus =
            strongNumberFrames.any { it in corroboratingFrames } ||
            strongWordFrames.any { it in corroboratingFrames }
        if (supportingFrames < 2 && !strongSingleFrameConsensus) {
            logDecisionWait("frames:$best:$supportingFrames", "waiting amount=$best score=${top.value} supportingFrames=$supportingFrames reason=needs-independent-frame-or-strong-same-frame-cue")
            return
        }
        val now = SystemClock.elapsedRealtime()

        if (best == lastAnnounced && now - lastFinishedAt < 2000) return
        val fromNumber = votes.any { it.amount == best && (it.source == 'N' || it.source == 'W') }
        val fromColour = votes.any { it.amount == best && it.source == 'C' }
        val fromFallback = votes.any { it.amount == best && it.source == 'F' }
        val fromImage = votes.any { it.amount == best && it.source == 'I' }
        val fromPriorNote = votes.any { it.amount == best && it.source == 'P' }
        val source = when {
            fromNumber && fromColour && fromImage -> "number+colour+image"
            fromNumber && fromPriorNote -> "number+same-note-continuity"
            fromNumber && fromColour -> "number+colour"
            fromNumber && fromImage -> "number+image"
            fromColour && fromImage -> "colour+image"
            fromFallback && !fromNumber -> "colour-fallback"
            fromImage && !fromNumber && !fromColour -> "image-template"
            fromColour -> "colour"
            else -> "number"
        }
        votes.clear()
        memThousand = 0L; memFive = 0L; memOne = 0L; memHundred = 0L; memTen = 0L; memTwenty = 0L
        ErrorLog.info(this, "Decision", "accepted amount=$best source=$source score=${top.value} supportingFrames=$supportingFrames strongSingleFrame=$strongSingleFrameConsensus")
        // Set lastAnnounced only once the beep callback actually reaches the speech path.
        beeper.playThen {
            lastAnnounced = best
            announce(best, source)
        }
    }

    private fun announce(amount: Int, source: String) {
        handler.removeCallbacks(hideResult)
        if (!reverseScannerEnabled && removedReverseAmountForFront == amount &&
            SystemClock.elapsedRealtime() - removedReverseAmountAt <= 25_000L) {
            removedReverseAmountForFront = null
            removedReverseAmountAt = 0L
        }
        val calculatorEnabled = settings.calculateAllNotesWithTts
        val pending = if (calculatorEnabled) currentScannedAmount else null

        val speakCurrentAmount: () -> Unit = {
            currentScannedAmount = if (calculatorEnabled) amount else null
            val language = if (settings.ttsDefault) settings.ttsLang else settings.voiceLang
            val text = Phrases.amount(amount, language)
            statusText.text = text
            resultText.text = "Rs $amount"
            resultCard.contentDescription = text
            try {
                val bmp: Bitmap? = previewView.bitmap
                if (bmp != null) {
                    val small = Bitmap.createScaledBitmap(
                        bmp,
                        (bmp.width / 4).coerceAtLeast(1),
                        (bmp.height / 4).coerceAtLeast(1),
                        true
                    )
                    resultImage.setImageBitmap(small)
                    if (small !== bmp) bmp.recycle()
                }
            } catch (e: Throwable) {
                ErrorLog.error(this, "Snapshot", e)
            }
            resultCard.visibility = View.VISIBLE
            ErrorLog.info(
                this, "Announce",
                "amount=$amount source=$source calculator=$calculatorEnabled requestedTts=${settings.ttsDefault} " +
                    "voiceRoute=${if (settings.ttsDefault) "android-tts" else "recorded-with-tts-fallback"} " +
                    "voice=${settings.voice}/${settings.voiceLang} speed=${if (settings.ttsDefault) settings.ttsSpeed else settings.voiceSpeed} " +
                    "lang=${settings.ttsLang} cam=[${camMeta?.describe() ?: "n/a"}]"
            )
            lastFinishedAt = SystemClock.elapsedRealtime()
            speaker.speakAmount(amount, settings.ttsDefault, settings.voice) {
                lastFinishedAt = SystemClock.elapsedRealtime()
                if (!calculatorEnabled) {
                    handler.removeCallbacks(hideResult)
                    handler.postDelayed(hideResult, 3000)
                }
            }
        }

        if (calculatorEnabled && pending != null && pending != amount) {
            completeCurrentNote(after = speakCurrentAmount)
        } else {
            speakCurrentAmount()
        }
    }

    private fun updateCalculatorButtonVisibility() {
        if (!::clearCalculatorButton.isInitialized || !::settings.isInitialized) return
        val enabled = settings.calculateAllNotesWithTts
        clearCalculatorButton.visibility = if (enabled) View.VISIBLE else View.GONE
        val language = if (settings.ttsDefault) settings.ttsLang else settings.voiceLang
        clearCalculatorButton.text = if (language == "ur") "تمام حساب شدہ نوٹ صاف کریں" else "Clear All Calculated Notes"
    }

    private fun clearCalculatorResults() {
        cumulativeScannedTotal = 0
        cumulativeNoteCount = 0
        currentScannedAmount = null
        handler.removeCallbacks(hideResult)
        speaker.stop()
        votes.clear()
        lastAnnounced = null
        emptyFrames = 0
        statusText.text = if (noteInView) "Scanning…" else "Show a banknote to scan"
        resultCard.visibility = View.GONE
        updateCalculatorButtonVisibility()
        ErrorLog.info(this, "Calculator", "All calculated notes cleared")
    }

    private fun completeCurrentNote(after: (() -> Unit)? = null) {
        val amount = currentScannedAmount
        if (amount == null) {
            after?.invoke()
            return
        }
        currentScannedAmount = null
        cumulativeScannedTotal += amount
        cumulativeNoteCount += 1
        val language = if (settings.ttsDefault) settings.ttsLang else settings.voiceLang
        val totalMessage = Phrases.total(cumulativeScannedTotal, language)
        statusText.text = totalMessage
        resultText.text = "Total: Rs $cumulativeScannedTotal"
        resultCard.contentDescription = totalMessage
        resultCard.visibility = View.VISIBLE
        ErrorLog.info(
            this,
            "Cumulative total",
            "note=$amount notes=$cumulativeNoteCount total=$cumulativeScannedTotal language=$language"
        )
        lastFinishedAt = SystemClock.elapsedRealtime()
        speaker.say(Phrases.totalEn(cumulativeScannedTotal), Phrases.totalUr(cumulativeScannedTotal), {
            lastFinishedAt = SystemClock.elapsedRealtime()
            handler.removeCallbacks(hideResult)
            if (after != null) {
                after.invoke()
            } else {
                handler.postDelayed(hideResult, 3000)
            }
        }, language)
    }

}
