package ru.e2tv

import kotlin.math.PI
import kotlin.math.acos
import kotlin.math.ceil
import kotlin.math.cos
import kotlin.math.roundToInt

/** A description keeps its place across clock, logo and EPG repaints only while visible. */
internal class DescriptionScroll {
    private var previous = HashMap<Any, Motion>()
    private var visible = HashMap<Any, Motion>()

    fun beginFrame() {
        val old = previous
        previous = visible
        visible = old
        visible.clear()
    }

    fun show(key: Any, content: Int, height: Int, bar: Boolean, now: Long): Motion? {
        if (height <= 0 || content <= height) return null
        val distance = content - height + if (bar) 0 else 10
        val motion = previous[key]?.takeIf { it.distance == distance }
            ?: Motion(now + if (bar) 10000 else 5000, distance)
        visible[key] = motion
        return motion
    }

    /** OttPlay scrollUp uses jQuery's default swing easing and 80 ms per pixel. */
    class Motion(private val start: Long, val distance: Int) {
        private val duration = 80L * distance

        fun offset(now: Long): Int {
            val t = (now - start).coerceIn(0L, duration).toDouble() / duration
            return (distance * (1 - cos(PI * t)) / 2).roundToInt()
        }

        // Wake only when the rounded position will change. Zero means finished.
        fun nextDelay(now: Long, offset: Int): Long {
            if (offset >= distance) return 0
            val t = acos(1 - (2.0 * offset + 1) / distance) / PI
            return (start - now + ceil(duration * t).toLong()).coerceAtLeast(1L)
        }
    }
}
