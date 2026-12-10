package com.g150446.voiceclasp

import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow

/** Where the chosen interaction mode survives a restart. */
internal interface InteractionModeStorage {
    fun load(): InteractionMode
    fun save(mode: InteractionMode)
}

/**
 * The one owner of the interaction mode.
 *
 * The live mode, the saved mode and reader on/off used to be three separate values that could
 * disagree (a stale saved HARBOR pulled reader mode back into Harbor every poll tick, see
 * documents/reader_harbor_mode_conflict.md). Now:
 * - [mode] is the only writable state, changed only through [set];
 * - reader on/off is not stored at all: [readerEnabled] is `mode == READER`, updated in [set];
 * - every [set] writes the same mode to storage, so the saved value always equals the live one.
 *
 * The one deliberate exception is [resetForServiceStop]: the live mode drops to AI while the
 * saved mode is kept, so the next service start restores it. Storage is read only by [saved].
 */
internal class InteractionModeState {
    private val _mode = MutableStateFlow(InteractionMode.AI)
    val mode: StateFlow<InteractionMode> = _mode.asStateFlow()

    private val _readerEnabled = MutableStateFlow(false)
    val readerEnabled: StateFlow<Boolean> = _readerEnabled.asStateFlow()

    /**
     * Makes [mode] live and saves it.
     * @return the reader change this caused: true = turned on, false = turned off, null = none.
     */
    @Synchronized
    fun set(mode: InteractionMode, storage: InteractionModeStorage): Boolean? {
        storage.save(mode)
        return apply(mode)
    }

    /** The mode saved by the last [set], for restoring after a restart. */
    fun saved(storage: InteractionModeStorage): InteractionMode = storage.load()

    /** The service stopped: nothing is running a mode, but keep the saved one for the restart. */
    @Synchronized
    fun resetForServiceStop(): Boolean? = apply(InteractionMode.AI)

    private fun apply(mode: InteractionMode): Boolean? {
        _mode.value = mode
        val reader = mode == InteractionMode.READER
        if (_readerEnabled.value == reader) return null
        _readerEnabled.value = reader
        return reader
    }
}
