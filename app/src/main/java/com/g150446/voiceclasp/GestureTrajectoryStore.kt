package com.g150446.voiceclasp

import android.util.Log
import java.util.Locale

/**
 * One IMU sample from the node (event 0x37).
 *
 * Sampling is **not uniform**: the node polls the IMU every 25 ms while active
 * but every 50 ms in light sleep, so [tMs] is the only trustworthy time base —
 * the `periodMs` on [GestureTrajectory] is nominal. Gyro reads as 0 until the
 * gyroscope is powered up at the palm-up latch; [FLAG_GYRO_ENABLED] says which
 * samples carry real angular rate.
 */
data class GestureTrajectorySample(
    val tMs: Int,
    val flags: Int,
    val ax: Float,
    val ay: Float,
    val az: Float,
    val gx: Float,
    val gy: Float,
    val gz: Float,
) {
    val gyroEnabled: Boolean get() = (flags and FLAG_GYRO_ENABLED) != 0

    companion object {
        const val FLAG_GYRO_ENABLED = 0x01
        const val FLAG_GYRO_READ_OK = 0x02
        const val FLAG_GYRO_VALID = 0x04
    }
}

/** What the node measured for a collected movement (0x36 version 2). */
data class GestureCaptureInfo(
    val mode: GestureCaptureMode,
    val firmware: String,
    val tiltDeg: Float,
    val heightM: Float,
    val turnDeg: Float,
    /** From the start of the lift to the end of the window. */
    val ageMs: Int,
    val holdMs: Int,
    /** How far the forearm swung towards the palm; null before FW 0.0.124. */
    val swingDeg: Float? = null,
    /** The same as travel of the hand; negative when it went the other way. */
    val reachM: Float? = null,
)

/**
 * The last seconds of movement up to the verdict. [result] is 1 when it passed as a
 * start gesture, 2 when the arm was bent but no twist and hold followed, and 3 when
 * the movement did not even count as bending (0.0.124+).
 */
data class GestureTrajectory(
    val session: Int,
    val result: Int,
    val reason: Int,
    /** Nominal poll interval the node reports; real spacing varies, use tMs. */
    val periodMs: Int,
    val gyroBiasY: Float,
    val samples: List<GestureTrajectorySample>,
    val overflow: Boolean,
    val notifyError: Boolean,
    val declaredCount: Int,
    val receivedAtMs: Long,
    /** Null for the 6 s dump a Mac tool asks for. */
    val capture: GestureCaptureInfo? = null,
) {
    val isMatch: Boolean get() = result == 1
    val complete: Boolean get() = samples.size == declaredCount && !overflow && !notifyError

    /** Indices begin never sent, i.e. chunks lost on the way. */
    val missingSamples: Int get() = (declaredCount - samples.size).coerceAtLeast(0)

    /** Measured spacing, so nobody resamples against the nominal period. */
    fun medianPeriodMs(): Int {
        if (samples.size < 2) return periodMs
        val deltas = samples.zipWithNext { a, b -> b.tMs - a.tMs }.sorted()
        return deltas[deltas.size / 2]
    }

    /**
     * @param milestones the node's own 0x33-0x35 batch, which shares this
     *   trajectory's time origin. Pass null when the milestones came from the
     *   phone-side live slice instead — writing those as if they lined up would
     *   put the segment boundaries in the wrong place.
     */
    fun toCsv(
        milestones: List<GestureDiagEntry>? = null,
        liveDiags: List<GestureDiagEntry>? = null,
    ): String = buildString {
        append("# session=").append(session)
            .append(" result=").append(result)
            .append(" reason=0x").append("%02X".format(reason))
            .append(" nominal_period_ms=").append(periodMs)
            .append(" median_period_ms=").append(medianPeriodMs())
            .append(" gyro_bias_y=").append("%.4f".format(Locale.US, gyroBiasY))
            .append(" declared=").append(declaredCount)
            .append(" received=").append(samples.size)
            .append(" overflow=").append(overflow)
            .append(" notify_error=").append(notifyError)
            .append(" received_at_ms=").append(receivedAtMs)
            .append(" milestones=").append(milestones?.size ?: 0)
            .append(" live=").append(liveDiags?.size ?: 0)
            .append('\n')
        milestones?.forEach { m ->
            append(
                "# milestone %d,0x%02X,0x%02X,%.4f,%.4f,%.4f  %s/%s\n".format(
                    Locale.US, m.tMs, m.stage, m.reason, m.v1, m.v2, m.v3,
                    m.stageName, m.reasonName,
                )
            )
        }
        // The node's history buffer is routinely truncated to its last few
        // entries and its t_ms origin is the first push after a clear, not the
        // trajectory's t0 -- measured 548 ms apart on session=143. The live
        // 0x30 stream carries the whole sequence, so emit it too, timed from
        // the first live entry. Neither base is the trajectory's: derive the
        // sample offsets from the trajectory itself.
        liveDiags?.takeIf { it.isNotEmpty() }?.let { live ->
            val origin = live.first().receivedAtMs
            live.forEach { d ->
                append(
                    "# live %d,0x%02X,0x%02X,%.4f,%.4f,%.4f  %s/%s\n".format(
                        Locale.US, d.receivedAtMs - origin, d.stage, d.reason,
                        d.v1, d.v2, d.v3, d.stageName, d.reasonName,
                    )
                )
            }
        }
        append("t_ms,flags,ax,ay,az,gx,gy,gz\n")
        samples.forEach { s ->
            append(
                "%d,%d,%.5f,%.5f,%.5f,%.4f,%.4f,%.4f\n".format(
                    Locale.US, s.tMs, s.flags, s.ax, s.ay, s.az, s.gx, s.gy, s.gz,
                )
            )
        }
    }
}

