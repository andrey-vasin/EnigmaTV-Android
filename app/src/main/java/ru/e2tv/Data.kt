package ru.e2tv

import android.content.ContentValues
import android.content.Context
import android.database.sqlite.SQLiteDatabase
import android.database.sqlite.SQLiteOpenHelper
import android.net.Uri
import android.util.Xml
import org.xmlpull.v1.XmlPullParser
import java.io.BufferedInputStream
import java.io.File
import java.io.IOException
import java.io.InputStream
import java.net.HttpURLConnection
import java.net.URL
import java.nio.ByteBuffer
import java.nio.charset.CharacterCodingException
import java.nio.charset.Charset
import java.util.Calendar
import java.util.Locale
import java.util.TimeZone
import java.util.zip.GZIPInputStream

class Channel(
    val num: Int, val name: String, val url: String, val group: String, val logo: String?,
    val tvgId: String?, val tvgName: String?, val shift: Long,
    val catchup: String?, val catchupSource: String?, val catchupDays: Int,
    val headers: Map<String, String>,
    val archiveSeconds: Long = catchupDays * 86400L,
) {
    /** Favorite key independent of playlist position and URL token. */
    val legacyKey = "$name|$group"
    var variant = ""
    // Ordinal within the guide ID is needed only for a portable settings export.
    internal var guideOrdinal = 0
    var restricted = false
    var serverZone: String? = null
    val key: String get() = keyFor(variant)
    fun keyFor(tag: String) = if (tag.isEmpty() && '|' !in name && '|' !in group) legacyKey
        else org.json.JSONArray(listOf(name, group, tag)).toString()
    // Remember enough to recognize today's unique stream if tomorrow it gains a namesake.
    internal var streamId: String? = null
    private var pathTag: String? = null
    internal val legacyTag get() = pathTag ?: ChannelRef.urlTag(this).also { pathTag = it }
    internal val tag get() = ChannelRef.providerTag(this) ?: legacyTag
    // A unique row may rotate its URL. Never apply this fallback to a known duplicate.
    val savedVariant get() = variant.ifEmpty { if (url.isBlank()) "" else "u$tag" }
    val savedKey get() = keyFor(savedVariant)
    /** Guide channel. Bound in background and read by the UI. */
    @Volatile var epgId: String? = null
    var origin: String = ""
    val hasArchive get() = archiveSeconds > 0

    /** Recorded program URL using playlist catch-up rules. */
    fun archiveUrl(start: Long, end: Long, now: Long): String? {
        if (!hasArchive) return null
        val dur = end - start
        fun fill(t: String): String {
            val c = Calendar.getInstance(serverZone?.let(TimeZone::getTimeZone)
                ?: if (catchup == "xc") TimeZone.getTimeZone("UTC") else TimeZone.getDefault(), Locale.ROOT)
                .apply { timeInMillis = start * 1000 }
            fun two(f: Int, add: Int = 0) = "%02d".format(Locale.ROOT, c.get(f) + add)
            var r = t
            for ((k, v) in listOf(
                "utc" to start, "start" to start, "timestamp" to now, "lutc" to now, "now" to now,
                "utcend" to end, "end" to end, "duration" to dur, "offset" to now - start,
            )) r = r.replace("\${$k}", "$v").replace("{$k}", "$v")
            r = Regex("\\$?\\{(duration|offset):(\\d+)\\}").replace(r) {
                ((if (it.groupValues[1] == "duration") dur else now - start) / it.groupValues[2].toLong().coerceAtLeast(1)).toString()
            }
            return r.replace("{Y}", c.get(Calendar.YEAR).toString()).replace("{m}", two(Calendar.MONTH, 1))
                .replace("{d}", two(Calendar.DAY_OF_MONTH)).replace("{H}", two(Calendar.HOUR_OF_DAY))
                .replace("{M}", two(Calendar.MINUTE)).replace("{S}", two(Calendar.SECOND))
        }
        fun add(u: String, q: String) = u + (if ('?' in u) "&" else "?") + q
        val src = catchupSource.orEmpty()
        return when (catchup?.lowercase()) {
            "club" -> add(url, if (end < now) "archive=$start&archive_end=$end" else "timeshift=$start&timenow=$now")
            "shura" -> add(url, "archive=$start")
            "itv" -> {
                val path = url.substringBefore('?')
                val tail = url.removePrefix(path)
                val recent = start > now - 600
                val length = if (end < start) now + 600 - start else dur
                val file = when (path.substringAfterLast('/')) {
                    "mpegts" -> "timeshift_abs/$start"
                    "video.m3u8" -> if (recent) "timeshift_abs_video-$start.m3u8" else "video-$start-$length.m3u8"
                    else -> if (recent) "timeshift_abs-$start.m3u8" else "index-$start-$length.m3u8"
                }
                path.substringBeforeLast('/') + "/" + file + tail
            }
            "append" -> url + fill(src)
            "flussonic", "flussonic-hls", "flussonic-ts", "fs" -> {
                val q = url.substringAfter('?', "").let { if (it.isEmpty()) "" else "?$it" }
                val base = url.substringBefore('?').substringBeforeLast('/')
                val ts = url.substringBefore('?').endsWith("mpegts") || url.substringBefore('?').endsWith(".ts")
                if (ts) "$base/timeshift_abs-$start.ts$q" else "$base/index-$start-$dur.m3u8$q"
            }
            "xc" -> Regex("^(https?://[^/]+)/(?:live/)?([^/]+)/([^/]+)/(\\d+)(?:\\.\\w+)?$").find(url)?.let {
                val (h, u, p, id) = it.destructured
                fill("$h/timeshift/$u/$p/{duration:60}/{Y}-{m}-{d}:{H}-{M}/$id.ts")
            }
            "shift", "archive", "siptv" -> add(url, "utc=$start&lutc=$now")
            else -> when {
                src.startsWith("http") -> fill(src)
                src.isNotEmpty() -> url + fill(src)
                else -> add(url, "utc=$start&lutc=$now")
            }
        }
    }
}

