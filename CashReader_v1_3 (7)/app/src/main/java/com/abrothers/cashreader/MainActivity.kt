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
import java.io.File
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
    private lateinit var noteGlow: View

    private lateinit var settings: AppSettings
    private lateinit var speaker: Speaker
    private lateinit var updates: UpdateManager
    private lateinit var executor: ExecutorService
    private val handler = Handler(Looper.getMainLooper())
    private val recognizer = TextRecognition.getClient(TextRecognizerOptions.DEFAULT_OPTIONS)

    private var provider: ProcessCameraProvider? = null
    private var camera: Camera? = null
    private var torchOn = false
    private var scanning = false
    private var startAttempts = 0

    private class Vote(val amount: Int, val strong: Boolean, val source: Char, val at: Long, val backed: Boolean = false)

    private val votes = ArrayDeque<Vote>()
    private var lastAnnounced: Int? = null
    private var heldSerial: String? = null
    private var lastSerial: String? = null
    private var lastSerialAt = 0L
    private var doubtAt = 0L
    private var zoomTick = 0
    private var longerSeenAt = 0L
    private val LONGER_THAN_TEN = Regex("1[0O][0-9OoDQIl|]")
    private var zoomIdx = 0
    private var unfocusedRun = 0
    private var lastPictureAt = 0L
    private var lastModelAt = 0L
    private var lastSideAt = 0L
    @Volatile private var sideBusy = false
    @Volatile private var useModel2 = false
    private val modelThread: ExecutorService = Executors.newSingleThreadExecutor()
    @Volatile private var modelBusy = false
    @Volatile private var matching = false
    private var readAmount = 0
    private var readAmountAt = 0L
    private var lastMissLogAt = 0L
    private val learnedThisRun = HashSet<String>()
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
        noteGlow.visibility = View.GONE
        if (scanning) statusText.text = "Scanning…"
    }
    private var enhIdx = 0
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
        noteGlow = findViewById(R.id.noteGlow)

        settings = AppSettings(this)
        speaker = Speaker(this)
        executor = Executors.newSingleThreadExecutor()
        if (!templatesAsked) {
            templatesAsked = true
            matchThread.execute { loadTemplates() }
        }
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
        useModel2 = NoteModel.supported() && NoteModel.selected(this)
        modelThread.execute {
            try { if (useModel2) NoteModel.load(this) } catch (e: Throwable) { ErrorLog.error(this, "Model", e) }
        }
        torchOn = settings.flashMode == 2
        torchManual = false
        lowLightFrames = 0
        clearButton.visibility = if (settings.calculate) View.VISIBLE else View.GONE
        // The on-screen flashlight button is only for manual use: hidden while the setting is Automatic or Always on.
        flashButton.visibility = if (settings.flashMode == 0) View.VISIBLE else View.GONE
        updates.attach()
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
        noteGlow.visibility = View.GONE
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
        modelThread.shutdown()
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
                exposureLowered = false; overCount = 0; underCount = 0; expIdx = 0
                memThousand = 0L; memFive = 0L; memOne = 0L; memHundred = 0L; memTen = 0L; memTwenty = 0L
                val resolution = try { analysis.resolutionInfo?.resolution?.toString() } catch (e: Throwable) { null }
                startInfo = "build=35 notePictures=${matcher.size()} started analysis=$resolution ois=$oisSupported fps=$fpsRange profile=${DeviceProfile.name()}"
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
        noteGlow.visibility = View.GONE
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
        // The downloaded model replaces the picture matching once it is there.
        if (useModel2 && NoteModel.ready()) lookWithModel() else {
            lookAtPicture(media)
            lookAtUrduSide()
        }
        if ((DeviceProfile.previewOcr || forcePreview) && previewNullCount < 10 && frameCounter++ % 2 == 1) {
            val centre = try { ColorClassifier.analyze(media) } catch (e: Throwable) { ErrorLog.error(this, "Colour", e); null }
            proxy.close()
            runPreviewOcr(centre)
            return
        }
        try {
            val extra = rotSeq[rotIdx]
            val total = (proxy.imageInfo.rotationDegrees + extra) % 360
            // Front side in view but the amount not read yet: every second picture is an enlarged part of the
            // frame (left, right, top, bottom, centre) so the printed number has more pixels.
            val zoom = nullStreak >= 1 && now - lastSerialAt < 3000L && zoomTick++ % 2 == 0
            val enhanced = !zoom && nullStreak >= 3 && nullStreak % 3 == 0
            val bmp: Bitmap? = when {
                zoom -> zoomBitmap(media, zoomIdx++ % 5)
                enhanced -> enhancedBitmap(media, enhIdx++ % 2 == 1)
                else -> null
            }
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
                    handleText(text, extra, w, h, noteColour, if (zoom) 0 else null, bmp != null)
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

    // Note pictures in assets/notes are named "<amount>_<f or b>.jpg".
    private fun loadTemplates() {
        try {
            for (name in assets.list("notes").orEmpty()) {
                val bmp = assets.open("notes/$name").use { android.graphics.BitmapFactory.decodeStream(it) } ?: continue
                val pixels = IntArray(bmp.width * bmp.height)
                bmp.getPixels(pixels, 0, bmp.width, 0, 0, bmp.width, bmp.height)
                val gray = ByteArray(pixels.size) { ((pixels[it] shr 8) and 0xFF).toByte() }
                val parts = name.substringBefore('.').split('_')
                matcher.add(parts[0].toInt(), parts[1], gray, bmp.width, bmp.height)
                anchor.add(name.substringBeforeLast('.'), gray, bmp.width, bmp.height)
                bmp.recycle()
            }
            // Pictures learned on this phone: "<amount>_<side>.png".
            for (file in File(filesDir, "learned").listFiles().orEmpty()) {
                val bmp = android.graphics.BitmapFactory.decodeFile(file.path) ?: continue
                val pixels = IntArray(bmp.width * bmp.height)
                bmp.getPixels(pixels, 0, bmp.width, 0, 0, bmp.width, bmp.height)
                val gray = ByteArray(pixels.size) { ((pixels[it] shr 8) and 0xFF).toByte() }
                val parts = file.nameWithoutExtension.split('_')
                matcher.add(parts[0].toInt(), parts[1], gray, bmp.width, bmp.height, true)
                bmp.recycle()
            }
        } catch (e: Throwable) {
            ErrorLog.error(this, "Templates", e)
        }
    }

    // Compares the camera picture with the stored note pictures, beside the text reading.
    private fun lookAtPicture(img: Image) {
        // Matching uses every core, so it runs only while the text reading has nothing, and not back to back.
        val started = SystemClock.elapsedRealtime()
        if (matching || started - lastPictureAt < 1500L || started - readAmountAt < 1500L) return
        lastPictureAt = started
        matching = true
        try {
            val plane = img.planes[0]
            val buf = plane.buffer
            val step = maxOf(1f, maxOf(img.width, img.height) / 720f)
            val w = (img.width / step).toInt()
            val h = (img.height / step).toInt()
            val half = (step / 2f).toInt()
            val gray = ByteArray(w * h)
            for (y in 0 until h) {
                val y0 = (y * step).toInt()
                val y1 = minOf(img.height - 1, y0 + half)
                for (x in 0 until w) {
                    val x0 = (x * step).toInt()
                    val x1 = minOf(img.width - 1, x0 + half)
                    var sum = 0
                    for (yy in intArrayOf(y0, y1)) for (xx in intArrayOf(x0, x1)) {
                        sum += buf.get(yy * plane.rowStride + xx * plane.pixelStride).toInt() and 0xFF
                    }
                    gray[y * w + x] = (sum / 4).toByte()
                }
            }
            matchThread.execute {
                val began = SystemClock.elapsedRealtime()
                val found = try { matcher.match(gray, w, h) } catch (e: Throwable) { ErrorLog.error(this, "Picture match", e); null }
                handler.post {
                    if (found == null) {
                        val now = SystemClock.elapsedRealtime()
                        if (now - lastMissLogAt > 4000L) {
                            lastMissLogAt = now
                            ErrorLog.info(this, "Picture", "no match, took=${now - began}ms closest=${matcher.closest}")
                        }
                    } else if (scanning && !speaker.busy) {
                        learn(found, gray, w, h)
                        onPicture(found)
                    }
                }
                matching = false
            }
        } catch (e: Throwable) {
            matching = false
            ErrorLog.error(this, "Picture copy", e)
        }
    }

    // Saves the camera's own view of a note, only when the picture match is strong and the text reading
    // said the same amount by itself. One picture per side; learned pictures never teach further ones.
    private fun learn(found: NoteMatcher.Result, gray: ByteArray, w: Int, h: Int) {
        if (!found.strong || !found.teachable() || found.likeness < 0.45f) return
        if (readAmount != found.amount || SystemClock.elapsedRealtime() - readAmountAt > 2500L) return
        val key = "${found.amount}_${found.side}"
        val file = File(File(filesDir, "learned"), "$key.png")
        if (file.exists() || !learnedThisRun.add(key)) return
        matchThread.execute {
            try {
                val flat = matcher.flatten(gray, w, h, found) ?: run { handler.post { learnedThisRun.remove(key) }; return@execute }
                val tw = found.width()
                val th = found.height()
                val pixels = IntArray(tw * th) { val v = flat[it].toInt() and 0xFF; -0x1000000 or (v shl 16) or (v shl 8) or v }
                val bmp = Bitmap.createBitmap(pixels, tw, th, Bitmap.Config.ARGB_8888)
                file.parentFile?.mkdirs()
                file.outputStream().use { bmp.compress(Bitmap.CompressFormat.PNG, 100, it) }
                bmp.recycle()
                matcher.add(found.amount, found.side, flat, tw, th, true)
                ErrorLog.info(this, "Learn", "saved camera picture of $key")
            } catch (e: Throwable) {
                ErrorLog.error(this, "Learn", e)
            }
        }
    }

    // Urdu side: the serial number was seen but no amount, so find the serial again on the shown
    // picture and compare the rest of the note from its position.
    private fun lookAtUrduSide() {
        val now = SystemClock.elapsedRealtime()
        if (sideBusy || now - lastSideAt < 800L || now - lastSerialAt > 3000L || now - readAmountAt < 1200L) return
        lastSideAt = now
        sideBusy = true
        handler.post {
            val bitmap = if (scanning && !speaker.busy && !modelThread.isShutdown) previewView.bitmap else null
            if (bitmap == null) { sideBusy = false; return@post }
            recognizer.process(InputImage.fromBitmap(bitmap, 0))
                .addOnSuccessListener { text -> compareFromSerial(bitmap, text) }
                .addOnFailureListener { sideBusy = false }
        }
    }

    private fun compareFromSerial(bitmap: Bitmap, text: Text) {
        val corners = text.textBlocks.flatMap { it.lines }.firstOrNull { line ->
            val t = line.text.replace(" ", "")
            t.length in 8..12 && t.count { it.isDigit() } >= 6
        }?.cornerPoints
        if (corners == null || corners.size < 4 || modelThread.isShutdown) { sideBusy = false; return }
        modelThread.execute {
            try {
                val w = bitmap.width
                val h = bitmap.height
                val pixels = IntArray(w * h)
                bitmap.getPixels(pixels, 0, w, 0, 0, w, h)
                val gray = ByteArray(pixels.size) { ((pixels[it] shr 8) and 0xFF).toByte() }
                // Corners run clockwise from the top left of the writing.
                val cx = corners.sumOf { it.x } / 4f
                val cy = corners.sumOf { it.y } / 4f
                val dx = (corners[1].x - corners[0].x + corners[2].x - corners[3].x) / 2f
                val dy = (corners[1].y - corners[0].y + corners[2].y - corners[3].y) / 2f
                val found = anchor.match(gray, w, h, cx, cy, kotlin.math.hypot(dx, dy), kotlin.math.atan2(dy, dx))
                if (found != null) handler.post {
                    if (scanning && !speaker.busy) onSide(found.amount, found.likeness, found.lead)
                }
            } catch (e: Throwable) {
                ErrorLog.error(this, "Urdu side", e)
            } finally {
                sideBusy = false
            }
        }
    }

    // Never strong: two agreeing pictures are needed before it is spoken.
    private fun onSide(amount: Int, likeness: Float, lead: Float) {
        val now = SystemClock.elapsedRealtime()
        ErrorLog.info(this, "UrduSide", "amount=$amount likeness=${"%.2f".format(likeness)} lead=${"%.2f".format(lead)}")
        noTextFrames = 0
        emptyFrames = 0
        lastVoteAt = now
        val held = lastAnnounced
        if (held != null && amount != held) doubtAt = now
        votes.add(Vote(amount, false, 'U', now, true))
        while (votes.size > 30) votes.removeFirst()
        decide()
        if (amount == held) repeatHeld()
    }

    private fun lookWithModel() {
        val now = SystemClock.elapsedRealtime()
        if (modelBusy || now - lastModelAt < 350L) return
        lastModelAt = now
        modelBusy = true
        handler.post {
            // The preview picture is upright and in colour, as the model expects.
            val bitmap = if (scanning && !speaker.busy) previewView.bitmap else null
            if (bitmap == null || modelThread.isShutdown) { modelBusy = false; return@post }
            modelThread.execute {
                val found = try { NoteModel.look(bitmap) } catch (e: Throwable) { ErrorLog.error(this, "Model", e); null }
                bitmap.recycle()
                handler.post { if (found != null && scanning && !speaker.busy) onModel(found.first, found.second) }
                modelBusy = false
            }
        }
    }

    private fun onModel(amount: Int, sure: Float) {
        val now = SystemClock.elapsedRealtime()
        ErrorLog.info(this, "Model", "amount=$amount sure=${"%.2f".format(sure)}")
        noTextFrames = 0
        emptyFrames = 0
        lastVoteAt = now
        val held = lastAnnounced
        if (held != null && amount != held) doubtAt = now
        votes.add(Vote(amount, sure >= 0.9f, 'M', now, true))
        while (votes.size > 30) votes.removeFirst()
        decide()
        if (amount == held) repeatHeld()
    }

    private fun onPicture(found: NoteMatcher.Result) {
        val now = SystemClock.elapsedRealtime()
        ErrorLog.info(this, "Picture", "amount=${found.amount} side=${found.side} points=${found.inliers} likeness=${"%.2f".format(found.likeness)} strong=${found.strong}")
        noTextFrames = 0
        emptyFrames = 0
        lastVoteAt = now
        val held = lastAnnounced
        if (held != null && found.amount != held) doubtAt = now
        votes.add(Vote(found.amount, found.strong, 'T', now, true))
        while (votes.size > 30) votes.removeFirst()
        decide()
        if (found.amount == held) repeatHeld()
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
            val lowest = maxOf(range.lower, if (torchOn) -(perEv / 2) else -3 * perEv)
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

    private fun zoomBitmap(img: Image, part: Int): Bitmap? {
        val r = when (part) {
            0 -> floatArrayOf(0f, 0.15f, 0.6f, 0.85f)
            1 -> floatArrayOf(0.4f, 0.15f, 1f, 0.85f)
            2 -> floatArrayOf(0.15f, 0f, 0.85f, 0.6f)
            3 -> floatArrayOf(0.15f, 0.4f, 0.85f, 1f)
            else -> floatArrayOf(0.22f, 0.22f, 0.78f, 0.78f)
        }
        val cut = enhancedBitmap(img, false, r) ?: return null
        val big = Bitmap.createScaledBitmap(cut, cut.width * 2, cut.height * 2, true)
        if (big !== cut) cut.recycle()
        return big
    }

    private fun enhancedBitmap(img: Image, invert: Boolean, r: FloatArray = floatArrayOf(0.1f, 0.1f, 0.9f, 0.9f)): Bitmap? {
        if (img.planes.isEmpty()) return null
        val plane = img.planes[0]
        val buf = plane.buffer
        val w = img.width
        val h = img.height
        val x0 = (w * r[0]).toInt()
        val x1 = (w * r[2]).toInt()
        val y0 = (h * r[1]).toInt()
        val y1 = (h * r[3]).toInt()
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
        val numeralFrac = if (hints.context || now - lastSerialAt < 3000L) 0.05f else 0.10f
        val result = DenominationParser.analyze(pieces, minNumeral = (numeralFrac * side).toInt().coerceAtLeast(18))
        // What the text reading saw on its own; learning needs it to agree with the picture match.
        result.amount?.let { readAmount = it; readAmountAt = now }
        if (tilt == null) {
            val wasBlind = blindFrames
            if (pieces.isEmpty()) blindFrames++ else blindFrames = 0
            if (blindFrames >= 30 && !forcePreview && !DeviceProfile.previewOcr) {
                forcePreview = true
            }
            if (pieces.isEmpty()) noTextFrames++ else noTextFrames = 0
            if (hints.context || result.amount != null || result.fuzzy.isNotEmpty()) {
                noteSeenAt = now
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
                val glare = colour != null && colour.brightness > 215f
                // Refocusing on every soft picture made the lens pump, so wait until it stays soft.
                unfocusedRun = if (unfocused) unfocusedRun + 1 else 0
                if (wasBlind >= 6 || unfocusedRun >= 6 || glare) { unfocusedRun = 0; kickFocus() }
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
        val fuzzyUsed = false
        // "101", "10O", "10D": a hundred whose last zero was read badly, so a bare "10" just now is not trusted.
        if (pieces.any { LONGER_THAN_TEN.matches(it.text.trim()) }) longerSeenAt = now
        val colourFrac = if (dom != null && colour != null) colour.fractionOf(dom) else 0f
        val fresh = ArrayList<Vote>()
        var note = ""

        if (amount != null) {
            var weight = if (result.confirmed) 3 else 1
            if (dom != null && colour != null) {
                if (ColorClassifier.compatibleMix(amount, colour, dom)) {
                    weight += 1
                    vetoAmount = null; vetoCount = 0
                    note += "colour-agrees "
                } else {

                    if (vetoAmount == amount) vetoCount++ else { vetoAmount = amount; vetoCount = 1 }
                    val fullBig = hints.serial && !fuzzyUsed && amount == result.amount && (amount ?: 0) >= 1000
                    weight = if (result.confirmed) 3 else if (fullBig || (vetoCount >= 3 && (amount ?: 0) >= 100)) 1 else 0
                    note += "colour-conflict(x$vetoCount) "
                }
            } else {
                vetoAmount = null; vetoCount = 0
            }
            // Strong = number backed by the written words. A bare or corrected number needs more pictures to agree.
            val cutShortRisk = amount == 10 && now - longerSeenAt < 5000L
            val strong = !fuzzyUsed && amount == result.amount &&
                (result.confirmed || (hints.context && note.contains("colour-agrees") && !cutShortRisk))
            val full = !fuzzyUsed && amount == result.amount && (amount ?: 0) >= 1000
            val backed = full && (hints.serial || now - lastSerialAt < 3000L)
            val cutShort = !strong && amount == 10 && now - longerSeenAt < 5000L
            if (weight > 0 && !cutShort) fresh.add(Vote(amount!!, strong, 'N', now, backed))
        }

        var colourAmount: Int? = null
        if (colour != null && dom != null && hints.context) {
            val ca = ColorClassifier.amountFor(dom, hints, colourFrac)
            if (ca != null) {
                colourAmount = ca.first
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
                fresh.add(Vote(wordAmount, true, 'W', now))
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
                if (underCount >= 4 || colour.brightness < 60f) { underCount = 0; nudgeExposure(+1) }
            } else underCount = 0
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

        // The note just announced stays in view: the same serial number, or the same amount read again.
        val serial = DenominationParser.serialOf(pieces)
        if (serial != null) { lastSerial = serial; lastSerialAt = now }
        val held = lastAnnounced
        val sameSerial = held != null && serial != null &&
            heldSerial?.let { DenominationParser.sameSerial(it, serial) } == true
        if (sameSerial) {
            // A bare number that disagrees on the very same note is a misread (e.g. "100" out of "1000").
            fresh.removeAll { it.amount != held && !it.strong }
            lastVoteAt = now
            emptyFrames = 0
        }
        val conflict = held != null && fresh.any { it.amount != held }
        if (conflict) doubtAt = now
        val readAgain = fresh.any { it.amount == held }
        if (serial != null && readAgain && !conflict) heldSerial = serial
        val stillThere = !conflict && (sameSerial || readAgain)

        if (fresh.isEmpty()) {
            if (tilt == null && !sameSerial) {
                emptyFrames++
                // Note removed: nothing readable for 6 frames. Note still in view but sparse reads (dark room,
                // blur): keep the old votes for 3.5 s instead of throwing them away after 6 frames.
                if (noTextFrames >= 6 || (emptyFrames >= 6 && now - lastVoteAt > 3500L)) {
                    lastAnnounced = null
                    votes.clear()
                    memThousand = 0L; memFive = 0L; memOne = 0L; memHundred = 0L; memTen = 0L; memTwenty = 0L
                }
            }
            if (stillThere) repeatHeld()
            return
        }
        emptyFrames = 0
        lastVoteAt = now
        votes.addAll(fresh)
        while (votes.size > 30) votes.removeFirst()
        decide()
        if (stillThere) repeatHeld()
    }

    // Say the same note again 2 seconds after the last announcement finished, for as long as it stays in view.
    private fun repeatHeld() {
        val amount = lastAnnounced ?: return
        val now = SystemClock.elapsedRealtime()
        if (speaker.busy || now - lastFinishedAt < 2000 || now - doubtAt < 4000) return
        votes.clear()
        announce(amount, "repeat", false)
    }

    private fun decide() {
        val now = SystemClock.elapsedRealtime()
        votes.removeAll { now - it.at > 5000L }
        // "100" is what "1000" looks like with one zero missed: a shorter weak reading never blocks the longer one.
        val seen = votes.map { it.amount.toString() }.toSet()
        votes.removeAll { v -> !v.strong && seen.any { it.length > v.amount.toString().length && it.startsWith(v.amount.toString()) } }
        if (votes.isEmpty()) return

        // Count separate pictures, not votes: one picture can give both a number and a words vote.
        fun frames(list: List<Vote>) = list.map { it.at }.distinct().size
        val byAmount = votes.groupBy { it.amount }
        val strong = byAmount.filterValues { list -> list.any { it.strong } }
        val best: Int
        if (strong.isNotEmpty()) {
            // Two different amounts both backed by words: stay silent until one of them ages out.
            if (strong.size > 1) return
            best = strong.keys.first()
            // Number with its words in one picture, or a strong picture match: speak at once.
            val certain = byAmount.size == 1 && votes.any { it.strong && it.source != 'W' && it.source != 'M' }
            val need = if (best == lastAnnounced || certain) 1 else 2
            if (frames(byAmount.getValue(best).filter { it.strong }) < need) return
        } else {
            // Bare numbers only: every recent picture has to agree.
            if (byAmount.size > 1) return
            best = byAmount.keys.first()
            val need = when (lastAnnounced) {
                best -> 2
                null -> if (votes.all { it.backed }) 2 else 3
                else -> if (votes.all { it.backed }) 2 else 4
            }
            if (frames(votes.toList()) < need) return
        }

        if (best == lastAnnounced && now - lastFinishedAt < 2000) return
        val source = if (votes.any { it.amount == best && it.source == 'W' }) "words"
            else if (votes.any { it.amount == best && it.source == 'N' }) "number"
            else if (votes.any { it.amount == best && it.source == 'M' }) "model"
            else if (votes.any { it.amount == best && it.source == 'U' }) "urdu side" else "picture"
        votes.clear()
        memThousand = 0L; memFive = 0L; memOne = 0L; memHundred = 0L; memTen = 0L; memTwenty = 0L
        val isNewNote = best != lastAnnounced
        announce(best, source, isNewNote)
        lastAnnounced = best
    }

    private fun showGlow(amount: Int) {
        val colour = android.graphics.Color.parseColor(
            when (amount) {
                10 -> "#8BC34A"
                20 -> "#FF9800"
                50 -> "#AB47BC"
                100 -> "#F44336"
                500 -> "#2E9E57"
                1000 -> "#2979FF"
                else -> "#FFC107"
            }
        )
        val density = resources.displayMetrics.density
        noteGlow.background = android.graphics.drawable.GradientDrawable().apply {
            setColor((colour and 0x00FFFFFF) or 0x33000000)
            setStroke((14 * density).toInt(), colour)
        }
        noteGlow.visibility = View.VISIBLE
    }

    private fun announce(amount: Int, source: String, isNewNote: Boolean) {
        handler.removeCallbacks(hideResult)
        if (isNewNote) heldSerial = if (SystemClock.elapsedRealtime() - lastSerialAt < 4000L) lastSerial else null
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
        showGlow(amount)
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
        speaker.beepThen { speaker.speakAmount(amount, settings.ttsDefault, settings.voice) {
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
        } }
    }

    companion object {
        // Shared by every screen instance, so returning from Settings does not rebuild the pictures.
        private val matcher = NoteMatcher()
        private val anchor = SerialAnchor()
        private val matchThread: ExecutorService = Executors.newSingleThreadExecutor()
        @Volatile private var templatesAsked = false
    }
}
