package ru.e2tv

import android.content.SharedPreferences

/** Fixed identities. Renaming a playlist or moving it in a menu never changes its storage. */
object Profiles {
    val operators = linkedMapOf(
        "ottclub" to "OTTCLUB",
        "edem" to "Эдем / iLookTV",
        "shura" to "Шура ТВ",
        "itv" to "ITV.LIVE",
        "tvteam" to "TV.Team",
        "ottg" to "GlanzTV",
        "great" to "GREAT IPTV",
        "top" to "Top-Tv",
        "shara.club" to "Shara.club (ClubTV.pro)",
        "shara-tv" to "Shara-TV",
        "bestlist" to "BEST LiST IPTV [HLS Playlist]",
        "bestlist-stalker" to "BEST LiST IPTV [Stalker/Ministra Portal]",
        "all4you" to "All4you.tv",
        "ipstream" to "IpStream.one",
        "korona" to "KORONA TV",
        "antifriz" to "АнтиФриз.ТВ",
        "kb-team" to "KBC (Kinoboom)",
        "fox" to "Fox-TV",
        "iptv-ott.ru" to "VIP-IP.COM",
        "dosug" to "TV DOSUG",
        "topiptv" to "TOP-IPTV",
        "1ott" to "1OTT.NET",
        "newlook" to "New Look",
        "polmedia" to "POLMEDIA",
        "dragon" to "Dragon Media PRO",
        "only4" to "Only4.tv",
        "ottprime" to "OTT Prime ONLINE",
        "shocktv" to "ShockTv",
        "diamondtv" to "Diamond TV",
        "fabryka" to "Fabryka.TV",
        "russkoetv" to "RUSSKOETV",
        "ultifl1x" to "ULTIFL1X",
        "tvclub" to "TVClub",
        "vidok" to "Vidok.TV",
    )
    val basic = linkedMapOf("m3u" to "M3U / M3U8 плейлисты", "stalker" to "Порталы Stalker", "xtream" to "Xtream Codes")
    val slots = (1..15).map { "m3u$it" }
    val ids = slots + listOf("stalker", "xtream") + operators.keys
    fun current(p: SharedPreferences): String {
        if (!p.contains("legacy")) {
            val id = when (p.getString("provider", null)) {
                "EDEM" -> "edem"
                "XTREAM" -> "xtream"
                else -> "m3u1"
            }
            p.edit().putString("legacy", id).putString("active", id).apply()
        }
        return p.getString("active", null)?.takeIf { it in ids } ?: "m3u1"
    }
    fun recent(p: SharedPreferences) = p.getString("recent", "").orEmpty().split(',').filter { it in operators }.distinct()
    fun activate(p: SharedPreferences, id: String) {
        require(id in ids)
        val e = p.edit().putString("active", id)
        if (id in slots) e.putString("lastSlot", id)
        if (id in operators) e.putString("recent", (listOf(id) + recent(p)).distinct().joinToString(","))
        e.apply()
    }
}

/** Shared UI settings, private per-source catalog. Bind once so old worker threads cannot
 * accidentally update the newly selected source. Legacy keys remain readable in place. */
class ProfilePrefs(val base: SharedPreferences, val id: String = Profiles.current(base)) : SharedPreferences by base {
    init { require(id in Profiles.ids) }
    val legacy = base.getString("legacy", null) == id
    val suffix = if (legacy) "" else "-$id"
    private val scoped = setOf("own", "group", "hideGroups", "catOrder", "last", "lastChannel", "remind",
        "epg", "epgTime", "epgFor", "savedFor", "ua", "o_sort", "o_gAll", "o_gFav", "o_shift")
    fun key(k: String) = when {
        k in scoped || k.startsWith("cat:") -> if (legacy) k else "$id:$k"
        k == "playlist" && id == "m3u1" || k.startsWith("edem") && id == "edem" ||
            k.startsWith("xt") && id == "xtream" -> k
        k in fields -> "$id:$k"
        else -> k
    }
    override fun getString(key: String, defValue: String?) = base.getString(key(key), defValue)
    override fun getInt(key: String, defValue: Int) = base.getInt(key(key), defValue)
    override fun getLong(key: String, defValue: Long) = base.getLong(key(key), defValue)
    override fun getStringSet(key: String, defValues: MutableSet<String>?) = base.getStringSet(key(key), defValues)
    override fun contains(key: String) = base.contains(key(key))
    override fun edit(): SharedPreferences.Editor = Editor(base.edit())
    private inner class Editor(val e: SharedPreferences.Editor) : SharedPreferences.Editor by e {
        override fun putString(key: String, value: String?) : SharedPreferences.Editor = this.also { e.putString(key(key), value) }
        override fun putInt(key: String, value: Int) : SharedPreferences.Editor = this.also { e.putInt(key(key), value) }
        override fun putLong(key: String, value: Long) : SharedPreferences.Editor = this.also { e.putLong(key(key), value) }
        override fun putStringSet(key: String, values: MutableSet<String>?) : SharedPreferences.Editor = this.also { e.putStringSet(key(key), values) }
        override fun putBoolean(key: String, value: Boolean) : SharedPreferences.Editor = this.also { e.putBoolean(key(key), value) }
        override fun remove(key: String) : SharedPreferences.Editor = this.also { e.remove(key(key)) }
    }
    companion object {
        val fields = setOf("playlist", "slotName", "hours", "xtServer", "xtUser", "xtPass",
            "access", "mac", "mode", "host", "edemKey", "edemList", "edemHost")
    }
}
