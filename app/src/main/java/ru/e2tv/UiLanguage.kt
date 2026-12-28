package ru.e2tv

import android.content.res.AssetManager
import org.json.JSONObject
import java.util.Locale

/** Menu text only. Never translate playlist, channel or EPG data. */
object UiLanguage {
    val names = linkedMapOf("" to "Автоматически")
    var locale = Locale("ru")
        private set
    private var labels = emptyMap<String,String>()
    fun init(assets: AssetManager, chosen: String) {
        fun read(file: String) = assets.open("ui/$file.json").bufferedReader().use { JSONObject(it.readText()) }
        val languages = read("languages")
        names.clear()
        names[""] = "Автоматически"
        val device = Locale.getDefault()
        var auto = "_eng"
        for (id in languages.keys()) {
            val row = languages.getJSONArray(id)
            names[id] = row.getString(0).substringAfter(" - ")
            if (row.getString(1) == device.language && (auto == "_eng" || row.getString(2).equals(device.script,true))) auto = id
        }
        val id = chosen.takeIf { languages.has(it) } ?: auto
        locale = Locale.forLanguageTag(languages.getJSONArray(id).getString(1))
        labels = if (id == "_rus") emptyMap() else {
            val j = read(id)
            j.keys().asSequence().associateWith { j.getString(it) }
        }
    }
    fun tr(s: String) = labels[s] ?: s
}

internal fun tr(s: String) = UiLanguage.tr(s)
