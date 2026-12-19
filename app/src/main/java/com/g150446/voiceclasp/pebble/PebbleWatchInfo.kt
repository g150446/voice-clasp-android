package com.g150446.voiceclasp.pebble

/**
 * What the watchapp reports about itself in HELLO. Adding a Pebble model should
 * need no Android change: behaviour follows these capabilities, not the model.
 */
internal data class PebbleWatchInfo(
    /** `WatchInfoModel` from the Pebble SDK. */
    val model: Int,
    /** SDK platform name: aplite, basalt, chalk, diorite, emery, flint, gabbro. */
    val platform: String,
    val caps: Int,
    val screenWidth: Int,
    val protocolVersion: Int,
) {
    val hasMicrophone: Boolean get() = caps and PEBBLE_CAP_MIC != 0
    val isRound: Boolean get() = caps and PEBBLE_CAP_ROUND != 0
    val isColor: Boolean get() = caps and PEBBLE_CAP_COLOR != 0
    val protocolCompatible: Boolean get() = protocolVersion == PEBBLE_PROTOCOL_VERSION

    /** Short label for the home screen, e.g. "Pebble Time (basalt)". */
    val displayName: String
        get() = "${modelName(model) ?: "Pebble"} ($platform)"
}

/**
 * Names for `WatchInfoModel` values (SDK 4.44 pebble.h order); unknown future
 * models fall back to the platform name.
 */
internal fun modelName(model: Int): String? = when (model) {
    1 -> "Pebble"
    2 -> "Pebble Steel"
    3 -> "Pebble Time"
    4 -> "Pebble Time Steel"
    5, 6 -> "Pebble Time Round"
    7 -> "Pebble 2 HR"
    8 -> "Pebble 2 SE"
    9 -> "Pebble Time 2"
    10 -> "Pebble 2 Duo"
    11 -> "Pebble Time 2"
    12 -> "Pebble Round 2"
    else -> null
}

internal enum class PebbleLinkState {
    /** Pebble support is switched off in the app. */
    DISABLED,

    /** The Core Pebble app reports no connected watch (or is not installed). */
    WATCH_DISCONNECTED,

    /** A watch is connected but the Voice Clasp watchapp has not answered yet. */
    APP_NOT_RUNNING,

    /** The watchapp is running and has said HELLO. */
    READY,
}

internal data class PebbleStatus(
    val state: PebbleLinkState = PebbleLinkState.DISABLED,
    val watch: PebbleWatchInfo? = null,
)
