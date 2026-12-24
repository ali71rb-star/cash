package com.abrothers.cashreader

import android.graphics.Bitmap
import android.graphics.Color
import android.graphics.ImageFormat
import android.media.Image

object ColorClassifier {
    // OLIVE = yellow-green / khaki (the Rs 10 note). It used to fall into ORANGE and was confused with Rs 20 / Rs 5000.
    enum class C { GREEN, BLUE, PURPLE, RED, ORANGE, OLIVE }
    private val N = 6

    class Result(
        val fractions: FloatArray,
        val coloured: Float,
        val dominant: C?,
        val dominantCoverage: Float,
        val meanHue: Float,
        val source: String,
        val brightness: Float,
        val sharpness: Float
    ) {
        fun fractionOf(c: C): Float = fractions[c.ordinal]

        fun describe(): String =
            "src=%s G=%.2f B=%.2f P=%.2f R=%.2f O=%.2f Ol=%.2f coloured=%.2f hue=%.0f bright=%.0f sharp=%.1f".format(
                source, fractions[0], fractions[1], fractions[2], fractions[3], fractions[4], fractions[5], coloured, meanHue, brightness, sharpness
            )
    }

    private val ALLOWED: Map<Int, Set<C>> = mapOf(
        10 to setOf(C.GREEN, C.OLIVE),
        20 to setOf(C.ORANGE, C.RED, C.OLIVE),
        50 to setOf(C.PURPLE, C.BLUE),
        100 to setOf(C.RED),
        500 to setOf(C.GREEN, C.BLUE),
        1000 to setOf(C.BLUE),
        5000 to setOf(C.ORANGE)
    )

    private val FIVE_FAMILY = setOf(50, 500, 5000)
    private val ONE_FAMILY = setOf(10, 100, 1000)

    fun reliable(c: C, hue: Float): Boolean = when (c) {
        C.RED -> hue >= 330f || hue <= 8f
        C.ORANGE -> hue in 22f..52f
        else -> true
    }

    fun compatible(amount: Int, c: C): Boolean = ALLOWED[amount]?.contains(c) ?: true

    // Dominant colour is often polluted by the hand / table / torch glare around the note, so the note also
    // "agrees" when one of its own colours still covers a good part of the coloured pixels.
    fun compatibleMix(amount: Int, r: Result, dom: C): Boolean {
        if (compatible(amount, dom)) return true
        val allowed = ALLOWED[amount] ?: return true
        return allowed.any { r.fractionOf(it) >= 0.30f }
    }

    fun support(amount: Int, r: Result): Float = ALLOWED[amount]?.maxOfOrNull { r.fractionOf(it) } ?: 0f

    fun resolve(amount: Int, c: C): Int? = when {
        amount in FIVE_FAMILY -> when (c) {
            C.ORANGE -> 5000
            C.PURPLE -> 50
            C.GREEN -> 500
            else -> null
        }
        amount in ONE_FAMILY -> when (c) {
            C.GREEN, C.OLIVE -> 10
            C.RED -> 100
            C.BLUE -> 1000
            else -> null
        }
        amount == 20 -> if (c == C.ORANGE || c == C.RED) 20 else null
        else -> null
    }

    private fun classify(h: Float): C = when {
        h < 15f || h >= 325f -> C.RED
        h < 42f -> C.ORANGE
        h < 80f -> C.OLIVE
        h < 190f -> C.GREEN
        h < 255f -> C.BLUE
        else -> C.PURPLE
    }

    fun analyze(img: Image, region: IntArray? = null): Result? {
        if (img.format != ImageFormat.YUV_420_888 || img.planes.size < 3) return null
        val w = img.width
        val h = img.height
        val yP = img.planes[0]
        val uP = img.planes[1]
        val vP = img.planes[2]
        val yB = yP.buffer
        val uB = uP.buffer
        val vB = vP.buffer
        val x0: Int
        val x1: Int
        val y0: Int
        val y1: Int
        if (region != null) {
            x0 = region[0]; y0 = region[1]; x1 = region[2]; y1 = region[3]
        } else {
            x0 = (w * 0.2f).toInt(); x1 = (w * 0.8f).toInt()
            y0 = (h * 0.2f).toInt(); y1 = (h * 0.8f).toInt()
        }
        val steps = 24
        val counts = IntArray(N)
        val hueSum = FloatArray(N)
        var coloured = 0
        var total = 0
        var lumSum = 0L
        var gradSum = 0L
        val hsv = FloatArray(3)
        for (i in 0 until steps) {
            for (j in 0 until steps) {
                val x = (x0 + (x1 - x0) * i / steps).coerceIn(0, w - 1)
                val y = (y0 + (y1 - y0) * j / steps).coerceIn(0, h - 1)
                val yi = y * yP.rowStride + x * yP.pixelStride
                val ui = (y / 2) * uP.rowStride + (x / 2) * uP.pixelStride
                val vi = (y / 2) * vP.rowStride + (x / 2) * vP.pixelStride
                if (yi >= yB.limit() || ui >= uB.limit() || vi >= vB.limit()) continue
                val yy = yB.get(yi).toInt() and 0xFF
                val xn = (x + 1).coerceAtMost(w - 1)
                val yn = (y + 1).coerceAtMost(h - 1)
                val iRight = y * yP.rowStride + xn * yP.pixelStride
                val iDown = yn * yP.rowStride + x * yP.pixelStride
                if (iRight < yB.limit() && iDown < yB.limit()) {
                    val yR = yB.get(iRight).toInt() and 0xFF
                    val yD = yB.get(iDown).toInt() and 0xFF
                    gradSum += Math.abs(yy - yR) + Math.abs(yy - yD)
                }
                lumSum += yy
                val uu = (uB.get(ui).toInt() and 0xFF) - 128
                val vv = (vB.get(vi).toInt() and 0xFF) - 128
                val r = (yy + 1.370705f * vv).toInt().coerceIn(0, 255)
                val g = (yy - 0.337633f * uu - 0.698001f * vv).toInt().coerceIn(0, 255)
                val b = (yy + 1.732446f * uu).toInt().coerceIn(0, 255)
                total++
                Color.RGBToHSV(r, g, b, hsv)
                if (hsv[1] >= 0.22f && hsv[2] >= 0.15f) {
                    coloured++
                    val cls = classify(hsv[0]).ordinal
                    counts[cls]++
                    hueSum[cls] += if (hsv[0] > 180f) hsv[0] - 360f else hsv[0]
                }
            }
        }
        return buildResult(counts, hueSum, coloured, total, lumSum, gradSum, region != null)
    }

