package com.abrothers.cashreader

import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.ImageFormat
import android.graphics.Matrix
import android.graphics.Rect
import android.graphics.YuvImage
import android.media.Image
import java.io.ByteArrayOutputStream
import kotlin.math.abs
import kotlin.math.max
import kotlin.math.min

/**
 * Uses the supplied Pakistani banknote photographs as visual reference samples.
 * This is deliberately a supporting vote: OCR and the existing colour classifier
 * remain active, and a sample match must be strong and repeated before it can win.
 */
object NoteImageMatcher {
    data class Match(val amount: Int, val confidence: Float, val side: String, val margin: Float) {
        val strong: Boolean get() = confidence >= ACCEPT_SCORE && margin >= MIN_MARGIN
    }

    /** Independent best candidate for each physical face; never discard the runner face. */
    data class FaceMatches(val front: Match?, val reverse: Match?) {
        fun forFace(reverseFace: Boolean): Match? = if (reverseFace) reverse else front
    }

    // Each supplied reference photograph is kept as a separate front/reverse example.
    // Its visual signature includes the portrait, landmark and background composition.
    private data class Template(val amount: Int, val side: String, val aspect: Float, val signature: FloatArray)

    private const val GRID_X = 8
    private const val GRID_Y = 4
    private const val FEATURES_PER_CELL = 5
    private const val MAX_FRAME_SIZE = 480
    private const val ACCEPT_SCORE = 0.94f
    // The supplied Rs. 500/1,000/5,000 examples are visually similar;
    // the colour-family check and consecutive-frame voting provide extra safeguards.
    private const val MIN_MARGIN = 0.025f

    @Volatile private var cachedFrontTemplates: List<Template>? = null
    @Volatile private var cachedReverseTemplates: List<Template>? = null

    private val reverseAmounts = setOf(10, 20, 50, 100, 500, 1000, 5000)

    fun match(context: Context, image: Image, rotationDegrees: Int): Match? =
        matchImage(context, image, rotationDegrees, reverseOnly = false)

    fun matchReverse(context: Context, image: Image, rotationDegrees: Int): Match? =
        matchImage(context, image, rotationDegrees, reverseOnly = true)

    /** Match both faces after converting the camera frame only once. */
    fun matchBoth(context: Context, image: Image, rotationDegrees: Int): Match? {
        val faces = matchBothFaces(context, image, rotationDegrees) ?: return null
        val front = faces.front
        val reverse = faces.reverse
        if (front == null) return reverse
        if (reverse == null) return front
        return if (front.confidence >= reverse.confidence) front else reverse
    }

    /** Retain both side-specific results so a slightly higher score on the wrong face
     * cannot hide a valid candidate from the face currently being scanned. */
    fun matchBothFaces(context: Context, image: Image, rotationDegrees: Int): FaceMatches? {
        val bitmap = imageToBitmap(image) ?: return null
        return try {
            matchBothFaces(context, bitmap, rotationDegrees)
        } finally {
            if (!bitmap.isRecycled) bitmap.recycle()
        }
    }

    /** The input bitmap remains owned by the caller. */
    fun matchBothFaces(context: Context, source: Bitmap, rotationDegrees: Int = 0): FaceMatches {
        val front = match(context, source, rotationDegrees)
        val reverse = matchReverse(context, source, rotationDegrees)
        return FaceMatches(front, reverse)
    }

    /** The input bitmap remains owned by the caller. */
    fun matchBoth(context: Context, source: Bitmap, rotationDegrees: Int = 0): Match? {
        val faces = matchBothFaces(context, source, rotationDegrees)
        val front = faces.front
        val reverse = faces.reverse
        if (front == null) return reverse
        if (reverse == null) return front
        return if (front.confidence >= reverse.confidence) front else reverse
    }

    private fun matchImage(context: Context, image: Image, rotationDegrees: Int, reverseOnly: Boolean): Match? {
        val bitmap = imageToBitmap(image) ?: return null
        return try {
            match(context, bitmap, rotationDegrees, reverseOnly)
        } finally {
            if (!bitmap.isRecycled) bitmap.recycle()
        }
    }

