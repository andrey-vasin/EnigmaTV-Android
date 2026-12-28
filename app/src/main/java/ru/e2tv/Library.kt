package ru.e2tv

import android.content.SharedPreferences
import android.util.Log
import org.json.JSONArray
import org.json.JSONException
import org.json.JSONObject
import java.io.File

/**
 * Provider channels and categories with user customizations, favorites, category ordering,
 * renaming and hiding, custom categories and adult channel locks. Independent of presentation.
 */
class Library(private val prefs: SharedPreferences, private val opt: Options) {
    var all: List<Channel> = emptyList()
        private set
    var epgUrls: List<String> = emptyList()
        private set
    private var byName: Map<String, Channel> = emptyMap()

    /** Open category. */
    var group: String = prefs.getString("group", ALL)!!
        private set
    /** Channel search results. */
    private var found: List<Channel> = emptyList()
    private val source = (prefs as? ProfilePrefs)?.id ?: "m3u1"
    private val favs = linkedSetOf<String>()
    private var favorites = emptyList<Channel>()
    private fun favoriteKey(c: Channel) = "${c.origin.ifEmpty { source }}|${c.key}"

    private fun refreshFavorites() {
        val current = all.associateBy { it.key }
        favorites = favs.mapNotNull { item ->
            val owner = item.substringBefore('|')
            val key = item.substringAfter('|')
            if (owner == source) current[key]
            else if (owner in Profiles.ids && '|' in key)
                Channel(0, key.substringBeforeLast('|'), "", key.substringAfterLast('|'), null, null, null,
                    0, null, null, 0, emptyMap()).also { it.origin = owner }
            else null
        }
        numCh = null
    }
    private fun saveFavorites() {
        prefs.edit().putString("favorites", JSONArray(favs).toString()).remove("favs").apply()
        refreshFavorites()
    }
    /** Custom category name → ordered channel names. */
    private val own = LinkedHashMap<String, MutableList<String>>()
    /** Correct PIN unlocks adult channels until exit. */
    var unlocked = false
        private set
    private val locale = UiLanguage.locale

    init {
        try {
            val refs = JSONArray(prefs.getString("favorites", "[]")!!)
            for (i in 0 until refs.length()) favs.add(refs.getString(i))
            if (prefs.contains("favs")) {
                val legacy = prefs.getString("legacy", source)
                prefs.getStringSet("favs", emptySet())!!.forEach { favs.add("$legacy|$it") }
                saveFavorites()
            }
            val j = JSONObject(prefs.getString("own", "{}")!!)
            for (k in j.keys()) own[k] = j.getJSONArray(k).let { a -> MutableList(a.length()) { a.getString(it) } }
        } catch (x: JSONException) { Log.w(TAG, "категории", x) }
    }

    // --- channels --------------------------------------------------------------

    /** Updated provider list. */
    fun set(p: Playlist) {
        all = p.channels; epgUrls = p.epgUrls
        all.forEach { it.origin = source }
        refreshFavorites()
        byName = HashMap<String, Channel>().apply { for (c in all) putIfAbsent(c.name, c) }
        fixGroup()
    }

    /** Discard outdated channels after provider change. */
    fun clear() { all = emptyList() }

    fun adult(g: String) = ADULT.containsMatchIn(g)
    fun locked(c: Channel) = opt["adult"] != 0 && !unlocked && adult(c.group)

    /** Check PIN and unlock adult channels if valid. */
    fun unlock(pin: String): Boolean { val ok = pin == prefs.getString("pin", "0000"); if (ok) unlocked = true; return ok }
    fun setPin(pin: String) = prefs.edit().putString("pin", pin).apply()

    /** Channels in the open category. */
    fun view() = channelsOf(group)

    fun channelsOf(g: String): List<Channel> {
        val l = when (g) {
            ALL -> all.filter { !locked(it) }
            FAV -> return favorites.filterNot { locked(it) }
            FOUND -> found
            else -> own[g]?.let { names -> return names.mapNotNull { byName[it] }.filterNot { locked(it) } } ?: all.filter { it.group == g && !locked(it) }
        }
        return if (opt["sort"] == 1) l.sortedBy { it.name.lowercase(locale) } else l
    }

    private var numCh: Channel? = null
    private var numGroup = ""
    private var numVal = 0

    /** Number within open category, falling back to provider numbering for other channels. */
    fun number(ch: Channel): Int {
        if (ch !== numCh || group != numGroup) { numCh = ch; numGroup = group; numVal = view().indexOfFirst { it === ch }.let { if (it < 0) ch.num else it + 1 } }
        return numVal
    }

    /** Find channels by name and open results as a category. */
    fun search(q: String) {
        val n = Epg.norm(q)
        found = if (n.isEmpty()) emptyList() else all.filter { n in Epg.norm(it.name) && !locked(it) }
        setGroup(FOUND)
    }

    fun isFav(ch: Channel) = favoriteKey(ch) in favs
    fun toggleFav(ch: Channel) {
        val ref = favoriteKey(ch)
        if (!favs.remove(ref)) favs.add(ref)
        saveFavorites()
    }

    // --- categories ---------------------------------------------------------

