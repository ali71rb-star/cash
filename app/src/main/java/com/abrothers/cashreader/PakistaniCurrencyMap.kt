package com.abrothers.cashreader

/**
 * Persistent reference data for Pakistani paper banknotes.
 * This file is intentionally independent of the live camera/scanner pipeline.
 * It does not change camera settings, OCR, focus, torch, temporal voting or
 * the existing NoteImageMatcher behaviour.
 */
object PakistaniCurrencyMap {
    data class NoteDefinition(
        val denomination: Int,
        val color: String,
        val frontMarkers: List<String>,
        val backMarkers: List<String>
    )

    data class Detection(
        val denomination: Int,
        val side: Side,
        val color: String,
        val matchedMarkers: List<String>
    ) {
        enum class Side { FRONT, BACK }
        val displayText: String
            get() = "Rs. $denomination — ${side.name.lowercase().replaceFirstChar { it.uppercase() }} side — $color"
    }

    /** Exact reference map supplied for paper currency (coins are excluded). */
    val notes: Map<Int, NoteDefinition> = linkedMapOf(
        10 to NoteDefinition(
            10, "Olive Green",
            listOf("Quaid portrait right", "بینک دولت پاکستان", "دس روپیہ", "serial numbers", "big 10 bottom-right", "۱۰ top-right"),
            listOf("Khyber Pass", "STATE BANK OF PAKISTAN", "big 10", "TEN RUPEES", "۱۰ bottom-right")
        ),
        20 to NoteDefinition(
            20, "Orange and Green",
            listOf("Quaid portrait right", "بینک دولت پاکستان", "بیس روپیہ", "serial numbers", "big 20 bottom-right", "۲۰ top-right"),
            listOf("Historic landmark", "STATE BANK OF PAKISTAN", "big 20", "TWENTY RUPEES", "۲۰ bottom-right")
        ),
        50 to NoteDefinition(
            50, "Purple",
            listOf("Quaid portrait right", "بینک دولت پاکستان", "پچاس روپیہ", "serial numbers", "= lower-left mark", "big 50 bottom-right", "۵۰ top-right"),
            listOf("Karakoram Peak", "STATE BANK OF PAKISTAN", "big 50", "FIFTY RUPEES", "۵۰ bottom-right")
        ),
        100 to NoteDefinition(
            100, "Pink",
            listOf("Quaid portrait right", "بینک دولت پاکستان", "ایک سو روپیہ", "serial numbers", "lower-left tactile marks", "big 100 bottom-right", "۱۰۰ top-right"),
            listOf("Quaid-e-Azam Residency Ziarat", "STATE BANK OF PAKISTAN", "big 100", "ONE HUNDRED RUPEES", "۱۰۰ bottom-right")
        ),
        500 to NoteDefinition(
            500, "Green",
            listOf("Quaid portrait right", "بینک دولت پاکستان", "پانچ سو روپیہ", "serial numbers", "single dot lower-left", "crescent and star", "big 500 bottom-right", "۵۰۰ top-right"),
            listOf("Badshahi Mosque Lahore", "STATE BANK OF PAKISTAN", "big 500", "FIVE HUNDRED RUPEES", "۵۰۰ bottom-right")
        ),
        1000 to NoteDefinition(
            1000, "Blue-Grey",
            listOf("Quaid portrait right", "بینک دولت پاکستان", "ایک ہزار روپیہ", "serial numbers", ": two vertical dots lower-left", "crescent and star", "big 1000 bottom-right", "۱۰۰۰ top-right"),
            listOf("Islamia College Peshawar", "STATE BANK OF PAKISTAN", "big 1000", "ONE THOUSAND RUPEES", "۱۰۰۰ bottom-right")
        ),
        5000 to NoteDefinition(
            5000, "Reddish Brown",
            listOf("Quaid portrait right", "بینک دولت پاکستان", "پانچ ہزار روپیہ", "serial numbers", "three vertical dots lower-left", "crescent and star", "big 5000 bottom-right", "۵۰۰۰ top-right"),
            listOf("Faisal Mosque Islamabad", "STATE BANK OF PAKISTAN", "big 5000", "FIVE THOUSAND RUPEES", "۵۰۰۰ bottom-right")
        )
    )

    /**
     * Matches already-extracted text/marker descriptions against both sides.
     * This is a standalone reference-data helper and is not wired into the scanner.
     * Color is an optional supporting hint; text markers determine the result.
     */
    fun matchMarkers(observedText: String, observedColor: String? = null): Detection? {
        val text = normalize(observedText)
        if (text.isBlank()) return null
        val color = observedColor?.trim()?.lowercase()
        val candidates = mutableListOf<Detection>()
        for (note in notes.values) {
            val front = matched(note.frontMarkers, text)
            val back = matched(note.backMarkers, text)
            if (front.isNotEmpty()) candidates += Detection(note.denomination, Detection.Side.FRONT, note.color, front)
            if (back.isNotEmpty()) candidates += Detection(note.denomination, Detection.Side.BACK, note.color, back)
        }
        return candidates
            .map { candidate ->
                val colorBonus = if (color != null && normalize(candidate.color).contains(color)) 1 else 0
                candidate to (candidate.matchedMarkers.size * 2 + colorBonus)
            }
            .filter { it.second >= 2 }
            .sortedByDescending { it.second }
            .let { ranked ->
                if (ranked.isEmpty()) null
                else if (ranked.size > 1 && ranked[0].second == ranked[1].second &&
                    (ranked[0].first.denomination != ranked[1].first.denomination || ranked[0].first.side != ranked[1].first.side)) null
                else ranked.first().first
            }
    }

    private fun matched(markers: List<String>, normalizedText: String): List<String> =
        markers.filter { marker ->
            val key = normalize(marker)
            key.length >= 3 && normalizedText.contains(key)
        }

    private fun normalize(value: String): String = value
        .lowercase()
        .replace(Regex("[^\\p{L}\\p{N}]+"), " ")
        .trim()
        .replace(Regex("\\s+"), " ")
}
