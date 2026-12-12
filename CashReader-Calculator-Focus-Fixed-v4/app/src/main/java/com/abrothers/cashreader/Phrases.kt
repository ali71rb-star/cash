package com.abrothers.cashreader

object Phrases {
    fun amountEn(a: Int) = "You have $a rupees"
    fun amountUr(a: Int) = "آپ کے پاس ${urduWords(a)} روپے ہیں"
    fun totalEn(a: Int) = "Total scanned so far: $a rupees"
    fun totalUr(a: Int) = "اب تک کل $a روپے اسکین ہو چکے ہیں"
    fun total(a: Int, lang: String) = if (lang == "ur") totalUr(a) else totalEn(a)

    private fun urduWords(a: Int) = when (a) {
        10 -> "دس"
        20 -> "بیس"
        50 -> "پچاس"
        100 -> "ایک سو"
        500 -> "پانچ سو"
        1000 -> "ایک ہزار"
        5000 -> "پانچ ہزار"
        else -> a.toString()
    }

    fun amount(a: Int, lang: String) = if (lang == "ur") amountUr(a) else amountEn(a)

    fun flashEn(on: Boolean) = if (on) "Turn flashlight on" else "Turn flashlight off"
    fun flashUr(on: Boolean) = if (on) "فلیش لائٹ چل رہی ہے" else "فلیش لائٹ بند ہو گئی ہے"

    const val NO_FLASH_EN = "No flashlight available"
    const val NO_FLASH_UR = "فلیش لائٹ موجود نہیں ہے"

    fun languageName(code: String) = if (code == "ur") "Urdu" else "English"
}