class Event(val start: Long, val end: Long, val title: String, val desc: String)

class Playlist(val channels: List<Channel>, val epgUrls: List<String>)

object M3u {
    private val ADDRESS = Regex("^[A-Za-z][A-Za-z0-9+.-]*://")

    fun decode(b: ByteArray): String = try {
        Charsets.UTF_8.newDecoder().decode(ByteBuffer.wrap(b)).toString()
    } catch (e: CharacterCodingException) { String(b, Charset.forName("windows-1251")) }

    fun parse(text: String, hours: Int = 0): Playlist = parseLines(text.lineSequence(), hours)

    internal fun parseLines(lines: Sequence<String>, hours: Int): Playlist {
        val out = ArrayList<Channel>()
        var head = emptyMap<String, String>()
        var a: Map<String, String>? = null
        var name = ""
        var grp: String? = null
        var lastGrp = ""
        val hdr = HashMap<String, String>()
        for (raw in lines) {
            PlaylistIO.checkActive()
            require(raw.length <= PlaylistIO.LINE && '\u0000' !in raw)
            val l = raw.removePrefix("\uFEFF").trim()
            if (l.isEmpty()) continue
            when {
                l.startsWith("#EXTM3U") -> head = attrs(l)
                l.startsWith("#EXTINF") -> {
                    val c = nameComma(l)
                    a = attrs(if (c < 0) l else l.substring(0, c))
                    name = if (c < 0) "" else l.substring(c + 1).trim()
                }
                l.startsWith("#EXTGRP:") -> grp = l.substring(8).trim()
                l.startsWith("#EXTVLCOPT:") -> {
                    val (k, v) = l.substring(11).split('=', limit = 2).let { it[0].trim().lowercase() to it.getOrElse(1) { "" }.trim() }
                    if (k == "http-user-agent") hdr["User-Agent"] = v
                    if (k == "http-referrer") hdr["Referer"] = v
                }
                l.startsWith("#") -> {}
                else -> {
                    // Accept bare URLs only so error pages cannot pass as playlists
                    if (!ADDRESS.containsMatchIn(l) && (a == null || '<' in l || '>' in l)) continue
                    val at = a ?: emptyMap()
                    val h = if (hdr.isEmpty() && '|' !in l) emptyMap<String, String>() else HashMap(hdr)
                    var url = l
                    val bar = l.indexOf('|')
                    if (bar > 0) {
                        url = l.substring(0, bar)
                        l.substring(bar + 1).split('&').forEach { kv -> kv.split('=', limit = 2).let { if (it.size == 2) (h as HashMap)[it[0]] = Uri.decode(it[1]) } }
                    }
                    if (url.startsWith("udp://@")) url = "udp://" + url.substring(7)
                    val g = at["group-title"]?.ifBlank { null } ?: grp ?: lastGrp
                    lastGrp = g
                    fun v(vararg k: String) = k.firstNotNullOfOrNull { at[it]?.ifBlank { null } ?: head[it]?.ifBlank { null } }
                    val type = v("catchup", "catchup-type")?.takeIf { it != "none" && it != "0" }
                    val archiveHours = hours.takeIf { it > 0 } ?: v("catchup-hours")?.toIntOrNull()?.takeIf { it > 0 }
                    val days = archiveHours?.let { (it - 1) / 24 + 1 }
                        ?: v("catchup-days", "tvg-rec", "timeshift")?.toIntOrNull() ?: if (type != null) 3 else 0
                    if (out.size >= PlaylistIO.CHANNELS) throw PlaylistIO.TooLarge()
                    out.add(Channel(out.size + 1, name.ifEmpty { at["tvg-name"] ?: url }, url, g, at["tvg-logo"]?.ifBlank { null },
                        at["tvg-id"]?.ifBlank { null }, at["tvg-name"]?.ifBlank { null },
                        ((v("tvg-shift")?.toFloatOrNull() ?: 0f) * 3600).toLong(),
                        type ?: "shift".takeIf { hours > 0 }, v("catchup-source"), days, h,
                        archiveHours?.times(3600L) ?: days * 86400L).also {
                            it.restricted = at["is_adult"] in listOf("1", "true")
                            it.serverZone = at["server-zone"]
                            it.streamId = at["e2-stream-id"]
                        })
                    a = null; name = ""; grp = null; hdr.clear()
                }
            }
        }
        val epg = (head["url-tvg"] ?: head["x-tvg-url"] ?: head["tvg-url"]).orEmpty().split(',').map { it.trim() }.filter { it.startsWith("http") }
        return Playlist(out, epg)
    }

