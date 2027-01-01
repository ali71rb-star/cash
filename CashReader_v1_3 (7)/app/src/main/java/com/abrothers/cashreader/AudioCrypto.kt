package com.abrothers.cashreader

import android.content.Context
import android.media.MediaDataSource

object AudioCrypto {
    // Voices and the beep are stored AES encrypted: 16 bytes of IV followed by the data.
    fun fileName(lang: String, voice: String, amount: Int): String = "$amount.bin"

    fun beepName(): String = "beep.bin"

    private fun key() = javax.crypto.spec.SecretKeySpec(
        java.security.MessageDigest.getInstance("SHA-256")
            .digest(listOf("cash", "reader", "a-brothers", "voices").joinToString("|").toByteArray()).copyOf(16), "AES")

    fun read(context: Context, assetPath: String): ByteArray {
        val data = context.assets.open(assetPath).use { it.readBytes() }
        val cipher = javax.crypto.Cipher.getInstance("AES/CTR/NoPadding")
        cipher.init(javax.crypto.Cipher.DECRYPT_MODE, key(), javax.crypto.spec.IvParameterSpec(data, 0, 16))
        return cipher.doFinal(data, 16, data.size - 16)
    }
}

class BytesDataSource(private val data: ByteArray) : MediaDataSource() {
    override fun readAt(position: Long, buffer: ByteArray, offset: Int, size: Int): Int {
        if (position >= data.size) return -1
        val n = minOf(size, (data.size - position).toInt())
        System.arraycopy(data, position.toInt(), buffer, offset, n)
        return n
    }

    override fun getSize(): Long = data.size.toLong()

    override fun close() {}
}