    /** The input bitmap remains owned by the caller and is never recycled here. */
    fun match(context: Context, source: Bitmap, rotationDegrees: Int = 0): Match? =
        match(context, source, rotationDegrees, reverseOnly = false)

    fun matchReverse(context: Context, source: Bitmap, rotationDegrees: Int = 0): Match? =
        match(context, source, rotationDegrees, reverseOnly = true)

    private fun match(context: Context, source: Bitmap, rotationDegrees: Int, reverseOnly: Boolean): Match? {
        val templates = templates(context, reverseOnly)
        if (templates.isEmpty() || source.width < 80 || source.height < 80) return null

        var work = source
        var ownsWork = false
        try {
            val rotation = ((rotationDegrees % 360) + 360) % 360
            if (rotation != 0) {
                val matrix = Matrix().apply { postRotate(rotation.toFloat()) }
                work = Bitmap.createBitmap(source, 0, 0, source.width, source.height, matrix, true)
                ownsWork = work !== source
            }
            val longest = max(work.width, work.height)
            if (longest > MAX_FRAME_SIZE) {
                val scale = MAX_FRAME_SIZE.toFloat() / longest.toFloat()
                val scaled = Bitmap.createScaledBitmap(
                    work,
                    (work.width * scale).toInt().coerceAtLeast(80),
                    (work.height * scale).toInt().coerceAtLeast(80),
                    true
                )
                if (ownsWork && work !== scaled) work.recycle()
                work = scaled
                ownsWork = work !== source
            }
            return matchScaled(context, work, templates)
        } catch (_: Throwable) {
            return null
        } finally {
            if (ownsWork && work !== source && !work.isRecycled) work.recycle()
        }
    }

    private fun matchScaled(context: Context, bitmap: Bitmap, templates: List<Template>): Match? {
        val width = bitmap.width
        val height = bitmap.height
        if (width < 100 || height < 100) return null

        val bestByAmount = HashMap<Int, Pair<Float, String>>()
        val scales = floatArrayOf(0.60f, 0.77f, 0.94f)
        val centres = arrayOf(
            0.50f to 0.50f,
            0.42f to 0.50f,
            0.58f to 0.50f,
            0.50f to 0.42f,
            0.50f to 0.58f
        )
        val ratioAdjustments = floatArrayOf(0.90f, 1.0f, 1.10f)

        for (template in templates) {
            var best = 0f
            for (adjustment in ratioAdjustments) {
                val ratio = (template.aspect * adjustment).coerceIn(1.15f, 2.55f)
                val maxWidth = min(width * 0.96f, height * ratio * 0.88f)
                for (scale in scales) {
                    val cropWidth = (maxWidth * scale).toInt()
                    val cropHeight = (cropWidth / ratio).toInt()
                    if (cropWidth < 90 || cropHeight < 48 || cropWidth > width || cropHeight > height) continue
                    for ((cx, cy) in centres) {
                        val centerX = (width * cx).toInt()
                        val centerY = (height * cy).toInt()
                        val left = (centerX - cropWidth / 2).coerceIn(0, width - cropWidth)
                        val top = (centerY - cropHeight / 2).coerceIn(0, height - cropHeight)
                        val signature = descriptor(bitmap, left, top, left + cropWidth, top + cropHeight) ?: continue
                        val score = similarity(signature, template.signature)
                        if (score > best) best = score
                    }
                }
            }
            val previous = bestByAmount[template.amount]?.first ?: 0f
            if (best > previous) bestByAmount[template.amount] = best to template.side
        }

        val ranked = bestByAmount.entries.sortedByDescending { it.value.first }
        if (ranked.isEmpty()) return null
        val winner = ranked.first()
        val runnerUp = ranked.getOrNull(1)?.value?.first ?: 0f
        val score = winner.value.first
        // Return the best candidate even when it is weak. The caller logs its
        // score/margin for diagnosis, but only Match.strong may affect recognition.
        return Match(winner.key, score, winner.value.second, score - runnerUp)
    }

