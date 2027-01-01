package com.g150446.voiceclasp

import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class GestureTimingTest {
    @Test
    fun `command carries little endian milliseconds`() {
        assertArrayEquals(
            byteArrayOf(0x09, 0xF4.toByte(), 0x01, 0x10, 0x27),
            gestureTimingCommand(GestureTiming.DEFAULT),
        )
    }

    @Test
    fun `command clamps to the allowed ranges`() {
        assertArrayEquals(
            gestureTimingCommand(GestureTiming(500, 10_000)),
            gestureTimingCommand(GestureTiming(0, 60_000)),
        )
        assertArrayEquals(
            gestureTimingCommand(GestureTiming(3_000, 3_000)),
            gestureTimingCommand(GestureTiming(9_000, 1)),
        )
    }

    @Test
    fun `ack decodes and rejects foreign packets`() {
        val ack = byteArrayOf(0x00, 0x55, 0x3B, 0xDC.toByte(), 0x05, 0x88.toByte(), 0x13)
        assertEquals(BleEvent.GestureTimingAck(GestureTiming(1_500, 5_000)), parseGestureTimingAck(ack))
        assertNull(parseGestureTimingAck(ack.copyOf(6)))
        assertNull(parseGestureTimingAck(ack.copyOf().also { it[2] = 0x3A }))
    }

    @Test
    fun `slider snaps to steps`() {
        assertEquals(1_700, snapMs(1_680f, GestureTiming.HOLD_MS_RANGE, 100))
        assertEquals(3_000, snapMs(2_100f, GestureTiming.VOICE_WAIT_MS_RANGE, 1_000))
        assertEquals(10_000, snapMs(9_999f, GestureTiming.VOICE_WAIT_MS_RANGE, 1_000))
    }

    @Test
    fun `history starts at the latest lift`() {
        fun diag(stage: Int, at: Long) =
            GestureDiagEntry(0, stage, 0, 0f, 0f, 0f, receivedAtMs = at)
        val kept = GestureDiagEntry.sliceForRecording(
            live = listOf(diag(0x26, 1_000), diag(0x28, 2_000), diag(0x26, 3_000), diag(0x29, 5_000)),
            recordingStartMs = 5_100,
            recordingStopMs = 6_000,
        )
        assertEquals(listOf(0x26, 0x29), kept.map { it.stage })
    }
}
