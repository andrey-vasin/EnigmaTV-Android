package ru.e2tv

import kotlin.math.min
import kotlin.math.roundToInt

/** Skin data determines the row geometry. The renderer only supplies measured sizes. */
internal class ChannelRowStyle(n: Node) {
    enum class Position { BEFORE_NAME, AFTER_NAME, END }
    val percent = n["progressMode"] == "percent"
    val position = when (n["progressPosition"]) {
        "beforeName" -> Position.BEFORE_NAME
        "afterName" -> Position.AFTER_NAME
        "end" -> Position.END
        else -> if (percent) Position.AFTER_NAME else Position.END
    }
    val marker = n.int("archiveWidth", 5).coerceIn(2, 10)
    val color = n["archiveColor"]
    private val share = n.int("nameShare", 48).coerceIn(30, 70)
    private val width = n.int("progressBarWidth", 80).coerceIn(24, 200)

    fun barWidth(k: Float, available: Int) =
        min((width * min(k, 1.3f)).roundToInt(), available.coerceAtLeast(0) / 5)

    fun logoWidth(height: Int, wide: Boolean, room: Int) =
        min(if (wide) height * 2 else height * 4 / 3, room.coerceAtLeast(0))

    /** Keep programme titles in a separate column where the design calls for one. */
    fun middle(left: Int, right: Int, start: Int, bar: Int, gap: Int, k: Float): Int {
        val max = (right - gap - bar).coerceAtLeast(start)
        // The native percentage column is anchored to the row. Other dividers split just
        // the text area, so wider logos and channel numbers do not consume the name.
        val split = if (percent) left + (right-left)*share/100 - bar/2
            else start + (right-start-bar)*share/100
        return split.coerceIn((start + (120*k).toInt()).coerceAtMost(max), max)
    }
}

internal object StreamShape {
    fun wide(width: Int, height: Int, pixelAspect: Float): Boolean? =
        if (width <= 0 || height <= 0 || !pixelAspect.isFinite() || pixelAspect <= 0) null
        else width * pixelAspect / height > 1.5f
}

/** One veil over live video. Text and focus are drawn at full contrast above it. */
internal val Look.veil: Int get() = when (dark) {
    1 -> 0xd9000000.toInt()
    2 -> 0xff000000.toInt()
    in 3..13 -> ((dark - 3) * 255 / 10) shl 24
    else -> 0xb3000000.toInt()
}
