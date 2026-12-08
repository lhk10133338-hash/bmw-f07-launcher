package com.hyteck.bmwf07launcher.ai

import android.content.Context
import android.util.Base64
import android.util.Log
import com.hyteck.bmwf07launcher.obd.ObdLog
import java.security.KeyStore
import javax.crypto.Cipher
import javax.crypto.KeyGenerator
import javax.crypto.SecretKey
import javax.crypto.spec.GCMParameterSpec
import android.security.keystore.KeyGenParameterSpec
import android.security.keystore.KeyProperties

/**
 * v5.29 (2026-12-08) — where the Gemini key lives.
 *
 * The key is the one thing in this feature that is a secret, and the brief asks for it in
 * `EncryptedSharedPreferences` **or an equally safe store**. `security-crypto` is not in this
 * project's dependency set (and every new dependency is a download this build does not have), so
 * the encryption is done the same way that library does it under the hood: an AES-256-GCM key in
 * the AndroidKeyStore that never leaves it, and the ciphertext + IV in the app's own preferences.
 *
 * If the unit's keystore refuses (some vendor ROMs do), the key is written to the app-private
 * preference file instead — one app, one user, no backup (`allowBackup=false` since v5.18) — and a
 * line in the log says so. **The key itself is never logged, and never in an exception message**:
 * [mask] is the only form that reaches the screen or the log.
 */
object AiSecrets {

    private const val TAG = "MNAiKeys"
    private const val PREFS = "ai_secret_v1"
    private const val KEY_CIPHER = "gemini_key"
    private const val KEY_FALLBACK = "gemini_key_plain"
    private const val KEYSTORE = "AndroidKeyStore"
    private const val ALIAS = "bmw_mn_ai_gemini"
    private const val GCM_TAG_BITS = 128

    /** Stores [key]; a blank value clears it. */
    fun save(context: Context, key: String) {
        val trimmed = key.trim()
        val prefs = context.applicationContext.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
        if (trimmed.isEmpty()) {
            prefs.edit().remove(KEY_CIPHER).remove(KEY_FALLBACK).commit()
            return
        }
        val sealed = runCatching { encrypt(trimmed) }.getOrNull()
        if (sealed != null) {
            prefs.edit().putString(KEY_CIPHER, sealed).remove(KEY_FALLBACK).commit()
            ObdLog.add("Gemini 키 저장 — 안전 저장소(AndroidKeyStore)")
        } else {
            prefs.edit().putString(KEY_FALLBACK, trimmed).remove(KEY_CIPHER).commit()
            ObdLog.add("Gemini 키 저장 — 키스토어를 못 열어 앱 전용 저장소 사용")
        }
    }

    /** The key, or null when none was saved (or it could not be read back). */
    fun load(context: Context): String? {
        val prefs = context.applicationContext.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
        val sealed = prefs.getString(KEY_CIPHER, null)
        if (!sealed.isNullOrBlank()) {
            val opened = runCatching { decrypt(sealed) }.getOrNull()
            if (!opened.isNullOrBlank()) return opened
            ObdLog.add("Gemini 키를 못 열었어 — 설정에서 다시 입력해 줘")
            return null
        }
        return prefs.getString(KEY_FALLBACK, null)?.takeIf { it.isNotBlank() }
    }

    fun clear(context: Context) = save(context, "")

    fun has(context: Context): Boolean = !load(context).isNullOrBlank()

    /**
     * The only form of the key that may be shown or logged: its last four characters, enough for
     * the driver to tell one key from another, useless to anyone else.
     */
    fun mask(key: String?): String {
        if (key.isNullOrBlank()) return "키 없음"
        val tail = key.takeLast(4)
        return "키 저장됨 (…$tail, ${key.length}자)"
    }

    /** One line for the settings screen. */
    fun status(context: Context): String = mask(load(context))

    // --------------------------------------------------------------- encryption

    private fun secretKey(): SecretKey {
        val store = KeyStore.getInstance(KEYSTORE).apply { load(null) }
        (store.getEntry(ALIAS, null) as? KeyStore.SecretKeyEntry)?.let { return it.secretKey }
        val generator = KeyGenerator.getInstance(KeyProperties.KEY_ALGORITHM_AES, KEYSTORE)
        generator.init(
            KeyGenParameterSpec.Builder(
                ALIAS,
                KeyProperties.PURPOSE_ENCRYPT or KeyProperties.PURPOSE_DECRYPT
            )
                .setBlockModes(KeyProperties.BLOCK_MODE_GCM)
                .setEncryptionPaddings(KeyProperties.ENCRYPTION_PADDING_NONE)
                .setKeySize(256)
                .build()
        )
        return generator.generateKey()
    }

    /** `base64(iv || ciphertext)` — one preference string, nothing else to keep in step. */
    private fun encrypt(plain: String): String {
        val cipher = Cipher.getInstance("AES/GCM/NoPadding")
        cipher.init(Cipher.ENCRYPT_MODE, secretKey())
        val iv = cipher.iv
        val ciphertext = cipher.doFinal(plain.toByteArray(Charsets.UTF_8))
        val out = ByteArray(1 + iv.size + ciphertext.size)
        out[0] = iv.size.toByte()
        System.arraycopy(iv, 0, out, 1, iv.size)
        System.arraycopy(ciphertext, 0, out, 1 + iv.size, ciphertext.size)
        return Base64.encodeToString(out, Base64.NO_WRAP)
    }

    private fun decrypt(sealed: String): String {
        val raw = Base64.decode(sealed, Base64.NO_WRAP)
        if (raw.size < 2) throw IllegalArgumentException("short")
        val ivSize = raw[0].toInt()
        if (ivSize <= 0 || ivSize + 1 >= raw.size) throw IllegalArgumentException("iv")
        val iv = raw.copyOfRange(1, 1 + ivSize)
        val ciphertext = raw.copyOfRange(1 + ivSize, raw.size)
        val cipher = Cipher.getInstance("AES/GCM/NoPadding")
        cipher.init(Cipher.DECRYPT_MODE, secretKey(), GCMParameterSpec(GCM_TAG_BITS, iv))
        return String(cipher.doFinal(ciphertext), Charsets.UTF_8)
    }

    /** Kept for a caller that wants the failure rather than a null; never prints the key. */
    fun debugNoKey(reason: String) {
        Log.w(TAG, "key unavailable: $reason")
    }
}