    /** Parse key="value" or key=value manually to avoid regex overhead on thousands of rows. */
    private fun attrs(l: String): Map<String, String> {
        val m = HashMap<String, String>()
        var i = l.indexOf('=')
        while (i > 0) {
            var k = i
            while (k > 0 && (l[k - 1].isLetterOrDigit() || l[k - 1] == '-' || l[k - 1] == '_')) k--
            var end: Int
            val v: String
            if (i + 1 < l.length && l[i + 1] == '"') {
                end = l.indexOf('"', i + 2).let { if (it < 0) l.length else it }
                v = l.substring(i + 2, end)
            } else {
                end = i + 1
                while (end < l.length && l[end] != ' ' && l[end] != ',' && l[end] != '"') end++
                v = l.substring(i + 1, end)
            }
            if (k < i) m[l.substring(k, i).lowercase()] = v
            i = l.indexOf('=', maxOf(end, i + 1))
        }
        return m
    }

    private fun nameComma(l: String): Int {
        var q = false
        for (i in l.indices) { if (l[i] == '"') q = !q; if (l[i] == ',' && !q) return i }
        return l.lastIndexOf(',')
    }
}

object Http {
    var userAgent = "E2TV/0.1"

    private val active = java.util.concurrent.ConcurrentHashMap<Thread, HttpURLConnection>()

    fun cancel(worker: Thread?) {
        val c = active.remove(worker ?: return) ?: return
        // Some Android implementations wait for a socket lock during disconnect.
        Thread { runCatching { c.disconnect() } }.start()
    }

