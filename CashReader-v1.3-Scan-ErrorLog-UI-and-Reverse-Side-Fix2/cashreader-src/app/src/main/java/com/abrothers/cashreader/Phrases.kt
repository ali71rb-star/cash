package com.abrothers.cashreader

object Phrases {
    fun amountEn(a: Int) = "You have $a rupees"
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
    fun total(t: Int, lang: String) = if (lang == "ur") totalUr(t) else totalEn(t)

    fun amount(a: Int, lang: String) = if (lang == "ur") amountUr(a) else amountEn(a)

    fun flashEn(on: Boolean) = if (on) "Turn flashlight on" else "Turn flashlight off"
    fun flashUr(on: Boolean) = if (on) "فلیش لائٹ آن کریں" else "فلیش لائٹ بند کریں"

    const val NO_FLASH_EN = "No flashlight available"
    const val NO_FLASH_UR = "فلیش لائٹ موجود نہیں ہے"

    fun languageName(code: String) = if (code == "ur") "Urdu" else "English"
}
