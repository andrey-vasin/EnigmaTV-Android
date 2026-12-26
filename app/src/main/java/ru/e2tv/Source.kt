package ru.e2tv

import android.content.Context
import android.content.SharedPreferences
import java.io.File
import java.io.IOException
import java.net.URLEncoder

/**
 * Channel source setup follows OTT-Play FOSS, choosing a provider before its fields.
 * FOSS operator providers use M3U or Xtream and need no separate settings.
 */
class Source(private val ctx: Context, private val prefs: SharedPreferences) {
    enum class Kind(val title: String, val hint: String) {
        M3U("Плейлист M3U", "Ссылка на плейлист или файл на приставке"),
        EDEM("iLook / Edem", "Нужен только ключ доступа из личного кабинета"),
        XTREAM("Xtream (логин и пароль)", "Сервер, логин и пароль от провайдера"),
    }

    class Field(val id: String, val title: String, val hint: String, val value: String, val shown: String,
                val options: List<String> = emptyList(), val files: Boolean = false)

    val kind get() = Kind.entries.firstOrNull { it.name == prefs.getString("provider", null) } ?: Kind.M3U

    /** Saved channel list excludes the iLook key. Inject it when reading. */
    private val saved = File(ctx.filesDir, "playlist.m3u")

    private fun get(k: String) = prefs.getString(k, "").orEmpty()
    private val edemList get() = get("edemList").toIntOrNull()?.coerceIn(0, 2) ?: 0

    val ready get() = when (kind) {
        Kind.M3U -> get("playlist").isNotEmpty() || localFiles().isNotEmpty()
        Kind.EDEM -> get("edemKey").isNotEmpty()
        Kind.XTREAM -> get("xtServer").isNotEmpty() && get("xtUser").isNotEmpty()
    }

    fun fields(): List<Field> {
        fun secret(s: String) = if (s.isEmpty()) "не задан" else "•".repeat(6) + s.takeLast(2)
        return when (kind) {
            Kind.M3U -> get("playlist").let { v -> listOf(Field("playlist", "Плейлист", "Адрес в интернете или файл .m3u из папки ${ctx.getExternalFilesDir(null)}",
                if (v.startsWith("http")) v else "http://",
                // Avoid displaying full playlist URL as it may contain a password
                if (v.isEmpty()) "не задан" else if (v.startsWith("http")) v.substringAfter("://").substringBefore('/') + "/…" else File(v).name, files = true)) }
            Kind.EDEM -> listOf(
                Field("edemKey", "Ключ доступа", "Ключ из личного кабинета iLook (раздел «Ручная настройка»)", get("edemKey"), secret(get("edemKey"))),
                Field("edemList", "Вид списка", "Как разложить каналы по группам", "$edemList", EDEM_LISTS[edemList], EDEM_LISTS),
                Field("edemHost", "Сервер", "Обычно не нужен. Если каналы не идут — вставьте из кабинета ссылку на любой канал", get("edemHost"), get("edemHost").ifEmpty { "обычный" }),
            )
            Kind.XTREAM -> listOf(
                Field("xtServer", "Сервер", "Например http://server.tv:8080", get("xtServer").ifEmpty { "http://" }, get("xtServer").ifEmpty { "не задан" }),
                Field("xtUser", "Логин", "", get("xtUser"), get("xtUser").ifEmpty { "не задан" }),
                Field("xtPass", "Пароль", "", get("xtPass"), secret(get("xtPass"))),
            )
        }
    }

    /** true on change requiring channel reload. */
    fun set(f: Field, raw: String): Boolean {
        var v = raw.trim()
        if (f.id == "playlist" && (v == "http://" || v == "https://")) v = ""
        val e = prefs.edit()
        if (f.id == "edemHost") Regex("^https?://([^/]+)(?:/iptv/([^/]+)/)?").find(v)?.let {
            // Pasted channel URL contains both server and key
            v = it.groupValues[1]
            val k = it.groupValues[2]
            if (k.isNotEmpty() && k != EDEM_BLANK) e.putString("edemKey", k)
        }
        if (f.id == "edemKey") v = v.uppercase()
        if (f.id == "xtServer") v = v.trimEnd('/').let { if (it == "http:" || it == "https:") "" else it }
        if (v == get(f.id)) return false
        e.putString(f.id, v).apply()
        return true
    }

