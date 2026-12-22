package com.abrothers.cashreader

import android.content.Context
import android.content.pm.PackageManager
import android.media.MediaDataSource
import android.os.Build
import java.security.MessageDigest
import javax.crypto.Cipher
import javax.crypto.spec.IvParameterSpec
import javax.crypto.spec.SecretKeySpec

object AudioCrypto {
    private const val SALT = "CR-AUDIO-KEY-1"
    @Volatile private var key: ByteArray? = null

    private fun hash(s: String): String =
        MessageDigest.getInstance("SHA-256").digest(s.toByteArray()).joinToString("") { "%02x".format(it) }.take(20)

    fun fileName(lang: String, voice: String, amount: Int): String = hash("cr|$lang|$voice|$amount") + ".dat"

    fun beepName(): String = hash("cr|beep") + ".dat"

    fun signerBytes(context: Context): ByteArray {
        val pm = context.packageManager
        return if (Build.VERSION.SDK_INT >= 28) {
            val info = pm.getPackageInfo(context.packageName, PackageManager.GET_SIGNING_CERTIFICATES)
            info.signingInfo!!.apkContentsSigners[0].toByteArray()
        } else {
            @Suppress("DEPRECATION")
            val info = pm.getPackageInfo(context.packageName, PackageManager.GET_SIGNATURES)
            @Suppress("DEPRECATION")
            info.signatures!![0].toByteArray()
        }
    }

    private fun key(context: Context): ByteArray {
        key?.let { return it }
        val k = MessageDigest.getInstance("SHA-256").digest(signerBytes(context) + SALT.toByteArray())
        key = k
        return k
    }

    fun read(context: Context, assetPath: String): ByteArray {
        val raw = context.assets.open(assetPath).use { it.readBytes() }
        val cipher = Cipher.getInstance("AES/CBC/PKCS5Padding")
        cipher.init(Cipher.DECRYPT_MODE, SecretKeySpec(key(context), "AES"), IvParameterSpec(raw, 0, 16))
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