    private fun buildResult(
        counts: IntArray, hueSum: FloatArray, coloured: Int, total: Int, lumSum: Long, gradSum: Long, hasRegion: Boolean
    ): Result? {
        if (total == 0) return null
        val brightness = lumSum.toFloat() / total
        val sharpness = gradSum.toFloat() / total
        val fr = FloatArray(N) { if (coloured > 0) counts[it].toFloat() / coloured else 0f }
        val colouredShare = coloured.toFloat() / total
        var top = 0
        for (k in 1 until N) if (counts[k] > counts[top]) top = k
        val coverage = counts[top].toFloat() / total
        val minColoured = if (hasRegion) 0.12f else 0.25f
        val minCoverage = if (hasRegion) 0.1f else 0.2f
        val dominant = if (colouredShare >= minColoured && fr[top] >= 0.45f && coverage >= minCoverage) C.values()[top] else null
        val mean = if (counts[top] > 0) hueSum[top] / counts[top] else 0f
        return Result(fr, colouredShare, dominant, coverage, if (mean < 0f) mean + 360f else mean, if (hasRegion) "note" else "centre", brightness, sharpness)
    }

    fun analyzeBitmap(bmp: Bitmap, region: IntArray? = null): Result? {
        val w = bmp.width
        val h = bmp.height
        if (w < 8 || h < 8) return null
        val x0: Int
        val x1: Int
        val y0: Int
        val y1: Int
        if (region != null) {
            x0 = region[0]; y0 = region[1]; x1 = region[2]; y1 = region[3]
        } else {
            x0 = (w * 0.2f).toInt(); x1 = (w * 0.8f).toInt()
            y0 = (h * 0.2f).toInt(); y1 = (h * 0.8f).toInt()
        }
        val steps = 24
        val counts = IntArray(N)
        val hueSum = FloatArray(N)
        var coloured = 0
        var total = 0
        var lumSum = 0L
        var gradSum = 0L
        val hsv = FloatArray(3)
        for (i in 0 until steps) {
            for (j in 0 until steps) {
                val x = (x0 + (x1 - x0) * i / steps).coerceIn(0, w - 2)
                val y = (y0 + (y1 - y0) * j / steps).coerceIn(0, h - 2)
                val px = bmp.getPixel(x, y)
                val r = Color.red(px)
                val g = Color.green(px)
                val b = Color.blue(px)
                val lum = (0.299f * r + 0.587f * g + 0.114f * b).toInt()
                val pr = bmp.getPixel(x + 1, y)
                val pd = bmp.getPixel(x, y + 1)
                val lr = (0.299f * Color.red(pr) + 0.587f * Color.green(pr) + 0.114f * Color.blue(pr)).toInt()
                val ld = (0.299f * Color.red(pd) + 0.587f * Color.green(pd) + 0.114f * Color.blue(pd)).toInt()
                gradSum += Math.abs(lum - lr) + Math.abs(lum - ld)
                lumSum += lum
                total++
                Color.RGBToHSV(r, g, b, hsv)
                if (hsv[1] >= 0.22f && hsv[2] >= 0.15f) {
                    coloured++
                    val cls = classify(hsv[0]).ordinal
                    counts[cls]++
                    hueSum[cls] += if (hsv[0] > 180f) hsv[0] - 360f else hsv[0]
                }
            }
        }
        return buildResult(counts, hueSum, coloured, total, lumSum, gradSum, region != null)
    }

    fun amountFor(c: C, h: DenominationParser.Hints, frac: Float): Pair<Int, Int>? = when (c) {
        C.BLUE -> if (h.thousand && !h.five && frac >= 0.6f) 1000 to 2 else null
        C.PURPLE -> if (frac >= 0.75f) 50 to 1 else null
        C.GREEN -> when {
            h.hundred && h.five -> 500 to 2
            h.ten -> 10 to 2
            else -> null
        }
        C.OLIVE -> if (h.ten) 10 to 2 else null
        C.ORANGE -> when {
            h.thousand && h.five && !h.one && frac >= 0.6f -> 5000 to 2
            h.twenty -> 20 to 2
            else -> null
        }
        C.RED -> when {
            h.hundred && !h.thousand && !h.five -> 100 to 2
            h.twenty -> 20 to 2
            else -> null
        }
    }
}
