package ru.e2tv

import java.net.URL
import java.net.URLEncoder
import org.json.JSONObject

/** Operator request formats from OTT-Play FOSS. Only the user's chosen endpoint is contacted. */
object Provider {
    fun enc(v: String) = URLEncoder.encode(v, "UTF-8").replace("+", "%20")
    fun normalize(raw: String): String {
        val s = raw.trim().replace(" ", "%20").replace("|", "%7C")
        return if ("://" in s) s.substringBefore("://").lowercase() + "://" + s.substringAfter("://") else s
    }
    fun web(v: String) = runCatching {
        val s = normalize(v)
        val u = URL(s)
        u.protocol in listOf("https", "http") && !u.host.isNullOrBlank() && '%' !in u.host &&
            '\\' !in u.authority && s.none { it.isISOControl() } && u.port in -1..65535
    }.getOrDefault(false)
    fun server(v: String) = if (v.isBlank()) "" else normalize(if ("://" in v) v else "http://$v").trimEnd('/')
    fun ready(id: String, data: Map<String,String>): Boolean = with(data) {
        fun has(k: String) = !get(k).isNullOrBlank()
        fun mac() = Regex("(?i)[0-9a-f]{2}(:[0-9a-f]{2}){5}").matches(get("mac").orEmpty())
        when (id) {
            "edem" -> has("edemKey")
            "stalker" -> mac() && web(server(get("host").orEmpty()))
            "kb-team" -> mac()
            "itv", "only4", "antifriz" -> has("access")
            "shura" -> has("access") && get("host").orEmpty().all { it.isDigit() }
            "ottclub" -> has("access") && web(server(get("host").orEmpty()))
            "1ott", "shara-tv" -> has("xtUser") && has("xtPass")
            "tvteam" -> web(get("playlist").orEmpty())
            else -> web(get("playlist").orEmpty()) || has("xtUser") && web(server(get("xtServer").orEmpty()))
        }
    }

    private fun auth(v: Map<String,String>) = "username=${enc(v["xtUser"].orEmpty())}&password=${enc(v["xtPass"].orEmpty())}"
    fun xmltv(v: Map<String,String>) = "${server(v["xtServer"].orEmpty())}/xmltv.php?${auth(v)}"
    fun address(id: String, data: Map<String,String>): String {
        fun v(k: String) = data[k].orEmpty()
        val key = enc(v("access"))
        return when (id) {
            "edem" -> if (v("edemList") == "3") "https://epg.drm-play.com/edem/edem_epg_ico1.m3u8"
                else "https://cdn.epg.one/edem_epg_ico${when (v("edemList")) { "2" -> ""; "1" -> "2"; else -> "3" }}.m3u8"
            "antifriz" -> "http://af-play.com/playlist/$key.m3u8"
            "1ott" -> "http://list.1ott.net/PinApi/${enc(v("xtUser"))}/${enc(v("xtPass"))}"
            "only4" -> "http://only4.tv/pl/$key/102/only4tv.m3u8"
            "shara-tv" -> "http://tvfor.pro/g/${enc(v("xtUser"))}:${enc(v("xtPass"))}/1/playlist.m3u"
            "tvteam" -> v("playlist").trimEnd('/').let { if (".m3u" in it || '?' in it) it else "$it/playlist.m3u8" }
            "itv" -> "http://api.01cdn.wf/data/$key"
            "ottclub" -> "${server(v("host"))}/api/channel_now"
            "shura" -> "http://pl.tvshka.net/?uid=$key&srv=${v("host").ifBlank { "1" }}&type=halva"
            "kb-team" -> {
                val list = when (v("mode")) { "1" -> "bid=federaltv"; "2" -> "bid=iptvk"; else -> "id=iptvkino" }
                "http://kb-team.club/?do=/plugin&$list&m3u&box_mac=${v("mac")}"
            }
            "stalker" -> server(v("host"))
            else -> v("playlist").ifBlank { "${server(v("xtServer"))}/get.php?${auth(data)}&type=m3u_plus&output=ts" }
        }
    }

