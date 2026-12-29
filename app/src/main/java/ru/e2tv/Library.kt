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
class Library(private val prefs: SharedPreferences, private val opt: Options, val access: Parental = Parental(prefs)) {
    var all: List<Channel> = emptyList()
        private set
    var epgUrls: List<String> = emptyList()
        private set
    private var byName: Map<String, Channel> = emptyMap()

    val tv = TvStore(prefs)
    fun channelId(c: Channel) = favoriteKey(c)
    fun local(id: String) = resolve(id)?.takeIf { it.origin == source }

    /** Open category. */
    var group: String = prefs.getString("group", ALL)!!
        private set
    /** Channel search results. */
    private var found: List<Channel> = emptyList()
    private val source = (prefs as? ProfilePrefs)?.id ?: "m3u1"
    private val favs = linkedSetOf<String>()
    private var favorites = emptyList<Channel>()
    private var byKey = emptyMap<String, Channel>()
    private val resolved = mutableMapOf<String, Channel>()
    private val identities = java.util.WeakHashMap<Channel, String>()
    private fun favoriteKey(c: Channel) = identities.getOrPut(c) { ChannelRef.encode(c, source) }
    private fun resolve(ref: String): Channel? {
        resolved[ref]?.let { return it }
        val c = ChannelRef.decode(ref) ?: return byName[ref]
        val match = if (c.origin == source) find(c.key) else c
        return match?.also { resolved[ref] = it }
    }

    private fun refreshFavorites() {
        favorites = favs.mapNotNull(::resolve)
        numCh = null
    }
    private fun saveFavorites() {
        prefs.edit().putString("favorites", JSONArray(favs).toString()).apply()
        refreshFavorites()
    }
    /** Source-aware references. Legacy names are migrated when the playlist is available. */
    private val own = LinkedHashMap<String, MutableList<String>>()
    private val locale = UiLanguage.locale

    init {
        try {
            val refs = JSONArray(prefs.getString("favorites", "[]")!!)
            for (i in 0 until refs.length()) favs.add(refs.getString(i))
            val j = JSONObject(prefs.getString("own", "{}")!!)
            for (k in j.keys()) own[k] = j.getJSONArray(k).let { a -> MutableList(a.length()) { a.getString(it) } }
        } catch (x: JSONException) { Log.w(TAG, "категории", x) }
    }

    // --- channels --------------------------------------------------------------

