package com.sraiy.apnlock.core

import android.content.Context
import android.util.Base64
import java.security.SecureRandom
import javax.crypto.SecretKeyFactory
import javax.crypto.spec.PBEKeySpec

object AppLock {
    var unlocked = false

    private fun prefs(c: Context) = c.getSharedPreferences("app_lock", Context.MODE_PRIVATE)

    fun enabled(c: Context) = prefs(c).contains("hash")

    private fun hash(secret: String, salt: ByteArray): String {
        val spec = PBEKeySpec(secret.toCharArray(), salt, 60_000, 256)
        val bytes = SecretKeyFactory.getInstance("PBKDF2WithHmacSHA256").generateSecret(spec).encoded
        return Base64.encodeToString(bytes, Base64.NO_WRAP)
    }

    /** 返回一次性恢复码。设备所有者应用无法清除数据，忘记密码时必须靠它。 */
    fun setPassword(c: Context, password: String): String {
        val rnd = SecureRandom()
        val salt = ByteArray(16).also { rnd.nextBytes(it) }
        val alphabet = "ABCDEFGHJKLMNPQRSTUVWXYZ23456789"
        val recovery = (1..12).map { alphabet[rnd.nextInt(alphabet.length)] }.joinToString("")
        prefs(c).edit()
            .putString("salt", Base64.encodeToString(salt, Base64.NO_WRAP))
            .putString("hash", hash(password, salt))
            .putString("recovery", hash(recovery, salt))
            .apply()
        unlocked = true
        return recovery
    }

    fun verify(c: Context, input: String): Boolean {
        val p = prefs(c)
        val salt = Base64.decode(p.getString("salt", "") ?: "", Base64.NO_WRAP)
        if (salt.isEmpty()) return false
        if (hash(input, salt) == p.getString("hash", null)) return true
        if (hash(input.uppercase(), salt) == p.getString("recovery", null)) {
            clear(c) // 用恢复码解锁后清除密码
            return true
        }
        return false
    }

    fun clear(c: Context) = prefs(c).edit().clear().apply()
}
