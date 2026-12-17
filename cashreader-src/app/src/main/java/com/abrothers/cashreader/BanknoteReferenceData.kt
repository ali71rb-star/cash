package com.abrothers.cashreader

import android.content.Context
import org.json.JSONObject

/**
 * Offline reverse-side cue database transcribed from State Bank of Pakistan
 * banknote security-feature descriptions. This is reference data, not an ML model.
 * It is checked before template matching; visual templates remain the fallback.
 */
object BanknoteReferenceData {
    data class Match(val amount: Int, val side: String, val landmark: String, val cue: String)

    private data class Entry(
        val amount: Int,
        val side: String,
        val landmark: String,
        val aliases: List<String>
    )

    @Volatile private var cachedEntries: List<Entry>? = null

    fun match(context: Context, pieces: List<DenominationParser.Piece>): Match? {
        if (pieces.isEmpty()) return null
        val entries = entries(context)
        if (entries.isEmpty()) return null

        // ML Kit can return a landmark as one token or split it across several.
        // Compacting all OCR tokens supports both forms and ignores spaces/punctuation.
        val compactText = pieces.joinToString(separator = "") { piece ->
            piece.text.uppercase().filter { it.isLetterOrDigit() }
        }
        if (compactText.isBlank()) return null

        val hits = ArrayList<Pair<Entry, String>>()
        for (entry in entries) {
            val alias = entry.aliases
                .filter { it.isNotBlank() && compactText.contains(it) }
                .maxByOrNull { it.length }
            if (alias != null) hits.add(entry to alias)
        }

        // Ambiguous frames must not force a denomination or a side change.
        val amounts = hits.map { it.first.amount }.distinct()
        if (amounts.size != 1) return null
        val best = hits.maxByOrNull { it.second.length } ?: return null
        return Match(best.first.amount, best.first.side, best.first.landmark, best.second)
    }

    private fun entries(context: Context): List<Entry> {
        cachedEntries?.let { return it }
        synchronized(this) {
            cachedEntries?.let { return it }
            val loaded = try {
                val raw = context.applicationContext.assets.open(
                    "note_reference/banknote_reference_data.json"
                ).bufferedReader(Charsets.UTF_8).use { it.readText() }
                val array = JSONObject(raw).getJSONArray("notes")
                buildList {
                    for (index in 0 until array.length()) {
                        val item = array.getJSONObject(index)
                        val aliasesJson = item.getJSONArray("aliases")
                        val aliases = buildList {
                            for (i in 0 until aliasesJson.length()) {
                                val value = aliasesJson.optString(i).uppercase()
                                    .filter { it.isLetterOrDigit() }
                                if (value.isNotBlank()) add(value)
                            }
                        }
                        val amount = item.optInt("amount", 0)
                        val side = item.optString("side", "")
                        val landmark = item.optString("landmark", "")
                        if (amount in setOf(20, 100, 500, 1000, 5000) &&
                            side == "reverse" && landmark.isNotBlank() && aliases.isNotEmpty()) {
                            add(Entry(amount, side, landmark, aliases))
                        }
                    }
                }
            } catch (_: Throwable) {
                emptyList()
            }
            cachedEntries = loaded
            return loaded
        }
    }
}
