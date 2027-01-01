package com.abrothers.cashreader

import android.graphics.Rect
import com.google.mlkit.vision.text.Text
import kotlin.math.min

object DenominationParser {
    private val VALID = setOf(10, 20, 50, 100, 500, 1000, 5000)
    private val FIVE_SET = setOf(5, 50, 500, 5000)
    private val ONE_SET = setOf(1, 10, 100, 1000)

    private val OCR_FIX = mapOf('O' to '0', 'Q' to '0', 'D' to '0', 'I' to '1', 'L' to '1', '|' to '1', 'S' to '5')

    private fun isFive(letters: String): Boolean =
        letters.startsWith("FIVE") || letters.startsWith("FVE") || letters.startsWith("FIV") ||
            letters.startsWith("FİV") || letters.startsWith("TVE") || letters == "VE" || letters == "IVE"

    // Words as the OCR really returns them in poor light (HUCRED, HUORED, WERERUPEES, TWERTY...).
    private val HUNDRED = Regex("HU.{0,3}RED|NDRED|HUNDR|UNDRE")
    private val TWENTY = Regex("TWEN|TWERT|WENTY|NTYRUP|WEN.{0,2}RUP|ENT.RUP")
    private fun isTwenty(letters: String) = TWENTY.containsMatchIn(letters)
    private fun isTen(letters: String) =
        letters == "TEN" || letters == "TENR" || (letters.startsWith("TEN") && letters.contains("PE"))

    private fun isOne(letters: String): Boolean =
        letters == "ONE" || letters == "OHE" || letters == "CNE" || letters == "ONF" ||
            (letters.length in 2..3 && letters.endsWith("NE") && !letters.startsWith("FI"))

    data class Piece(val text: String, val size: Int, val isLine: Boolean, val ratio: Float = 0f)

    // fuzzy = denominations a badly read big numeral could stand for (e.g. "1900", "A000", "000" -> 1000 or 5000).
    // The caller may only use it together with colour evidence.
    data class Result(val amount: Int?, val confirmed: Boolean, val fuzzy: Set<Int> = emptySet())

    private fun fuzzyCandidates(raw: String): Set<Int> {
        var s = raw.uppercase().replace(" ", "").replace(",", "")
        s = s.trim('.', '/', '-', '_', ':', ';', '*', '~')
        if (s.length != 3 && s.length != 4) return emptySet()
        val c = CharArray(s.length) { i ->
            val ch = s[i]
            if (ch.isDigit()) ch else (OCR_FIX[ch] ?: '?')
        }
        if (c.size == 3) return if (c.all { it == '0' }) setOf(1000, 5000) else emptySet()
        val out = HashSet<Int>()
        for (target in intArrayOf(1000, 5000)) {
            val t = target.toString()
            var bad = 0
            var zeros = 0
            for (i in 0 until 4) {
                if (c[i] == '?') continue
                if (c[i] != t[i]) bad++ else if (t[i] == '0') zeros++
            }
            if (bad <= 1 && zeros >= 2) out.add(target)
        }
        return out
    }

    fun pieces(text: Text): List<Piece> {
        val out = ArrayList<Piece>()
        for (block in text.textBlocks) {
            for (line in block.lines) {
                for (el in line.elements) {
                    val b = el.boundingBox ?: continue
                    out.add(Piece(el.text, min(b.width(), b.height()), false, maxOf(b.width(), b.height()).toFloat() / maxOf(1, min(b.width(), b.height()))))
                }
            }
        }
        return out
    }

    fun bounds(text: Text): Rect? {
        var r: Rect? = null
        for (block in text.textBlocks) {
            for (line in block.lines) {
                for (el in line.elements) {
                    val b = el.boundingBox ?: continue
                    if (r == null) r = Rect(b) else r.union(b)
                }
            }
        }
        return r
    }

    private fun rawNumber(raw: String): Int? {
        var s = raw.uppercase().replace(" ", "").replace(",", "")
        s = s.removePrefix("RS.").removePrefix("RS").removePrefix("PKR")
        s = s.trim('.', '/', '-', '_', ':', ';', '*', '~')
        if (s.isEmpty() || s.length > 6 || s.none { it.isDigit() }) return null
        val fixed = StringBuilder()
        for (c in s) {
            val d = if (c.isDigit()) c else (OCR_FIX[c] ?: return null)
            fixed.append(d)
        }
        return fixed.toString().toIntOrNull()
    }

    data class Hints(
        val context: Boolean,
        val thousand: Boolean, val hundred: Boolean, val five: Boolean, val one: Boolean,
        val twenty: Boolean, val ten: Boolean,
        val serial: Boolean = false
    )

