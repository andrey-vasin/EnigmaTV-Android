package ru.e2tv

import kotlin.math.abs
import kotlin.math.round

/** Window-local display selection, independent of the decoder and of the Sber TV tunnel. */
internal class AutoFrameRate(private val output: Output) {
    data class Mode(val id: Int, val width: Int, val height: Int, val hz: Float)
    data class Screen(val current: Mode, val modes: List<Mode>, val preference: Int) {
        fun usable(mode: Mode) = mode.id > 0 && mode.width == current.width && mode.height == current.height &&
            mode.hz.isFinite() && mode.hz > 0

        fun singleRateHint(): String? {
            val hz = modes.filter(::usable).map { it.hz }.distinct().singleOrNull() ?: return null
            val value = java.text.NumberFormat.getNumberInstance(UiLanguage.locale).format(hz)
            return tr(SINGLE_RATE).replace("{hz}", value)
        }
    }
    interface Output {
        fun screen(): Screen?
        fun request(id: Int): Boolean
        fun watch(target: Mode?) {}
    }

    private var original: Int? = null
    private var requested: Int? = null

    /** Do not reset between channels. A switch may still be pending when the next stream starts. */
    fun match(fps: Float, fallback: Int) {
        val screen = output.screen() ?: return
        val target = select(screen, fps, fallback) ?: return clear()
        if (requested == target.id && screen.preference == target.id) return
        // The panel may still show the previous mode after clear(). Pin the preference
        // even on a matching panel until we explicitly release it.
        if (requested == null && screen.preference == target.id) return
        if (output.request(target.id)) {
            if (original == null) original = screen.preference
            requested = target.id
            output.watch(target)
        }
    }

    fun clear() {
        output.watch(null)
        val previous = original ?: return
        if (output.request(previous)) {
            requested = null
            original = null
        }
    }

    companion object {
        const val SINGLE_RATE = "Устройство предоставляет только один режим — {hz} Гц. Автоматическое переключение недоступно."
        /** Keep an exact active mode. For other ties preserve the FOSS device order. */
        fun select(screen: Screen, fps: Float, fallback: Int): Mode? {
            fun matching(rate: Float, film: Boolean = false): Mode? {
                if (!rate.isFinite() || rate < 1f) return null
                var match: Mode? = null
                for (mode in screen.modes) {
                    if (!screen.usable(mode)) continue
                    val multiple = if (film) 2.5f else round(mode.hz / rate)
                    if (multiple < 1 || abs(mode.hz - multiple * rate) >= 0.01f) continue
                    if (mode.id == screen.current.id) return mode
                    match = mode
                }
                return match
            }
            val rate = VideoCadence.normalize(fps)
            matching(rate)?.let { return it }
            // Only bridge the common 1000/1001 families. Never approximate arbitrary rates.
            val neighbour = VideoCadence.neighbour(rate)
            matching(neighbour)?.let { return it }
            // A 24 fps film on a 50/60-only TV has a standard 3:2 cadence at 60 Hz.
            if (rate == 24f || neighbour == 24f) {
                matching(rate, film = true)?.let { return it }
                matching(neighbour, film = true)?.let { return it }
            }
            return matching(fallback.toFloat())
        }
    }
}
