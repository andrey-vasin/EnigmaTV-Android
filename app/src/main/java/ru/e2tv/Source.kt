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
    private fun cache(alt: Boolean) = File(ctx.filesDir, "playlist${prefs.suffix}${if (alt) ".next" else ""}.m3u")
    private val saved get() = cache(prefs.getBoolean("cacheAlt", false))
    private val original = ProfilePrefs.fields.associateWith { prefs.getString(it, "").orEmpty() }
    private val values = original.toMutableMap().apply {
        this["xtServer"] = Provider.server(getValue("xtServer"))
        if (getValue("playlist").contains("://") && !getValue("playlist").startsWith("content:"))
            this["playlist"] = Provider.normalize(getValue("playlist"))
    }
    operator fun get(k: String) = values[k].orEmpty()
    val label get() = get("slotName").ifBlank { masked(file).ifBlank { "—" } }
    private val edemList get() = get("edemList").toIntOrNull()?.coerceIn(0, 3) ?: 0
    private val file get() = get("playlist").ifEmpty { if (id == "m3u1" && !prefs.getBoolean("skipDefaultPlaylist",false)) localFiles().firstOrNull()?.path.orEmpty() else "" }
    val ready get() = if (m3u) file.isNotEmpty() else Provider.ready(id, values)
    val portal by lazy { Portal(get("host"), get("mac")) }
    fun localFiles() = ctx.getExternalFilesDir(null)?.listFiles()?.filter {
        it.isFile && it.extension.lowercase() in listOf("m3u","m3u8")
    }?.sorted().orEmpty()

    /** Called only after playlist and guide workers have released their files. */
    fun deleteSlot(pending: java.util.concurrent.atomic.AtomicBoolean? = null): Boolean = synchronized(prefs.base) {
        require(m3u)
        // Check the confirmation and the current slot under the same lock as installation.
        if (pending != null && !pending.compareAndSet(true, false)) return@synchronized false
        checkUnchanged()
        val uri = original.getValue("playlist")
        val database = "epg${prefs.suffix}.db"
        val dir = File(ctx.cacheDir, "guide${prefs.suffix}")
        prefs.forgetPlaylist()
        if (ctx.getDatabasePath(database).exists()) check(ctx.deleteDatabase(database))
        for (f in listOf(cache(false), cache(true))) if (f.exists()) check(f.delete())
        dir.listFiles()?.filter { it.isFile && it.name.matches(Regex("epg[0-9]+|net.+\\.part")) }
            ?.forEach { check(it.delete() || !it.exists()) }
        if (uri.startsWith("content:") && Profiles.slots.none { ProfilePrefs(prefs.base,it).getString("playlist",null) == uri }) {
            runCatching { ctx.contentResolver.releasePersistableUriPermission(Uri.parse(uri),android.content.Intent.FLAG_GRANT_READ_URI_PERMISSION) }
        }
        true
    }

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
            f.id == "file" -> if (file.startsWith("/") || file.startsWith("content:") || file == IMPORTED) masked(file) else "Выбрать…"
            f.id == "hours" -> v.ifEmpty { "0" }
            f.id == "playlist" && m3u && !v.startsWith("http") -> "—"
            v.isEmpty() -> "—"
            f.id in listOf("xtUser","xtPass","access","edemKey","mac") -> "••••••"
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
        if (k == "xtServer") v = Provider.server(v)
        if (k == "playlist" && !v.startsWith("/") && !v.startsWith("content:")) v = Provider.normalize(v)
        if (k == "playlist" && v.isNotEmpty() && id != "tvteam")
            require(v.startsWith("/") && localFiles().any { it.path == v } || v.startsWith("content://") || Provider.web(v))
        if (k == "hours" && v.isNotEmpty()) require(v.toIntOrNull()?.let { it >= 0 } == true)
        values[k] = v
    }

    fun snapshot() = values.toMap()
    fun detached() = forId(id).also { it.values.putAll(values) }

    private fun checkUnchanged() {
        check(original.all { (key, value) -> prefs.getString(key, "").orEmpty() == value })
    }

    private fun save(downloaded: Boolean, alt: Boolean) {
        val e = prefs.edit()
        val changed = values.filter { (k,v) -> v != prefs.getString(k, "").orEmpty() }
        changed.forEach { (k,v) -> e.putString(k,v) }
        if ("hours" in changed) e.remove("lastChannel")
        if (changed.keys.any { it != "slotName" && it != "hours" }) {
            e.remove("lastChannel").remove("savedFor").remove("epgFor").remove(ChannelRates.KEY)
        }
        if (downloaded) e.putInt("savedFor", address().hashCode()).putBoolean("cacheAlt", alt)
        check(e.commit())
    }

    private fun address() = if (m3u) file else Provider.address(id, values)
    private fun cached() = saved.isFile && prefs.getInt("savedFor", 0) == address().hashCode()
    /** Keep the live file and preferences together until the candidate has parsed successfully. */
    inner class Prepared(private val tmp: File? = null) : java.io.Closeable {
        fun install() = synchronized(prefs.base) {
            PlaylistIO.checkActive()
            checkUnchanged()
            // Stage the file under the inactive name. A process kill before commit leaves
            // both the old address and its referenced cache intact.
            val previous = saved
            val alt = !prefs.getBoolean("cacheAlt", false)
            if (tmp != null) {
                if (!tmp.renameTo(cache(alt))) throw IOException("не удалось сохранить плейлист")
                if (m3u && file.startsWith("content:")) {
                    try {
                        ctx.contentResolver.takePersistableUriPermission(Uri.parse(file), android.content.Intent.FLAG_GRANT_READ_URI_PERMISSION)
                    } catch (_: SecurityException) {
                        values["playlist"] = IMPORTED
                    }
                }
            }
            save(tmp != null, alt)
            if (tmp != null) {
                if (!cached()) throw IOException("не удалось сохранить плейлист")
                previous.delete()
            }
            val old = original.getValue("playlist")
            if (m3u && old.startsWith("content:") && old != file &&
                Profiles.slots.none { ProfilePrefs(prefs.base, it).getString("playlist", "") == old }) {
                runCatching { ctx.contentResolver.releasePersistableUriPermission(Uri.parse(old), android.content.Intent.FLAG_GRANT_READ_URI_PERMISSION) }
            }
        }
        override fun close() { tmp?.delete() }
    }

    private fun valid(f: File) {
        if (PlaylistIO.read(f).channels.isEmpty()) throw IOException("в плейлисте нет каналов")
    }

    fun prepare(force: Boolean, selecting: Boolean): Prepared? {
        check(ready)
        val u = address()
        if (m3u && (u.startsWith("/") || u == IMPORTED)) {
            if (!selecting && !force) return null
            valid(if (u == IMPORTED) saved else File(u))
            return Prepared()
        }
        val unchanged = original.all { (k,v) -> k == "slotName" || k == "hours" || get(k) == v }
        if (!force && unchanged && cached()) {
            if (selecting) {
                if (runCatching { valid(saved) }.isSuccess) return Prepared()
            } else if (System.currentTimeMillis() - saved.lastModified() < 6 * 3600_000L) return null
        }
        val tmp = File.createTempFile("list", ".tmp", ctx.filesDir)
        try {
            when {
                m3u && u.startsWith("content://") -> ctx.contentResolver.openInputStream(Uri.parse(u))!!.use { input ->
                    tmp.outputStream().use { PlaylistIO.copy(input, it) }
                }
                id == "stalker" -> tmp.writeText(Portal(get("host"), get("mac")).playlist())
                id == "itv" || id == "ottclub" -> tmp.writeText(Provider.catalog(id, values, PlaylistIO.checked(Http.text(u))))
                id == "shura" -> tmp.writeText(Provider.shura(values) { url ->
                    Http.text(url)
                })
                id == "1ott" -> {
                    val token = JSONObject(PlaylistIO.checked(Http.text(u))).getString("token")
                    Http.downloadToTemp("http://list.1ott.net/api/${Provider.enc(token)}/high/ottnav.m3u8", tmp)
                }
                get("xtServer").isNotBlank() && get("playlist").isBlank() -> {
                    // Named operators may expose the Xtream API without a get.php playlist.
                    val api = runCatching { Provider.xtream(values) { url ->
                        PlaylistIO.checked(Http.text(url))
                    } }.getOrNull()
                    if (api == null) Http.downloadToTemp(u, tmp) else tmp.writeText(api)
                }
                else -> Http.downloadToTemp(u, tmp)
            }
            valid(tmp)
            PlaylistIO.checkActive()
            return Prepared(tmp)
        } catch (e: Exception) {
            tmp.delete()
            PlaylistIO.checkActive()
            if (id == "edem" && edemList != 3 && load()?.channels?.isNotEmpty() == true) return Prepared()
            throw e
        }
    }

    fun update(force: Boolean): Boolean {
        if (!ready) return false
        val candidate = prepare(force, false) ?: return false
        candidate.use { it.install() }
        return true
    }

    fun load(): Playlist? {
        if (!ready) return null
        if (id != "edem") {
            val f = if (m3u && file.startsWith("/")) File(file) else if (cached()) saved else return null
            if (!f.isFile) return null
            val pl = PlaylistIO.read(f, get("hours").toIntOrNull() ?: 0) { line ->
                if (id != "only4") line else line.replace("index.m3u8", when (get("mode")) {
                    "1" -> "video.m3u8"; "2" -> "index.m3u8"; else -> "mpegts"
                })
            }
            if (get("xtServer").isEmpty() || get("playlist").isNotEmpty() || pl.epgUrls.isNotEmpty()) return pl
            return Playlist(pl.channels, listOf(Provider.xmltv(values)))
        }
        fun edem(line: String) = line.replace("http://localhost/", "http://${get("edemHost").ifEmpty { EDEM_HOST }}/")
            .replace("/$EDEM_BLANK/", "/${get("edemKey")}/")
            .replace("\"http://epg.it999.ru/img", "\"https://cdn.epg.one/img")
            .replace("\"http://epg.one/img", "\"https://cdn.epg.one/img")
        val pl = if (cached()) PlaylistIO.read(saved, transform = ::edem) else if (edemList == 3) return null
            else ctx.assets.open("edem$edemList.txt").use { M3u.parse(edem(M3u.decode(it.readBytes()))) }
        // “|” separates fallback URL if first fails
        return Playlist(pl.channels, listOf((listOf("https://cdn.epg.one/epg.xml.gz") + pl.epgUrls).joinToString("|")))
    }

    companion object {
        private var cleaned = false
        internal val temporary = Regex("""(?:list-?[0-9]+\.tmp|net-?[0-9]+\.part)""")
        @Synchronized internal fun cleanTemps(dir: File) {
            if (cleaned) return
            cleaned = true
            dir.listFiles()?.filter { it.isFile && temporary.matches(it.name) }?.forEach { it.delete() }
        }

        fun error(e: Throwable?): String {
            val reason = e?.message
            return when {
                e is PlaylistIO.TooLarge -> "Плейлист слишком большой"
                e is java.io.FileNotFoundException || e is SecurityException -> "Файл недоступен"
                reason == "HTTP 401" || reason == "HTTP 403" -> "Провайдер не пускает: проверьте ключ и подписку"
                reason == "в плейлисте нет каналов" || reason == "не удалось сохранить плейлист" -> reason
                reason != null && Regex("HTTP [0-9]{3}").matches(reason) -> tr("Не удалось загрузить плейлист") + " ($reason)"
                else -> "Не удалось загрузить плейлист"
            }
        }

        private const val IMPORTED = "imported:"
        private const val EDEM_BLANK = "00000000000000"
        private const val EDEM_HOST = "sewv654wfcsdwfi87fwvgbngh.siauliairsavlt.pw"   // Same as OTT-Play FOSS
        fun masked(s: String) = when {
            s.isBlank() -> ""
            s.startsWith("/") -> File(s).name
            s.startsWith("content:") || s == IMPORTED -> "Файл"
            else -> runCatching { URI(s).host }.getOrNull()?.let { "$it/…" } ?: "••••••"
        }
    }
}
