package ru.e2tv

import kotlin.math.max
import kotlin.math.min
import kotlin.math.roundToInt

internal const val CLASSIC_SKIN = "OttPlay Classic"

// Some Studio dialogs share this renderer. Only Classic maps the original FOSS size to 80%.
internal fun classicScale(skin: String, userScale: Float): Float =
    if (skin == CLASSIC_SKIN) userScale / .8f else userScale

/** The 1280 × 720 Classic grid at 1.5x. The OSD scales the complete grid to the TV. */
internal class ClassicLayout(val scale: Float, left: Boolean, requested: Int, val gap: Int) {
    val listX = if (left) 15 else 798
    val detailX = if (left) 1122 else 15
    val previewX = if (left) 1137 else 15
    // Keep an explicit page size. In automatic mode reserve space for larger glyphs and gaps.
    val rows = if (requested > 0) requested else (880f / (35.2f * scale + gap)).roundToInt().coerceAtLeast(1)
    val pitch = 880 / rows
    val height = max(1, pitch - gap)
    val font = min(height * .98f, if (requested == 0) 33.3f * scale else
        (945f / rows - 4.5f).coerceIn(24f, 60f) * scale)
    fun page(selection: Int) = selection.coerceAtLeast(0) / rows * rows
    fun top(row: Int) = 100 + row * pitch
    fun pages(count: Int) = max(1, (count + rows - 1) / rows)

    // Bound a combined title + description so the last line can always be reached.
    fun upcomingRows(requested: Int, available: Int, line: Int, description: Boolean): Int {
        val reserved = if (description) line + 10 else 0
        return min(requested, max(0, available - reserved - 8) / line)
    }
}
