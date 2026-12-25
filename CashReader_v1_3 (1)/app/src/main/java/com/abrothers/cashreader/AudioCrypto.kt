package com.abrothers.cashreader

import android.content.Context
import android.media.MediaDataSource

object AudioCrypto {
    // Voices and the beep are plain mp3 files now (no encryption).
    fun fileName(lang: String, voice: String, amount: Int): String = "$amount.mp3"

    fun beepName(): String = "beep.mp3"

    fun read(context: Context, assetPath: String): ByteArray =
        context.assets.open(assetPath).use { it.readBytes() }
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
