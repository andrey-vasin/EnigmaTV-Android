package ru.e2tv

/** Main-thread decisions for one active video. A new observation invalidates queued readings
 * even if we zap A -> B -> A and Media3 reuses the same format instance. */
internal class PlaybackRate(private val display: AutoFrameRate, private val memory: ChannelRates) {
    class Observation(val format: Any, val key: String?, var fps: Float, val needsSamples: Boolean)

    var active: Observation? = null
        private set
    private var fallback = 0
    private var expired = false

    /** A null channel denotes a recording or a backup. Neither reads nor writes live-channel fps. */
    fun ready(format: Any, declared: Float, channel: String?, fallbackHz: Int): Observation {
        fallback = fallbackHz
        val same = active?.takeIf { it.format === format }
        if (same != null) {
            applyRate(same)
            return same
        }
        val key = channel?.let(memory::key)
        val rate = VideoCadence.normalize(declared)
        val initial = if (rate > 0) rate else key?.let { memory[it] } ?: 0f
        val observation = Observation(format, key, initial, rate == 0f)
        active = observation
        expired = false
        if (key != null && rate > 0) memory.remember(key, rate)
        applyRate(observation)
        return observation
    }

    fun measured(observation: Observation, fps: Float) {
        if (active !== observation || !observation.needsSamples || fps !in 1f..240f) return
        if (observation.fps == fps) return
        observation.fps = fps
        observation.key?.let { memory.remember(it, fps) }
        applyRate(observation)
    }

    fun timeout(observation: Observation) {
        if (active !== observation || observation.fps > 0f) return
        expired = true
        applyRate(observation)
    }

    private fun applyRate(observation: Observation) {
        if (observation.fps > 0f || expired) display.match(observation.fps, fallback)
    }

    fun reset(release: Boolean) {
        active = null
        if (release) display.clear()
    }
}
