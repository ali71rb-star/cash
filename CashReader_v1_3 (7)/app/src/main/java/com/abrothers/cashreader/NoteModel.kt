package com.abrothers.cashreader

import ai.onnxruntime.OnnxTensor
import ai.onnxruntime.OrtEnvironment
import ai.onnxruntime.OrtSession
import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import java.io.File
import java.nio.FloatBuffer

// Downloadable banknote model: BoltaNote by Hassan Ali Mehdi (MIT licence).
// Input [1,3,224,224] RGB in 0..1, output 15 probabilities: front and back of seven notes, and "none".
object NoteModel {
    val URLS = listOf(
        "https://github.com/Hassan-Ali-Mehdi-3024/boltanote/raw/main/weights/boltanote.onnx",
        "https://boltanote.vercel.app/model/boltanote.onnx"
    )
    private const val SIDE = 224

    // The author's own threshold for speaking.
    const val SPEAK_AT = 0.68f

    @Volatile private var session: OrtSession? = null
    private var amounts = IntArray(0)

    fun ready() = session != null

    // The engine that runs the model is packed for 64 bit phones only, which keeps the app small.
    fun supported() = android.os.Process.is64Bit()

    private fun prefs(context: Context) = context.getSharedPreferences("recognition", Context.MODE_PRIVATE)

    fun selected(context: Context) = prefs(context).getBoolean("model2", false)

    fun select(context: Context, second: Boolean) { prefs(context).edit().putBoolean("model2", second).apply() }

    fun file(context: Context) = File(File(context.filesDir, "model"), "boltanote.onnx")

    @Synchronized
    fun load(context: Context) {
        if (session == null && file(context).exists()) open(context, file(context))
    }

    // Opens a model file and learns which output belongs to which note by showing it the
    // pictures in assets/calib ("<amount>_<side>.jpg"). A model that does not fit them is refused.
    @Synchronized
    fun open(context: Context, model: File) {
        val made = OrtEnvironment.getEnvironment().createSession(model.absolutePath, OrtSession.SessionOptions())
        try {
            val seen = HashMap<Int, MutableSet<Int>>()
            val report = StringBuilder()
            var classes = 0
            for (name in context.assets.list("calib").orEmpty().sorted()) {
                val bitmap = context.assets.open("calib/$name").use { BitmapFactory.decodeStream(it) } ?: continue
                val p = run(made, bitmap)
                classes = p.size
                var best = 0
                for (i in p.indices) if (p[i] > p[best]) best = i
                report.append(name.substringBefore('.')).append("->").append(best)
                    .append('(').append("%.2f".format(p[best])).append(") ")
                if (p[best] >= 0.4f) seen.getOrPut(best) { HashSet() }.add(name.substringBefore('_').toInt())
            }
            ErrorLog.info(context, "Model", "check: $report")
            val map = IntArray(classes)
            for ((index, values) in seen) if (values.size == 1) map[index] = values.first()
            require(classes == 15 && map.count { it != 0 } >= 11) { "The model does not match the note pictures." }
            amounts = map
            session = made
        } catch (e: Throwable) {
            made.close()
            throw e
        }
    }

    // The amount the picture most likely shows and how sure the model is (front and back added), or null.
    fun look(bitmap: Bitmap): Pair<Int, Float>? {
        val open = session ?: return null
        val p = run(open, bitmap)
        val totals = HashMap<Int, Float>()
        for (i in p.indices) if (i < amounts.size && amounts[i] != 0) totals[amounts[i]] = (totals[amounts[i]] ?: 0f) + p[i]
        val best = totals.maxByOrNull { it.value } ?: return null
        return if (best.value >= SPEAK_AT) best.key to best.value else null
    }

    private fun run(on: OrtSession, source: Bitmap): FloatArray {
        val scaled = Bitmap.createScaledBitmap(source, SIDE, SIDE, true)
        val pixels = IntArray(SIDE * SIDE)
        scaled.getPixels(pixels, 0, SIDE, 0, 0, SIDE, SIDE)
        if (scaled !== source) scaled.recycle()
        val input = FloatArray(3 * pixels.size)
        for (i in pixels.indices) {
            input[i] = ((pixels[i] shr 16) and 0xFF) / 255f
            input[pixels.size + i] = ((pixels[i] shr 8) and 0xFF) / 255f
            input[2 * pixels.size + i] = (pixels[i] and 0xFF) / 255f
        }
        val env = OrtEnvironment.getEnvironment()
        OnnxTensor.createTensor(env, FloatBuffer.wrap(input), longArrayOf(1, 3, SIDE.toLong(), SIDE.toLong())).use { tensor ->
            on.run(mapOf(on.inputNames.first() to tensor)).use { result ->
                @Suppress("UNCHECKED_CAST")
                return (result[0].value as Array<FloatArray>)[0]
            }
        }
    }
}