    /** Updated provider list. */
    fun set(p: Playlist) {
        all = p.channels; epgUrls = p.epgUrls
        identities.clear(); resolved.clear()
        val duplicates = all.groupingBy { it.keyFor("") }.eachCount()
        val seen = mutableMapOf<Pair<String,String>, Int>()
        val ordinals = mutableMapOf<Pair<String,String>,Int>()
        val first = mutableMapOf<String, Channel>()
        val variants = mutableMapOf<String,MutableList<Channel>>()
        for (c in all) {
            c.origin = source
            c.variant = ""
            c.guideOrdinal = 0
            val family = c.key
            first.putIfAbsent(c.legacyKey, c)
            if (duplicates.getValue(family) > 1) {
                variants.getOrPut(family) { mutableListOf() }.add(c)
                val tag = c.tag
                val withinId = family to tag.substringAfter(':')
                c.guideOrdinal = ordinals.getOrDefault(withinId, 0)
                ordinals[withinId] = c.guideOrdinal + 1
                val index = seen.getOrDefault(family to tag, 0)
                seen[family to tag] = index + 1
                c.variant = if (index == 0) tag else "$index$tag"
            }
        }
        siblings = variants
        byKey = all.associateBy { it.key }
        access.rebind(::lockCandidates)
        Reminders(prefs).rebind { match(it, allowRotation = false) }
        if (group == FOUND) found = found.mapNotNull { find(it.savedKey) }
        byName = HashMap<String, Channel>().apply { for (c in all) putIfAbsent(c.name, c) }
        fun localRef(parsed: Channel?, ch: Channel): String {
            val old = parsed?.variant.orEmpty()
            val path = ChannelRef.pathId(old) ?: return favoriteKey(ch)
            // Do not change the durable address on a provisional match. A known duplicate
            // must not turn into a "unique" reference during a temporarily shorter refresh.
            val keep = when {
                !ChannelRef.matches(ch, path) -> old
                !old.startsWith("u@") && ch.variant.isEmpty() -> ch.tag
                else -> ch.savedVariant
            }
            // A partial list renumbers every survivor, even when several remain.
            // Keep each saved position within the same guide ID for a portable export.
            val ordinal = if (!old.startsWith("u@") && old.substringAfter(':') == keep.substringAfter(':'))
                parsed?.guideOrdinal ?: ch.guideOrdinal else ch.guideOrdinal
            return ChannelRef.encode(ch, source, keep, ordinal).also { identities[ch] = it }
        }
        val ordered = linkedSetOf<String>()
        for (ref in favs) {
            val parsed = ChannelRef.decode(ref)
            val actual = when {
                ref.startsWith("$source|") -> first[ref.substringAfter('|')]
                parsed?.origin == source -> find(parsed.key)
                else -> null
            }
            ordered.add(if (actual == null) ref else localRef(parsed, actual))
        }
        if (prefs.contains("favs") && prefs.getString("legacy",source) == source && all.isNotEmpty()) {
            val legacy = prefs.getStringSet("favs", emptySet())!!.toMutableSet()
            for (c in all) if (legacy.remove(c.legacyKey)) ordered.add(favoriteKey(c))
            for (key in legacy) ordered.add("$source|$key")
            prefs.edit().putString("favorites", JSONArray(ordered).toString()).remove("favs").apply()
        }
        if (ordered.toList() != favs.toList()) { favs.clear(); favs.addAll(ordered); saveFavorites() }
        else refreshFavorites()
        var migrated = false
        for (refs in own.values) for (i in refs.indices) {
            val parsed = ChannelRef.decode(refs[i])
            val ch = when {
                parsed == null -> byName[refs[i]]
                parsed.origin == source -> find(parsed.key)
                else -> null
            }
            val updated = if (ch != null) localRef(parsed, ch) else refs[i]
            if (refs[i] != updated) {
                refs[i] = updated
                migrated = true
            }
        }
        if (migrated) saveOwn()
        if (group != FOUND) {
            val groups = groups()
            val preferred = prefs.getString("group", group)
            group = preferred?.takeIf { it in groups } ?: groups.firstOrNull { !adult(it) } ?: ALL
        }
    }

    private var siblings = emptyMap<String,List<Channel>>()

    private fun family(key: String) = siblings[key] ?: listOfNotNull(byKey[key])

    // For protection ambiguity widens a lock. An unlock needs one proven match.
    private fun lockCandidates(key: String, unlocking: Boolean): List<Channel> {
        val (familyKey, tag) = ChannelRef.parts(key)
        val rows = family(familyKey)
        val path = ChannelRef.pathId(tag)
        val id = tag.substringAfter(':', "")
        if (path == null) {
            if (unlocking) return emptyList()
            return if (id.isEmpty()) rows else rows.filter { it.tvgId == id }.ifEmpty { rows }
        }
        val samePath = rows.filter { ChannelRef.matches(it, path) }
        if (unlocking) return listOfNotNull(samePath.singleOrNull())
        if (samePath.isEmpty()) return if (ChannelRef.isProviderId(path)) emptyList() else rows
        if (id.isEmpty() || samePath.any { it.tvgId == id }) return samePath
        return rows.filter { it in samePath || it.tvgId == id }
    }

    /** A missing duplicate stays unresolved until its stream is back. */
    private fun match(key: String, allowRotation: Boolean): Channel? {
        byKey[key]?.let { return it }
        val (familyKey, tag) = ChannelRef.parts(key)
        val rows = family(familyKey)
        if (rows.isEmpty()) return null
        if (tag.isEmpty()) return rows.first()
        val path = ChannelRef.pathId(tag)
        val id = tag.substringAfter(':', "")
        if (path == null) {
            // Pre-fingerprint and portable references use an ordinal within the guide ID.
            val same = if (id.isEmpty()) rows else rows.filter { it.tvgId == id }
            return same.getOrNull(tag.substringBefore(':').toIntOrNull() ?: 0)
        }
        val samePath = rows.filter { ChannelRef.matches(it, path) }
        if (samePath.isNotEmpty()) return samePath.singleOrNull() ?: samePath.singleOrNull { it.tvgId == id }
        if (ChannelRef.isProviderId(path) || !allowRotation || !tag.startsWith("u@")) return null
        return rows.singleOrNull()?.takeIf { id.isEmpty() || it.tvgId.isNullOrEmpty() || it.tvgId == id }
    }

    fun find(key: String?): Channel? = key?.let { match(it, allowRotation = true) }

