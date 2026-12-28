package ru.e2tv

import android.content.SharedPreferences
import kotlin.math.roundToInt

/** Position and size use the same 1920 × 1080 coordinates as the LG version. */
internal data class ClockSettings(
    val on: Boolean = false, val x: Int = 1530, val y: Int = 142,
    val size: Int = 80, val color: Int = 0, val shadow: Int = 1
) {
    fun save(prefs: SharedPreferences) {
        prefs.edit().putBoolean("clock_on", on).putInt("clock_x", x).putInt("clock_y", y)
            .putInt("clock_size", size).putInt("clock_color", color).putInt("clock_shadow", shadow).apply()
    }

    companion object {
        fun load(prefs: SharedPreferences): ClockSettings {
            val d = ClockSettings()
            return ClockSettings(prefs.getBoolean("clock_on", d.on),
                prefs.getInt("clock_x", d.x).coerceIn(0, 1920), prefs.getInt("clock_y", d.y).coerceIn(0, 1080),
                prefs.getInt("clock_size", d.size).coerceIn(20, 180),
                prefs.getInt("clock_color", d.color).coerceIn(ClockPalette.colors.indices),
                prefs.getInt("clock_shadow", d.shadow).coerceIn(0, 2))
        }
    }
}

internal object ClockPalette {
    const val COLS = 18
    const val ROWS = 7
    private val hues = intArrayOf(0, 12, 25, 43, 53, 65, 90, 120, 155, 175, 190, 204, 217, 247, 274, 305, 332)
    private val grays = intArrayOf(100, 94, 88, 82, 76, 70, 64)
    private val lights = intArrayOf(92, 86, 80, 74, 69, 64, 56)

    // CSS HSL at 93% saturation, plus one neutral column.
    val colors = IntArray(COLS * ROWS) { i ->
        val col = i % COLS
        val row = i / COLS
        val l = (if (col == 0) grays[row] else lights[row]) / 100.0
        val h = if (col == 0) 0.0 else hues[col - 1] / 30.0
        val a = if (col == 0) 0.0 else 0.93 * minOf(l, 1 - l)
        fun rgb(n: Int): Int {
            val k = (n + h) % 12
            return (255 * (l - a * minOf(k - 3, 9 - k).coerceIn(-1.0, 1.0))).roundToInt()
        }
        (0xff shl 24) or (rgb(0) shl 16) or (rgb(8) shl 8) or rgb(4)
    }
}

internal enum class ClockMode { CLOSED, MENU, MOVE, SIZE, COLOR, SHADOW }

/** Work on a draft. Back cancels the current field, then the whole editor. */
internal class ClockEditor(private val prefs: SharedPreferences) {
    var value = ClockSettings.load(prefs)
        private set
    var focus = 0
        private set
    var mode = ClockMode.CLOSED
        private set
    val editing get() = mode != ClockMode.CLOSED
    private var before = value
    private val fields = listOf(ClockMode.MOVE, ClockMode.SIZE, ClockMode.COLOR, ClockMode.SHADOW)

    fun open() {
        focus = 0
        mode = ClockMode.MENU
    }

    fun ok() {
        if (mode != ClockMode.MENU) {
            if (editing) mode = ClockMode.MENU
            return
        }
        when (focus) {
            0 -> value = value.copy(on = !value.on)
            5 -> { value.save(prefs); mode = ClockMode.CLOSED }
            else -> { before = value; mode = fields[focus - 1] }
        }
    }

    fun back() {
        if (mode == ClockMode.MENU) {
            value = ClockSettings.load(prefs)
            mode = ClockMode.CLOSED
        } else if (editing) {
            value = before
            mode = ClockMode.MENU
        }
    }

    fun arrow(dx: Int, dy: Int) {
        val step = if (dx != 0) dx else -dy
        val v = value
        when (mode) {
            ClockMode.MENU -> if (dx != 0) focus = (focus + dx + 6) % 6
                else if (focus == 0) value = v.copy(on = dy < 0)
                else if (focus == 2 || focus == 4) change(step)
            ClockMode.MOVE -> value = v.copy(x = v.x + dx, y = v.y + dy)
            ClockMode.COLOR -> {
                val cols = ClockPalette.COLS
                val rows = ClockPalette.ROWS
                val row = (v.color / cols + dy + rows) % rows
                value = v.copy(color = row * cols + (v.color % cols + dx + cols) % cols)
            }
            ClockMode.SIZE, ClockMode.SHADOW -> change(step)
            ClockMode.CLOSED -> Unit
        }
    }

    private fun change(step: Int) {
        value = if (focus == 2) value.copy(size = (value.size + step * 2).coerceIn(20, 180))
                else value.copy(shadow = (value.shadow + step + 3) % 3)
    }

    fun position(width: Int): ClockSettings {
        val x = value.x.coerceIn(0, (1920 - width).coerceAtLeast(0))
        val y = value.y.coerceIn(0, 1080 - value.size)
        if (x == value.x && y == value.y) return value
        val visible = value.copy(x = x, y = y)
        if (mode == ClockMode.MOVE) value = visible
        return visible
    }
}

/** One immediate pixel. Repeat speed follows elapsed time, not the remote's repeat rate. */
internal class ClockMotion(val key: Int, private val start: Long) {
    private var pixels = 1L
    fun advance(now: Long): Int {
        val target = (now - start) * 15 / 1000
        if (target <= pixels) return 0
        val step = minOf(2, target - pixels).toInt()
        pixels = target
        return step
    }
    fun nextAt() = start + ((pixels + 1) * 1000 + 14) / 15
}
