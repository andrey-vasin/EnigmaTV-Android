package ru.e2tv

import kotlin.math.abs
import kotlin.math.roundToInt

/** Presentation timestamps from the single video already being rendered, never a network probe.
 * The playback thread owns the buffer. No allocation, sorting or UI work per frame. */
internal class VideoCadence {
    companion object {
        private val standards = floatArrayOf(24000f/1001, 24f, 25f, 30000f/1001, 30f, 50f,
            60000f/1001, 60f, 100f, 120000f/1001, 120f)

        fun normalize(fps: Float): Float {
            if (!fps.isFinite() || fps < 1f) return 0f
            val nearest = standards.minBy { abs(it - fps) }
            return if (abs(fps - nearest) <= nearest * .001f) nearest else fps
        }

        fun neighbour(rate: Float): Float = when (rate) {
            24000f/1001 -> 24f
            30000f/1001 -> 30f
            60000f/1001 -> 60f
            120000f/1001 -> 120f
            24f, 30f, 60f, 120f -> rate * 1000 / 1001
            else -> 0f
        }
    }

    private val intervals = IntArray(272)
    private var count = 0
    private var duration = 0L
    private var previous = Long.MIN_VALUE
    private var millisecondClock = true
    private var lastResult = 0f

    /** Zero means no new stable rate. Source PTS are independent of the screen and CPU timing. */
    fun frame(ptsUs: Long): Float {
        val delta = ptsUs - previous
        val first = previous == Long.MIN_VALUE
        previous = ptsUs
        if (first || delta !in 1L..250_000L) {
            reset()
            return 0f
        }
        intervals[count++] = delta.toInt()
        duration += delta
        if (delta % 1000L != 0L) millisecondClock = false
        // With millisecond timestamps, observe >2 s to distinguish 59.94 from 60.
        if (count < intervals.size && (count < 50 || millisecondClock && duration < 2_100_000)) return 0f
        val found = identify()
        reset()
        if (found == 0f || found == lastResult) return 0f
        lastResult = found
        return found
    }

    private fun reset() {
        count = 0
        duration = 0
        millisecondClock = true
    }

    private fun identify(): Float {
        // A dropped picture spans two or more frame periods. Reject mixed cadences instead
        // of inferring a slower stream, and check total drift to separate fractional rates.
        for (rate in standards) {
            val period = 1_000_000.0 / rate
            var frames = 0
            var single = 0
            for (i in 0 until count) {
                val n = (intervals[i] / period).roundToInt()
                if (n !in 1..8 || abs(intervals[i] - n * period) > 1_100) break
                frames += n
                if (n == 1) single++
                if (i == count - 1 && single * 4 >= count * 3 &&
                    abs(duration - frames * period) <= duration * .00049) return rate
            }
        }
        return 0f
    }
}
