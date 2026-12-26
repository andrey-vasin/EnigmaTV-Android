package ru.e2tv

import android.content.SharedPreferences

/** Program reminders stored as start|channel|category|title. */
class Reminders(private val prefs: SharedPreferences) {
    private fun key(c: Channel, e: Event) = "${e.start}|${c.key}|${e.title}"
    private fun saved() = prefs.getStringSet("remind", emptySet())!!

    fun has(c: Channel, e: Event) = key(c, e) in saved()

    fun toggle(c: Channel, e: Event) {
        val s = HashSet(saved()); val k = key(c, e)
        if (!s.remove(k)) s.add(k)
        prefs.edit().putStringSet("remind", s).apply()
    }

    /**
     * Return channel and program title when due. Remove triggered entries and silently discard
     * those over half an hour late (TV was off).
     */
    fun due(now: Long, chs: List<Channel>): Pair<Channel, String>? {
        val due = saved().filter { (it.substringBefore('|').toLongOrNull() ?: 0) <= now }
        if (due.isEmpty() || chs.isEmpty()) return null
        prefs.edit().putStringSet("remind", HashSet(saved()) - due.toSet()).apply()
        val (t, name, g, title) = due.last().split('|', limit = 4).takeIf { it.size == 4 } ?: return null
        if (now - t.toLong() > 1800) return null
        val c = chs.firstOrNull { it.key == "$name|$g" } ?: return null
        return c to title
    }
}