    /** User-defined category order followed by new provider categories. */
    fun groups(): List<String> {
        val hid = hidden()
        val base = (listOfNotNull(ALL.takeIf { opt.on("gAll") }) + own.keys + listOfNotNull(FAV.takeIf { opt.on("gFav") }) +
            all.mapTo(LinkedHashSet()) { it.group }.filter { it.isNotEmpty() && it !in hid && !(opt["adult"] == 2 && adult(it)) }).distinct()
        val order = order()
        if (order.isEmpty()) return base
        val at = order.withIndex().associate { it.value to it.index }
        return base.sortedBy { at[it] ?: Int.MAX_VALUE }
    }

    private fun order(): List<String> = try {
        JSONArray(prefs.getString("catOrder", "[]")!!).let { a -> List(a.length()) { a.getString(it) } }
    } catch (e: JSONException) { emptyList() }

    private fun saveOrder(l: List<String>) = prefs.edit().putString("catOrder", JSONArray(l).toString()).apply()

    /** Display name, editable for provider categories. */
    fun shownGroup(g: String): String = prefs.getString("cat:$g", null) ?: if (g == ALL || g == FAV || g == FOUND) tr(g) else g

    /** Hidden provider categories. */
    private fun hidden(): Set<String> = prefs.getStringSet("hideGroups", emptySet())!!

    fun setGroup(g: String) { group = g; if (g != FOUND) prefs.edit().putString("group", g).apply() }

    /** If the open category disappeared, select the first remaining one. Return true on change. */
    fun fixGroup(): Boolean {
        val g = groups()
        if (group in g || group == FOUND) return false
        setGroup(g.firstOrNull { !adult(it) } ?: ALL)
        return true
    }

    /** Check both original and display names for a match. */
    fun hasGroup(n: String): Boolean {
        val reserved = setOf(ALL, FAV, FOUND) + hidden() + own.keys + all.map { it.group }
        return n in reserved || reserved.any { shownGroup(it) == n }
    }

    /** Move category at i by d and return new order or null if blocked. */
    fun moveGroup(i: Int, d: Int): List<String>? {
        val l = groups().toMutableList()
        if (i !in l.indices || i + d !in l.indices) return null
        val x = l[i]; l[i] = l[i + d]; l[i + d] = x
        saveOrder(l)
        return l
    }

    fun rename(g: String, n: String) {
        if (g in own) {
            val m = own.toList(); own.clear(); for ((k, v) in m) own[if (k == g) n else k] = v; saveOwn()
            saveOrder(order().map { if (it == g) n else it })
            if (group == g) setGroup(n)
        } else prefs.edit().putString("cat:$g", n).apply()
    }

    /** Disable shared categories, delete custom ones and hide provider categories. */
    fun remove(g: String) {
        when (g) {
            ALL -> opt.set("gAll", 0)
            FAV -> opt.set("gFav", 0)
            in own -> { own.remove(g); saveOwn() }
            else -> prefs.edit().putStringSet("hideGroups", HashSet(hidden()) + g).apply()
        }
    }

    /** Restore all hidden provider categories. */
    fun restore() {
        opt.set("gAll", 1); opt.set("gFav", 1)
        prefs.edit().remove("hideGroups").apply()
    }

    // --- custom categories ---------------------------------------------------

    fun isOwn(g: String) = g in own
    fun create(n: String) { own[n] = ArrayList(); saveOwn() }
    fun copy(g: String, n: String) { own[n] = channelsOf(g).mapTo(ArrayList()) { it.name }; saveOwn() }

    /** Custom categories missing this channel. */
    fun ownWithout(ch: Channel) = own.keys.filter { ch.name !in own[it]!! }

    /** Add to a custom category, creating it if needed. */
    fun add(ch: Channel, g: String) { own.getOrPut(g) { ArrayList() }.let { if (ch.name !in it) it.add(ch.name) }; saveOwn() }

    /** Move within the open custom category. Return false if blocked. */
    fun move(ch: Channel, d: Int): Boolean {
        val m = own[group] ?: return false
        val i = m.indexOf(ch.name)
        if (i < 0 || i + d !in m.indices) return false
        m[i] = m[i + d]; m[i + d] = ch.name; saveOwn()
        return true
    }

    /** Remove from the open custom category. Return true if now empty. */
    fun drop(ch: Channel): Boolean {
        val m = own[group] ?: return false
        m.remove(ch.name); saveOwn()
        return m.isEmpty()
    }

    private fun saveOwn() {
        val j = JSONObject()
        for ((k, v) in own) j.put(k, JSONArray(v))
        prefs.edit().putString("own", j.toString()).apply()
    }

    companion object {
        const val ALL = "Все каналы"
        const val FAV = "Избранное"
        const val FOUND = "Найденные каналы"
        private val ADULT = Regex("взросл|xxx|18\\+|adult|эротик|дорослі", RegexOption.IGNORE_CASE)

        /** Import custom categories, open category and settings from app folder e2tv.json. Delete after reading. */
        fun importFile(prefs: SharedPreferences, f: File) {
            if (!f.isFile) return
            try {
                val j = JSONObject(f.readText())
                val e = prefs.edit()
                j.optJSONObject("groups")?.let { e.putString("own", it.toString()) }
                j.optString("group").takeIf { it.isNotEmpty() }?.let { e.putString("group", it) }
                j.optJSONObject("options")?.let { o -> for (k in o.keys()) if (k in Options.ALL) e.putInt("o_$k", o.getInt(k)) }
                e.apply(); f.delete()
            } catch (x: Exception) { Log.w(TAG, "e2tv.json", x) }
        }
    }
}
