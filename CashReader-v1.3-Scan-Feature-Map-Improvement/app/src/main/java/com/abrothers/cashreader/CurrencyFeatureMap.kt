package com.abrothers.cashreader

/** Persistent, structured Pakistani paper-banknote reference map used by OCR matching. */
object CurrencyFeatureMap {
    data class NoteFeatures(
        val denomination: Int,
        val color: String,
        val frontMarkers: List<String>,
        val backMarkers: List<String>
    )

    data class Match(
        val denomination: Int,
        val side: String,
        val color: String,
        val matchedMarkers: List<String>,
        val score: Int
    )

    val notes: Map<Int, NoteFeatures> = linkedMapOf(
        10 to NoteFeatures(10, "Olive Green",
            listOf("Quaid portrait right", "بینک دولت پاکستان", "دس روپیہ", "serial numbers", "big 10 bottom-right", "۱۰ top-right"),
            listOf("Khyber Pass", "STATE BANK OF PAKISTAN", "big 10", "TEN RUPEES", "۱۰ bottom-right")),
        20 to NoteFeatures(20, "Orange and Green",
            listOf("Quaid portrait right", "بینک دولت پاکستان", "بیس روپیہ", "serial numbers", "big 20 bottom-right", "۲۰ top-right"),
            listOf("Historic landmark", "STATE BANK OF PAKISTAN", "big 20", "TWENTY RUPEES", "۲۰ bottom-right")),
        50 to NoteFeatures(50, "Purple",
            listOf("Quaid portrait right", "بینک دولت پاکستان", "پچاس روپیہ", "serial numbers", "= lower-left mark", "big 50 bottom-right", "۵۰ top-right"),
            listOf("Karakoram Peak", "STATE BANK OF PAKISTAN", "big 50", "FIFTY RUPEES", "۵۰ bottom-right")),
        100 to NoteFeatures(100, "Pink",
            listOf("Quaid portrait right", "بینک دولت پاکستان", "ایک سو روپیہ", "serial numbers", "lower-left tactile marks", "big 100 bottom-right", "۱۰۰ top-right"),
            listOf("Quaid-e-Azam Residency Ziarat", "STATE BANK OF PAKISTAN", "big 100", "ONE HUNDRED RUPEES", "۱۰۰ bottom-right")),
        500 to NoteFeatures(500, "Green",
            listOf("Quaid portrait right", "بینک دولت پاکستان", "پانچ سو روپیہ", "serial numbers", "single dot lower-left", "crescent and star", "big 500 bottom-right", "۵۰۰ top-right"),
            listOf("Badshahi Mosque Lahore", "STATE BANK OF PAKISTAN", "big 500", "FIVE HUNDRED RUPEES", "۵۰۰ bottom-right")),
        1000 to NoteFeatures(1000, "Blue-Grey",
            listOf("Quaid portrait right", "بینک دولت پاکستان", "ایک ہزار روپیہ", "serial numbers", ": two vertical dots lower-left", "crescent and star", "big 1000 bottom-right", "۱۰۰۰ top-right"),
            listOf("Islamia College Peshawar", "STATE BANK OF PAKISTAN", "big 1000", "ONE THOUSAND RUPEES", "۱۰۰۰ bottom-right")),
        5000 to NoteFeatures(5000, "Reddish Brown",
            listOf("Quaid portrait right", "بینک دولت پاکستان", "پانچ ہزار روپیہ", "serial numbers", "three vertical dots lower-left", "crescent and star", "big 5000 bottom-right", "۵۰۰۰ top-right"),
            listOf("Faisal Mosque Islamabad", "STATE BANK OF PAKISTAN", "big 5000", "FIVE THOUSAND RUPEES", "۵۰۰۰ bottom-right"))
    )

    // OCR-visible words/names are mapped to the exact marker descriptions above.
    // Portraits, tactile marks, serials and numeral positions remain stored metadata;
    // they are not falsely treated as OCR-readable evidence.
    private val ocrAliases = mapOf(
        "STATE BANK OF PAKISTAN" to listOf("STATE BANK OF PAKISTAN", "STATE BANK", "PAKISTAN"),
        "بینک دولت پاکستان" to listOf("BANK DAULAT PAKISTAN", "BANK E DAULAT PAKISTAN", "BANK OF PAKISTAN"),
        "Khyber Pass" to listOf("KHYBER PASS"),
        "Historic landmark" to listOf("HISTORIC LANDMARK"),
        "Karakoram Peak" to listOf("KARAKORAM PEAK"),
        "Quaid-e-Azam Residency Ziarat" to listOf("QUAID E AZAM RESIDENCY", "ZIARAT"),
        "Badshahi Mosque Lahore" to listOf("BADSHAHI MOSQUE", "LAHORE"),
        "Islamia College Peshawar" to listOf("ISLAMIA COLLEGE", "PESHAWAR"),
        "Faisal Mosque Islamabad" to listOf("FAISAL MOSQUE", "ISLAMABAD"),
        "TEN RUPEES" to listOf("TEN RUPEES", "TEN"),
        "TWENTY RUPEES" to listOf("TWENTY RUPEES", "TWENTY"),
        "FIFTY RUPEES" to listOf("FIFTY RUPEES", "FIFTY"),
        "ONE HUNDRED RUPEES" to listOf("ONE HUNDRED RUPEES", "ONE HUNDRED"),
        "FIVE HUNDRED RUPEES" to listOf("FIVE HUNDRED RUPEES", "FIVE HUNDRED"),
        "ONE THOUSAND RUPEES" to listOf("ONE THOUSAND RUPEES", "ONE THOUSAND"),
        "FIVE THOUSAND RUPEES" to listOf("FIVE THOUSAND RUPEES", "FIVE THOUSAND"),
        "big 10 bottom-right" to listOf("10"),
        "big 20 bottom-right" to listOf("20"),
        "big 50 bottom-right" to listOf("50"),
        "big 100 bottom-right" to listOf("100"),
        "big 500 bottom-right" to listOf("500"),
        "big 1000 bottom-right" to listOf("1000"),
        "big 5000 bottom-right" to listOf("5000")
    )

    fun match(pieces: List<DenominationParser.Piece>, side: String): Match? {
        val text = pieces.joinToString(" ") { it.text.uppercase() }
            .replace(Regex("[^A-Z0-9 ]"), " ").replace(Regex("\\s+"), " ").trim()
        if (text.isBlank()) return null
        val reverse = side.equals("reverse", ignoreCase = true)
        val candidates = ArrayList<Match>()
        for ((amount, note) in notes) {
            val markers = if (reverse) note.backMarkers else note.frontMarkers
            val hits = markers.filter { marker ->
                val aliases = ocrAliases[marker] ?: listOf(marker.uppercase())
                aliases.any { alias ->
                    val normalized = alias.uppercase().replace(Regex("[^A-Z0-9 ]"), " ").replace(Regex("\\s+"), " ").trim()
                    normalized.length >= 2 && Regex("(^| )${Regex.escape(normalized)}( |$)").containsMatchIn(text)
                }
            }.distinct()
            // Require multiple independent OCR markers. A serial number or a single
            // common State Bank phrase alone can never identify a note.
            val hasDenominationWord = hits.any {
                it.contains("RUPEES") || it.contains("روپیہ") || it.startsWith("big ")
            }
            if (hits.size >= 2 && hasDenominationWord) {
                candidates.add(Match(amount, if (reverse) "Back" else "Front", note.color, hits, hits.size))
            }
        }
        return candidates.maxByOrNull { it.score }
    }
}