    fun select(k: Kind): Boolean { if (k == kind) return false; prefs.edit().putString("provider", k.name).apply(); return true }
    fun forget() { saved.delete() }

    fun localFiles(): List<File> = ctx.getExternalFilesDir(null)?.listFiles()
        ?.filter { it.isFile && it.extension.lowercase() in listOf("m3u", "m3u8") }?.sorted().orEmpty()

    private fun enc(s: String) = URLEncoder.encode(s, "UTF-8")

    private fun address(): String? = when (kind) {
        Kind.M3U -> get("playlist").takeIf { it.startsWith("http") }
        Kind.EDEM -> "https://cdn.epg.one/edem_epg_ico${listOf("3", "2", "")[edemList]}.m3u8"
        Kind.XTREAM -> if (!ready) null else "${get("xtServer")}/get.php?username=${enc(get("xtUser"))}&password=${enc(get("xtPass"))}&type=m3u_plus&output=ts"
    }

    /** Download when due off the main thread. Return true on device list update. */
    fun update(force: Boolean): Boolean {
        val u = address() ?: return force
        if (!ready) return false
        if (!force && saved.isFile && prefs.getInt("savedFor", 0) == u.hashCode() && System.currentTimeMillis() - saved.lastModified() < 6 * 3600_000L) return false
        val tmp = File(ctx.filesDir, "playlist.new")
        try {
            Http.download(u, tmp)
            // Preserve the old playlist if provider returns an error page
            if (M3u.parse(M3u.decode(tmp.readBytes())).channels.isEmpty()) throw IOException("в плейлисте нет каналов")
        } catch (e: Exception) {
            tmp.delete()
            if (kind == Kind.EDEM) return true      // Bundled list available
            throw e
        }
        saved.delete()
        prefs.edit().putInt("savedFor", u.hashCode()).apply()
        return tmp.renameTo(saved)
    }

    /** Read list from device. */
    fun load(): Playlist? {
        if (!ready) return null
        if (kind != Kind.EDEM) {
            val p = get("playlist")
            val f = when { kind == Kind.XTREAM || p.startsWith("http") -> saved; p.isNotEmpty() -> File(p); else -> localFiles().firstOrNull() ?: return null }
            if (!f.isFile) return null
            val pl = M3u.parse(M3u.decode(f.readBytes()))
            if (kind != Kind.XTREAM || pl.epgUrls.isNotEmpty()) return pl
            return Playlist(pl.channels, listOf("${get("xtServer")}/xmltv.php?username=${enc(get("xtUser"))}&password=${enc(get("xtPass"))}"))
        }
        // Use bundled list if stored list belongs to another type
        val text = if (saved.isFile && prefs.getInt("savedFor", 0) == address().hashCode()) M3u.decode(saved.readBytes()) else ctx.assets.open("edem$edemList.txt").use { M3u.decode(it.readBytes()) }
        val pl = M3u.parse(text.replace("http://localhost/", "http://${get("edemHost").ifEmpty { EDEM_HOST }}/").replace("/$EDEM_BLANK/", "/${get("edemKey")}/")
            .replace("\"http://epg.it999.ru/img", "\"https://cdn.epg.one/img").replace("\"http://epg.one/img", "\"https://cdn.epg.one/img"))      // Old logo URL unavailable in some locations
        // “|” separates fallback URL if first fails
        return Playlist(pl.channels, listOf((listOf("https://cdn.epg.one/epg.xml.gz") + pl.epgUrls).joinToString("|")))
    }

    companion object {
        private const val EDEM_BLANK = "00000000000000"
        private const val EDEM_HOST = "sewv654wfcsdwfi87fwvgbngh.siauliairsavlt.pw"   // Same as OTT-Play FOSS
        private val EDEM_LISTS = listOf("Упорядоченный", "По темам", "Обычный")
    }
}