    // Serial number printed on the FRONT of every note: 1-3 letters + 6-7 digits (e.g. TY1053186, ANP2323773).
    // OCR often turns a 0 into O, 1 into I/L, 5 into S ...: those letters count as digits after the prefix.
    private const val DIGIT_LIKE = "OIL|SBZGQD"
    private fun isSerial(raw: String): Boolean {
        val s = raw.uppercase().replace(" ", "")
        if (s.length < 7 || s.length > 11) return false
        var i = 0
        while (i < 3 && i < s.length && s[i] in 'A'..'Z') i++
        if (i == 0) return false
        val rest = s.substring(i)
        if (rest.length !in 6..8) return false
        var digits = 0
        for (ch in rest) {
            if (ch.isDigit()) digits++ else if (DIGIT_LIKE.indexOf(ch) < 0) return false
        }
        return digits >= 5
    }

    fun serialOf(pieces: List<Piece>): String? =
        pieces.firstOrNull { it.size >= 8 && isSerial(it.text) }?.text?.uppercase()?.replace(" ", "")

    // OCR may misread a character or two, so compare the last seven and allow two differences.
    fun sameSerial(a: String, b: String): Boolean =
        a.length >= 7 && b.length >= 7 && a.takeLast(7).zip(b.takeLast(7)).count { it.first != it.second } <= 2

    fun hints(pieces: List<Piece>, minSize: Int = 20): Hints {
        var context = false; var thousand = false; var hundred = false
        var five = false; var one = false; var twenty = false; var ten = false
        var serial = false
        for (p in pieces) {
            if (p.size >= 8 && isSerial(p.text)) serial = true
            if (p.size < minSize) continue
            val letters = p.text.uppercase().filter { it.isLetter() }
            if (letters.contains("PAKIST") || letters.contains("STATE") || letters.contains("TATE") ||
                letters.contains("BANK") || letters.contains("RUPEE") || letters.contains("UPEES") ||
                letters.contains("ISTAN") || letters.contains("KIST") || letters.contains("ANK") ||
                letters.contains("SAND") || letters.contains("OUSA")) context = true
            if (letters.length >= 4 && (letters.endsWith("SAND") || letters.contains("THOU") || letters.contains("OUSA"))) thousand = true
            if (HUNDRED.containsMatchIn(letters)) hundred = true
            if (isFive(letters)) five = true
            if (isOne(letters)) one = true
            if (isTwenty(letters)) twenty = true
            if (isTen(letters)) ten = true
        }
        // A serial number proves that the front of a note is in view (the front has no English words).
        return Hints(context || serial, thousand, hundred, five, one, twenty, ten, serial)
    }

    fun analyze(pieces: List<Piece>, minNumeral: Int = 40, minSize: Int = 10): Result {
        var thousand = false
        var hundred = false
        var five = false
        var one = false
        val nums = ArrayList<Pair<Int, Int>>()
        val words = HashMap<Int, Float>()
        val fuzzy = HashSet<Int>()
        for (p in pieces) {
            if (p.size < minSize) continue
            val letters = p.text.uppercase().filter { it.isLetter() }

            if (letters.length >= 4 && (letters.endsWith("SAND") || letters.contains("THOU") || letters.contains("OUSA"))) {
                thousand = true
            } else if (HUNDRED.containsMatchIn(letters)) {
                hundred = true
            }
            if (isFive(letters)) five = true
            if (isOne(letters)) one = true
            val word = when {
                letters.startsWith("FIFTY") -> 50
                isTwenty(letters) -> 20
                isTen(letters) -> 10
                else -> 0
            }
            if (word != 0) words[word] = (words[word] ?: 0f) + p.size * 0.8f
            if (p.size >= minNumeral) {
                val n = rawNumber(p.text)
                if (n != null) nums.add(n to p.size)
                if (n == null || n !in VALID) fuzzy.addAll(fuzzyCandidates(p.text))
            }
        }

        if (thousand || hundred) {
            val fiveAmount = if (thousand) 5000 else 500
            val oneAmount = if (thousand) 1000 else 100
            val winner: Int? = when {
                five -> fiveAmount
                one -> oneAmount
                else -> nums.filter { it.first in FIVE_SET || it.first in ONE_SET }
                    .maxByOrNull { it.second }
                    ?.let { if (it.first in FIVE_SET) fiveAmount else oneAmount }
            }
            if (winner != null) return Result(winner, true)
        }

        val scores = HashMap<Int, Float>()
        for ((v, s) in nums) if (v in VALID) scores[v] = (scores[v] ?: 0f) + s
        for ((v, s) in words) scores[v] = (scores[v] ?: 0f) + s
        val top = scores.maxByOrNull { it.value }?.key
        return if (top != null) Result(top, words.containsKey(top)) else Result(null, false, fuzzy)
    }
}
