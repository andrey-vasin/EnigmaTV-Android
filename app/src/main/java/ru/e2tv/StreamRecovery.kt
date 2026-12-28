package ru.e2tv

/** Retry the current address indefinitely. Only count consecutive failures for failover. */
internal class StreamRecovery {
    var repeats = 0
    private var live = false
    private var next = 0
    private var failures = 0

    fun tune(isLive: Boolean) {
        live = isLive
        next = 0
        ready()
    }

    fun ready() { failures = 0 }

    /** null keeps the current stream, including its portal renewal callback. */
    fun failure(backups: List<String>): String? {
        if (!live || next >= backups.size) return null
        if (++failures <= repeats.coerceAtLeast(1)) return null
        failures = 0
        return backups[next++]
    }
}
