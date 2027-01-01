package com.g150446.voiceclasp

import android.content.Context

/**
 * Timing of the lift gesture, set in the app and applied by the node (FW 0.0.118+).
 *
 * [holdMs]: how long to stay still after raising the hand and twisting the wrist.
 * [voiceWaitMs]: a gesture recording ends by itself when the node hears no speech for this long.
 */
data class GestureTiming(val holdMs: Int, val voiceWaitMs: Int) {
    fun clamped() = GestureTiming(
        holdMs = holdMs.coerceIn(HOLD_MS_RANGE),
        voiceWaitMs = voiceWaitMs.coerceIn(VOICE_WAIT_MS_RANGE),
    )

    companion object {
        val HOLD_MS_RANGE = 500..3_000
        val VOICE_WAIT_MS_RANGE = 3_000..10_000
        const val HOLD_STEP_MS = 100
        const val VOICE_WAIT_STEP_MS = 1_000
        val DEFAULT = GestureTiming(holdMs = 500, voiceWaitMs = 10_000)
    }
}

internal const val BLE_RX_SET_GESTURE_TIMING = 0x09.toByte()

/** `[0x09][hold_ms u16 LE][voice_wait_ms u16 LE]` */
internal fun gestureTimingCommand(timing: GestureTiming): ByteArray {
    val t = timing.clamped()
    return byteArrayOf(
        BLE_RX_SET_GESTURE_TIMING,
        t.holdMs.toByte(), (t.holdMs shr 8).toByte(),
        t.voiceWaitMs.toByte(), (t.voiceWaitMs shr 8).toByte(),
    )
}

/** Parses the timing ack (event 0x3B, 7 bytes fixed); the values are those the node uses. */
internal fun parseGestureTimingAck(data: ByteArray): BleEvent.GestureTimingAck? {
    if (data.size < 7 || (data[1].toInt() and 0xFF) != 0x55) return null
    if ((data[2].toInt() and 0xFF) != 0x3B) return null
    fun u16(at: Int) = (data[at].toInt() and 0xFF) or ((data[at + 1].toInt() and 0xFF) shl 8)
    return BleEvent.GestureTimingAck(GestureTiming(holdMs = u16(3), voiceWaitMs = u16(5)))
}

/** Snaps a slider position to [step] inside [range]. */
internal fun snapMs(value: Float, range: IntRange, step: Int): Int =
    (Math.round(value / step) * step).coerceIn(range)

internal class GestureTimingPreferences(context: Context) {
    private val preferences = context.applicationContext.getSharedPreferences(
        "gesture_timing",
        Context.MODE_PRIVATE,
    )

    fun timing() = GestureTiming(
        holdMs = preferences.getInt(KEY_HOLD, GestureTiming.DEFAULT.holdMs),
        voiceWaitMs = preferences.getInt(KEY_VOICE_WAIT, GestureTiming.DEFAULT.voiceWaitMs),
    ).clamped()

    fun setTiming(timing: GestureTiming) {
        preferences.edit()
            .putInt(KEY_HOLD, timing.holdMs)
            .putInt(KEY_VOICE_WAIT, timing.voiceWaitMs)
            .apply()
    }

    private companion object {
        private const val KEY_HOLD = "hold_ms"
        private const val KEY_VOICE_WAIT = "voice_wait_ms"
    }
}
