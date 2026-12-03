package com.fengkao.timetable.data.ujing

import android.content.Context
import com.fengkao.timetable.data.local.Crypto

/**
 * u净 token 的本地存储。
 *
 * token 是从 u净 官方 App 里取出、由用户手动粘贴的，有效期约 90 天。
 * 与教务、u净 之外的其他凭据完全隔离，落盘前用 Android Keystore 的 AES-GCM 加密。
 */
class UjingStore(context: Context) {
    private val prefs = context.applicationContext
        .getSharedPreferences("ujing_account", Context.MODE_PRIVATE)

    fun token(): String {
        val stored = prefs.getString(KEY_TOKEN, "").orEmpty()
        if (stored.isBlank()) return ""
        return runCatching { Crypto.decrypt(stored) }.getOrElse {
            prefs.edit().remove(KEY_TOKEN).apply()
            ""
        }
    }

    /** token 太长，界面上只回显头尾，方便判断是不是贴错了。 */
    fun maskedToken(): String {
        val raw = token()
        if (raw.length < 16) return raw
        return raw.take(8) + "…" + raw.takeLast(4)
    }

    fun phone(): String = prefs.getString(KEY_PHONE, "").orEmpty()

    fun saveToken(token: String, phone: String = "") {
        val normalized = token.trim()
        val encrypted = runCatching { Crypto.encrypt(normalized) }.getOrElse { "" }
        check(encrypted.isNotBlank()) { "token 保存失败，请重试" }
        check(
            prefs.edit()
                .putString(KEY_TOKEN, encrypted)
                .putString(KEY_PHONE, phone.trim())
                .commit()
        ) { "token 保存失败，请重试" }
    }

    fun clear() {
        prefs.edit().remove(KEY_TOKEN).remove(KEY_PHONE).apply()
    }

    private companion object {
        const val KEY_TOKEN = "token_enc"
        const val KEY_PHONE = "phone"
    }
}
