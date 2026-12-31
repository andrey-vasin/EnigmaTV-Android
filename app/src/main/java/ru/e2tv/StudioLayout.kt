package ru.e2tv

import kotlin.math.max
import kotlin.math.roundToInt

internal enum class Studio(val tiled: Boolean = false) {
    CRYSTAL, PREMIERE, MOSAIC(true), DECK(true);

    companion object {
        fun ordered(names: List<String>, defaultSkin: String): List<String> {
            val first = listOf(defaultSkin, "Crystal", "Premiere", "Mosaic", "Deck", CLASSIC_SKIN)
            return first.filter { it in names } + names.filterNot { it in first }
        }

        fun find(name: String?) = when (name) {
            "Crystal" -> CRYSTAL
            "Premiere" -> PREMIERE
            "Mosaic" -> MOSAIC
            "Deck" -> DECK
            else -> null
        }
    }
}

/** Shared FHD coordinates for drawing, hit testing, paging and the video surface. */
internal class StudioLayout(val type: Studio, scale: Float, side: Int, requested: Int, spacing: Int, val guide: Boolean) {
    class Box(val x: Int, val y: Int, val w: Int, val h: Int) {
        val right get() = x + w
        val bottom get() = y + h
    }

    private val deck = type == Studio.DECK
    private val mosaic = type == Studio.MOSAIC
    val tiled = type.tiled && !guide
    val flip = if (guide) side == 1 else side == 2
    private val gridGap = if (deck) 16 else 18
    val columns = when {
        !tiled -> 1
        deck -> if (scale > 1.15f) 4 else 5
        else -> if (scale > 1.15f) 2 else 3
    }
    private fun place(x: Int, y: Int, w: Int, h: Int) = Box(if (flip) 1920 - x - w else x, y, w, h)
    val board = when {
        guide -> place(805, 190, 1052, 752)
        mosaic -> place(43, 118, 1208, 857)
        deck -> Box(44, 450, 1832, 539)
        type == Studio.CRYSTAL -> place(50, 128, 1068, 834)
        else -> place(40, 136, 566, 824)
    }
    val video = when {
        guide -> place(44, 125, 700, 394)
        mosaic -> place(1280, 118, 597, 336)
        deck -> place(44, 101, 564, 317)
        type == Studio.CRYSTAL -> place(1170, 123, 700, 394)
        else -> place(606, 0, 1314, 739)
    }
    val lines = when {
        requested > 0 -> requested.coerceIn(1, 22)
        tiled -> if (deck) (3 / scale).roundToInt().coerceIn(2, 4) else (4 / scale).roundToInt().coerceIn(3, 5)
        else -> (board.h / ((if (guide) 83.5f else if (type == Studio.CRYSTAL) 59.6f else 103f) * scale + spacing)).roundToInt()
    }.coerceAtLeast(1)
    // Manual 22-row mode must still fit in Deck's 539px bottom pane.
    // Allocate space to actual rows first, then to decoration and extra spacing.
    val gap = if (!tiled) spacing else minOf(gridGap + spacing,
        max(0, (board.h - 21 * lines) / max(1, lines-1)))
    val capacity = lines * columns

    // Both the channel grid and the guide keep a page still until focus leaves it.
    fun start(sel: Int) = sel.coerceAtLeast(0) / capacity * capacity

    fun cell(slot: Int): Box {
        val col = slot % columns
        val row = slot / columns
        val gx = if (tiled) gridGap else 0
        val x = col * (board.w + gx) / columns
        val y = row * (board.h + gap) / lines
        return Box(board.x + x, board.y + y, (col + 1) * (board.w + gx) / columns - x - gx,
            (row + 1) * (board.h + gap) / lines - y - gap)
    }

    /** Stay in the same column, including on an incomplete last page. */
    fun vertical(index: Int, count: Int, delta: Int): Int {
        if (count < 2) return 0
        val next = index + delta * columns
        if (next in 0 until count) return next
        val column = index % columns
        val lastPage = start(count - 1)
        val lastTop = minOf(lastPage + column, count - 1)
        if (delta < 0) return lastTop + (count - 1 - lastTop) / columns * columns
        // A final page shorter than one row may have no tile in this column.
        return if (index < lastPage) lastTop else column
    }

    // At a side edge, keep the same visual row when changing pages.
    fun horizontal(index: Int, count: Int, delta: Int): Int {
        if (count < 2) return 0
        val col = index % columns + delta
        if (col in 0 until columns && index + delta < count) return index + delta
        val pages = (count - 1) / capacity + 1
        val first = (index / capacity + delta + pages) % pages * capacity
        val row = minOf(index % capacity / columns, (count - 1 - first) / columns)
        val left = first + row * columns
        return if (delta > 0) left else minOf(left + columns - 1, count - 1)
    }
}

/** Menu panels use the Crystal FHD artwork, independent of the channel grid. */
internal class StudioMenuLayout(scale: Float, count: Int) {
    val capacity = (826 / (66 * scale)).toInt().coerceIn(1, count.coerceAtLeast(1))
    private val height = minOf(826, capacity * (84 * scale).roundToInt())
    fun y(row: Int) = 129 + height * row / capacity
    companion object {
        val video = StudioLayout.Box(1170, 123, 700, 394)
    }
}

/** The Premiere picon shares the upper two lines. Keep the timeline full width. */
internal object PremiereBar {
    val logo = StudioLayout.Box(76, 790, 160, 132)
    val textLeft = logo.right + 26
}
