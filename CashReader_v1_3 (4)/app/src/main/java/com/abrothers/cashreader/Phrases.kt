package com.abrothers.cashreader

object Phrases {
    fun amountEn(a: Int) = "You have $a rupees"
    fun amountPa(a: Int) = "ਤੁਹਾਡੇ ਕੋਲ ${punjabiWords(a)} ਰੁਪਏ ਹਨ"

    private fun punjabiWords(a: Int) = when (a) {
        10 -> "ਦਸ"
        20 -> "ਵੀਹ"
        50 -> "ਪੰਜਾਹ"
        100 -> "ਇੱਕ ਸੌ"
        500 -> "ਪੰਜ ਸੌ"
        1000 -> "ਇੱਕ ਹਜ਼ਾਰ"
        5000 -> "ਪੰਜ ਹਜ਼ਾਰ"
        else -> a.toString()
    }

    fun amountUr(a: Int) = "آپ کے پاس ${urduWords(a)} روپے ہیں"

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

    private const val URDU_1_99 = "- %s"

    private val URDU: List<String> = URDU_1_99.format("ایک دو تین چار پانچ چھ سات آٹھ نو دس گیارہ بارہ تیرہ چودہ پندرہ سولہ سترہ اٹھارہ انیس بیس اکیس بائیس تیئیس چوبیس پچیس چھبیس ستائیس اٹھائیس انتیس تیس اکتیس بتیس تینتیس چونتیس پینتیس چھتیس سینتیس اڑتیس انتالیس چالیس اکتالیس بیالیس تینتالیس چوالیس پینتالیس چھیالیس سینتالیس اڑتالیس انچاس پچاس اکاون باون ترپن چون پچپن چھپن ستاون اٹھاون انسٹھ ساٹھ اکسٹھ باسٹھ تریسٹھ چونسٹھ پینسٹھ چھیاسٹھ سڑسٹھ اڑسٹھ انہتر ستر اکہتر بہتر تہتر چوہتر پچھتر چھہتر ستتر اٹھہتر اناسی اسی اکیاسی بیاسی تراسی چوراسی پچاسی چھیاسی ستاسی اٹھاسی نواسی نوے اکیانوے بانوے ترانوے چورانوے پچانوے چھیانوے ستانوے اٹھانوے ننانوے").split(" ")

    fun urduNumber(n: Int): String {
        if (n <= 0) return "صفر"
        var rest = n
        val parts = ArrayList<String>()
        val lakh = rest / 100000
        rest %= 100000
        if (lakh > 0) parts.add((if (lakh < 100) URDU[lakh] else lakh.toString()) + " لاکھ")
        val thousand = rest / 1000
        rest %= 1000
        if (thousand > 0) parts.add(URDU[thousand] + " ہزار")
        val hundred = rest / 100
        rest %= 100
        if (hundred > 0) parts.add(URDU[hundred] + " سو")
        if (rest > 0) parts.add(URDU[rest])
        return parts.joinToString(" ")
    }

    fun totalEn(t: Int) = "Total $t rupees"
    fun totalUr(t: Int) = "آپ کے پاس کل ${urduNumber(t)} روپے ہیں"
    fun totalPa(t: Int) = "ਤੁਹਾਡੇ ਕੋਲ ਕੁੱਲ $t ਰੁਪਏ ਹਨ"
    fun total(t: Int, lang: String) = when (lang) { "ur" -> totalUr(t); "pa" -> totalPa(t); else -> totalEn(t) }

    fun amount(a: Int, lang: String) = when (lang) { "ur" -> amountUr(a); "pa" -> amountPa(a); else -> amountEn(a) }

    fun flashEn(on: Boolean) = if (on) "Turn flashlight on" else "Turn flashlight off"
    fun flashUr(on: Boolean) = if (on) "فلیش لائٹ آن کریں" else "فلیش لائٹ بند کریں"
    fun flashPa(on: Boolean) = if (on) "ਫਲੈਸ਼ ਲਾਈਟ ਚਾਲੂ" else "ਫਲੈਸ਼ ਲਾਈਟ ਬੰਦ"

    const val CLEARED_EN = "Calculation cleared"
    const val CLEARED_UR = "حساب صاف کر دیا گیا"
    const val CLEARED_PA = "ਹਿਸਾਬ ਸਾਫ਼ ਕਰ ਦਿੱਤਾ ਗਿਆ"

    const val NO_FLASH_EN = "No flashlight available"
    const val NO_FLASH_UR = "فلیش لائٹ موجود نہیں ہے"
    const val NO_FLASH_PA = "ਫਲੈਸ਼ ਲਾਈਟ ਮੌਜੂਦ ਨਹੀਂ ਹੈ"

    fun languageName(code: String) = when (code) { "ur" -> "Urdu"; "pa" -> "Punjabi"; else -> "English" }
}
