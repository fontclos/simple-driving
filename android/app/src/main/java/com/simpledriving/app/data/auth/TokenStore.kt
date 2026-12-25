package com.simpledriving.app.data.auth

import android.content.Context
import android.content.SharedPreferences
import androidx.security.crypto.EncryptedSharedPreferences
import androidx.security.crypto.MasterKey
import com.simpledriving.app.data.model.AuthUserInfo
import com.simpledriving.app.data.model.MobileAuthResponse

interface TokenStore {
    fun accessToken(): String?
    fun refreshToken(): String?
    fun currentUser(): AuthUserInfo?
    fun saveSession(auth: MobileAuthResponse)
    fun clear()
    fun preferredLocale(): String
    fun setPreferredLocale(locale: String)
}

class EncryptedTokenStore(context: Context) : TokenStore {
    private val prefs: SharedPreferences = createEncryptedPrefs(context)

    override fun accessToken(): String? = prefs.getString(KEY_ACCESS, null)
    override fun refreshToken(): String? = prefs.getString(KEY_REFRESH, null)

    override fun currentUser(): AuthUserInfo? {
        val email = prefs.getString(KEY_EMAIL, null) ?: return null
        return AuthUserInfo(
            email = email,
            name = prefs.getString(KEY_NAME, "") ?: "",
            picture = prefs.getString(KEY_PICTURE, "") ?: "",
            isOwner = prefs.getBoolean(KEY_OWNER, false),
        )
    }

    override fun saveSession(auth: MobileAuthResponse) {
        prefs.edit()
            .putString(KEY_ACCESS, auth.accessToken)
            .putString(KEY_REFRESH, auth.refreshToken)
            .putString(KEY_EMAIL, auth.user.email)
            .putString(KEY_NAME, auth.user.name)
            .putString(KEY_PICTURE, auth.user.picture)
            .putBoolean(KEY_OWNER, auth.user.isOwner)
            .apply()
    }

    override fun clear() {
        val lang = preferredLocale()
        prefs.edit().clear().putString(KEY_LOCALE, lang).apply()
    }

    override fun preferredLocale(): String {
        val saved = prefs.getString(KEY_LOCALE, null)
        if (saved == "it" || saved == "en") return saved
        return if (java.util.Locale.getDefault().language.equals("it", ignoreCase = true)) "it" else "en"
    }

    override fun setPreferredLocale(locale: String) {
        prefs.edit().putString(KEY_LOCALE, if (locale == "en") "en" else "it").apply()
    }

    companion object {
        private const val FILE_NAME = "sd_secure_tokens"
        private const val KEY_ACCESS = "access_token"
        private const val KEY_REFRESH = "refresh_token"
        private const val KEY_EMAIL = "user_email"
        private const val KEY_NAME = "user_name"
        private const val KEY_PICTURE = "user_picture"
        private const val KEY_OWNER = "user_is_owner"
        private const val KEY_LOCALE = "preferred_locale"

        private fun createEncryptedPrefs(context: Context): SharedPreferences {
            return try {
                val masterKey = MasterKey.Builder(context)
                    .setKeyScheme(MasterKey.KeyScheme.AES256_GCM)
                    .build()
                EncryptedSharedPreferences.create(
                    context,
                    FILE_NAME,
                    masterKey,
                    EncryptedSharedPreferences.PrefKeyEncryptionScheme.AES256_SIV,
                    EncryptedSharedPreferences.PrefValueEncryptionScheme.AES256_GCM,
                )
            } catch (_: Exception) {
                context.getSharedPreferences(FILE_NAME, Context.MODE_PRIVATE)
            }
        }
    }
}
