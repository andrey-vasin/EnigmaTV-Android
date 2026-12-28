package ru.e2tv

import android.content.Context
import android.net.Uri
import java.io.File
import java.io.IOException
import java.net.URI
import org.json.JSONObject

/** A single source owns its credentials, saved playlist and guide. */
class Source(private val ctx: Context, val prefs: ProfilePrefs) {
    val id = prefs.id
    val m3u = id in Profiles.slots
    val title = Profiles.operators[id] ?: Profiles.basic.getValue(if (m3u) "m3u" else id)
    val kind = when (id) { "edem" -> "EDEM"; "xtream" -> "XTREAM"; else -> if (m3u) "M3U" else id }
    fun forId(id: String) = Source(ctx, ProfilePrefs(prefs.base, id))
    private val saved = File(ctx.filesDir, "playlist${prefs.suffix}.m3u")
    private val values = ProfilePrefs.fields.associateWith { prefs.getString(it, "").orEmpty() }.toMutableMap()
    operator fun get(k: String) = values[k].orEmpty()
    val label get() = get("slotName").ifBlank { masked(file).ifBlank { "—" } }
    private val edemList get() = get("edemList").toIntOrNull()?.coerceIn(0, 3) ?: 0
    private val file get() = get("playlist").ifEmpty { if (id == "m3u1") localFiles().firstOrNull()?.path.orEmpty() else "" }
    val ready get() = if (m3u) file.isNotEmpty() else Provider.ready(id, values)
    val portal by lazy { Portal(get("host"), get("mac")) }
    fun localFiles() = ctx.getExternalFilesDir(null)?.listFiles()?.filter {
        it.isFile && it.extension.lowercase() in listOf("m3u","m3u8")
    }?.sorted().orEmpty()

    class Field(val id: String, val title: String, val options: List<String> = emptyList())
    fun fields(): List<Field> {
        val link = Field("playlist", "Адрес плейлиста")
        val key = Field("access", "Ключ доступа")
        val server = Field("host", "Сервер")
        val mac = Field("mac", "MAC")
        val user = Field("xtUser", "Логин")
        val pass = Field("xtPass", "Пароль")
        return when (id) {
            in Profiles.slots -> listOf(Field("slotName", "Название плейлиста"), link, Field("file", "Файл плейлиста"), Field("hours", "Количество часов архива"))
            "edem" -> listOf(Field("edemKey", "Ключ доступа"),
                Field("edemList", "Вид списка", listOf("Упорядоченный", "По темам", "Обычный", "soveni")), Field("edemHost", "Сервер"))
            "stalker" -> listOf(Field("host", "Адрес портала"), mac)
            "1ott" -> listOf(Field("xtUser", "ID"), Field("xtPass", "PIN"))
            "antifriz" -> listOf(key)
            "tvteam" -> listOf(link)
            "only4" -> listOf(key, Field("mode", "Тип потоков", listOf("MPEG-TS", "HLS (v)", "HLS (a)")))
            "itv" -> listOf(key, Field("mode", "Тип потоков", listOf("HLS", "MPEG-TS", "HLS Video")))
            "kb-team" -> listOf(mac, Field("mode", "Вид списка", listOf("IPTV #1","IPTV #2","IPTV #3")))
            "shara-tv" -> listOf(user, pass)
            "shura", "ottclub" -> listOf(key, server)
            else -> listOf(Field("xtServer", "Сервер"), user, pass) + if (id == "xtream") emptyList() else listOf(link)
        }
    }

    fun shown(f: Field): String {
        val v = get(f.id)
        return when {
            f.options.isNotEmpty() -> f.options.getOrElse(v.toIntOrNull() ?: 0) { f.options.first() }
            f.id == "file" -> if (file.startsWith("/") || file.startsWith("content:")) masked(file) else "Выбрать…"
            f.id == "hours" -> v.ifEmpty { "0" }
            f.id == "playlist" && m3u && !v.startsWith("http") -> "—"
            v.isEmpty() -> "—"
            f.id in listOf("xtPass","access","edemKey") -> "••••••"
            f.id == "playlist" || v.contains("://") -> masked(v)
            else -> v
        }
    }

    /** Edit a detached draft. Cancellation does not disturb the playing source. */
    fun set(k: String, raw: String) {
        require(k in ProfilePrefs.fields)
        var v = raw.trim()
        if (k == "edemHost") Regex("^https?://([^/]+)(?:/iptv/([^/]+)/)?").find(v)?.let {
            v = it.groupValues[1]
            val key = it.groupValues[2]
            if (key.isNotEmpty() && key != EDEM_BLANK) values["edemKey"] = key
        }
        if (k == "edemKey") v = v.uppercase()
        if (k == "xtServer") v = v.trimEnd('/')
        if (k == "playlist" && v.isNotEmpty() && id != "tvteam")
            require(v.startsWith("/") && localFiles().any { it.path == v } || v.startsWith("content://") || Provider.web(v))
        if (k == "hours" && v.isNotEmpty()) require(v.toIntOrNull()?.let { it >= 0 } == true)
        values[k] = v
    }

