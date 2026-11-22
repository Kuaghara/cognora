package org.example.front.core.auth

import android.content.SharedPreferences
import androidx.security.crypto.EncryptedSharedPreferences
import androidx.security.crypto.MasterKey
import org.example.front.platform.ActivityHolder

actual object PlatformSecureValueStore {
    private const val PREF_NAME = "zhijian_secure_auth"

    private val preferences: SharedPreferences?
        get() {
            val context = ActivityHolder.currentActivity?.applicationContext ?: return null
            val masterKey = MasterKey.Builder(context)
                .setKeyScheme(MasterKey.KeyScheme.AES256_GCM)
                .build()
            return EncryptedSharedPreferences.create(
                context,
                PREF_NAME,
                masterKey,
                EncryptedSharedPreferences.PrefKeyEncryptionScheme.AES256_SIV,
                EncryptedSharedPreferences.PrefValueEncryptionScheme.AES256_GCM
            )
        }

    actual fun read(key: String): String? = preferences?.getString(key, null)

    actual fun write(key: String, value: String) {
        preferences?.edit()?.putString(key, value)?.apply()
    }

    actual fun remove(key: String) {
        preferences?.edit()?.remove(key)?.apply()
    }
}