    fun open(address: String, headers: Map<String, String> = emptyMap()): InputStream {
        val worker = Thread.currentThread()
        var u = URL(address)
        repeat(6) {
            PlaylistIO.checkActive()
            val c = u.openConnection() as HttpURLConnection
            c.connectTimeout = 15000; c.readTimeout = 30000
            c.instanceFollowRedirects = false
            c.setRequestProperty("User-Agent", userAgent)
            headers.forEach { (k,v) -> c.setRequestProperty(k, v) }
            active[worker] = c
            var handedOff = false
            try {
                PlaylistIO.checkActive()
                val code = c.responseCode
                if (code in 300..399) {
                    val next = URL(u, c.getHeaderField("Location") ?: throw IOException("HTTP $code"))
                    if (headers.isNotEmpty() && (next.authority != u.authority || next.protocol != u.protocol)) throw IOException("redirect")
                    u = next
                } else if (code != 200) throw IOException("HTTP $code")
                else {
                    val input = c.inputStream
                    handedOff = true
                    return object : java.io.FilterInputStream(input) {
                        override fun close() {
                            try { super.close() } finally { active.remove(worker, c); c.disconnect() }
                        }
                    }
                }
            } finally {
                if (!handedOff) { active.remove(worker, c); c.disconnect() }
            }
        }
        throw IOException("слишком много переадресаций")
    }

    fun text(address: String, headers: Map<String, String> = emptyMap()): String {
        val bytes = java.io.ByteArrayOutputStream()
        open(address, headers).use { PlaylistIO.copy(it, bytes, 8 * 1024 * 1024) }
        return bytes.toString("UTF-8")
    }

    /** The caller owns this disposable file and publishes it only after validation. */
    fun downloadToTemp(address: String, tmp: File, limit: Int = PlaylistIO.LIMIT) {
        open(address).use { i -> tmp.outputStream().use { PlaylistIO.copy(i, it, limit) } }
        PlaylistIO.checkActive()
    }

    fun download(address: String, to: File, limit: Int = PlaylistIO.LIMIT) {
        val tmp = File.createTempFile("net", ".part", to.parentFile)
        try {
            downloadToTemp(address, tmp, limit)
            if (!tmp.renameTo(to)) throw IOException("не записать $to")
        } finally { tmp.delete() }
    }
}

/** On-device guide import from XMLTV to SQLite. */
class Epg(ctx: Context, suffix: String = "") : SQLiteOpenHelper(ctx, "epg$suffix.db", null, 1) {
    init { setWriteAheadLoggingEnabled(true) }

    override fun onCreate(db: SQLiteDatabase) {
        db.execSQL("create table ch(id text, name text)")
        db.execSQL("create table ev(ch text, start integer, end integer, title text, descr text)")
        db.execSQL("create index ev_i on ev(ch, start)")
    }
    override fun onUpgrade(db: SQLiteDatabase, o: Int, n: Int) {}

    /** Global guide offset in seconds (setting). */
    var extra = 0L
        set(v) { field = v; synchronized(nowCache) { nowCache.clear() } }
    private val nowCache = HashMap<String, Pair<List<Event>, Long>>()

    /** Match playlist channels to the guide by tvg-id, falling back to name. */
    fun bind(chs: List<Channel>) {
        val ids = HashSet<String>(); val raw = ArrayList<Pair<String, String>>()
        readableDatabase.rawQuery("select id, name from ch", null).use { c ->
            while (c.moveToNext()) { val id = c.getString(0); ids.add(id); raw.add(c.getString(1) to id) }
        }
        // Only unmatched IDs need name lookup
        val names by lazy { HashMap<String, String>().apply { for ((n, id) in raw) putIfAbsent(norm(n), id) } }
        for (ch in chs) ch.epgId = ch.tvgId?.takeIf { it in ids } ?: match(ch, ids, names)
        synchronized(nowCache) { nowCache.clear() }
    }

    private fun match(ch: Channel, ids: Set<String>, names: Map<String, String>) =
        ch.tvgId?.takeIf { it in ids } ?: ch.tvgName?.let { names[norm(it)] } ?: names[norm(ch.name)]

    /** Dedicated UI connection avoids waiting behind guide imports. */
    private val connection = lazy {
        val path = writableDatabase.path
        SQLiteDatabase.openDatabase(path, null, SQLiteDatabase.OPEN_READWRITE or SQLiteDatabase.ENABLE_WRITE_AHEAD_LOGGING)
    }
    private val ui by connection
    override fun close() {
        asker.shutdownNow()
        asker.awaitTermination(1, java.util.concurrent.TimeUnit.MINUTES)
        if (connection.isInitialized()) ui.close()
        super.close()
    }

