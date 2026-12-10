package com.g150446.voiceclasp

import android.content.Context

/** SharedPreferences storage for [InteractionModeState]; nothing else reads or writes it. */
internal class InteractionModePreferences(context: Context) : InteractionModeStorage {
    private val preferences = context.applicationContext.getSharedPreferences(
        PREFERENCES_NAME,
        Context.MODE_PRIVATE,
    )

    override fun load(): InteractionMode {
        val raw = preferences.getString(KEY_MODE, InteractionMode.AI.name)
        return InteractionMode.entries.firstOrNull { it.name == raw } ?: InteractionMode.AI
    }

    override fun save(mode: InteractionMode) {
        preferences.edit().putString(KEY_MODE, mode.name).apply()
    }

    private companion object {
        private const val PREFERENCES_NAME = "interaction_mode"
        private const val KEY_MODE = "mode"
    }
}