    internal data class Binding(val channel: Channel?, val stop: Boolean, val startLive: Boolean)

    /** Re-resolving a stream is not a request to abandon a recording. */
    internal fun playbackBinding(key: String?, playing: Channel?, archive: Boolean): Binding {
        val resolved = find(key)
        if (resolved != null && !locked(resolved)) {
            val restart = !archive && (playing == null || playing.url != resolved.url)
            return Binding(resolved, stop = false, startLive = restart)
        }
        // Never silently substitute a sibling for a disappeared stream.
        if (playing != null || (key != null && resolved == null && family(ChannelRef.parts(key).first).isNotEmpty()))
            return Binding(null, stop = playing != null, startLive = false)
        val first = view().firstOrNull { it.origin == source && !locked(it) }
            ?: all.firstOrNull { !locked(it) }
        return Binding(first, stop = false, startLive = first != null)
    }

    fun zapList() = view().ifEmpty { all.filterNot(::hiddenChannel) }

    private fun providerGroup(name: String) = if (name in own || name in listOf(ALL,FAV,FOUND) || name.startsWith(PROVIDER))
        PROVIDER + name else name
    private fun original(g: String) = g.removePrefix(PROVIDER)

    fun adult(g: String) = ADULT.containsMatchIn(g)
    fun flagged(c: Channel) = c.restricted || adult(c.group)
    fun hiddenChannel(c: Channel) = access.mode == 2 && flagged(c)
    fun protectedChannel(c: Channel) = access.isProtected(c, flagged(c))
    fun locked(c: Channel) = hiddenChannel(c) || !access.granted && protectedChannel(c)

    /** Channels in the open category. */
    fun view() = channelsOf(group)

    fun channelsOf(g: String) = displayOrder(g, baseRows(g))

    private fun baseRows(g: String): List<Channel> {
        val l = when (g) {
            ALL -> all.filterNot(::hiddenChannel)
            FAV -> favorites.filterNot(::hiddenChannel)
            FOUND -> found.filterNot(::hiddenChannel)
            else -> own[g]?.let { names -> return names.mapNotNull(::resolve).filterNot(::hiddenChannel) }
                ?: providerChannels(g)
        }
        if (g == FOUND) return l
        val sorted = if (opt["sort"] == 1 && !(g == FAV && prefs.getBoolean("favManual", false))) l.sortedBy { it.name.lowercase(locale) } else l
        if (g == FAV) return sorted
        return TvStore.ordered(sorted, tv.get("order/$g"), ::channelId)
    }