/** Assembles one 0x36 / 0x37 / 0x38 batch; [GestureDataset] stores it. */
object GestureTrajectoryStore {
    private const val TAG = "GestureTrajectory"
    private var session = 0
    private var result = 0
    private var reason = 0
    private var periodMs = 0
    private var gyroBiasY = 0f
    private var declaredCount = 0
    private var overflow = false
    private var notifyError = false
    private var receiving = false
    private var capture: GestureCaptureInfo? = null

    /**
     * Indexed by the chunk's own start offset rather than appended.
     *
     * The node has been observed emitting two batches of the same window with
     * their chunks interleaved, and appending merged them into one oversized
     * trajectory (746 samples against a declared 377). Placing each sample at
     * the index the packet states makes a duplicate overwrite itself instead of
     * corrupting the window, whatever the sender does.
     */
    private val buffer = sortedMapOf<Int, GestureTrajectorySample>()

    @Synchronized
    fun onBegin(
        session: Int,
        result: Int,
        reason: Int,
        sampleCount: Int,
        periodMs: Int,
        gyroBiasY: Float,
        capture: GestureCaptureInfo? = null,
    ) {
        this.capture = capture
        this.session = session
        this.result = result
        this.reason = reason
        this.declaredCount = sampleCount
        this.periodMs = periodMs
        this.gyroBiasY = gyroBiasY
        overflow = false
        notifyError = false
        receiving = true
        buffer.clear()
    }

    @Synchronized
    fun onChunk(startIndex: Int, samples: List<GestureTrajectorySample>) {
        if (!receiving) return
        samples.forEachIndexed { i, sample ->
            val index = startIndex + i
            // Anything past what begin declared is not part of this window.
            if (index < declaredCount) buffer[index] = sample
        }
    }

    @Synchronized
    fun onEnd(sentCount: Int, flags: Int): GestureTrajectory? {
        if (!receiving) return null
        receiving = false
        overflow = (flags and 0x01) != 0
        notifyError = (flags and 0x02) != 0
        val trajectory = GestureTrajectory(
            session = session,
            result = result,
            reason = reason,
            periodMs = periodMs,
            gyroBiasY = gyroBiasY,
            samples = buffer.values.toList(),
            overflow = overflow,
            notifyError = notifyError,
            declaredCount = declaredCount,
            receivedAtMs = System.currentTimeMillis(),
            capture = capture,
        )
        buffer.clear()
        Log.i(
            TAG,
            "Trajectory session=$session result=$result samples=${trajectory.samples.size}" +
                "/$declaredCount sent=$sentCount missing=${trajectory.missingSamples} " +
                "overflow=$overflow notifyError=$notifyError",
        )
        return trajectory
    }

    @Synchronized
    fun clear() {
        buffer.clear()
        receiving = false
    }
}