    fun save() {
        val e = prefs.edit()
        val changed = values.filter { (k,v) -> v != prefs.getString(k, "").orEmpty() }
        changed.forEach { (k,v) -> e.putString(k,v) }
        if (changed.keys.any { it != "slotName" }) {
            e.remove("lastChannel").remove("savedFor").remove("epgFor")
        }
        e.apply()
    }

    private fun address() = if (m3u) file else Provider.address(id, values)
    private fun cached() = saved.isFile && prefs.getInt("savedFor", 0) == address().hashCode()
    fun update(force: Boolean): Boolean {
        if (!ready) return false
        val u = address()
        if (m3u && u.startsWith("/")) {
            if (!File(u).isFile) throw IOException("Файл недоступен")
            return force
        }
        if (!force && cached() && System.currentTimeMillis() - saved.lastModified() < 6 * 3600_000L) return false
        val tmp = File.createTempFile("list", ".tmp", ctx.filesDir)
        try {
            when {
                m3u && u.startsWith("content://") -> ctx.contentResolver.openInputStream(Uri.parse(u))!!.use { input ->
                    tmp.outputStream().use { input.copyTo(it) }
                }
                id == "stalker" -> tmp.writeText(portal.playlist())
                id == "itv" || id == "ottclub" -> tmp.writeText(Provider.catalog(id, values, Http.open(u).bufferedReader().use { it.readText() }))
                id == "shura" -> tmp.writeText(Provider.shura(values) { url ->
                    Http.open(url).bufferedReader().use { it.readText() }
                })
                id == "1ott" -> {
                    val token = Http.open(u).bufferedReader().use { JSONObject(it.readText()).getString("token") }
                    Http.download("http://list.1ott.net/api/${Provider.enc(token)}/high/ottnav.m3u8", tmp)
                }
                get("xtServer").isNotBlank() && get("playlist").isBlank() -> {
                    // Named operators may expose the Xtream API without a get.php playlist.
                    val api = runCatching { Provider.xtream(values) { url ->
                        Http.open(url).bufferedReader().use { it.readText() }
                    } }.getOrNull()
                    if (api == null) Http.download(u, tmp) else tmp.writeText(api)
                }
                else -> Http.download(u, tmp)
            }
            if (M3u.parse(M3u.decode(tmp.readBytes())).channels.isEmpty()) throw IOException("в плейлисте нет каналов")
            if (Thread.currentThread().isInterrupted) return false
            if (ProfilePrefs.fields.any { get(it) != prefs.getString(it, "").orEmpty() }) return false
            if (!tmp.renameTo(saved)) throw IOException("не удалось сохранить плейлист")
            prefs.edit().putInt("savedFor", u.hashCode()).apply()
            return true
        } catch (e: Exception) {
            if (id == "edem" && edemList != 3) return true
            throw IOException("не удалось загрузить плейлист")
        } finally { tmp.delete() }
    }

    fun load(): Playlist? {
        if (!ready) return null
        if (id != "edem") {
            val f = if (m3u && file.startsWith("/")) File(file) else if (cached()) saved else return null
            if (!f.isFile) return null
            val text = M3u.decode(f.readBytes())
            val streams = if (id != "only4") text else text.replace("index.m3u8", when (get("mode")) {
                "1" -> "video.m3u8"; "2" -> "index.m3u8"; else -> "mpegts"
            })
            val pl = M3u.parse(streams, get("hours").toIntOrNull() ?: 0)
            if (get("xtServer").isEmpty() || get("playlist").isNotEmpty() || pl.epgUrls.isNotEmpty()) return pl
            return Playlist(pl.channels, listOf(Provider.xmltv(values)))
        }
        val text = if (cached()) M3u.decode(saved.readBytes()) else if (edemList == 3) return null
            else ctx.assets.open("edem$edemList.txt").use { M3u.decode(it.readBytes()) }
        val pl = M3u.parse(text.replace("http://localhost/", "http://${get("edemHost").ifEmpty { EDEM_HOST }}/").replace("/$EDEM_BLANK/", "/${get("edemKey")}/")
            .replace("\"http://epg.it999.ru/img", "\"https://cdn.epg.one/img").replace("\"http://epg.one/img", "\"https://cdn.epg.one/img"))      // Old logo URL unavailable in some locations
        // “|” separates fallback URL if first fails
        return Playlist(pl.channels, listOf((listOf("https://cdn.epg.one/epg.xml.gz") + pl.epgUrls).joinToString("|")))
    }

    companion object {
        private const val EDEM_BLANK = "00000000000000"
        private const val EDEM_HOST = "sewv654wfcsdwfi87fwvgbngh.siauliairsavlt.pw"   // Same as OTT-Play FOSS
        fun masked(s: String) = when {
            s.isBlank() -> ""
            s.startsWith("/") -> File(s).name
            s.startsWith("content:") -> "Файл"
            else -> runCatching { URI(s).host }.getOrNull()?.let { "$it/…" } ?: "••••••"
        }
    }
}
