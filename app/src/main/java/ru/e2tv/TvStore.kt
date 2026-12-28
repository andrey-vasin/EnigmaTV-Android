package ru.e2tv

import android.content.SharedPreferences

/** String lists also work with webOS preferences. Length framing preserves arbitrary group names. */
class TvStore(private val prefs: SharedPreferences) {
    companion object {
        fun encode(items: List<String>) = items.joinToString("") { "${it.length}:$it" }
        fun decode(s: String): List<String> {
            val result = mutableListOf<String>()
            var i = 0
            while (i < s.length) {
                val j = s.indexOf(':', i)
                if (j < 0) return emptyList()
                val n = s.substring(i, j).toIntOrNull() ?: return emptyList()
                if (n !in 0 until (s.length - j)) return emptyList()
                i = j + 1 + n
                result.add(s.substring(j + 1, i))
            }
            return result
        }
        fun <T> ordered(rows: List<T>, ids: List<String>, key: (T) -> String): List<T> {
            if (ids.isEmpty()) return rows
            val ranks = ids.withIndex().associate { it.value to it.index }
            return rows.sortedBy { ranks[key(it)] ?: Int.MAX_VALUE }
        }
        // A provider refresh can temporarily omit streams. Only move the visible slots.
        fun keepSlots(previous: List<String>, current: List<String>): List<String> {
            if (previous.isEmpty()) return current
            val visible = current.toHashSet()
            val out = ArrayList<String>()
            var i = 0
            for (id in previous) {
                if (id !in visible) out.add(id)
                else if (i < current.size) out.add(current[i++])
            }
            while (i < current.size) out.add(current[i++])
            return out
        }
        fun validStream(s: String): Boolean {
            if (s.any { it <= ' ' || it == '\\' }) return false
            if (!s.startsWith("http://", true) && !s.startsWith("https://", true)) return false
            val host = s.substringAfter("://").substringBefore('/').substringBefore('?').substringBefore('#')
            return host.isNotBlank() && '@' !in host && host.substringBefore(':').isNotEmpty()
        }
    }

    private fun path(key: String) = if (key.startsWith("fav/")) key else "tv:$key"
    fun get(key: String) = decode(prefs.getString(path(key), null).orEmpty())
    fun save(key: String, data: List<String>) {
        val e = prefs.edit()
        if (data.isEmpty()) e.remove(path(key)) else e.putString(path(key), encode(data))
        e.apply()
    }
    fun remember(key: String, limit: Int) = save("recent", (listOf(key) + get("recent").filter { it != key }).take(limit))
    fun bookmark(key: String, position: Long, now: Long) =
        save("resume", listOf(key, position.toString(), now.toString()))
    fun resume(key: String, now: Long): Long? {
        val b = get("resume")
        if (b.size != 3 || b[0] != key || now - (b[2].toLongOrNull() ?: return null) !in 0L..604800L) return null
        return b[1].toLongOrNull()?.takeIf { it in 1 until now }
    }
    fun streams(key: String) = get("streams/$key").take(3).filter(::validStream)
    fun setStream(key: String, index: Int, url: String): Boolean {
        if (index !in 0..2 || url.isNotEmpty() && !validStream(url)) return false
        val old = get("streams/$key")
        save("streams/$key", List(3) { if (index == it) url else old.getOrNull(it).orEmpty() })
        return true
    }
}
