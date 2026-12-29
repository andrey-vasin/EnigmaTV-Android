package ru.e2tv

import java.security.MessageDigest

/** Per-playlist video fps, independent of the connected display. No names or URLs on disk. */
internal class ChannelRates(private val prefs: ProfilePrefs) {
    companion object {
        const val KEY = "tv:afr"
        private const val LIMIT = 512
    }

    private val values = linkedMapOf<String, Float>()
    private var loaded: String? = null

    private fun load() {
        val saved = prefs.getString(KEY, null)
        if (saved == loaded) return
        loaded = saved
        values.clear()
        saved?.splitToSequence(' ')?.take(LIMIT)?.forEach { pair ->
            val fps = pair.substringAfter(':').toFloatOrNull() ?: return@forEach
            if (fps in 1f..240f) values[pair.substringBefore(':')] = fps
        }
    }

    fun key(channel: String): String {
        val bytes = MessageDigest.getInstance("SHA-256").digest(channel.toByteArray())
        return java.math.BigInteger(1, bytes.copyOf(12)).toString(16)
    }

    operator fun get(key: String): Float? {
        load()
        return values[key]
    }

    fun remember(key: String, fps: Float) {
        if (fps !in 1f..240f || get(key) == fps) return
        values.remove(key)
        values[key] = fps
        if (values.size > LIMIT) values.remove(values.keys.first())
        loaded = values.entries.joinToString(" ") { "${it.key}:${it.value}" }
        prefs.edit().putString(KEY, loaded).apply()
    }
}