    private fun providerChannels(g: String): List<Channel> {
        val excluded = tv.get("omit/$g").mapNotNull(::local).toSet()
        val added = tv.get("extra/$g").mapNotNull(::local)
        return (all.filter { it.group == original(g) } + added).distinct().filter { it !in excluded && !hiddenChannel(it) }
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
        found = if (n.isEmpty()) emptyList() else all.filter { n in Epg.norm(it.name) && !hiddenChannel(it) }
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
            all.mapTo(LinkedHashSet()) { it.group }.filter { it.isNotEmpty() && it !in hid && !(opt["adult"] == 2 && adult(it)) }.map(::providerGroup)).distinct()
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
    fun shownGroup(g: String): String = prefs.getString("cat:$g", null) ?: when {
        g == FAV && activeFavorite != FAV -> activeFavorite
        g.startsWith(PROVIDER) -> original(g) + " (TV)"
        g == ALL || g == FAV || g == FOUND -> tr(g)
        else -> g
    }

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
        if (n.startsWith(PROVIDER)) return true
        val reserved = setOf(ALL, FAV, FOUND) + hidden() + own.keys + all.map { it.group }
        return n in reserved || reserved.any { shownGroup(it) == n }
    }

    /** Move category at i by d and return new order or null if blocked. */
    fun moveGroup(i: Int, d: Int): List<String>? {
        val l = groups().toMutableList()
        if (i !in l.indices || l.size < 2) return null
        l.add((i + d + l.size) % l.size, l.removeAt(i))
        saveOrder(l)
        return l
    }

    fun rename(g: String, n: String) {
        if (g in own) {
            moveAlphabet(g, n)
            tv.save("undo/$n", tv.get("undo/$g"))
            tv.save("undo/$g", emptyList())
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
            in own -> { moveAlphabet(g, null); own.remove(g); tv.save("undo/$g", emptyList()); saveOwn() }
            else -> prefs.edit().putStringSet("hideGroups", HashSet(hidden()) + original(g)).apply()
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
    fun copy(g: String, n: String) { own[n] = channelsOf(g).mapTo(ArrayList(), ::favoriteKey); saveOwn() }

    /** Custom categories missing this channel. */
    fun ownWithout(ch: Channel) = own.keys.filter { favoriteKey(ch) !in own[it]!! }

    fun add(ch: Channel, g: String) {
        when {
            g == ALL || g == FOUND -> return
            g == FAV -> if (!isFav(ch)) toggleFav(ch)
            !isOwn(g) && all.any { it.group == original(g) } -> {
                if (ch.origin != source || ch in channelsOf(g)) return
                tv.save("omit/$g", tv.get("omit/$g").filterNot { local(it) === ch })
                if (ch.group != original(g)) tv.save("extra/$g", (tv.get("extra/$g") + channelId(ch)).distinct())
                // Freeze the visible prefix so future provider additions follow user additions.
                val old = baseRows(g).filterNot { it === ch }
                saveProviderOrder(g, (old + ch).map(::channelId))
                numCh = null
            }
            else -> {
                val refs = own.getOrPut(g) { ArrayList() }
                val ref = favoriteKey(ch)
                if (ref !in refs) { refs.add(ref); saveOwn() }
            }
        }
    }

    private fun saveProviderOrder(g: String, ids: List<String>) {
        val old = tv.get("order/$g")
        tv.save("order/$g", TvStore.keepSlots(old, ids))
    }

    private fun reorder(rows: List<Channel>) {
        clearAlphabet()
        numCh = null
        val ids = rows.map(::channelId)
        if (group != FAV && !isOwn(group)) {
            saveProviderOrder(group, ids)
            return
        }
        // Keep unavailable streams and hidden rows at their existing positions.
        val visible = ids.toSet()
        val items = ids.iterator()
        val m = if (group == FAV) favs.toMutableList() else own.getValue(group)
        for (i in m.indices) if (m[i] in visible && items.hasNext()) m[i] = items.next()
        if (group == FAV) {
            prefs.edit().putBoolean("favManual", true).apply()
            favs.clear(); favs.addAll(m); saveFavorites()
        } else saveOwn()
    }

    fun move(ch: Channel, d: Int): Boolean {
        val rows = view().toMutableList()
        val i = rows.indexOf(ch)
        if (i < 0 || rows.size < 2 || group == FOUND) return false
        rows.add((i + d + rows.size) % rows.size, rows.removeAt(i))
        reorder(rows)
        return true
    }

    fun drop(ch: Channel): Boolean {
        when (group) {
            ALL, FOUND -> return false
            FAV -> { favs.remove(favoriteKey(ch)); saveFavorites() }
            in own -> { own.getValue(group).remove(favoriteKey(ch)); saveOwn() }
            else -> {
                tv.save("extra/$group", tv.get("extra/$group").filterNot { local(it) === ch })
                if (ch.group == original(group)) tv.save("omit/$group", (tv.get("omit/$group") + channelId(ch)).distinct())
                tv.save("order/$group", tv.get("order/$group").filterNot { local(it) === ch })
            }
        }
        numCh = null
        return view().isEmpty()
    }

    // Shared channel actions
    private fun undoKey() = if (group == FAV) "fav/undo/$activeFavorite" else "undo/$group"
    fun shuffle(undo: Boolean) {
        if (group == FOUND) return
        clearAlphabet()
        val rows = view()
        val key = undoKey()
        val old = tv.get(key)
        if (undo) {
            if (old.isEmpty()) return
            reorder(TvStore.ordered(rows, old, ::channelId))
            tv.save(key, emptyList())
        } else {
            if (old.isEmpty()) tv.save(key, rows.map(::channelId))
            reorder(rows.shuffled())
        }
    }
    // Alphabetical order is a view, independent of the stored manual order and shuffle undo.
    private fun alphabetKey(g: String) = if (g == FAV) "fav/abc/$activeFavorite" else "abc/$g"
    private fun alphabetEnabled(g: String) = g != FOUND && tv.get(alphabetKey(g)).isNotEmpty()
    val alphabetical get() = alphabetEnabled(group)
    private fun displayOrder(g: String, rows: List<Channel>) =
        if (alphabetEnabled(g)) rows.sortedBy { it.name.lowercase() } else rows
    private fun orderChanged() { numCh = null }
    private fun clearAlphabet() {
        if (alphabetical) { tv.save(alphabetKey(group), emptyList()); orderChanged() }
    }
    private fun moveAlphabet(g: String, n: String?) {
        if (n != null) tv.save("abc/$n", tv.get("abc/$g"))
        tv.save("abc/$g", emptyList())
    }
    fun alphabet() {
        if (group == FOUND) return
        tv.save(alphabetKey(group), if (alphabetical) emptyList() else listOf("1"))
        orderChanged()
    }

    val favoriteNames get() = tv.get("fav/names").ifEmpty { listOf(FAV) }
    val activeFavorite get() = tv.get("fav/active").firstOrNull() ?: FAV
    private fun activeRefs() = favs.toList()
    private fun replaceRefs(refs: List<String>) {
        favs.clear(); favs.addAll(refs); saveFavorites()
    }
    fun selectFavorite(name: String) {
        val old = activeFavorite
        if (old == name || name !in favoriteNames) return
        tv.save("fav/set/$old", activeRefs())
        tv.save("fav/active", listOf(name))
        replaceRefs(tv.get("fav/set/$name"))
        tv.save("fav/set/$name", emptyList())
    }
    fun nameFavorite(name: String, rename: Boolean): Boolean {
        if (name.isBlank() || name in favoriteNames) return false
        val old = activeFavorite
        if (rename) {
            tv.save("fav/names", favoriteNames.map { if (it == old) name else it })
            tv.save("fav/active", listOf(name))
            tv.save("fav/abc/$name", tv.get("fav/abc/$old"))
            tv.save("fav/abc/$old", emptyList())
            tv.save("fav/undo/$name", tv.get("fav/undo/$old"))
            tv.save("fav/undo/$old", emptyList())
        } else {
            tv.save("fav/names", favoriteNames + name)
            selectFavorite(name)
        }
        return true
    }
    fun deleteFavorite() {
        val old = activeFavorite
        val rest = favoriteNames - old
        if (rest.isEmpty()) return
        selectFavorite(rest.first())
        tv.save("fav/names", rest)
        tv.save("fav/set/$old", emptyList())
        tv.save("fav/abc/$old", emptyList())
        tv.save("fav/undo/$old", emptyList())
    }
    // End shared actions

    private fun saveOwn() {
        val j = JSONObject()
        for ((k, v) in own) j.put(k, JSONArray(v))
        prefs.edit().putString("own", j.toString()).apply()
    }

    companion object {
        const val ALL = "Все каналы"
        const val FAV = "Избранное"
        const val FOUND = "Найденные каналы"
        private const val PROVIDER = "\u2063tv:"
        private val ADULT = Regex(
            """взросл|[xх]{3}|(?<!\d)(?:18|21)(?:\+|\s+\+(?!\s*\d))|\+\s*(?:18|21)(?!\d)|\b(?:fsk|ab)\s*18\b|""" +
                """adult(?!\s+swim\b)|(?<![су])порно|порн(?:х|\b)|(?<!aca)porn(?!ic\b)|[эе]рот|доросл|даросл|erwachsene|[ée]r[oó]ti[kqc]|doros[łl]|dosp[ěe]l|yetişkin|adul[țţ]i|възрастн""",
            RegexOption.IGNORE_CASE)

        /** Import custom categories, open category and settings from app folder e2tv.json. Delete after reading. */
        fun importFile(prefs: SharedPreferences, f: File) {
            if (!f.isFile) return
            try {
                require(f.length() <= SettingsFile.LIMIT)
                val j = JSONObject(PlaylistIO.checked(f.readText()))
                val e = prefs.edit()
                j.optJSONObject("groups")?.let { groups ->
                    require(groups.keys().asSequence().all { groups.optJSONArray(it) != null })
                    e.putString("own", groups.toString())
                }
                j.optString("group").takeIf { it.isNotEmpty() }?.let { e.putString("group", it) }
                j.optJSONObject("options")?.let { o ->
                    for (k in o.keys()) if (k != "adult" && k in Options.ALL) e.putInt("o_$k", o.getInt(k))
                    if (o.optInt("smooth") == 1) e.putInt("o_afr", 0)
                    else if (o.optInt("afr") == 1) e.putInt("o_smooth", 0)
                }
                e.apply(); f.delete()
            } catch (x: Exception) { Log.w(TAG, "e2tv.json", x) }
        }
    }
}