    fun coverage(context: Context): String {
        val front = templates(context, reverseOnly = false).groupingBy { it.amount }.eachCount()
        val reverse = templates(context, reverseOnly = true).groupingBy { it.amount }.eachCount()
        val amounts = listOf(10, 20, 50, 100, 500, 1000, 5000)
        return amounts.joinToString(",") { amount ->
            "$amount:F${front[amount] ?: 0}/R${reverse[amount] ?: 0}"
        }
    }

    private fun templates(context: Context, reverseOnly: Boolean): List<Template> {
        val cached = if (reverseOnly) cachedReverseTemplates else cachedFrontTemplates
        cached?.let { return it }
        synchronized(this) {
            val current = if (reverseOnly) cachedReverseTemplates else cachedFrontTemplates
            current?.let { return it }
            val loaded = ArrayList<Template>()
            val names = try {
                context.applicationContext.assets.list("note_samples/templates")?.sorted().orEmpty()
            } catch (_: Throwable) {
                emptyList()
            }
            for (name in names) {
                val amount = Regex("^rs(10|20|50|100|500|1000|5000)_", RegexOption.IGNORE_CASE)
                    .find(name)?.groupValues?.getOrNull(1)?.toIntOrNull() ?: continue
                val isReverse = name.contains("_reverse_", ignoreCase = true)
                if (reverseOnly && (!isReverse || amount !in reverseAmounts)) continue
                if (!reverseOnly && isReverse) continue
                try {
                    val bitmap = context.applicationContext.assets.open("note_samples/templates/$name").use {
                        BitmapFactory.decodeStream(it)
                    } ?: continue
                    try {
                        val signature = descriptor(bitmap, 0, 0, bitmap.width, bitmap.height) ?: continue
                        val side = if (isReverse) "reverse" else "front"
                        loaded.add(Template(amount, side, bitmap.width.toFloat() / bitmap.height.toFloat(), signature))
                    } finally {
                        bitmap.recycle()
                    }
                } catch (_: Throwable) {
                    // One damaged optional sample must not stop recognition on the device.
                }
            }
            if (reverseOnly) cachedReverseTemplates = loaded else cachedFrontTemplates = loaded
            return loaded
        }
    }

    private fun descriptor(bitmap: Bitmap, left: Int, top: Int, right: Int, bottom: Int): FloatArray? {
        val width = right - left
        val height = bottom - top
        if (width < 20 || height < 20) return null
        val result = FloatArray(GRID_X * GRID_Y * FEATURES_PER_CELL)
        var out = 0
        for (gy in 0 until GRID_Y) {
            val cellTop = top + height * gy / GRID_Y
            val cellBottom = top + height * (gy + 1) / GRID_Y
            for (gx in 0 until GRID_X) {
                val cellLeft = left + width * gx / GRID_X
                val cellRight = left + width * (gx + 1) / GRID_X
                var red = 0f
                var green = 0f
                var blue = 0f
                var saturation = 0f
                var edge = 0f
                var count = 0
                for (sy in 0..2) {
                    for (sx in 0..2) {
                        val x = (cellLeft + (cellRight - cellLeft) * (sx * 2 + 1) / 6).coerceIn(left, right - 1)
                        val y = (cellTop + (cellBottom - cellTop) * (sy * 2 + 1) / 6).coerceIn(top, bottom - 1)
                        val color = bitmap.getPixel(x, y)
                        val r = ((color shr 16) and 0xFF).toFloat()
                        val g = ((color shr 8) and 0xFF).toFloat()
                        val b = (color and 0xFF).toFloat()
                        val sum = (r + g + b).coerceAtLeast(1f)
                        red += r / sum
                        green += g / sum
                        blue += b / sum
                        val maximum = max(r, max(g, b)).coerceAtLeast(1f)
                        saturation += (maximum - min(r, min(g, b))) / maximum
                        val lum = (0.299f * r + 0.587f * g + 0.114f * b) / 255f
                        val rightPixel = bitmap.getPixel((x + 1).coerceAtMost(right - 1), y)
                        val downPixel = bitmap.getPixel(x, (y + 1).coerceAtMost(bottom - 1))
                        val rightLum = (0.299f * ((rightPixel shr 16) and 0xFF) + 0.587f * ((rightPixel shr 8) and 0xFF) + 0.114f * (rightPixel and 0xFF)) / 255f
                        val downLum = (0.299f * ((downPixel shr 16) and 0xFF) + 0.587f * ((downPixel shr 8) and 0xFF) + 0.114f * (downPixel and 0xFF)) / 255f
                        edge += (abs(lum - rightLum) + abs(lum - downLum)) * 0.5f
                        count++
                    }
                }
                val divisor = count.coerceAtLeast(1).toFloat()
                result[out++] = red / divisor
                result[out++] = green / divisor
                result[out++] = blue / divisor
                result[out++] = saturation / divisor
                result[out++] = edge / divisor
            }
        }
        return result
    }

