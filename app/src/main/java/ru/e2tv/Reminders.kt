package ru.e2tv

import android.content.SharedPreferences

/** Program reminders stored as start|channel|category|title. */
class Reminders(private val prefs: SharedPreferences) {
    private fun key(c: Channel, e: Event) = "${e.start}|${c.savedKey}|${e.title}"
    private fun saved() = prefs.getStringSet("remind", emptySet())!!

    /** Older keys have one pipe, newer array keys may themselves contain pipes. */
    internal fun rebind(find: (String) -> Channel?) {
        val old = saved()
        if (old.isEmpty()) return
        val next = old.mapTo(mutableSetOf()) { item ->
            val body = item.substringAfter('|')
            val split = splitAt(body)
            if (split < 0) return@mapTo item
            val c = find(body.take(split)) ?: return@mapTo item
            "${item.substringBefore('|')}|${c.savedKey}${body.substring(split)}"
        }
        if (next != old) prefs.edit().putStringSet("remind", next).apply()
    }

    private fun splitAt(body: String): Int {
        if (body.startsWith("[")) {
            var end = body.indexOf("]|")
            while (end >= 0) {
                val key = body.take(end + 1)
                if (ChannelRef.parts(key).second.isNotEmpty()) return end + 1
                end = body.indexOf("]|", end + 2)
            }
        }
        return body.indexOf('|', body.indexOf('|') + 1)
    }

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
    fun due(now: Long, chs: List<Channel>) = dueAll(now, chs).lastOrNull()
    fun dueAll(now: Long, chs: List<Channel>, lead: Long = 0): List<Pair<Channel, String>> {
        val due = saved().filter { (it.substringBefore('|').toLongOrNull() ?: 0) <= now + lead }
        if (due.isEmpty() || chs.isEmpty()) return emptyList()
        prefs.edit().putStringSet("remind", HashSet(saved()) - due.toSet()).apply()
        return due.sorted().mapNotNull { item -> resolveDue(now, chs, item) }
    }
    private fun resolveDue(now: Long, chs: List<Channel>, item: String): Pair<Channel, String>? {
        if (now - (item.substringBefore('|').toLongOrNull() ?: return null) > 1800) return null
        val body = item.substringAfter('|')
        val at = splitAt(body)
        if (at < 0) return null
        val key = body.take(at)
        val family = ChannelRef.parts(key).first
        val match = chs.firstOrNull { it.key == key || it.keyFor("") == family && it.savedKey == key }
        return match?.let { it to body.substring(at + 1) }
    }
}
