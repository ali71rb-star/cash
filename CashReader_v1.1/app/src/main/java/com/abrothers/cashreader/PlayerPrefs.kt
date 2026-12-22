package com.abrothers.cashreader

import android.content.Context

class PlayerPrefs(context: Context, storeName: String = "cash_reader") {
    val raw = context.applicationContext.getSharedPreferences(storeName, Context.MODE_PRIVATE)
    fun bool(key: String, default: Boolean = true) = raw.getBoolean(key, default)
    fun str(key: String, default: String = "") = raw.getString(key, default) ?: default
    fun long(key: String, default: Long = 0) = raw.getLong(key, default)
    fun put(key: String, value: Boolean) { raw.edit().putBoolean(key, value).apply() }
    fun put(key: String, value: String) { raw.edit().putString(key, value).apply() }
    fun put(key: String, value: Long) { raw.edit().putLong(key, value).apply() }
}
