package com.g150446.voiceclasp

import android.content.Context

/** Tap event that starts and stops BLE recording. [OFF]: taps never do; the gesture still can. */
enum class RecordingTapMode {
    SINGLE,
    DOUBLE,
    OFF;

    companion object {
        fun fromStorage(value: String?): RecordingTapMode =
            entries.firstOrNull { it.name == value } ?: DOUBLE
    }
}

/** Persists the recording tap mode. A fresh install records on a double tap. */
internal class RecordingTapPreferences(context: Context) {
    private val preferences = context.applicationContext.getSharedPreferences(
        PREFERENCES_NAME,
        Context.MODE_PRIVATE,
    )

    fun mode(): RecordingTapMode = RecordingTapMode.fromStorage(
        preferences.getString(KEY_MODE, null),
    )

    fun setMode(mode: RecordingTapMode) {
        preferences.edit().putString(KEY_MODE, mode.name).apply()
    }

    private companion object {
        private const val PREFERENCES_NAME = "recording_tap"
        private const val KEY_MODE = "mode"
    }
}
