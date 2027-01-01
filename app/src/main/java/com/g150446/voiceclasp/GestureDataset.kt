package com.g150446.voiceclasp

import java.io.File
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

/** Files collected so far. */
data class GestureDatasetCounts(
    val examples: Int = 0,
    val everyday: Int = 0,
    /** Examples the detector did not accept; for tuning it, not for training. */
    val missed: Int = 0,
) {
    val total: Int get() = examples + everyday + missed
}

/** Shown under the collection switch. */
data class GestureCaptureStatus(
    val counts: GestureDatasetCounts = GestureDatasetCounts(),
    val canUndo: Boolean = false,
    val message: String = "",
)

/**
 * Training data for the start gesture: one CSV per movement in [dir]. Only arm
 * movement is stored, no sound. The label comes from the mode the node was in
 * when it took the window, so nothing has to be labelled by hand.
 *
 * Nothing is ever pruned: once [maxFiles] is reached [save] refuses, and the
 * caller stops collecting.
 */
internal class GestureDataset(
    private val dir: File,
    private val maxFiles: Int = MAX_FILES,
) {
    enum class Result { SAVED_EXAMPLE, SAVED_EVERYDAY, SAVED_MISSED, FULL, IGNORED, FAILED }

    private var lastFile: File? = null

    @get:Synchronized
    val canUndo: Boolean get() = lastFile != null

    @Synchronized
    fun counts(): GestureDatasetCounts {
        val names = dir.list().orEmpty()
        return GestureDatasetCounts(
            examples = names.count { it.startsWith(EXAMPLE) },
            everyday = names.count { it.startsWith(EVERYDAY) },
            missed = names.count { it.startsWith(MISSED) },
        )
    }

    /** @param set identifies one sitting; training and test never share one. */
    @Synchronized
    fun save(t: GestureTrajectory, condition: CaptureCondition, set: String): Result {
        val capture = t.capture ?: return Result.IGNORED
        if (t.samples.isEmpty()) return Result.IGNORED
        val (prefix, label, result) = when {
            capture.mode == GestureCaptureMode.EVERYDAY && t.isMatch ->
                Triple(EVERYDAY, "accidental", Result.SAVED_EVERYDAY)
            capture.mode == GestureCaptureMode.EXAMPLE && t.isMatch ->
                Triple(EXAMPLE, "intentional", Result.SAVED_EXAMPLE)
            capture.mode == GestureCaptureMode.EXAMPLE ->
                Triple(MISSED, "intentional", Result.SAVED_MISSED)
            else -> return Result.IGNORED
        }
        if (counts().total >= maxFiles) return Result.FULL
        val example = capture.mode == GestureCaptureMode.EXAMPLE
        // The whole lift must be inside the window, with no packet lost.
        val usable = t.isMatch && t.complete && t.samples.last().tMs >= capture.ageMs
        val header = "# capture label=$label usable=$usable set=$set" +
            " arm=${if (example) condition.arm.key else "unknown"}" +
            " posture=${if (example) condition.posture.key else "unknown"}" +
            " fw=${capture.firmware} hold_ms=${capture.holdMs} age_ms=${capture.ageMs}" +
            " tilt=%.3f height=%.4f turn=%.3f".format(
                Locale.US, capture.tiltDeg, capture.heightM, capture.turnDeg,
            ) +
            (if (capture.swingDeg != null && capture.reachM != null) {
                " swing=%.3f reach=%.4f".format(Locale.US, capture.swingDeg, capture.reachM)
            } else {
                ""
            }) + "\n"
        val stamp = SimpleDateFormat("yyyyMMdd-HHmmss-SSS", Locale.US).format(Date(t.receivedAtMs))
        val file = File(dir, "$prefix$stamp.csv")
        val part = File(dir, ".${file.name}.part")
        return runCatching {
            dir.mkdirs()
            part.writeText(header + t.toCsv())
            check(part.renameTo(file)) { "rename failed" }
            // Arm movements between examples arrive as 3: undo must not hit those.
            if (t.result != 3) lastFile = file
            result
        }.getOrElse {
            part.delete()
            Result.FAILED
        }
    }

    /** Removes the movement saved last, once: for a gesture done wrong. */
    @Synchronized
    fun undoLast(): Boolean {
        val file = lastFile ?: return false
        lastFile = null
        return file.delete()
    }

    companion object {
        const val DIR_NAME = "gesture_trajectories"
        const val MAX_FILES = 3_000
        private const val EXAMPLE = "example_"
        private const val EVERYDAY = "everyday_"
        private const val MISSED = "missed_"
    }
}
