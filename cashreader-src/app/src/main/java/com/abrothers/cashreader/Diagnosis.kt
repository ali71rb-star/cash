package com.abrothers.cashreader

object Diagnosis {
    fun why(meta: CamMeta?, colour: ColorClassifier.Result?, noText: Boolean, hasContext: Boolean, hasAmount: Boolean): String {
        val r = ArrayList<String>()
        // Do not classify a frame as dark from ISO/exposure metadata alone.
        // That estimate is camera-dependent and may say "dark" even when the
        // actual analyzed pixels are bright enough for OCR. Use measured frame
        // brightness below instead.
        if (colour != null && colour.brightness > 225f) r.add("overexposed (brightness ${colour.brightness.toInt()})")
        if (colour != null && colour.brightness < 45f) r.add("picture too dark (brightness ${colour.brightness.toInt()})")
        val d = meta?.distanceCm()
        if (d != null && d < 8f) r.add("note too close (focus ${d.toInt()} cm)")
        if (meta != null && meta.afState >= 0 && !meta.focused()) r.add("camera not focused (af=${meta.afName()})")
        if (colour != null && colour.coloured >= 0.9f && noText) r.add("note fills the whole view")
        if (colour != null && colour.sharpness < 2f && noText) r.add("picture blurry or without detail (sharp=${"%.1f".format(colour.sharpness)})")
        if (!hasAmount) {
            if (noText && r.isEmpty()) r.add("no printed text found (note not in view or not readable)")
            if (!noText && !hasContext) r.add("text found but it is not note text")
            if (!noText && hasContext) r.add("note text found but denomination not readable (part of note hidden or numerals blurred)")
        }
        return r.joinToString("; ").ifBlank { "ok" }
    }

    fun category(why: String): String = when {
        why == "ok" -> "ok"
        why.contains("picture too dark") -> "dark"
        why.contains("overexposed") -> "overexposed"
        why.contains("too close") || why.contains("fills the whole") -> "close"
        why.contains("not focused") -> "unfocused"
        why.contains("blurry") -> "blurry"
        why.contains("no printed text") -> "no-text"
        else -> "partial"
    }
}
