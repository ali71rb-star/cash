package com.abrothers.cashreader

import android.content.Context
import android.media.MediaDataSource
import java.security.MessageDigest
import javax.crypto.Cipher
import javax.crypto.spec.IvParameterSpec
import javax.crypto.spec.SecretKeySpec

object AudioCrypto {
    // Stable key for the bundled encrypted announcement recordings.
    // Do not derive this from the APK signing certificate: a rebuilt APK may
    // be signed differently, which would make every bundled voice unreadable.
    private val audioKey = hexToBytes("ab0ccffe5436f40813bb716c01631d4a27dec2ed95fe8015c9b4212d4182a881")

    private fun hash(s: String): String =
        MessageDigest.getInstance("SHA-256").digest(s.toByteArray()).joinToString("") { "%02x".format(it) }.take(20)

    fun fileName(lang: String, voice: String, amount: Int): String = hash("cr|$lang|$voice|$amount") + ".dat"

    fun beepName(): String = hash("cr|beep") + ".dat"

    private fun hexToBytes(value: String): ByteArray =
        value.chunked(2).map { it.toInt(16).toByte() }.toByteArray()

    private fun key(): ByteArray = audioKey

    fun read(context: Context, assetPath: String): ByteArray {
        val raw = context.assets.open(assetPath).use { it.readBytes() }
        val cipher = Cipher.getInstance("AES/CBC/PKCS5Padding")
        cipher.init(Cipher.DECRYPT_MODE, SecretKeySpec(key(), "AES"), IvParameterSpec(raw, 0, 16))
        return cipher.doFinal(raw, 16, raw.size - 16)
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
