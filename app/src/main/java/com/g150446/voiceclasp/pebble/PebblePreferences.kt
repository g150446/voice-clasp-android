package com.g150446.voiceclasp.pebble

import android.content.Context

/** Pebble input on/off. Default off, so Node-only users see no change. */
internal class PebblePreferences(context: Context) {
    private val preferences = context.applicationContext.getSharedPreferences(
        PREFERENCES_NAME,
        Context.MODE_PRIVATE,
    )

    fun enabled(): Boolean = preferences.getBoolean(KEY_ENABLED, false)

    fun setEnabled(enabled: Boolean) {
        preferences.edit().putBoolean(KEY_ENABLED, enabled).apply()
    }

    private companion object {
        private const val PREFERENCES_NAME = "pebble"
        private const val KEY_ENABLED = "enabled"
    }
}