    private val asker = java.util.concurrent.Executors.newSingleThreadExecutor()
    private val asked = HashSet<String>()
    /** Requested UI data arrived. */
    var onReady: () -> Unit = {}

    /** Current and next programs. Show cached list titles until remaining data arrives asynchronously. */
    fun nowNext(ch: Channel, now: Long): Pair<Event?, Event?> {
        val id = ch.epgId ?: return null to null
        val sh = ch.shift + extra
        val k = "$id/$sh"
        val hit = synchronized(nowCache) { nowCache[k] }
        if (hit == null || now >= hit.second) {
            val go = synchronized(asked) { asked.add(k) }
            if (go) asker.execute {
                try {
                    // Two exact index lookups instead of scanning all past programs
                    val t = (now - sh).toString()
                    val q = query(id, sh, "start <= ? order by start desc limit 1", t).filter { it.end > now } + query(id, sh, "start > ? order by start limit 6", t)
                    val until = (q.firstOrNull()?.let { if (it.start > now) it.start else it.end } ?: (now + 600))
                    synchronized(nowCache) { nowCache[k] = q to until }
                } finally { synchronized(asked) { asked.remove(k) } }
                onReady()
            }
        }
        val l = hit?.first?.filter { it.end > now }?.takeIf { it.isNotEmpty() }
            ?: live[id]?.filter { it.end + sh > now }?.map { Event(it.start + sh, it.end + sh, it.title, "") } ?: return null to null
        val first = l.firstOrNull() ?: return null to null
        return if (first.start <= now) first to l.getOrNull(1) else null to first
    }

    /** Next programs from the bar cache without blocking the UI on the database. */
    fun upcoming(ch: Channel, now: Long): List<Event> {
        val id = ch.epgId ?: return emptyList()
        return synchronized(nowCache) { nowCache["$id/${ch.shift + extra}"] }?.first?.filter { it.start > now }.orEmpty()
    }

    fun list(ch: Channel, from: Long): List<Event> {
        val id = ch.epgId ?: return emptyList()
        val sh = ch.shift + extra
        return query(id, sh, "end > ? order by start", (from - sh).toString())
    }

    /** Fetch current programs for all channels at once to avoid per-row queries. */
    @Volatile private var live: Map<String, List<Event>> = emptyMap()

    fun loadLive(now: Long) {
        val t = now - extra
        // Only build a missing index because writes would block until guide import completes
        val has = readableDatabase.rawQuery("select 1 from sqlite_master where type = 'index' and name = 'ev_s'", null).use { it.moveToFirst() }
        if (!has) writableDatabase.execSQL("create index if not exists ev_s on ev(start)")
        val m = HashMap<String, MutableList<Event>>()
        readableDatabase.rawQuery("select ch, start, end, title from ev where start > ? and start < ? and end > ? order by start", arrayOf("${t - 8 * 3600}", "${t + 2400}", "$t")).use { c ->
            while (c.moveToNext()) m.getOrPut(c.getString(0)) { ArrayList(2) }.add(Event(c.getLong(1), c.getLong(2), c.getString(3), ""))
        }
        live = m
    }

    fun liveNow(ch: Channel, now: Long): Event? {
        val id = ch.epgId ?: return null
        val sh = ch.shift + extra
        if (ch.shift != 0L) return nowNext(ch, now).first
        val t = now - sh
        return live[id]?.firstOrNull { it.start <= t && it.end > t }?.let { if (sh == 0L) it else Event(it.start + sh, it.end + sh, it.title, "") }
    }

    /** Program airing at the given time. */
    fun at(ch: Channel, t: Long): Event? {
        val id = ch.epgId ?: return null
        val sh = ch.shift + extra
        return query(id, sh, "start <= ? order by start desc limit 1", (t - sh).toString()).firstOrNull()?.takeIf { it.end > t }
    }

