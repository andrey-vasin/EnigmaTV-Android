package ru.e2tv

import android.content.SharedPreferences
import android.util.Log
import org.json.JSONException
import org.json.JSONObject
import kotlin.math.max

/**
 * Manage live and recorded playback, channel switching, catch-up, seeking, pause and
 * return to live. Delegate info bar rendering to [Nav].
 */
class Watch(
    private val player: Player, private val lib: Library, private val epg: Epg, private val opt: Options,
    private val prefs: SharedPreferences, private val prov: Source, private val nav: Nav, private val parental: ParentalWindows,
) {
    var cur: Channel? = null
        private set
    private var prev: Channel? = null

    /** Recorded program being watched or null for live. */
    var arcEvent: Event? = null
        private set
    private var arcOffset = 0L      // Program offset at stream start in seconds
    private var arcPlayed = 0L      // Seconds played since then

    /** App in foreground. */
    var started = false
        private set

    /** Channel tuning started. Host may hide previous picture. */
    var switchSource: (String, String) -> Unit = { _, _ -> }
    private var resolving = false
    private var pending: java.util.concurrent.Future<*>? = null
    @Volatile private var generation = 0
    private fun cancelLink() {
        generation++
        resolving = false
        if (pending?.cancel(true) == true) Http.cancel(linkThread)
        pending = null
    }
    @Volatile private var linkThread: Thread? = null
    private val links = java.util.concurrent.Executors.newSingleThreadExecutor { job ->
        Thread(job).also { linkThread = it }
    }
    fun close() { cancelLink(); links.shutdownNow() }
    var onStart: () -> Unit = {}
    private var zapAt = 0L
    private var lastEvent = 0L

    // --- application lifecycle ---------------------------------------------------

    /** Tune last channel immediately without waiting for list. */
    fun restore(): Channel? = (if (opt["adult"] != 0) null else lastChannel())?.takeUnless(lib::locked)?.also { cur = it }

    /** Stop protected playback as soon as the foreground grant expires. */
    fun checkAccess() {
        val channel = cur ?: return
        if (!started || !lib.locked(channel)) return
        val event = arcEvent
        val offset = if (event != null && player.playing) arcPos() else arcOffset
        cancelLink()
        player.stop()
        cur = null
        arcEvent = null
        nav.hideBar()
        parental.channel(channel) {
            if (event != null) playArchive(channel, event, offset) else play(channel, true)
        }
    }

    fun wake() {
        started = true
        if (cur?.let(lib::locked) == true) return checkAccess()
        cur?.let { if (arcEvent == null) play(it, false) else playArchive(it, arcEvent!!, arcOffset) }
    }

    fun sleep() { cancelLink(); started = false; if (arcEvent != null) arcOffset = arcPos(); player.stop() }

    /** Once per second. */
    fun tick() {
        if (arcEvent != null && player.playing) { arcPlayed++; arcNext() }
        // New program on current channel
        if (arcEvent == null) src().ev?.start?.let { s -> if (lastEvent != 0L && s != lastEvent && opt.on("infoNext")) showInfo(); lastEvent = s }
    }

    /** Keep channel after list update. Return true to tune on first load or URL change. */
    fun rebind(): Boolean {
        val was = cur
        val key = was?.savedKey ?: prefs.getString("last", null)
        prev = prev?.let { lib.find(it.savedKey) }
        val ch = lib.find(key)?.takeUnless(lib::locked)
            ?: lib.view().firstOrNull { it.origin == prov.id && !lib.locked(it) } ?: lib.all.firstOrNull { !lib.locked(it) }
        val changed = was != null && (ch == null || was.savedKey != ch.savedKey)
        if (changed) { cancelLink(); player.stop(); arcEvent = null }
        cur = ch
        return ch != null && (was == null || changed || was.url != ch.url) && arcEvent == null
    }

    /** Video appeared. */
    fun pictured() {
        if (zapAt != 0L) { Log.i(TAG, "картинка через ${clock() - zapAt} мс после включения канала"); lap("картинка"); zapAt = 0 }
    }

    /** Stream ended. Return true if next content is known. */
    fun ended(): Boolean {
        val ev = arcEvent ?: return false; val ch = cur ?: return false
        if (ev.end < now - 60) playArchive(ch, eventAt(ch, ev.end + 1), 0) else play(ch, true)
        return true
    }

    // --- live ----------------------------------------------------------------

    private fun start(u: String, ch: Channel, fresh: Boolean = false) {
        if (!started) return
        onStart()
        zapAt = clock()
        val switching = resolving
        cancelLink()
        val ticket = generation
        if (prov.id == "stalker" && u.startsWith("portal:")) {
            player.stop()
            resolving = true
            var renewal = false
            fun resolve() {
                if (ticket != generation || !started || lib.locked(ch)) return
                resolving = true
                pending = links.submit {
                    if (ticket != generation) return@submit
                    val url = runCatching { prov.portal.resolve(u.removePrefix("portal:")) }.getOrNull()
                    nav.ui.post {
                        if (ticket == generation && started && !lib.locked(ch)) {
                            resolving = false
                            if (url == null) {
                                nav.say("Не удалось открыть канал")
                                nav.ui.postDelayed({ resolve() }, 3000)
                            } else {
                                player.play(url, ch.headers, fresh, ::resolve, renewal)
                                renewal = true
                            }
                        }
                    }
                }
            }
            // Coalesce a burst while the previous channel is still negotiating with the portal.
            if (switching) nav.ui.postDelayed({ resolve() }, 100) else resolve()
        } else player.play(u, ch.headers, fresh)
    }

    /** Tune live. info requests the info bar if enabled. */
    fun play(ch: Channel, info: Boolean) {
        if (ch.origin.isNotEmpty() && ch.origin != prov.id) return parental.provider { switchSource(ch.origin, ch.key) }
        if (lib.locked(ch)) return parental.channel(ch) { play(ch, info) }
        if (ch != cur) { prev = cur; cur = ch }
        arcEvent = null; arcOffset = 0; lastEvent = 0
        rememberChannel(ch)
        start(ch.url, ch)
        if (info && opt.on("infoZap")) showInfo()
    }

    /** Cycle through open category, next (d = 1) or previous (d = −1). */
    fun zap(d: Int) {
        val v = lib.zapList(); if (v.isEmpty()) return
        val i = v.indexOf(cur)
        play(v[if (i < 0) 0 else ((i + d) % v.size + v.size) % v.size], true)
    }

    /** Return to previous channel. */
    fun back() { prev?.let { play(it, true) } ?: nav.say("Прошлого канала ещё нет") }

    /** Switch from recording to live. */
    fun toLive() { cur?.let { play(it, true) } }

    /** Restart current playback on stall or picture corruption. */
    fun restart() { cur?.let { if (arcEvent == null) play(it, true) else playArchive(it, arcEvent!!, arcPos()) } }

    /** FOSS: эфир с архивом после паузы продолжается через timeshift, запись — с возвратом на 10 секунд. */
    fun pause() {
        if (player.paused) {
            val c = cur; val e = arcEvent
            if (c != null && e != null && opt.on("resume10")) playArchive(c, e, max(0, arcPos() - 10))
            else player.paused = false
        } else {
            if (arcEvent == null && cur?.hasArchive == true) {
                val c = cur!!
                val e = eventAt(c, now)
                arcEvent = e; arcOffset = max(0, now - e.start); arcPlayed = 0
            }
            player.paused = true
        }
        showInfo()
    }

    // --- catch-up ---------------------------------------------------------------

    /** Play recorded program from offset in seconds. */
    fun playArchive(ch: Channel, ev: Event, offset: Long) {
        if (lib.locked(ch)) return parental.channel(ch) { playArchive(ch, ev, offset) }
        val u = ch.archiveUrl(ev.start + offset, ev.end, now) ?: return nav.say("У этого канала нет архива")
        if (ch != cur) { prev = cur; cur = ch }
        arcEvent = ev; arcOffset = offset; arcPlayed = 0
        start(u, ch, true)
        if (opt.on("infoSeek")) showInfo()
    }

    fun playFromStart(c: Channel) {
        val ev = arcEvent ?: epg.nowNext(c, now).first ?: return nav.say("Для канала нет программы передач")
        playArchive(c, ev, 0)
    }

    /** FOSS PREV: после 30 секунд — начало текущей, раньше — предыдущая передача. */
    fun previousProgram() {
        val c = cur ?: return
        val e = arcEvent ?: return playFromStart(c)
        val target = if (arcPos() > 30) e else epg.at(c, e.start - 1)?.takeIf { it.start < e.start }
        if (target != null) playArchive(c, target, 0)
    }

    /** FOSS NEXT: следующая начавшаяся передача, иначе прямой эфир. */
    fun nextProgram() {
        val c = cur ?: return
        val e = arcEvent ?: return
        val next = epg.at(c, e.end + 1)?.takeIf { it.start >= e.end }
        if (next != null && next.start < now) playArchive(c, next, 0) else play(c, true)
    }

    /** Где мы в передаче, секунд от её начала. */
    fun arcPos() = arcOffset + if (player.seekable) max(0, player.positionSec) else arcPlayed

    /** Provider recordings often continue past program end. Advance to next scheduled program. */
    private fun arcNext() {
        val ev = arcEvent ?: return; val ch = cur ?: return
        if (player.seekable || arcPos() <= ev.end - ev.start) return
        val t = ev.start + arcPos()
        if (t > now - 20) return
        arcEvent = eventAt(ch, t).also { arcOffset = t - it.start; arcPlayed = 0 }
        showInfo()
    }

    /** Program at this time or an hour block without guide data. */
    private fun eventAt(ch: Channel, t: Long): Event = epg.at(ch, t) ?: (t / 3600 * 3600).let { Event(it, it + 3600, ch.name, "") }

    /** Show channel from past timestamp t or live. */
    fun playAt(ch: Channel, t: Long) {
        if (t >= now) { if (arcEvent != null) play(ch, true) else nav.hideBar(); return }
        if (!ch.hasArchive) return nav.say("У этого канала нет архива")
        val ev = eventAt(ch, t)
        val a = arcEvent
        if (a != null && ch == cur && a.start == ev.start && player.seekable) {
            player.seekTo(max(0, t - a.start - arcOffset)); if (opt.on("infoSeek")) showInfo()
        } else playArchive(ch, ev, t - ev.start)
    }

    // --- info bar --------------------------------------------------------

    private var afterOf: Event? = null
    private var after: Event? = null

    /** Channel and program currently on screen. */
    fun src(): Src {
        val ch = cur ?: return Src(null, null)
        arcEvent?.let { ev ->
            if (ev !== afterOf) { afterOf = ev; after = epg.at(ch, ev.end + 1) }
            return Src(ch, ev, after)
        }
        val (a, b) = epg.nowNext(ch, now)
        return Src(ch, a, b, epg.upcoming(ch, now))
    }

    private inner class Bar(name: String) : InfoBar(name) {
        override val title get() = cur?.name.orEmpty()
        override val hint get() = if (arcEvent != null) "Назад / STOP / 8 — вернуться в эфир" else ""
        override fun text(n: String) = when (n) {
            "channel" -> cur?.name
            "epg_description" -> src().ev?.desc
            "speed" -> if (player.paused) tr("Пауза") else null
            else -> null
        }
    }

    /** Один и тот же бар для эфира и записи: бары записи в скинах рассчитаны на файлы и для канала полупустые. */
    fun showInfo(stay: Boolean = player.paused) = nav.showBar(Bar("InfoBar"), stay)

    /** Toggle info bar. */
    fun info() {
        val bar = nav.bar
        when {
            bar != null -> nav.hideBar()
            else -> showInfo()
        }
    }

    // --- last channel ---------------------------------------------------

    /** Persist full channel data for immediate playback on next launch. */
    private fun rememberChannel(c: Channel) {
        val j = JSONObject().put("num", lib.number(c)).put("name", c.name).put("url", c.url).put("group", c.group).put("logo", c.logo ?: "")
            .put("shift", c.shift).put("catchup", c.catchup ?: "").put("src", c.catchupSource ?: "").put("days", c.catchupDays).put("seconds", c.archiveSeconds).put("epg", c.epgId ?: "")
            .put("variant", c.variant).put("restricted", c.restricted).put("zone", c.serverZone)
            .put("headers", JSONObject(c.headers)).put("from", prov.kind)
        prefs.edit().putString("last", c.savedKey).putString("lastChannel", j.toString()).apply()
    }

    private fun lastChannel(): Channel? = try {
        val j = JSONObject(prefs.getString("lastChannel", "")!!)
        val h = j.getJSONObject("headers")
        fun s(k: String) = j.getString(k).ifEmpty { null }
        if (!prov.ready || j.getString("from") != prov.kind) null
        else Channel(j.getInt("num"), j.getString("name"), j.getString("url"), j.getString("group"), s("logo"), null, null, j.getLong("shift"),
            s("catchup"), s("src"), j.getInt("days"), h.keys().asSequence().associateWith { h.getString(it) }, j.optLong("seconds", j.getInt("days") * 86400L)).apply {
                epgId = s("epg"); variant = j.optString("variant"); restricted = j.optBoolean("restricted")
                serverZone = j.optString("zone").ifBlank { null }
                origin = prov.id
            }
    } catch (e: JSONException) { null }
}
