package ru.e2tv

import kotlin.math.abs
import kotlin.math.round

/** Window-local display selection, independent of the decoder and of the Sber TV tunnel. */
internal class AutoFrameRate(private val output: Output) {
    data class Mode(val id: Int, val width: Int, val height: Int, val hz: Float)
    data class Screen(val current: Mode, val modes: List<Mode>, val preference: Int)
    interface Output {
        fun screen(): Screen?
        fun request(id: Int): Boolean
    }

    private var original: Int? = null
    private var requested: Int? = null

    /** Do not reset between channels. A switch may still be pending when the next stream starts. */
    fun match(fps: Float, fallback: Int) {
        val screen = output.screen() ?: return
        val target = select(screen, fps, fallback) ?: return clear()
        if (requested == target.id && screen.preference == target.id) return
        if (requested == null && screen.current.id == target.id) return
        if (output.request(target.id)) {
            if (original == null) original = screen.preference
            requested = target.id
        }
    }

    fun clear() {
        val previous = original ?: return
        if (output.request(previous)) {
            requested = null
            original = null
        }
    }

    companion object {
        /** FOSS scans modes in display order. Preserve fractional rates and physical resolution. */
        fun select(screen: Screen, fps: Float, fallback: Int): Mode? {
            fun matching(rate: Float): Mode? {
                if (!rate.isFinite() || rate < 1f) return null
                return screen.modes.lastOrNull { mode ->
                    val multiple = round(mode.hz / rate)
                    mode.id > 0 && mode.width == screen.current.width && mode.height == screen.current.height &&
                        multiple >= 1 && abs(mode.hz - multiple * rate) < 0.01f
                }
            }
            return matching(fps) ?: matching(fallback.toFloat())
        }
    }
}
