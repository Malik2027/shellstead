package com.shellstead.security

import android.content.Context

class SecurityPrefs(context: Context) {

    private val prefs = context.applicationContext.getSharedPreferences("security_prefs", Context.MODE_PRIVATE)

    var lockEnabled: Boolean
        get() = prefs.getBoolean(KEY_LOCK, false)
        set(value) = prefs.edit().putBoolean(KEY_LOCK, value).apply()

    /** Secure by default: terminal content is hidden from screenshots and the recents screen. */
    var blockScreenshots: Boolean
        get() = prefs.getBoolean(KEY_SECURE, true)
        set(value) = prefs.edit().putBoolean(KEY_SECURE, value).apply()

    private companion object {
        const val KEY_LOCK = "app_lock"
        const val KEY_SECURE = "block_screenshots"
    }
}
