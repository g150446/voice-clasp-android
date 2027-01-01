package com.g150446.voiceclasp

import android.content.Context

/** What the collected arm movements are. [wire] is the node's value (RX 0x06, FW 0.0.123+). */
enum class GestureCaptureMode(val wire: Int) {
    OFF(0),

    /** Ordinary movement: whatever passes the detector is a false start. */
    EVERYDAY(1),

    /** The start gesture done on purpose. */
    EXAMPLE(2),
    ;

    companion object {
        fun fromWire(value: Int): GestureCaptureMode? = entries.firstOrNull { it.wire == value }
    }
}

enum class CaptureArm(val key: String, val label: String) {
    LEFT("left", "左腕"),
    RIGHT("right", "右腕"),
}

enum class CapturePosture(val key: String, val label: String) {
    SITTING("sitting", "座る"),
    STANDING("standing", "立つ"),
    LYING("lying", "寝る"),
}

/** Written into every example, so results can be checked per arm and posture. */
data class CaptureCondition(
    val arm: CaptureArm = CaptureArm.LEFT,
    val posture: CapturePosture = CapturePosture.SITTING,
)

/**
 * Persisted because everyday collection is meant to stay on for whole days, and
 * the node keeps its own copy only in RAM — the app re-asserts it on connect.
 * Example mode is not kept: left on by accident it would label ordinary
 * movement as meant.
 */
internal class GestureCapturePreferences(context: Context) {
    private val preferences = context.applicationContext.getSharedPreferences(
        PREFERENCES_NAME,
        Context.MODE_PRIVATE,
    )

    fun mode(): GestureCaptureMode =
        if (preferences.getBoolean(KEY_EVERYDAY, false)) {
            GestureCaptureMode.EVERYDAY
        } else {
            GestureCaptureMode.OFF
        }

    fun setMode(mode: GestureCaptureMode) {
        preferences.edit().putBoolean(KEY_EVERYDAY, mode == GestureCaptureMode.EVERYDAY).apply()
    }

    fun condition() = CaptureCondition(
        arm = CaptureArm.entries.firstOrNull { it.name == preferences.getString(KEY_ARM, null) }
            ?: CaptureArm.LEFT,
        posture = CapturePosture.entries
            .firstOrNull { it.name == preferences.getString(KEY_POSTURE, null) }
            ?: CapturePosture.SITTING,
    )

    fun setCondition(condition: CaptureCondition) {
        preferences.edit()
            .putString(KEY_ARM, condition.arm.name)
            .putString(KEY_POSTURE, condition.posture.name)
            .apply()
    }

    private companion object {
        private const val PREFERENCES_NAME = "gesture_capture"
        private const val KEY_EVERYDAY = "everyday"
        private const val KEY_ARM = "arm"
        private const val KEY_POSTURE = "posture"
    }
}
