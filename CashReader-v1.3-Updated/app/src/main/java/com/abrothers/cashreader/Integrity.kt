package com.abrothers.cashreader

import android.content.Context
import java.security.MessageDigest

object Integrity {
    private const val PKG = "com.abrothers.cashreader"
    private const val LABEL = "Cash Reader Created by A Brothers"
    private val CERT = "16ed8554c96b1fcb" + "9e561b3d9854a1a8" + "eba58e29f670911e" + "52f1bbaa9962b4b8"

    fun ok(context: Context): Boolean = try {
        context.packageName == PKG &&
            context.applicationInfo.loadLabel(context.packageManager).toString() == LABEL &&
            MessageDigest.getInstance("SHA-256").digest(AudioCrypto.signerBytes(context)).joinToString("") { "%02x".format(it) } == CERT
    } catch (_: Throwable) {
        false
    }
}