    fun xtream(v: Map<String,String>, fetch: (String) -> String): String = buildString {
        val server = server(v.getValue("xtServer"))
        val prefix = "$server/player_api.php?${auth(v)}&action=get_live_"
        val zone = runCatching {
            val info = JSONObject(fetch(prefix.substringBefore("&action="))).optJSONObject("server_info")
            info?.optString("timezone")?.takeIf { it in java.util.TimeZone.getAvailableIDs() }
        }.getOrNull()
        val categories = org.json.JSONArray(fetch(prefix + "categories"))
        val groups = mutableMapOf<String,String>()
        for (i in 0 until categories.length()) {
            val row = categories.optJSONObject(i) ?: continue
            groups[row.optString("category_id")] = row.optString("category_name")
        }
        val streams = org.json.JSONArray(fetch(prefix + "streams"))
        val path = "$server/live/${enc(v.getValue("xtUser"))}/${enc(v["xtPass"].orEmpty())}"
        appendLine("#EXTM3U")
        var count = 0
        for (i in 0 until streams.length()) {
            val row = streams.optJSONObject(i) ?: continue
            val id = row.optString("stream_id")
            if (row.optString("name").isBlank()) continue
            if (!id.all { it.isDigit() } || id.isEmpty()) continue
            val days = if (row.optInt("tv_archive") == 1) row.optInt("tv_archive_duration") else 0
            addEntry(row.optString("epg_channel_id",""), row.getString("name"),
                groups[row.optString("category_id")].orEmpty(), row.optString("stream_icon",""),
                "$path/$id.ts", days.coerceIn(0,365) * 24, "xc",
                row.optInt("is_adult") == 1 || row.optBoolean("is_adult"), zone, streamId = id)
            count++
        }
        require(count > 0)
    }

    fun shura(v: Map<String,String>, fetch: (String) -> String): String = buildString {
        val key = enc(v["access"].orEmpty())
        val server = v["host"].orEmpty().ifEmpty { "1" }
        val account = fetch("http://pl.tvshka.net/?type=jsonp&uid=$key&callback=channels")
        val data = org.json.JSONArray(PlaylistIO.checked(account.substringAfter('[').substringBeforeLast(']').let { "[$it]" }))
        val groups = mutableMapOf<String,String>()
        runCatching { M3u.parse(fetch(address("shura", v))).channels }.getOrNull()?.forEach { groups[it.name] = it.group }
        appendLine("#EXTM3U")
        for (i in 0 until data.length()) {
            val c = data.optJSONObject(i) ?: continue
            if (c.isNull("id") || c.isNull("name")) continue
            val ref = enc(c.optString("id").trim())
            val name = c.optString("name").trim()
            if (ref.isEmpty() || name.isEmpty()) continue
            addEntry(ref, name, groups[name].orEmpty(), "http://s$server.tvshka.net:81/picon/$ref.png",
                "http://s$server.tvshka.net/~$key/$ref/hls/pl.m3u8", c.optInt("archive"), "shura")
        }
    }

    fun catalog(id: String, v: Map<String,String>, text: String): String = buildString {
        val root = JSONObject(text)
        val seen = hashSetOf<String>()
        val rows = root.optJSONArray("channels")
        val key = enc(v["access"].orEmpty())
        appendLine("#EXTM3U")
        val entries = if (rows != null) (0 until rows.length()).mapNotNull { rows.optJSONObject(it) }
            else root.keys().asSequence().mapNotNull { root.optJSONObject(it) }.toList()
        for (c in entries) {
            val ref = c.optString("ch_id")
            if (id == "itv" && listOf("server_cdn","token").any { c.isNull(it) || c.optString(it).isBlank() }) continue
            if (ref.isBlank() || c.isNull("ch_id") || !seen.add(ref)) continue
            val ch = enc(ref)
            val group = c.optJSONObject("category")?.optString("name") ?: listOf("cat_name","category","group","group_title")
                .firstNotNullOfOrNull { k -> c.optString(k).takeIf { !c.isNull(k) && it.isNotBlank() } }.orEmpty()
            val name = c.optString("channel_name", c.optString("name", ref))
            if (id == "itv") {
                val stream = when (v["mode"]) { "1" -> "mpegts"; "2" -> "video.m3u8"; else -> "index.m3u8" }
                addEntry(ref, name, group, "http://api.01cdn.wf/icon/$ch",
                    "http://${c.getString("server_cdn")}/$ch/$stream?token=${enc(c.getString("token"))}", c.optInt("rec_time"), "itv")
            } else {
                val host = server(v["host"].orEmpty())
                addEntry(ref, name, group, "$host/images/${c.optString("img")}", "$host/stream/$key/$ch.m3u8",
                    if (c.optBoolean("rec")) 168 else c.optInt("rec"), "club")
            }
        }
    }

    fun StringBuilder.addEntry(id: String, name: String, group: String, logo: String, url: String, hours: Int = 0, catchup: String = "shift",
                               restricted: Boolean = false, zone: String? = null, streamId: String? = null) {
        fun clean(v: String) = v.replace('"','\'').replace('\n',' ').replace('\r',' ')
        append("#EXTINF:-1 tvg-id=\"${clean(id)}\" tvg-logo=\"${clean(logo)}\" group-title=\"${clean(group)}\"")
        if (restricted) append(" is_adult=\"1\"")
        if (streamId != null) append(" e2-stream-id=\"${clean(streamId)}\"")
        if (zone != null) append(" server-zone=\"${clean(zone)}\"")
        if (hours > 0) append(" catchup=\"$catchup\" catchup-hours=\"$hours\"")
        appendLine(",${clean(name)}")
        appendLine(url.substringBefore('\n').substringBefore('\r'))
    }
}