    /** Search titles in both cases because SQLite LIKE cannot fold Cyrillic case. */
    fun search(q: String, from: Long): List<Pair<String, Event>> {
        val a = "%${q.lowercase()}%"; val b = "%${q.lowercase().replaceFirstChar { it.uppercase() }}%"
        return ui.rawQuery("select ch, start, end, title, descr from ev where end > ? and (title like ? or title like ?) order by start limit 300", arrayOf(from.toString(), a, b)).use { c ->
            ArrayList<Pair<String, Event>>().apply { while (c.moveToNext()) add(c.getString(0) to Event(c.getLong(1) + extra, c.getLong(2) + extra, c.getString(3), c.getString(4))) }
        }
    }

    private fun query(id: String, shift: Long, where: String, arg: String): List<Event> =
        ui.rawQuery("select start, end, title, descr from ev where ch = ? and $where", arrayOf(id, arg)).use { c ->
            ArrayList<Event>().apply { while (c.moveToNext()) add(Event(c.getLong(0) + shift, c.getLong(1) + shift, c.getString(2), c.getString(3))) }
        }

    /** Import XMLTV (optionally .gz) for playlist channels only and return program count. */
    fun import(files: List<File>, chs: List<Channel>): Int {
        val now = System.currentTimeMillis() / 1000
        val to = now + 3 * 86400L
        val db = writableDatabase
        var count = 0
        db.beginTransactionNonExclusive()
        try {
            db.execSQL("drop index if exists ev_i"); db.execSQL("drop index if exists ev_s")   // Faster inserts without them
            db.execSQL("delete from ev"); db.execSQL("delete from ch")
            val taken = HashSet<String>()           // Channels already matched in earlier files
            // Both tables are append-only during import. Discard only the failing file's
            // rows. If no file succeeds the outer transaction restores the previous guide.
            fun lastRow(table: String) = db.rawQuery("select ifnull(max(rowid),0) from $table", null)
                .use { it.moveToFirst(); it.getLong(0) }
            for (f in files) {
                PlaylistIO.checkActive()
                val ev = lastRow("ev")
                val ch = lastRow("ch")
                try {
                    count += file(db, f, chs, now, to, taken)
                } catch (e: Exception) {
                    PlaylistIO.checkActive()
                    db.delete("ev", "rowid > ?", arrayOf(ev.toString()))
                    db.delete("ch", "rowid > ?", arrayOf(ch.toString()))
                    android.util.Log.w("E2TV", "XMLTV: ${e.javaClass.simpleName}")
                }
            }
            PlaylistIO.checkActive()
            db.execSQL("create index ev_i on ev(ch, start)"); db.execSQL("create index ev_s on ev(start)")
            PlaylistIO.checkActive()
            if (count > 0) db.setTransactionSuccessful()   // An empty import preserves the existing guide
        } finally { db.endTransaction() }
        // Otherwise the SQLite journal remains as large as the database
        db.rawQuery("pragma wal_checkpoint(truncate)", null).use { it.moveToFirst() }
        return count
    }

