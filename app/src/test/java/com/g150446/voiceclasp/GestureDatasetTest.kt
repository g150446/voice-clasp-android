package com.g150446.voiceclasp

import java.io.File
import java.nio.ByteBuffer
import java.nio.ByteOrder
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder

class GestureDatasetTest {

    @get:Rule
    val folder = TemporaryFolder()

    private val condition = CaptureCondition(CaptureArm.RIGHT, CapturePosture.LYING)
    private var receivedAt = 1_800_000_000_000L

    private fun window(
        mode: GestureCaptureMode?,
        result: Int = 1,
        declared: Int = 3,
        ageMs: Int = 40,
    ) = GestureTrajectory(
        session = 1,
        result = result,
        reason = 0,
        periodMs = 25,
        gyroBiasY = 0f,
        samples = (0 until 3).map { GestureTrajectorySample(it * 25, 7, 1f, 2f, 3f, 4f, 5f, 6f) },
        overflow = false,
        notifyError = false,
        declaredCount = declared,
        receivedAtMs = receivedAt++,
        capture = mode?.let { GestureCaptureInfo(it, "0.0.123", 61f, 0.3f, 110f, ageMs, 500) },
    )

    private fun files() = folder.root.listFiles()!!.sortedBy { it.name }
    private fun header(file: File) = file.readLines().first()

    @Test
    fun `an example carries label, arm, posture, set and firmware`() {
        val data = GestureDataset(folder.root)
        assertEquals(
            GestureDataset.Result.SAVED_EXAMPLE,
            data.save(window(GestureCaptureMode.EXAMPLE), condition, "s1"),
        )
        val line = header(files().single())
        assertTrue(line, line.startsWith("# capture label=intentional usable=true set=s1 arm=right posture=lying fw=0.0.123 hold_ms=500 age_ms=40 tilt=61.000 height=0.3000 turn=110.000"))
        assertEquals(5 + 1, files().single().readLines().size)
    }

    @Test
    fun `everyday movement is accidental and claims no arm or posture`() {
        val data = GestureDataset(folder.root)
        data.save(window(GestureCaptureMode.EVERYDAY), condition, "s1")
        val line = header(files().single())
        assertTrue(line, line.contains("label=accidental usable=true set=s1 arm=unknown posture=unknown"))
        assertEquals(GestureDatasetCounts(everyday = 1), data.counts())
    }

    @Test
    fun `incomplete windows and missed examples are kept but not for training`() {
        val data = GestureDataset(folder.root)
        data.save(window(GestureCaptureMode.EXAMPLE, declared = 4), condition, "s")
        data.save(window(GestureCaptureMode.EXAMPLE, ageMs = 51), condition, "s")
        assertEquals(
            GestureDataset.Result.SAVED_MISSED,
            data.save(window(GestureCaptureMode.EXAMPLE, result = 2), condition, "s"),
        )
        assertEquals(3, files().size)
        assertTrue(files().all { header(it).contains("usable=false") })
        assertEquals(GestureDatasetCounts(examples = 2, missed = 1), data.counts())
    }

    @Test
    fun `a full store refuses and keeps what it has`() {
        val data = GestureDataset(folder.root, maxFiles = 2)
        repeat(2) { data.save(window(GestureCaptureMode.EVERYDAY), condition, "s") }
        val before = files()
        assertEquals(
            GestureDataset.Result.FULL,
            data.save(window(GestureCaptureMode.EVERYDAY), condition, "s"),
        )
        assertEquals(before, files())
    }

    @Test
    fun `undo removes only the last one, once`() {
        val data = GestureDataset(folder.root)
        assertFalse(data.undoLast())
        repeat(2) { data.save(window(GestureCaptureMode.EXAMPLE), condition, "s") }
        val first = files().first()
        assertTrue(data.undoLast())
        assertEquals(listOf(first), files())
        assertFalse(data.undoLast())
    }

    @Test
    fun `a dump that was not collected is ignored`() {
        val data = GestureDataset(folder.root)
        assertEquals(GestureDataset.Result.IGNORED, data.save(window(null), condition, "s"))
        assertEquals(
            GestureDataset.Result.IGNORED,
            data.save(window(GestureCaptureMode.OFF), condition, "s"),
        )
        assertTrue(files().isEmpty())
    }

    @Test
    fun `begin version 2 decodes`() {
        val packet = ByteBuffer.allocate(35).order(ByteOrder.LITTLE_ENDIAN)
            .put(byteArrayOf(0, 0x55, 0x36, 2, 9, 1, 0)).putShort(200).putShort(25).putFloat(0f)
            .put(byteArrayOf(2, 0, 0, 123)).putFloat(61f).putFloat(0.3f).putFloat(110f)
            .putShort(1500).putShort(500).array()
        assertEquals(
            GestureCaptureInfo(GestureCaptureMode.EXAMPLE, "0.0.123", 61f, 0.3f, 110f, 1500, 500),
            parseGestureCaptureInfo(packet),
        )
        assertNull(parseGestureCaptureInfo(packet.copyOf(34)))
    }

    @Test
    fun `begin version 3 adds swing and reach, and they are stored`() {
        val packet = ByteBuffer.allocate(43).order(ByteOrder.LITTLE_ENDIAN)
            .put(byteArrayOf(0, 0x55, 0x36, 3, 9, 1, 0)).putShort(200).putShort(25).putFloat(0f)
            .put(byteArrayOf(2, 0, 0, 124)).putFloat(5f).putFloat(0.02f).putFloat(110f)
            .putShort(40).putShort(500).putFloat(85f).putFloat(0.31f).array()
        val info = parseGestureCaptureInfo(packet)!!
        assertEquals(85f, info.swingDeg)
        assertEquals(0.31f, info.reachM)
        GestureDataset(folder.root)
            .save(window(GestureCaptureMode.EXAMPLE).copy(capture = info), condition, "s")
        assertTrue(header(files().single()).endsWith("turn=110.000 swing=85.000 reach=0.3100"))
        assertEquals(2..3, TRAJECTORY_VERSIONS)
    }

    @Test
    fun `undo removes the example, not a movement that came after it`() {
        val data = GestureDataset(folder.root)
        data.save(window(GestureCaptureMode.EXAMPLE), condition, "s")
        assertEquals(
            GestureDataset.Result.SAVED_MISSED,
            data.save(window(GestureCaptureMode.EXAMPLE, result = 3), condition, "s"),
        )
        assertTrue(data.undoLast())
        assertTrue(files().single().name.startsWith("missed_"))
    }
}
