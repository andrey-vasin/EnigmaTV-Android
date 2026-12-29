package ru.e2tv

import android.content.SharedPreferences
import org.json.JSONArray
import org.json.JSONObject

/** A portable allowlist only. Never serialize a whole preferences file or cached channel. */
object SettingsFile {
    const val LIMIT = 2_000_000
    private val scoped = setOf("sort", "gAll", "gFav", "shift")
    private val clock = setOf("clock_x","clock_y","clock_size","clock_color","clock_shadow")
    private fun safe(s: String) = s.length <= 1024 && "://" !in s.replace("\\/", "/") && '\n' !in s && '\r' !in s
    private fun strings(a: JSONArray) = (0 until a.length()).map { i ->
        (a.get(i) as String).also { require(safe(it)) }
    }

    fun export(p: ProfilePrefs): String {
        val root = JSONObject().put("format","EnigmaTV").put("version",2)
        val options = JSONObject()
        val sources = JSONObject()
        val base = p.base
        for (k in Options.ALL.keys - scoped - "adult") options.put(k, Options(p)[k])
        for (k in clock) if (base.contains(k)) options.put(k, base.getInt(k,0))
        options.put("hideMenu", JSONArray(base.getStringSet("hideMenu", emptySet()).orEmpty().filter(::safe)))
        options.put("favManual", base.getBoolean("favManual", false))
        options.put("clock_on", base.getBoolean("clock_on",false))
        options.put("language", base.getString("language",""))
        options.put("skin", base.getString("skin",null))
        for (id in Profiles.ids) {
            val current = ProfilePrefs(base,id)
            val item = JSONObject()
            val prefix = current.key("cat:")
            val names = JSONObject()
            for ((k,v) in base.all) if (k.startsWith(prefix) && v is String && safe(k) && safe(v)) names.put(k.removePrefix(prefix),v)
            if (names.length() > 0) item.put("names",names)
            for (k in scoped) if (current.contains("o_$k")) item.put(k,Options(current)[k])
            if (current.contains("own")) {
                val own = JSONObject(current.getString("own","{}")!!)
                for (n in own.keys().asSequence().toList()) {
                    if (!safe(n)) own.remove(n)
                    else own.put(n, JSONArray(own.getJSONArray(n).let { a -> (0 until a.length()).map { ChannelRef.portable(a.getString(it)) }.filter(::safe) }))
                }
                item.put("own",own)
            }
            if (current.contains("catOrder")) {
                val order = JSONArray(current.getString("catOrder","[]")!!)
                item.put("order",JSONArray((0 until order.length()).map { order.getString(it) }.filter(::safe)))
            }
            if (current.contains("hideGroups")) item.put("hidden",JSONArray(current.getStringSet("hideGroups", mutableSetOf())!!.filter(::safe)))
            if (item.length() > 0) sources.put(id,item)
        }
        val fav = JSONArray(p.getString("favorites","[]")!!)
        root.put("favorites",JSONArray((0 until fav.length()).map { ChannelRef.portable(fav.getString(it)) }.filter(::safe)))
        return root.put("options",options).put("sources",sources).toString().also { require(it.length <= LIMIT) }
    }

    /** Validate every imported field before returning an uncommitted transaction. */
    fun prepare(p: ProfilePrefs, text: String): SharedPreferences.Editor {
        require(text.length <= LIMIT)
        val root = JSONObject(PlaylistIO.checked(text))
        require(root.getString("format") == "EnigmaTV" && root.getInt("version") == 2)
        val base = p.base
        val e = base.edit()
        val options = root.getJSONObject("options")
        fun option(target: ProfilePrefs, k: String, data: JSONObject) {
            val value = data.getInt(k)
            require(value in Options.ALL.getValue(k).values.indices)
            e.putInt(target.key("o_$k"),value)
        }
        for (k in options.keys()) when (k) {
            "language" -> e.putString(k, options.getString(k).also { require(it.isEmpty() || it.matches(Regex("_[a-z0-9]{3,8}"))) })
            "skin" -> e.putString(k, options.getString(k).also { require(safe(it) && '/' !in it && '\\' !in it && ".." !in it) })
            "hideMenu" -> e.putStringSet(k, strings(options.getJSONArray(k)).filterNot { it == "Настройки" }.toSet())
            "favManual", "clock_on" -> e.putBoolean(k,options.getBoolean(k))
            in clock -> e.putInt(k,options.getInt(k))
            in Options.ALL.keys - scoped - "adult" -> option(p,k,options)
            else -> error("unknown setting")
        }
        // Old exports only contain smooth. Do not retain a competing mode from this device.
        if (options.optInt("smooth") == 1) e.putInt("o_afr", 0)
        else if (options.optInt("afr") == 1) e.putInt("o_smooth", 0)
        val refs = strings(root.getJSONArray("favorites"))
        require(refs.all { ChannelRef.decode(it) != null })
        e.putString("favorites",JSONArray(refs.distinct()).toString())
        val sources = root.getJSONObject("sources")
        for (id in sources.keys()) {
            val current = ProfilePrefs(base,id)
            val data = sources.getJSONObject(id)
            for (k in data.keys()) when (k) {
                "names" -> {
                    base.all.keys.filter { it.startsWith(current.key("cat:")) }.forEach { e.remove(it) }
                    val names = data.getJSONObject(k)
                    for (n in names.keys()) {
                        require(safe(n) && safe(names.getString(n)))
                        e.putString(current.key("cat:$n"),names.getString(n))
                    }
                }
                "own" -> {
                    val own = data.getJSONObject(k)
                    for (n in own.keys()) { require(safe(n) && n !in listOf(Library.ALL,Library.FAV,Library.FOUND)); strings(own.getJSONArray(n)) }
                    e.putString(current.key("own"),own.toString())
                }
                "order" -> e.putString(current.key("catOrder"),JSONArray(strings(data.getJSONArray(k))).toString())
                "hidden" -> e.putStringSet(current.key("hideGroups"),strings(data.getJSONArray(k)).toMutableSet())
                in scoped -> option(current,k,data)
                else -> error("unknown source setting")
            }
        }
        return e
    }
}
