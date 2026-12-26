package ru.e2tv

import android.content.SharedPreferences

/** Настройки в памяти — вместо настоящих настроек Android. */
class FakePrefs : SharedPreferences {
    val map = HashMap<String, Any?>()

    override fun getAll(): MutableMap<String, *> = map
    override fun getString(k: String, d: String?) = map[k] as? String ?: d
    @Suppress("UNCHECKED_CAST")
    override fun getStringSet(k: String, d: MutableSet<String>?) = map[k] as? MutableSet<String> ?: d
    override fun getInt(k: String, d: Int) = map[k] as? Int ?: d
    override fun getLong(k: String, d: Long) = map[k] as? Long ?: d
    override fun getFloat(k: String, d: Float) = map[k] as? Float ?: d
    override fun getBoolean(k: String, d: Boolean) = map[k] as? Boolean ?: d
    override fun contains(k: String) = k in map
    override fun registerOnSharedPreferenceChangeListener(l: SharedPreferences.OnSharedPreferenceChangeListener?) {}
    override fun unregisterOnSharedPreferenceChangeListener(l: SharedPreferences.OnSharedPreferenceChangeListener?) {}

    override fun edit(): SharedPreferences.Editor = object : SharedPreferences.Editor {
        private val ops = ArrayList<() -> Unit>()
        private fun put(k: String, v: Any?) = apply { ops.add { map[k] = v } }
        override fun putString(k: String, v: String?) = put(k, v)
        override fun putStringSet(k: String, v: MutableSet<String>?) = put(k, v?.let { HashSet(it) })
        override fun putInt(k: String, v: Int) = put(k, v)
        override fun putLong(k: String, v: Long) = put(k, v)
        override fun putFloat(k: String, v: Float) = put(k, v)
        override fun putBoolean(k: String, v: Boolean) = put(k, v)
        override fun remove(k: String) = apply { ops.add { map.remove(k) } }
        override fun clear() = apply { ops.add { map.clear() } }
        override fun commit(): Boolean { apply(); return true }
        override fun apply() { ops.forEach { it() }; ops.clear() }
    }
}

fun ch(name: String, group: String = "Общие", days: Int = 0, url: String = "http://host/$name", catchup: String? = null, src: String? = null) =
    Channel(0, name, url, group, null, null, null, 0, catchup, src, days, emptyMap())
