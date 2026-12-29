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

    // Preview never changes the confirmed channel, history, or archive cursor.
    var previewChannel: Channel? = null
        private set
    private var beforePreview = 0L
    private var pausedBeforePreview = false
    fun preview(ch: Channel) {
        if (lib.locked(ch) || ch === previewChannel || !started) return
        if (ch === cur) return cancelPreview()
        if (previewChannel == null) {
            beforePreview = arcPos()
            pausedBeforePreview = player.paused
        }
        previewChannel = ch
        start(ch.url, ch)
    }
    fun acceptPreview() {
        val ch = previewChannel ?: return
        previewChannel = null
        prev = cur; cur = ch; arcEvent = null; arcOffset = 0; lastEvent = 0
        confirmed(ch)
    }
    fun cancelPreview() {
        if (previewChannel == null) return
        previewChannel = null
        val ch = cur ?: return player.stop()
        val ev = arcEvent
        if (lib.locked(ch)) { player.stop(); return }
        if (ev == null) start(ch.url, ch) else playArchive(ch, ev, beforePreview)
        if (pausedBeforePreview) player.paused = true
    }
    private var cold = true
    private var lastSave = 0L
    private fun confirmed(ch: Channel) {
        cold = false
        rememberChannel(ch)
        lib.tv.remember(lib.channelId(ch), (opt.num("history") ?: 10) + 1)
        if (arcEvent == null) lib.tv.save("resume", emptyList()) else savePosition()
    }
    private fun savePosition() {
        val ch = cur ?: return
        val ev = arcEvent ?: return
        if (opt.on("resumeArchive")) {
            lib.tv.bookmark(lib.channelId(ch), ev.start + arcPos(), now)
            lastSave = now
        } else lib.tv.save("resume", emptyList())
    }
    private fun resumeArchive(ch: Channel): Boolean {
        if (!cold || !opt.on("resumeArchive") || lib.locked(ch) || !ch.hasArchive) return false
        val target = lib.tv.resume(lib.channelId(ch), now) ?: return false
        if (target < now - ch.archiveSeconds) return false
        val ev = eventAt(ch, target)
        playArchive(ch, ev, target - ev.start)
        return arcEvent != null
    }
    fun history() = lib.tv.get("recent").mapNotNull(lib::local).filter { it !== cur && !lib.locked(it) }.take(opt.num("history") ?: 10)
    fun saveTrack(text: Boolean, label: String) {
        val c = cur ?: return
        lib.tv.save("track/$text/${lib.channelId(c)}", listOf(label))
    }
    fun videoMode(key: String, default: Int): Int {
        val c = previewChannel ?: cur ?: return default
        return lib.tv.get("$key/${lib.channelId(c)}").firstOrNull()?.toIntOrNull() ?: default
    }
    private fun prepare(ch: Channel, live: Boolean) {
        val id = lib.channelId(ch)
        player.backups = if (live) lib.tv.streams(id) else emptyList()
        player.selectTracks(lib.tv.get("track/false/$id").firstOrNull(), lib.tv.get("track/true/$id").firstOrNull())
    }
    // End shared playback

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

    fun sleep() {
        savePosition()
        if (arcEvent != null) arcOffset = arcPos()
        previewChannel = null
        cancelLink(); started = false
        arcPlayed = 0
        player.stop()
    }

    /** Once per second. */
    fun tick() {
        if (previewChannel != null) return
        if (arcEvent != null && opt.on("resumeArchive") && now - lastSave >= 10) savePosition()
        if (arcEvent != null && player.playing) { arcPlayed++; arcNext() }
        // New program on current channel
        if (arcEvent == null) src().ev?.start?.let { s -> if (lastEvent != 0L && s != lastEvent && opt.on("infoNext")) showInfo(); lastEvent = s }
    }

    /** Keep channel after list update. Return true to tune on first load or URL change. */
    fun rebind(): Boolean {
        if (previewChannel != null) cancelPreview()
        val was = cur
        val key = was?.savedKey ?: prefs.getString("last", null)
        prev = prev?.let { lib.find(it.savedKey) }
        val binding = lib.playbackBinding(key, was, arcEvent != null)
        if (binding.stop) { cancelLink(); player.stop(); arcEvent = null }
        cur = binding.channel
        return binding.startLive
    }

    /** Video appeared. */
    fun pictured() {
        if (zapAt != 0L) { Log.i(TAG, "картинка через ${clock() - zapAt} мс после включения канала"); lap("картинка"); zapAt = 0 }
    }

    /** Stream ended. Return true if next content is known. */
    fun ended(): Boolean {
        if (previewChannel != null) return false
        val ev = arcEvent ?: return false; val ch = cur ?: return false
        if (ev.end < now - 60) playArchive(ch, eventAt(ch, ev.end + 1), 0) else play(ch, true)
        return true
    }

    // --- live ----------------------------------------------------------------

    private fun start(u: String, ch: Channel, fresh: Boolean = false) {
        if (!started) return
        prepare(ch, !fresh)
        onStart()
        zapAt = clock()
        val switching = resolving
        cancelLink()
        val ticket = generation
        if (prov.id == "stalker" && u.startsWith("portal:")) {
            player.stop(keepDisplay = true)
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
                                player.play(url, ch.headers, fresh, ::resolve, renewal, ch.key)
                                renewal = true
                            }
                        }
                    }
                }
            }
            // Coalesce a burst while the previous channel is still negotiating with the portal.
            if (switching) nav.ui.postDelayed({ resolve() }, 100) else resolve()
        } else player.play(u, ch.headers, fresh, channel = ch.key)
    }

    /** Tune live. info requests the info bar if enabled. */
    fun play(ch: Channel, info: Boolean) {
        if (ch.origin.isNotEmpty() && ch.origin != prov.id) return parental.provider { switchSource(ch.origin, ch.key) }
        if (lib.locked(ch)) return parental.channel(ch) { play(ch, info) }
        previewChannel = null
        if (resumeArchive(ch)) return
        if (ch != cur) { prev = cur; cur = ch }
        arcEvent = null; arcOffset = 0; lastEvent = 0
        confirmed(ch)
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
    fun back() {
        val recent = history()
        if (recent.size > 1) {
            nav.open(nav.ActScr("ChoiceBox", "История", recent.map { c -> c.name to { play(c, true) } }))
        } else (prev ?: recent.firstOrNull())?.let { play(it, true) } ?: nav.say("Прошлого канала ещё нет")
    }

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
        previewChannel = null
        arcEvent = ev; arcOffset = offset; arcPlayed = 0
        start(u, ch, true)
        confirmed(ch)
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
    fun arcPos() = if (previewChannel != null) beforePreview else arcOffset + if (player.seekable) max(0, player.positionSec) else arcPlayed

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
        if (a != null && ch == cur && a.start == ev.start && t >= a.start + arcOffset && player.seekable) {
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
        override val hint get() = if (arcEvent != null) opt.archiveHint(nav.osd.skin.name) else ""
        override fun text(n: String) = when (n) {
            "channel" -> cur?.name
            "epg_description" -> src().ev?.desc
            "speed" -> if (player.paused) tr("Пауза") else null
            "key_red", "key_green", "key_yellow", "key_blue" -> if (nav.osd.skin.name == "Default-FHD")
                opt.action(n.removePrefix("key_")).takeUnless { it == Action.NONE }?.title else null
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
            .put("variant", c.variant).put("streamId", c.streamId).put("guideId", c.tvgId).put("restricted", c.restricted).put("zone", c.serverZone)
            .put("headers", JSONObject(c.headers)).put("from", prov.kind)
        prefs.edit().putString("last", c.savedKey).putString("lastChannel", j.toString()).apply()
    }

    private fun lastChannel(): Channel? = try {
        val j = JSONObject(prefs.getString("lastChannel", "")!!)
        val h = j.getJSONObject("headers")
        fun s(k: String) = j.getString(k).ifEmpty { null }
        if (!prov.ready || j.getString("from") != prov.kind) null
        else Channel(j.getInt("num"), j.getString("name"), j.getString("url"), j.getString("group"), s("logo"), j.optString("guideId").ifBlank { null }, null, j.getLong("shift"),
            s("catchup"), s("src"), j.getInt("days"), h.keys().asSequence().associateWith { h.getString(it) }, j.optLong("seconds", j.getInt("days") * 86400L)).apply {
                epgId = s("epg"); variant = j.optString("variant"); restricted = j.optBoolean("restricted")
                serverZone = j.optString("zone").ifBlank { null }
                streamId = j.optString("streamId").ifBlank { null }
                origin = prov.id
            }
    } catch (e: JSONException) { null }
}
