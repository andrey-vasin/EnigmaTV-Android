package ru.e2tv

import org.json.JSONArray
import org.json.JSONObject
import ru.e2tv.Provider.addEntry
import ru.e2tv.Provider.enc
import ru.e2tv.Provider.web

/** MAC must be registered by the subscriber's operator. Never cache session tokens on disk. */
class Portal(host: String, private val mac: String) {
    private val base = Provider.server(host).removeSuffix("/c")
    private val api = if (base.endsWith(".php")) base else if (base.endsWith("/stalker_portal")) "$base/server/load.php" else "$base/portal.php"
    private var token = ""
    private fun request(type: String, action: String, params: String = ""): Any {
        val headers = mutableMapOf("Cookie" to "mac=${enc(mac)}")
        if (token.isNotEmpty()) headers["Authorization"] = "Bearer $token"
        val url = "$api?type=$type&action=$action$params&JsHttpRequest=1-xml"
        return JSONObject(PlaylistIO.checked(Http.text(url, headers))).get("js")
    }
    private fun connect() {
        token = ""
        token = (request("stb","handshake") as JSONObject).getString("token")
        require(token.isNotBlank())
        request("stb","get_profile")
    }
    @Synchronized fun playlist(): String {
        connect()
        val groups = mutableMapOf<String,String>()
        val genres = request("itv","get_genres") as JSONArray
        for (i in 0 until genres.length()) genres.optJSONObject(i)?.let { groups[it.optString("id")] = it.optString("title") }
        val result = request("itv","get_all_channels")
        val channels = result as? JSONArray ?: (result as JSONObject).getJSONArray("data")
        return buildString {
            appendLine("#EXTM3U")
            for (i in 0 until channels.length()) {
                val c = channels.optJSONObject(i) ?: continue
                if (c.isNull("cmd") || c.isNull("name") || c.optString("name").isBlank()) continue
                val cmd = c.optString("cmd")
                if (cmd.isBlank() || c.optInt("censored") == 1) continue
                addEntry(c.optString("id"), c.optString("name"), groups[c.optString("tv_genre_id")].orEmpty(),
                    c.optString("logo"), "portal:$cmd")
            }
        }
    }
    @Synchronized fun resolve(cmd: String): String {
        fun link(): String {
            val reply = request("itv","create_link","&cmd=${enc(cmd)}&series=0&forced_storage=0&disable_ad=0&download=0")
            return (reply as JSONObject).getString("cmd").trim().split(' ').first { web(it) }
        }
        if (token.isEmpty()) connect()
        return runCatching { link() }.getOrElse { PlaylistIO.checkActive(); connect(); link() }
    }
}

/** Give an expired URL one fast retry, then ease off until playback actually recovers. */
internal fun portalRetryMs(failures: Int) = minOf(30000L, 1000L shl (failures - 1).coerceIn(0, 5))