    private fun similarity(a: FloatArray, b: FloatArray): Float {
        var colourDifference = 0f
        var saturationDifference = 0f
        var edgeDifference = 0f
        val cells = GRID_X * GRID_Y
        for (cell in 0 until cells) {
            val index = cell * FEATURES_PER_CELL
            colourDifference += (
                abs(a[index] - b[index]) + abs(a[index + 1] - b[index + 1]) + abs(a[index + 2] - b[index + 2])
                ) / 3f
            saturationDifference += abs(a[index + 3] - b[index + 3])
            edgeDifference += abs(a[index + 4] - b[index + 4])
        }
        colourDifference /= cells
        saturationDifference /= cells
        edgeDifference /= cells
        val distance = colourDifference * 0.70f + saturationDifference * 0.15f + edgeDifference * 0.15f
        return (1f - distance).coerceIn(0f, 1f)
    }

    private fun imageToBitmap(image: Image): Bitmap? {
        if (image.format != ImageFormat.YUV_420_888 || image.planes.size < 3) return null
        val width = image.width
        val height = image.height
        if (width < 80 || height < 80) return null
        val yPlane = image.planes[0]
        val uPlane = image.planes[1]
        val vPlane = image.planes[2]
        val yBuffer = yPlane.buffer.duplicate()
        val uBuffer = uPlane.buffer.duplicate()
        val vBuffer = vPlane.buffer.duplicate()
        val chromaWidth = (width + 1) / 2
        val chromaHeight = (height + 1) / 2
        val nv21 = ByteArray(width * height + chromaWidth * chromaHeight * 2)
        var position = 0
        for (row in 0 until height) {
            val rowStart = row * yPlane.rowStride
            for (column in 0 until width) {
                val index = rowStart + column * yPlane.pixelStride
                nv21[position++] = if (index < yBuffer.limit()) yBuffer.get(index) else 0
            }
        }
        for (row in 0 until chromaHeight) {
            val uRow = row * uPlane.rowStride
            val vRow = row * vPlane.rowStride
            for (column in 0 until chromaWidth) {
                val uIndex = uRow + column * uPlane.pixelStride
                val vIndex = vRow + column * vPlane.pixelStride
                nv21[position++] = if (vIndex < vBuffer.limit()) vBuffer.get(vIndex) else 0
                nv21[position++] = if (uIndex < uBuffer.limit()) uBuffer.get(uIndex) else 0
            }
        }
        val output = ByteArrayOutputStream()
        val yuv = YuvImage(nv21, ImageFormat.NV21, width, height, null)
        if (!yuv.compressToJpeg(Rect(0, 0, width, height), 78, output)) return null
        val bytes = output.toByteArray()
        return BitmapFactory.decodeByteArray(bytes, 0, bytes.size)
    }
}
