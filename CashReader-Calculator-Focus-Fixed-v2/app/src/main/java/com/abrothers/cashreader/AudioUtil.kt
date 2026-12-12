package com.abrothers.cashreader

import android.content.Context
import android.media.AudioAttributes
import android.media.MediaDataSource
import android.media.MediaPlayer
import java.security.MessageDigest
import javax.crypto.Cipher
import javax.crypto.spec.GCMParameterSpec
import javax.crypto.spec.SecretKeySpec

object AudioUtil {
    // Audio assets are stored only as AES-GCM ciphertext in the APK. The bytes are
    // decrypted in memory for playback and are never written as plaintext files.
    private const val ASSET_KEY_MATERIAL = "CashReader-Audio-Assets-v1|A-Brothers"

    private fun decryptAsset(context: Context, path: String): ByteArray {
        val encryptedPath = path.removeSuffix(".mp3") + ".mp3.enc"
        val packed = context.assets.open(encryptedPath).use { it.readBytes() }
        require(packed.size > 12) { "Encrypted audio asset is invalid: $encryptedPath" }
        val nonce = packed.copyOfRange(0, 12)
        val ciphertext = packed.copyOfRange(12, packed.size)
        val key = MessageDigest.getInstance("SHA-256").digest(ASSET_KEY_MATERIAL.toByteArray(Charsets.UTF_8))
        val cipher = Cipher.getInstance("AES/GCM/NoPadding")
        cipher.init(Cipher.DECRYPT_MODE, SecretKeySpec(key, "AES"), GCMParameterSpec(128, nonce))
        return cipher.doFinal(ciphertext)
    }

    fun playAsset(context: Context, path: String, usage: Int = AudioAttributes.USAGE_MEDIA, onFinished: () -> Unit): MediaPlayer? {
        var mp: MediaPlayer? = null
        return try {
            val audioBytes = decryptAsset(context.applicationContext, path)
            val source = object : MediaDataSource() {
                override fun readAt(position: Long, buffer: ByteArray, offset: Int, size: Int): Int {
                    if (position >= audioBytes.size) return -1
                    val count = minOf(size, audioBytes.size - position.toInt())
                    System.arraycopy(audioBytes, position.toInt(), buffer, offset, count)
                    return count
                }
                override fun getSize(): Long = audioBytes.size.toLong()
                override fun close() { }
            }
            val player = MediaPlayer()
            mp = player
            player.setAudioAttributes(
                AudioAttributes.Builder()
                    .setUsage(usage)
                    .setContentType(AudioAttributes.CONTENT_TYPE_SPEECH)
                    .build()
            )
            player.setDataSource(source)
            player.setOnCompletionListener { m -> m.release(); onFinished() }
            player.setOnErrorListener { m, what, extra ->
                ErrorLog.add(context, "MediaPlayer", "error what=$what extra=$extra path=$path")
                m.release(); onFinished(); true
            }
            player.prepare()
            player.start()
            player
        } catch (e: Throwable) {
            ErrorLog.error(context, "Play $path", e)
            try { mp?.release() } catch (_: Throwable) { }
            null
        }
    }
}