    private fun file(db: SQLiteDatabase, f: File, chs: List<Channel>, now: Long, to: Long, taken: MutableSet<String>): Int {
        val bi = BufferedInputStream(f.inputStream(), 65536)
        bi.mark(4); val gz = bi.read() == 0x1f && bi.read() == 0x8b; bi.reset()
        val ids = HashSet<String>(); val names = HashMap<String, String>()
        var want: Map<String, Long>? = null     // Guide channel → earliest required program time
        var n = 0
        val done = HashSet<String>()
        bi.use {
            val stream = if (gz) GZIPInputStream(bi, 65536) else bi
            GuideInput(stream).use { ins ->
                val p = Xml.newPullParser()
                p.setFeature(XmlPullParser.FEATURE_PROCESS_DOCDECL, false)
                p.setInput(ins, null)
                fun next(): Int {
                    ins.nextToken()
                    return p.nextToken()
                }
                fun field(limit: Int): String {
                    val value = StringBuilder()
                    while (true) when (next()) {
                        XmlPullParser.END_TAG -> return value.toString()
                        XmlPullParser.TEXT, XmlPullParser.CDSECT, XmlPullParser.ENTITY_REF -> {
                            val text = p.text.orEmpty()
                            if (value.length < limit) value.append(text, 0, minOf(text.length, limit - value.length))
                        }
                        XmlPullParser.START_TAG, XmlPullParser.END_DOCUMENT -> throw IOException("XMLTV")
                    }
                }
                var id = ""; var st = 0L; var en = 0L; var title = ""; var desc = ""; var inProg = false
                val ins2 = db.compileStatement("insert into ev(ch, start, end, title, descr) values(?,?,?,?,?)")
                try {
                    while (next() != XmlPullParser.END_DOCUMENT) {
                        if (p.eventType == XmlPullParser.START_TAG) when (p.name) {
                            "channel" -> { id = p.getAttributeValue(null, "id") ?: ""; ids.add(id) }
                            "display-name" -> {
                                val nm = field(4096)
                                names.putIfAbsent(norm(nm), id)
                                db.insert("ch", null, ContentValues().apply { put("id", id); put("name", nm) })
                            }
                            "programme" -> {
                                val w = want ?: HashMap<String, Long>().also { m ->
                                    // Keep history only for catch-up channels so large provider databases fit on the box
                                    for (c in chs) match(c, ids, names)?.takeIf { it !in taken }?.let { k ->
                                        val since = now - c.archiveSeconds.coerceAtMost(4 * 86400L) - 3600
                                        m[k] = minOf(m[k] ?: since, since)
                                    }
                                    want = m
                                }
                                id = p.getAttributeValue(null, "channel") ?: ""
                                st = time(p.getAttributeValue(null, "start")); en = time(p.getAttributeValue(null, "stop"))
                                inProg = en > (w[id] ?: Long.MAX_VALUE) && st < to && en > st
                                title = ""; desc = ""
                            }
                            "title" -> if (inProg && title.isEmpty()) title = field(4096)
                            "desc" -> if (inProg && desc.isEmpty()) desc = field(600)
                        } else if (p.eventType == XmlPullParser.END_TAG && p.name == "programme" && inProg) {
                            ins2.bindString(1, id); ins2.bindLong(2, st); ins2.bindLong(3, en)
                            ins2.bindString(4, title); ins2.bindString(5, desc); ins2.executeInsert()
                            done.add(id); n++; inProg = false
                        }
                    }
                } catch (e: GuideInput.Limit) {
                    throw e
                } catch (e: Exception) {
                    if (n == 0 || e.cause is GuideInput.Limit) throw (e.cause as? GuideInput.Limit ?: e)
                } finally { ins2.close() }
            }
        }
        taken.addAll(done)
        return n
    }

    companion object {
        private val JUNK = setOf("hd", "fhd", "uhd", "4k", "sd", "hevc", "h265", "orig")

        /** Normalize channel names by removing case distinctions, punctuation and quality tags. */
        fun norm(s: String): String {
            val l = s.lowercase(Locale.ROOT)
            val out = StringBuilder(l.length); val word = StringBuilder()
            fun flush() { if (word.isNotEmpty()) { if (word.toString() !in JUNK) out.append(word); word.setLength(0) } }
            for (ch in l) if (ch.isLetterOrDigit()) word.append(if (ch == 'ё') 'е' else ch) else { flush(); if (ch == '+') out.append('+') }
            flush()
            return if (out.isEmpty()) l.filter { it.isLetterOrDigit() } else out.toString()
        }

        /** "20261207180000 +0300" → seconds. */
        fun time(s: String?): Long {
            if (s == null || s.length < 12) return 0
            return try {
                fun n(a: Int, b: Int) = s.substring(a, b).toInt()
                val c = Calendar.getInstance(TimeZone.getTimeZone("UTC"))
                c.clear()
                c.set(n(0, 4), n(4, 6) - 1, n(6, 8), n(8, 10), n(10, 12), if (s.length >= 14 && s[12].isDigit()) n(12, 14) else 0)
                val z = s.indexOfFirst { it == '+' || it == '-' }
                val off = if (z < 0 || s.length < z + 5) 0 else (n(z + 1, z + 3) * 3600 + n(z + 3, z + 5) * 60) * (if (s[z] == '-') -1 else 1)
                c.timeInMillis / 1000 - off
            } catch (e: NumberFormatException) { 0 }
        }
    }
}
