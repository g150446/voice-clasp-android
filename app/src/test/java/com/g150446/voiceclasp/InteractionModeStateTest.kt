package com.g150446.voiceclasp

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class InteractionModeStateTest {
    private class MemoryStorage(var saved: InteractionMode = InteractionMode.AI) : InteractionModeStorage {
        override fun load() = saved
        override fun save(mode: InteractionMode) { saved = mode }
    }

    @Test
    fun setKeepsLiveSavedAndReaderInStep() {
        val storage = MemoryStorage()
        val state = InteractionModeState()
        for (mode in InteractionMode.entries) {
            state.set(mode, storage)
            assertEquals(mode, state.mode.value)
            assertEquals(mode, state.saved(storage))
            assertEquals(mode == InteractionMode.READER, state.readerEnabled.value)
        }
    }

    @Test
    fun enteringReaderOverwritesAStaleSavedHarbor() {
        // The old bug: reader turned on while the saved mode stayed HARBOR, so the poll loop
        // kept restoring Harbor and switched reader off again.
        val storage = MemoryStorage(saved = InteractionMode.HARBOR)
        val state = InteractionModeState()
        state.set(InteractionMode.READER, storage)
        assertEquals(InteractionMode.READER, storage.saved)
        assertTrue(state.readerEnabled.value)
    }

    @Test
    fun reportsReaderChangesOnlyWhenTheyHappen() {
        val storage = MemoryStorage()
        val state = InteractionModeState()
        assertNull(state.set(InteractionMode.HARBOR, storage))
        assertEquals(true, state.set(InteractionMode.READER, storage))
        assertNull(state.set(InteractionMode.READER, storage))
        assertEquals(false, state.set(InteractionMode.AI, storage))
        assertNull(state.set(InteractionMode.OPENCLAW, storage))
    }

    @Test
    fun serviceStopResetsLiveModeButKeepsTheSavedOne() {
        val storage = MemoryStorage()
        val state = InteractionModeState()
        state.set(InteractionMode.HARBOR, storage)
        assertNull(state.resetForServiceStop())
        assertEquals(InteractionMode.AI, state.mode.value)
        assertEquals(InteractionMode.HARBOR, state.saved(storage))

        state.set(InteractionMode.READER, storage)
        assertEquals(false, state.resetForServiceStop())
        assertFalse(state.readerEnabled.value)
    }
}
