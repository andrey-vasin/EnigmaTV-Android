package ru.e2tv

import android.content.SharedPreferences
import android.os.Handler
import android.os.Looper
import android.os.Process
import android.util.Log
import java.io.File
import java.util.concurrent.Executors
import kotlin.math.abs

/** A rejected guide can return zero while the previous guide is still visible. */
internal fun guideFailure(imported: Int, error: String?): String? =
    error ?: if (imported == 0) tr("Не удалось обновить программу передач") else null

/**
 * Background updates for channels, guide and now-playing data.
 * Use separate queues to prevent long jobs blocking short ones. Host handles results.
 */
class Updater(
    private val cacheDir: File, private val prefs: SharedPreferences, private val prov: Source,
    private val epg: Epg, private val lib: Library, private val host: Host,
) {
    /** All calls on main thread. */
    interface Host {
        fun say(s: String)
        fun onPlaylist(p: Playlist)
        fun redraw()
    }

    private val ui = Handler(Looper.getMainLooper())
    private val threads = java.util.concurrent.CopyOnWriteArrayList<Thread>()
    private fun worker() = Executors.newSingleThreadExecutor { job -> Thread(job).also { threads.add(it) } }
    private val io = worker()
    private val epgIo = worker()
    private val liveIo = worker()
    @Volatile private var closed = false
    private val now get() = System.currentTimeMillis() / 1000

    /** Initial list read from device. step updates splash, done signals readiness. */
    fun first(step: (Float, String) -> Unit, done: (Playlist?) -> Unit) = io.execute {
        val pl = try { prov.load() } catch (e: Exception) { Log.w(TAG, "плейлист", e); null }
        lap("список прочитан")
        pl?.let { ui.post { if (!closed) step(.65f, "${tr("Каналы")}: ${it.channels.size}. ${tr("Программа передач")}…") } }
        pl?.let { epg.bind(it.channels) }
        lap("программа привязана")
        if (pl != null) epg.loadLive(now)
        ui.post { if (!closed) done(pl) }
    }

    /** Once per second. Use elapsed intervals as the TV may have slept through scheduled hours. */
    fun tick() {
        if (closed) return
        if (abs(now - refreshAt) >= 3600) { refreshAt = now; ui.postDelayed({ refresh(false) }, 30000) }
        if (abs(now - liveAt) >= 300) loadLive()
    }

    fun close(after: () -> Unit = {}) {
        if (closed) return
        closed = true
        ui.removeCallbacksAndMessages(null)
        epg.onReady = {}
        val workers = listOf(io, liveIo, epgIo)
        workers.forEach { it.shutdownNow() }
        threads.forEach(Http::cancel)
        // Never block Activity recreation on a pending network request or SQLite import.
        Thread {
            workers.forEach { it.awaitTermination(Long.MAX_VALUE, java.util.concurrent.TimeUnit.SECONDS) }
            try { epg.close() } finally { after() }
        }.start()
    }

    // --- now playing ---------------------------------------------------

    private var liveAt = 0L
    private var liveBusy = false

    /** Current programs across all channels for the list. */
    private fun loadLive() {
        if (liveBusy || lib.all.isEmpty()) return
        liveBusy = true; liveAt = now
        liveIo.execute {
            val t = clock()
            try { epg.loadLive(now) } catch (e: Exception) { Log.w(TAG, "что идёт сейчас", e) }
            Log.i(TAG, "что идёт сейчас: ${clock() - t} мс")
            ui.post { if (!closed) { liveBusy = false; host.redraw() } }
        }
    }

    // --- channels ------------------------------------------------------------

    /** Validate the editor on the UI thread, but keep both file I/O and commit on the worker. */
    fun select(draft: Source, current: (finished: Boolean) -> Boolean, done: (String?) -> Unit) {
        io.execute {
            val failure = runCatching {
                checkNotNull(draft.prepare(false, true)).use { prepared ->
                    val approve = java.util.concurrent.FutureTask { !closed && current(false) }
                    ui.post(approve)
                    if (!approve.get() || closed) return@execute
                    prepared.install()
                }
            }.exceptionOrNull()
            ui.post { if (!closed && current(true)) done(failure?.let(Source::error)) }
        }
    }

    private var refreshing = false
    private var again = false
    private var refreshAt = 0L

    /** Update channels, then guide. force indicates user request with visible status. */
    fun refresh(force: Boolean) {
        if (closed) return
        if (refreshing) { again = again || force; return }
        refreshing = true; refreshAt = now
        if (force) host.say("Обновляю каналы и программу…")
        io.execute {
            var err: String? = null
            var pl: Playlist? = null
            try {
                val installed = prov.update(force)
                if (installed || lib.all.isEmpty()) pl = prov.load()
                if (installed && pl?.channels.isNullOrEmpty()) err = "Не удалось загрузить плейлист"
            } catch (e: Exception) { err = Source.error(e) }
            if (closed) return@execute
            pl?.let { epg.bind(it.channels); epg.loadLive(now) }
            ui.post {
                if (closed) return@post
                refreshing = false
                pl?.let { host.onPlaylist(it) }
                err?.let { Log.w(TAG, it); if (force || lib.all.isEmpty()) host.say(if (Net.down) "Нет интернета" else it) }
                // Start large guide downloads once playback is underway
                if (again) { again = false; refresh(true) } else if (force) loadEpg(true) else ui.postDelayed({ loadEpg(false) }, 20000)
            }
        }
    }

    // --- guide ---------------------------------------------------

    private var epgBusy = false
    private var epgAgain = false

    /** Large guides take minutes. Use a separate thread to keep channel updates responsive. */
    private fun loadEpg(force: Boolean) {
        if (closed) return
        val chs = lib.all
        val own = prefs.getString("epg", "").orEmpty()
        val urls = if (own.isNotEmpty()) own.split(',', ' ').map { it.trim() }.filter { it.startsWith("http") } else lib.epgUrls
        // Refresh pre-icon caches once, keeping the previous schedule until the import succeeds.
        val mark = "xmltv2:" + urls.joinToString() + "#" + chs.size
        val old = System.currentTimeMillis() - prefs.getLong("epgTime", 0) > 12 * 3600_000L
        if (chs.isEmpty() || urls.isEmpty() || !(force || old || prefs.getString("epgFor", "") != mark)) return
        if (epgBusy) { epgAgain = true; return }
        epgBusy = true
        epgIo.execute {
            var err: String? = null
            var n = 0
            val t = System.currentTimeMillis()
            Process.setThreadPriority(Process.THREAD_PRIORITY_BACKGROUND + 5)
            try {
                val files = urls.mapIndexedNotNull { i, u ->
                    if (closed) return@execute
                    val f = File(cacheDir, "epg$i")
                    val ok = u.split('|').any { a -> !closed && try { Http.download(a, f, 128 * 1024 * 1024); true } catch (_: Exception) { false } }
                    if (ok) f else { err = tr("Не удалось обновить программу передач"); null }
                }
                if (!closed && files.isNotEmpty()) { n = epg.import(files, chs); epg.bind(chs); epg.loadLive(now) }
                files.forEach { it.delete() }
            } catch (_: OutOfMemoryError) {
                err = tr("Не удалось обновить программу передач")
            } catch (e: Exception) {
                err = tr("Не удалось обновить программу передач")
                Log.w(TAG, "XMLTV: ${e.javaClass.simpleName}")
            }
            err = guideFailure(n, err)
            if (!closed && n > 0) prefs.edit().putLong("epgTime", System.currentTimeMillis()).putString("epgFor", mark).apply()
            Log.i(TAG, "передач: $n, каналов с программой: ${chs.count { it.epgId != null }} из ${chs.size}, ${(System.currentTimeMillis() - t) / 1000} с")
            ui.post {
                if (closed) return@post
                epgBusy = false
                err?.let { Log.w(TAG, it); if (force) host.say(it) }
                    ?: if (force) host.say("${tr("Готово")} · ${tr("Каналы")}: ${lib.all.size} · ${tr("С программой")}: ${chs.count { it.epgId != null }}") else Unit
                host.redraw()
                // Bind to new channel list if it changed during import
                if (epgAgain || chs !== lib.all) { epgAgain = false; io.execute { epg.bind(lib.all); epg.loadLive(now); ui.post { loadEpg(false) } } }
            }
        }
    }
}
