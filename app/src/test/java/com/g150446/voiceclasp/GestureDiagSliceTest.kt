package com.g150446.voiceclasp

import org.junit.Assert.assertEquals
import org.junit.Test

/** FW 0.0.122+ reports every gesture start (0x29) just before the recording starts. */
class GestureDiagSliceTest {

    private fun match(atMs: Long, turn: Float) = GestureDiagEntry(
        tMs = 0, stage = 0x29, reason = 0, v1 = 61f, v2 = 0.3f, v3 = turn, receivedAtMs = atMs,
    )

    private fun turns(live: List<GestureDiagEntry>, start: Long) =
        GestureDiagEntry.sliceForRecording(live, start, start + 2_000L).map { it.v3 }

    @Test
    fun `the start report alone is kept with its recording`() {
        assertEquals(listOf(110f), turns(listOf(match(99_600L, 110f)), start = 100_000L))
    }

    @Test
    fun `the report of the recording before is left out`() {
        val live = listOf(match(95_500L, 40f), match(99_600L, 110f))
        assertEquals(listOf(110f), turns(live, start = 100_000L))
        // A tap recording soon after a gesture recording has no report of its own.
        assertEquals(emptyList<Float>(), turns(listOf(match(95_500L, 40f)), start = 100_000L))
    }
}
