package ru.e2tv

import android.app.Activity
import android.content.Intent
import android.graphics.Bitmap
import android.graphics.Color
import android.graphics.Rect
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.util.Log
import android.view.KeyEvent
import android.view.SurfaceView
import android.view.View
import android.view.WindowManager
import android.widget.FrameLayout
import androidx.media3.common.C
import org.json.JSONObject
import java.io.File
import java.util.concurrent.Executors
import kotlin.math.max

/**
 * Wire components (see [Core]), host the UI and video, handle remote and voice input and
 * supply playback info to the skin. See [Watch] for presentation, *Windows for windows, [Library] and [Epg] for data.
 */
class MainActivity : Activity(), Session, Player.Listener, Voice.Host, Updater.Host, Core.Host {
    private val ui = Handler(Looper.getMainLooper())
    private val prefs by lazy { ProfilePrefs(getSharedPreferences("e2tv", MODE_PRIVATE).also(Parental::initialize)) }
    private val opt by lazy { Options(prefs) }
    private lateinit var store: SkinStore
    private lateinit var root: FrameLayout
    private lateinit var video: SurfaceView
    private lateinit var black: View
    private lateinit var osd: Osd
    private lateinit var tvClock: ClockOverlay
    private lateinit var player: Player
    private lateinit var epg: Epg
    private lateinit var picons: Picons
    private lateinit var lib: Library
    private lateinit var updater: Updater
    private lateinit var reminders: Reminders
    private lateinit var nav: Nav
    private lateinit var core: Core
    private val watch get() = core.watch
    private var splash: Splash? = null
    private var voice: Voice? = null
    /** Last key press time for sleep timer. */
    private var lastKey = 0L

    // --- startup ----------------------------------------------------------

    override fun onCreate(b: Bundle?) {
        super.onCreate(b)
        picker = b?.getBundle("picker")
        window.addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
        lastKey = now
        UiLanguage.init(assets, prefs.getString("language", "").orEmpty())
        store = SkinStore(this)
        Source.cleanTemps(filesDir)
        val prov = Source(this, prefs)
        val target = lastNonConfigurationInstance as? Pair<*, *>
        if (target?.first == prov.id) requestedKey = target.second as? String
        epg = Epg(this, prefs.suffix)
        epg.onReady = { osd.postInvalidate() }
        Library.importFile(prefs, File(getExternalFilesDir(null), "e2tv.json"))
        lib = Library(prefs, opt)
        reminders = Reminders(prefs)
        updater = Updater(File(cacheDir, "guide${prefs.suffix}").also { it.mkdirs() }, prefs, prov, epg, lib, this)
        Http.userAgent = userAgent(prefs)
        root = FrameLayout(this).apply { setBackgroundColor(Color.BLACK) }
        video = SurfaceView(this)
        black = View(this).apply { setBackgroundColor(Color.BLACK); visibility = View.GONE }
        osd = Osd(this, this)
        nav = Nav(this, osd, opt) { !lib.access.expired }
        tvClock = ClockOverlay(this, prefs, osd, store) {
            val screen = nav.keyTarget
            splash == null && lib.all.isNotEmpty() && (screen == null || screen is Controls.SeekScr)
        }
        osd.onScreenChanged = tvClock::sync
        picons = Picons(this) { osd.invalidate() }
        splash = Splash(this)
        for (v in listOf(video, black, osd, tvClock, splash)) root.addView(v, FrameLayout.LayoutParams(-1, -1))
        ui.postDelayed(::endSplash, 10000)        // Release if channel is silent
        setContentView(root)
        root.addOnLayoutChangeListener { _, l, t, r, bt, ol, ot, or, ob -> if (r - l != or - ol || bt - t != ob - ot) root.post { placeVideo() } }
        lap("начало")
        loadSkin(prefs.getString("skin", DEF_SKIN)!!)
        lap("скин готов")
        // Display window before moving video into it because video relocation delays the frame
        osd.onPig = { pig = it; ui.removeCallbacks(moveVideo); if (it == null) placeVideo() else ui.postDelayed(moveVideo, 80) }
        player = Player(this, opt.num("buffer") ?: 15, opt["decoder"] == 1, this, prefs)
        player.attach(video)
        core = Core(prefs, opt, prov, epg, lib, reminders, updater, player, store, nav, this)
        watch.switchSource = switch@{ id, key ->
            if (!prov.forId(id).ready) {
                nav.say("Проверьте данные провайдера")
                core.sources.configure(id)
                return@switch
            }
            val next = ProfilePrefs(prefs.base, id)
            next.edit().putString("last", key).remove("lastChannel").putString("group", Library.FAV).apply()
            Profiles.activate(prefs, id)
            requested = id to key
            recreate()
        }
        watch.onStart = { placeVideo(); if (opt.on("black")) black.visibility = View.VISIBLE }
        applyOptions()
        // Play last channel immediately without waiting for the list
        splash?.step(.3f, tr("Читаю список каналов…"))
        watch.restore()?.let { splash?.step(.4f, "${tr("Канал")} · ${it.name}…"); ui.post { if (opt.on("infoZap")) watch.showInfo() } }
        val skin = osd.skin
        Thread { android.os.Process.setThreadPriority(android.os.Process.THREAD_PRIORITY_BACKGROUND); skin.preload() }.start()
        getExternalFilesDir(null)            // Create playlist directory
        updater.first({ p, t -> splash?.step(p, t) }) { pl ->
            splash?.step(.85f, tr("Жду картинку…"))
            if (pl == null || pl.channels.isEmpty()) endSplash()
            if (pl != null && pl.channels.isNotEmpty()) setPlaylist(pl)
            else if (!prov.ready && nav.top == null && picker == null) { core.sources.choose(); nav.say("Выберите провайдера и введите ключ или адрес") }
            updater.refresh(false)
        }
        voice = Voice(this, prefs, this)
        tick.run()
        // Debug builds only (src/debug/Audit.kt)
        intent.getStringExtra("audit")?.let { spec ->
            try { Class.forName("ru.e2tv.Audit").getMethod("start", Core::class.java, Osd::class.java, File::class.java, String::class.java).invoke(null, core, osd, File(getExternalFilesDir(null), "audit"), spec) } catch (e: ClassNotFoundException) {}
        }
    }

    // A favorite can request a channel after a source switch, never a PIN grant.
    private var requested: Pair<String,String>? = null
    private var requestedKey: String? = null
    override fun onRetainNonConfigurationInstance(): Any? = requested
    override fun restart() = recreate()
    private var deleting = false
    private val waitingForDelete = java.util.concurrent.atomic.AtomicBoolean()
    private var cancelWait: Runnable? = null
    override fun deletePlaylist(slot: String) {
        if (deleting || slot !in Profiles.slots) return
        val target = core.prov.forId(slot)
        deleting = true
        ui.removeCallbacks(tick)
        watch.sleep()
        nav.say("Удаление плейлиста…")
        waitingForDelete.set(true)
        val timeout = Runnable {
            if (waitingForDelete.compareAndSet(true, false) && !isDestroyed && !isFinishing) {
                android.widget.Toast.makeText(this, tr("Не удалось удалить плейлист"), android.widget.Toast.LENGTH_LONG).show()
                recreate()
            }
        }
        cancelWait = timeout
        ui.postDelayed(timeout, 10_000)
        updater.close {
            // A provider can finish after Back or timeout. Never delete on a late callback.
            if (!waitingForDelete.get()) return@close
            val deletion = runCatching { target.deleteSlot(waitingForDelete) }
            if (deletion.getOrNull() == false) return@close
            val ok = deletion.isSuccess
            ui.removeCallbacks(timeout)
            ui.post {
                if (!isDestroyed && !isFinishing) {
                    if (!ok) android.widget.Toast.makeText(this, tr("Не удалось удалить плейлист"), android.widget.Toast.LENGTH_LONG).show()
                    recreate()
                }
            }
        }
    }

    private var picker: Bundle? = null
    override fun onSaveInstanceState(outState: Bundle) {
        super.onSaveInstanceState(outState)
        picker?.let { outState.putBundle("picker", it) }
    }
    private var onFile: ((String) -> Unit)? = null

    override fun pickPlaylist(draft: Source, accept: (String) -> Unit) {
        picker = Bundle().apply {
            putString("id", draft.id)
            putString("name", draft["slotName"])
            putString("hours", draft["hours"])
        }
        onFile = accept
        document(41)
    }

    override fun transfer(export: Boolean) = document(if (export) 42 else 43)

    private fun document(request: Int) {
        val intent = Intent(if (request == 42) Intent.ACTION_CREATE_DOCUMENT else Intent.ACTION_OPEN_DOCUMENT)
        intent.addCategory(Intent.CATEGORY_OPENABLE)
        intent.type = if (request == 42) "application/json" else "*/*"
        if (request == 42) intent.putExtra(Intent.EXTRA_TITLE, "EnigmaTV.json")
        try { startActivityForResult(intent, request) }
        catch (_: android.content.ActivityNotFoundException) { picker = null; onFile = null; nav.say("Файловый менеджер недоступен") }
    }

    @Deprecated("Activity document picker")
    override fun onActivityResult(requestCode: Int, resultCode: Int, data: Intent?) {
        super.onActivityResult(requestCode, resultCode, data)
        val accept = onFile
        val pending = picker
        picker = null
        onFile = null
        val uri = data?.data?.takeIf { resultCode == RESULT_OK && it.scheme == "content" } ?: return
        if (requestCode == 41) {
            val slot = pending?.getString("id")
            core.parental.guard(lib.access.settings || lib.access.providers) {
                if (accept != null) accept(uri.toString())
                else if (pending != null && slot != null && slot in Profiles.slots)
                    core.sources.resumeFile(slot, pending.getString("name").orEmpty(), pending.getString("hours").orEmpty(), uri.toString())
                else nav.say("Файл недоступен")
            }
            return
        }
        if (requestCode !in 42..43) return
        core.parental.guard(lib.access.settings) { transferDocument(requestCode, uri) }
    }

    private fun transferDocument(requestCode: Int, uri: android.net.Uri) {
        voiceIo.execute {
            try {
                if (requestCode == 42) {
                    val json = SettingsFile.export(prefs)
                    contentResolver.openOutputStream(uri, "wt")!!.bufferedWriter().use { it.write(json) }
                    ui.post { if (!isDestroyed) nav.say("Настройки сохранены") }
                } else {
                    val changes = contentResolver.openInputStream(uri)!!.bufferedReader().use { reader ->
                        val text = StringBuilder()
                        val buffer = CharArray(4096)
                        while (true) {
                            val n = reader.read(buffer)
                            if (n < 0) break
                            require(text.length + n <= SettingsFile.LIMIT)
                            text.append(buffer, 0, n)
                        }
                        SettingsFile.prepare(prefs, text.toString())
                    }
                    ui.post {
                        if (!isDestroyed && (!lib.access.settings || lib.access.granted)) nav.choice("Импортировать настройки?", listOf("Нет","Да"), "Нет") {
                            if (it == "Да" && (!lib.access.settings || lib.access.granted)) { changes.apply(); recreate() }
                        }
                    }
                }
            } catch (_: Exception) { ui.post { if (!isDestroyed) nav.say("Ошибка файла настроек") } }
        }
    }

    override fun onStart() {
        super.onStart()
        if (deleting) return
        warmed = false          // Rebuild list after waking
        voice?.active(true)
        hideBars()
        watch.wake()
        tvClock.sync()
    }

    private fun revokeAccess() {
        val wasOpen = lib.access.granted || lib.access.expired
        lib.access.revoke()
        if (wasOpen) nav.dismissEditor()
        if (nav.top is PinScreen || wasOpen && (lib.access.settings || lib.access.providers ||
                osd.stack.any { it.name == "Setup" })) {
            nav.closeAll()
            if (lib.access.settings) tvClock.cancel()
            if (picker != null) onFile = null
        }
        if (watch.started) watch.checkAccess()
    }

    override fun onStop() {
        tvClock.stopMotion(); voice?.active(false); watch.sleep()
        revokeAccess()
        super.onStop()
    }

    override fun onDestroy() {
        waitingForDelete.set(false)
        ui.removeCallbacksAndMessages(null); nav.dispose(); core.parental.close()
        voice?.release(); voiceIo.shutdown(); watch.close(); player.release(); picons.close(); updater.close()
        super.onDestroy()
    }

    override fun onWindowFocusChanged(f: Boolean) {
        super.onWindowFocusChanged(f)
        if (!f) cancelTilePress()
        if (f) hideBars() else if (::tvClock.isInitialized) tvClock.stopMotion()
    }

    @Suppress("DEPRECATION")
    private fun hideBars() {
        window.decorView.systemUiVisibility = View.SYSTEM_UI_FLAG_IMMERSIVE_STICKY or View.SYSTEM_UI_FLAG_FULLSCREEN or
            View.SYSTEM_UI_FLAG_HIDE_NAVIGATION or View.SYSTEM_UI_FLAG_LAYOUT_STABLE or
            View.SYSTEM_UI_FLAG_LAYOUT_FULLSCREEN or View.SYSTEM_UI_FLAG_LAYOUT_HIDE_NAVIGATION
    }

    /** Apply settings to their consumers. */
    override fun applyOptions() {
        osd.look.apply {
            font = (opt.num("font") ?: 100) / 100f * Look.BASE
            rows = opt.num("rows") ?: 0
            logos = opt["logos"]; archive = opt.on("arc"); noButtons = !opt.on("colors"); digits = opt.on("digits")
            num = opt.on("num"); prog = opt.on("prog"); bar = opt.on("bar"); scrollbar = opt.on("scroll")
            pig = !opt.on("noSmall"); dark = opt["opacity"]
            side = opt["side"]; gap = opt.num("gap") ?: 0; description = opt.on("description")
        }
        if (osd.displayTime.select(opt["timezone"])) core.guide.refreshTimes()
        epg.extra = (opt["shift"] - 12) * 3600L
        player.prefer(listOf(null, "ru", "en", "uk", "de")[opt["alang"]], listOf(null, "ru", "en", "")[opt["slang"]])
        osd.subScale = (opt.num("subSize") ?: 100) / 100f
        osd.subColor = listOf(0xffffffff,0xffffffff,0xffffff00,0xff000000,0xff00ffff,0xff00ff00)[opt["subColor"]].toInt()
        osd.subFamily = opt["subFamily"]
        osd.subStroke = if (opt["subStroke"] == 0) 2 else opt["subStroke"] - 1
        osd.subBackground = opt.num("subBackground") ?: 0
        player.limits(opt)
        player.motion(opt)
        osd.relayout(); placeVideo(); osd.update()
    }

    override fun editClock() = tvClock.open()

    override fun assetText(name: String): String = assets.open(name).bufferedReader().use { it.readText() }

    /** Раз в секунду. */
    private val tick: Runnable = object : Runnable {
        override fun run() {
            if (lib.access.expired) revokeAccess()
            if (osd.displayTime.refreshSystemZone()) {
                core.guide.refreshTimes()
                osd.invalidate()
            }
            tvClock.sync()
            player.tick()
            if (osd.stack.isNotEmpty()) osd.invalidate()
            updater.tick()
            watch.tick()
            if (watch.started) voice?.tell(watch.cur?.name.orEmpty(), !player.paused, if (watch.arcEvent != null) watch.arcPos() else -1)
            remind()
            opt.num("sleep")?.let { if (now - lastKey > it * 60) finish() }
            ui.postDelayed(this, 1000 - System.currentTimeMillis() % 1000)
        }
    }

    override fun loadSkin(name: String): Boolean = try {
        osd.useSkin(Skin(name, store)); true
    } catch (e: Exception) {
        Log.w(TAG, "скин $name", e)
        if (name != DEF_SKIN) loadSkin(DEF_SKIN)
        nav.say("${tr("Не удалось открыть скин")} · $name"); false
    }

    private fun remind() {
        if (!watch.started || nav.top is PinScreen || nav.editing) return
        val due = reminders.dueAll(now, lib.all, (opt.num("reminder") ?: 5) * 60L).filterNot { lib.hiddenChannel(it.first) }
        if (due.isEmpty()) return
        val choices = due.map { (c, title) ->
            val label = if (lib.locked(c)) tr("Канал закрыт PIN-кодом") else "${c.name}: $title"
            label to { nav.closeAll(); watch.play(c, true) }
        }
        nav.open(nav.ActScr("ChoiceBox", "Переключить", choices + ("Остаться" to { Unit })))
    }

    // --- channel updates (Updater.Host) -----------------------------------

    override fun say(s: String) = nav.say(s)
    override fun redraw() = osd.invalidate()
    override fun onPlaylist(p: Playlist) = setPlaylist(p)

    private fun setPlaylist(p: Playlist) {
        lib.set(p)
        tvClock.sync()
        val first = watch.cur == null
        val go = watch.rebind()
        picons.forget()
        core.channels.reload()
        warmUp()
        voiceIo.execute { Phrase.warm(p.channels) }
        val target = requestedKey?.let(lib::find)
        requestedKey = null
        if (go) watch.cur?.let { watch.play(it, first) }
        if (target != null && lib.locked(target)) watch.play(target, true)
        else if (watch.cur == null && nav.top == null && lib.view().isNotEmpty()) nav.open(core.channels.ChannelScr())
    }

    // --- video (Player.Listener) ---------------------------------------------

    private var pig: Rect? = null
    private var vw = 0f; private var vh = 0f

    private val moveVideo = Runnable { placeVideo() }

    /** Fit video to full screen or skin viewport respecting aspect ratio. */
    private fun placeVideo() {
        val w = root.width; val h = root.height
        if (w == 0) return
        val box = pig?.let { val kx = w / osd.skin.width.toFloat(); val ky = h / osd.skin.height.toFloat()
            Rect((it.left * kx).toInt(), (it.top * ky).toInt(), (it.right * kx).toInt(), (it.bottom * ky).toInt()) } ?: Rect(0, 0, w, h)
        var bw = box.width(); var bh = box.height()
        val mode = watch.videoMode("aspect", opt["aspect"])
        if (vw > 0 && vh > 0 && mode != 1) {
            val byW = box.width() / vw; val byH = box.height() / vh
            val k = if (mode == 2 && pig == null) maxOf(byW, byH) else minOf(byW, byH)
            bw = (vw * k).toInt(); bh = (vh * k).toInt()
        }
        if (pig == null) {
            val zoom = 100 + watch.videoMode("zoom", 0).coerceIn(0,20) * 5
            bw = bw * zoom / 100; bh = bh * zoom / 100
        }
        video.layoutParams = FrameLayout.LayoutParams(bw, bh).apply { leftMargin = box.left + (box.width() - bw) / 2; topMargin = box.top + (box.height() - bh) / 2 }
    }

    override fun onVideoSize(w: Int, h: Int, ratio: Float) { if (w > 0 && h > 0) { vw = w * ratio; vh = h.toFloat(); placeVideo() } }
    override fun onInfo() { osd.invalidate() }
    private fun endSplash() {
        val startup = splash ?: return
        startup.finish()
        splash = null
        tvClock.sync()
    }

    override fun onPicture() {
        endSplash()
        black.visibility = View.GONE
        if (!warmed && lib.all.isNotEmpty()) { warmed = true; warmUp() }
        watch.pictured()
    }
    override fun onAudioFocusRestored() { voice?.answerEnded() }
    override fun onSubtitle(text: String, image: Bitmap?) { osd.subtitle = text; osd.subtitleImage = image; osd.invalidate() }
    override fun onTrouble(s: String?) { if (s != null) endSplash(); osd.trouble = s?.let(::tr); osd.invalidate() }
    override fun onEnded() = watch.ended()

    // --- preloading --------------------------------------------------

    private var warmed = false

    private val warmList = Runnable {
        if (!watch.started || nav.top != null || lib.all.isEmpty()) return@Runnable
        val s = core.channels.ChannelScr()
        osd.warm(s)
        // Logos near current channel
        val i = s.list.sel; val n = s.list.items.size
        s.list.items.subList(max(0, i - 20).coerceAtMost(n), (i + 40).coerceAtMost(n)).forEach { (it.data as? Channel)?.let { c -> picons.get(c) } }
    }

    /** Prepare list in background when video appears and again after loading logos. */
    override fun warmUp() { ui.removeCallbacks(warmList); for (t in longArrayOf(400, 2000, 5000)) ui.postDelayed(warmList, t) }

    // --- skin data (Session) ------------------------------------------

    override val channel get() = watch.cur
    override fun src() = core.controls.previewSrc ?: watch.src()
    override fun number(ch: Channel) = lib.number(ch)
    override val longest get() = core.channels.longest
    override val archive get() = core.controls.previewArchive ?: watch.arcEvent?.let { longArrayOf(watch.arcPos(), it.end - it.start) }
    override val seekPreview get() = core.controls.preview
    override fun picon(ch: Channel): Bitmap? = picons.get(ch)
    // ExoPlayer can still report the previous format while the next service is buffering.
    private val waitingForService get() = osd.skin.name == "Default-FHD" && !player.ready
    override val videoSize get() = player.video?.takeIf { it.height > 0 && !waitingForService }?.let { it.width to it.height }
    /** Query individual channel guide when the shared schedule may be stale. */
    override fun rowEvent(ch: Channel) = epg.liveNow(ch, now) ?: epg.nowNext(ch, now).first
    override fun protectedChannel(ch: Channel) = lib.protectedChannel(ch)
    override fun isFav(ch: Channel) = lib.isFav(ch)

    override fun info(what: String): Boolean {
        if (waitingForService && what != "IsStream") return false
        val v = player.video; val h = v?.height ?: 0; val ac = player.audio?.channelCount ?: 0
        val tr = v?.colorInfo?.colorTransfer ?: -1
        return when (what) {
            "IsStream" -> true
            "IsSD" -> h in 1..719
            "IsHD" -> h in 720..1439
            "Is4K" -> h >= 1440
            "IsWidescreen" -> if (osd.skin.name == "Default-FHD")
                v != null && h > 0 && v.width * v.pixelWidthHeightRatio / h > 1.5f
            else vh > 0 && vw / vh > 1.5f
            "IsNotWidescreen" -> vh > 0 && vw / vh <= 1.5f
            "IsSDAndWidescreen" -> h in 1..719 && vw / vh > 1.5f
            "IsSDAndNotWidescreen" -> h in 1..719 && vw / vh <= 1.5f
            "Is1080" -> h in 1080..1439
            "Is720" -> h == 720
            "Is576" -> h == 576
            "Is480" -> h == 480
            "IsHDR" -> tr == C.COLOR_TRANSFER_ST2084 || tr == C.COLOR_TRANSFER_HLG
            "IsMultichannel" -> ac > 2
            "IsStereo" -> ac == 2
            "IsHDR10" -> tr == C.COLOR_TRANSFER_ST2084
            "IsHLG" -> tr == C.COLOR_TRANSFER_HLG
            else -> false
        }
    }

    override fun detail(what: String): String = when (what) {
        "ResolutionString" -> player.video?.takeIf { it.height > 0 }?.let { "${it.width}x${it.height}" + if (it.frameRate > 0) " ${Math.round(it.frameRate)}" else "" }.orEmpty()
        "VideoCodec" -> Player.codec(player.video).orEmpty()
        "AudioCodec" -> player.audio?.let { f ->
            listOfNotNull(Player.codec(f), when (f.channelCount) { 1 -> tr("моно"); 2 -> tr("стерео"); 6 -> "5.1"; 8 -> "7.1"; in 3..16 -> "${f.channelCount} ${tr("кан.")}"; else -> null }).joinToString(" ")
        }.orEmpty()
        "Bitrate" -> if (waitingForService) "" else player.bitrate.let { if (it < 50) "" else String.format(UiLanguage.locale, tr("%.1f Мбит/с"), it / 1000f) }
        "StreamUrl" -> ""       // Stream URL may contain a key
        "StreamType" -> watch.cur?.url?.let { if ("m3u8" in it) "HLS" else it.substringBefore(':').uppercase() }.orEmpty()
        "TransponderInfo" -> watch.cur?.group.orEmpty()
        else -> ""
    }

    /**
     * Top bar badges have text, priority (drop lower first) and highlighting. The row is right-aligned.
     * Reserve the leftmost slot for changing bitrate. Other badges appear together when playback starts.
     */
    override fun badges(): List<Triple<String, Int, Boolean>> {
        val v = player.video; val a = player.audio
        if (!player.ready && (v == null || a == null)) return emptyList()
        val ch = when (a?.channelCount) { 1 -> "1.0"; 2 -> "2.0"; 6 -> "5.1"; 8 -> "7.1"; else -> "" }
        val arc = watch.arcEvent?.let { if (osd.displayTime.day(it.start) == osd.displayTime.day(now)) tr("Запись") else tr("Запись ") + osd.displayTime.day(it.start) }.orEmpty()
        return listOf(
            Triple(if (player.paused) tr("Пауза") else "", 11, true),
            Triple(arc, 10, true),
            Triple(detail("Bitrate").replace(tr(" Мбит/с"), tr(" Мбит")).ifEmpty { RATE }, 7, false),
            Triple(watch.cur?.let { lib.shownGroup(it.group) }.orEmpty(), 1, false),
            Triple(if (info("IsHDR10")) "HDR10" else if (info("IsHLG")) "HLG" else "", 5, true),
            Triple(v?.takeIf { it.height > 0 }?.let { "${it.width}×${it.height}" }.orEmpty(), 9, false),
            Triple(Player.codec(v).orEmpty(), 4, false),
            Triple(Player.codec(a).orEmpty(), 6, false),
            Triple(ch, 8, ch == "5.1" || ch == "7.1"),
        ).filter { it.first.isNotEmpty() }
    }

    // --- voice (Voice.Host) --------------------------------------------------

    private var voicePlay = false
    private var voiceSince = 0L
    private var voiceCmd = ""
    private var voiceAt = -10000L
    private var voiceDelegate = ""
    private var voiceDelegateAt = -15000L

    /** Report playback state and position to assistant. Catch-up supports live seeking. Omit titles, URLs and keys. */
    override fun voiceState(): JSONObject {
        val play = !player.paused
        if (play != voicePlay) { voicePlay = play; voiceSince = System.currentTimeMillis() * 1000 }
        val p = JSONObject().put("playing", play).put("type", "video").put("stateChangedTimestamp", voiceSince)
        val ev = voiceEvent()
        p.put("live", ev == null)
        if (ev != null) p.put("duration", ev.end - ev.start).put("position", if (watch.arcEvent != null) watch.arcPos() else now - ev.start)
        val state = JSONObject().put("player", p)
        if (voiceDelegate.isNotEmpty() && clock() - voiceDelegateAt < 15000) state.put("delegate", voiceDelegate)
        return state
    }

    /** Voice seeking works on recordings and live catch-up channels. */
    private fun voiceEvent(): Event? = watch.arcEvent ?: watch.cur?.takeIf { it.hasArchive }?.let { epg.nowNext(it, now).first }

    /** Salyut also sends a remote key with its command. Wait briefly to identify and suppress duplicates. */
    private fun mediaKey(f: () -> Unit) {
        // Откладываем только возможную синтетическую кнопку вслед за свежей голосовой командой.
        // В обычной работе задержка создавала гонку: ▲ успевал переключить канал до открытия перемотки.
        if (voice?.sber != true || clock() - voiceAt > 1500) return f()
        ui.postDelayed({ if (clock() - voiceAt > 1500) { f(); osd.invalidate() } }, 200)
    }

    override fun voice(cmd: String, sec: Long?) {
        // Salyut sends every command twice
        if (!watch.started || nav.top is PinScreen || cmd == voiceCmd && clock() - voiceAt < 1500) return
        voiceCmd = cmd; voiceAt = clock()
        lastKey = now
        val c = watch.cur; val ev = watch.arcEvent
        when (cmd) {
            "stop" -> if (!player.paused) watch.pause()
            "continue" -> if (player.paused) watch.pause()
            "next" -> if (ev != null && c != null) watch.playAt(c, ev.end + 1) else { nav.closeAll(); watch.zap(1) }
            "prev" -> if (ev != null && c != null) watch.playAt(c, ev.start) else { nav.closeAll(); watch.zap(-1) }
            "start" -> core.controls.act(Action.FROM_START)
            "rewind" -> voiceEvent()?.let { e -> if (c != null && sec != null) watch.playAt(c, e.start + sec) }
            "up" -> press(KeyEvent.KEYCODE_DPAD_UP)
            "down" -> press(KeyEvent.KEYCODE_DPAD_DOWN)
            "left" -> press(KeyEvent.KEYCODE_DPAD_LEFT)
            "right" -> press(KeyEvent.KEYCODE_DPAD_RIGHT)
        }
    }

    override fun said(text: String) {
        if (!watch.started || nav.top is PinScreen || text == voiceCmd && clock() - voiceAt < 1500) return
        voiceCmd = text; voiceAt = clock()
        lastKey = now
        val view = lib.view(); val all = lib.all.filterNot(lib::hiddenChannel)
        val t = clock()
        voiceIo.execute {
            val o = Phrase.parse(text, view, all)
            Log.i(TAG, "голос: разобрано за ${clock() - t} мс, каналов ${all.size}")
            ui.post { if (watch.started && nav.top !is PinScreen) obey(text, o, view) }
        }
    }

    private val voiceIo = Executors.newSingleThreadExecutor()

    private fun obey(text: String, o: Order?, view: List<Channel>) {
        Log.i(TAG, "голос: «$text» — ${o?.javaClass?.simpleName ?: "непонятно"}")
        val c = watch.cur
        when (o) {
            // «включи Энигма ТВ», когда она и так открыта
            null -> when {
                // Страховка на случай, если сервис не передал AppState сценарию: не запускать бесконечный круг.
                voiceDelegate.equals(text, ignoreCase = true) && clock() - voiceDelegateAt < 15000 -> {
                    Log.i(TAG, "голос: повторная передача «$text» остановлена")
                    voiceDelegate = ""
                }
                Regex("энигм|enigma", RegexOption.IGNORE_CASE).containsMatchIn(text) -> {}
                else -> {
                    voiceDelegate = text
                    voiceDelegateAt = clock()
                    if (voice?.fallback(text) != true) nav.say("${tr("Команда не распознана")} · «$text»")
                }
            }
            is Order.Tune -> tune(o.ch)
            is Order.Num -> view.getOrNull(o.n - 1)?.let(::tune) ?: nav.say(tr("Канала %d нет").format(UiLanguage.locale, o.n))
            is Order.Do -> { nav.closeAll(); core.controls.act(o.a) }
            is Order.Cmd -> if (o.name == "live") { if (watch.arcEvent != null) watch.toLive() } else { voiceCmd = ""; voice(o.name, null) }
            is Order.Shift -> if (c != null) watch.playAt(c, (watch.arcEvent?.let { it.start + watch.arcPos() } ?: now) + o.sec)
        }
        osd.update()
    }

    private fun tune(ch: Channel) { nav.closeAll(); if (ch == watch.cur && watch.arcEvent == null) watch.showInfo() else watch.play(ch, true) }

    // --- remote ---------------------------------------------------------------

    // Wait for release so the archive always belongs to the highlighted channel.
    private var tileKey = 0
    private var tileTarget: Scr? = null
    private val holdTile = Runnable {
        val target = tileTarget ?: return@Runnable
        tileTarget = null
        if (target === nav.keyTarget && osd.design?.tiled == true)
            press(if (tileKey == KeyEvent.KEYCODE_DPAD_LEFT) KeyEvent.KEYCODE_PROG_BLUE else KeyEvent.KEYCODE_GUIDE)
    }

    private fun cancelTilePress() {
        ui.removeCallbacks(holdTile)
        tileKey = 0
        tileTarget = null
    }

    private fun tilePress(e: KeyEvent): Boolean {
        val code = e.keyCode
        if (e.action == KeyEvent.ACTION_DOWN && code != tileKey && tileKey != 0) cancelTilePress()
        if (code != KeyEvent.KEYCODE_DPAD_LEFT && code != KeyEvent.KEYCODE_DPAD_RIGHT) return false
        if (code == tileKey) {
            if (e.action == KeyEvent.ACTION_UP) {
                val valid = !e.isCanceled && tileTarget != null && tileTarget === nav.keyTarget
                if (valid && e.eventTime - e.downTime >= 500) holdTile.run()
                val move = valid && tileTarget != null
                cancelTilePress()
                if (move) press(code)
            }
            return true
        }
        if (nav.keyTarget?.channels != true || osd.design?.tiled != true) return false
        if (e.action == KeyEvent.ACTION_DOWN && e.repeatCount == 0) {
            tileKey = code
            tileTarget = nav.keyTarget
            ui.postDelayed(holdTile, 500)
        }
        return true
    }

    private var okDown = false

    override fun dispatchKeyEvent(e: KeyEvent): Boolean {
        if (deleting) {
            if (e.action == KeyEvent.ACTION_DOWN && (e.keyCode == KeyEvent.KEYCODE_BACK ||
                    e.keyCode == KeyEvent.KEYCODE_ESCAPE)) cancelWait?.run()
            return true
        }
        val code = e.keyCode
        lastKey = now
        endSplash()
        if (lib.access.expired) revokeAccess()
        if (e.repeatCount > 0) {
            val window = nav.keyTarget
            if (window is PinScreen && (code in KeyEvent.KEYCODE_0..KeyEvent.KEYCODE_9 ||
                    code in KeyEvent.KEYCODE_NUMPAD_0..KeyEvent.KEYCODE_NUMPAD_9)) return true
            if ((window is ChannelWindows.ChannelScr || window is ChannelWindows.ChannelScr.Actions) &&
                (code == KeyEvent.KEYCODE_4 || code == KeyEvent.KEYCODE_NUMPAD_4 ||
                    code == KeyEvent.KEYCODE_DPAD_RIGHT && window is ChannelWindows.ChannelScr.Actions)) return true
        }
        if (tvClock.editing) return tvClock.handle(e) || super.dispatchKeyEvent(e)
        if (tilePress(e)) return true
        if (code == KeyEvent.KEYCODE_DPAD_CENTER || code == KeyEvent.KEYCODE_ENTER || code == KeyEvent.KEYCODE_NUMPAD_ENTER) {
            if (e.action == KeyEvent.ACTION_DOWN) {
                if (e.repeatCount == 0) okDown = true
                else if (okDown && (e.isLongPress || e.eventTime - e.downTime > 500)) { okDown = false; longOk() }
            } else if (e.action == KeyEvent.ACTION_UP && okDown) { okDown = false; if (!e.isCanceled) press(OK) }
            return true
        }
        if (e.action == KeyEvent.ACTION_DOWN && (e.repeatCount == 0 || code !in MEDIA_KEYS) && press(code)) return true
        if (e.action == KeyEvent.ACTION_UP && code == KeyEvent.KEYCODE_BACK) return true
        return super.dispatchKeyEvent(e)
    }

    private fun longOk() { val t = nav.keyTarget; if (t == null) core.controls.remote("long") else t.long(); osd.invalidate() }

    private fun press(code: Int): Boolean {
        val r = nav.keyTarget?.let { windowKey(it, code) } ?: watchKey(code)
        if (r) osd.invalidate()
        return r
    }

    /** Let the open window handle the key first, then apply common scrolling and dismissal. */
    private fun windowKey(s: Scr, code: Int): Boolean {
        if (s is ChannelWindows.ChannelScr && s.moveKey(code)) return true
        if (s.channels && osd.design?.tiled == true) {
            val m = s.list
            val grid = osd.geometry(s)
            val next = when (code) {
                KeyEvent.KEYCODE_DPAD_LEFT -> grid.horizontal(m.sel, m.items.size, -1)
                KeyEvent.KEYCODE_DPAD_RIGHT -> grid.horizontal(m.sel, m.items.size, 1)
                KeyEvent.KEYCODE_DPAD_UP -> grid.vertical(m.sel, m.items.size, -1)
                KeyEvent.KEYCODE_DPAD_DOWN -> grid.vertical(m.sel, m.items.size, 1)
                else -> null
            }
            if (next != null) {
                if (next != m.sel) { m.sel = next; s.moved() }
                return true
            }
        }
        val local = if (osd.skin.name == CLASSIC_SKIN || osd.design != null) ClassicSkin.shortcut(s, code, osd.look.digits) else code
        if (s.key(local)) return true
        if (s.channels || s.guide || s is ChannelWindows.CatScr) {
            val delta = when (code) {
                KeyEvent.KEYCODE_DPAD_LEFT, KeyEvent.KEYCODE_MEDIA_REWIND, KeyEvent.KEYCODE_MEDIA_PREVIOUS -> -1
                KeyEvent.KEYCODE_DPAD_RIGHT, KeyEvent.KEYCODE_MEDIA_FAST_FORWARD, KeyEvent.KEYCODE_MEDIA_NEXT -> 1
                else -> 0
            }
            if (delta != 0) {
                val mode = when (code) {
                    KeyEvent.KEYCODE_MEDIA_REWIND, KeyEvent.KEYCODE_MEDIA_FAST_FORWARD -> opt["listRW"]
                    KeyEvent.KEYCODE_MEDIA_NEXT, KeyEvent.KEYCODE_MEDIA_PREVIOUS -> opt["listPN"]
                    else -> listOf(1,0,4,2)[opt["listLR"]]
                }
                when (mode) {
                    1 -> when (s) {
                        is ChannelWindows.ChannelScr -> if (delta < 0) s.groups() else s.key(KeyEvent.KEYCODE_GUIDE)
                        is ChannelWindows.CatScr -> if (delta > 0) s.key(OK) else { nav.closeAll(); core.controls.menu() }
                        else -> s.key(if (delta < 0) KeyEvent.KEYCODE_PROG_YELLOW else KeyEvent.KEYCODE_INFO)
                    }
                    2 -> if (s is ChannelWindows.ChannelScr) s.cycle(delta) else s.list.move(delta * s.list.rows, false)
                    3 -> { s.list.sel = if (delta < 0) 0 else maxOf(0, s.list.items.lastIndex); s.moved() }
                    4 -> player.volume(delta)
                    else -> { s.list.move(delta * s.list.rows, false); s.moved() }
                }
                return true
            }
        }
        val was = s.list.sel
        when (code) {
            KeyEvent.KEYCODE_DPAD_UP -> s.list.move(-1, true)
            KeyEvent.KEYCODE_DPAD_DOWN -> s.list.move(1, true)
            KeyEvent.KEYCODE_DPAD_LEFT, KeyEvent.KEYCODE_PAGE_UP, KeyEvent.KEYCODE_CHANNEL_UP -> s.list.move(-s.list.rows, false)
            KeyEvent.KEYCODE_DPAD_RIGHT, KeyEvent.KEYCODE_PAGE_DOWN, KeyEvent.KEYCODE_CHANNEL_DOWN -> s.list.move(s.list.rows, false)
            KeyEvent.KEYCODE_BACK, KeyEvent.KEYCODE_ESCAPE -> nav.close(s)
            KeyEvent.KEYCODE_MENU -> if (!s.long()) nav.closeAll()
            else -> return false
        }
        if (s.list.sel != was) s.moved()
        return true
    }

    /** Key during playback without windows. */
    private fun watchKey(code: Int): Boolean {
        val arc = watch.arcEvent != null
        val ctl = core.controls; val chs = core.channels
        when (code) {
            OK -> when {
                chs.digits.isNotEmpty() -> chs.zapNow()
                player.paused -> watch.pause()
                arc -> when (opt["okArc"]) { 0 -> watch.pause(); 1 -> watch.info(); 3 -> ctl.act(Action.CHANNELS); else -> ctl.act(Action.GUIDE) }
                opt["ok"] == 1 -> ctl.act(Action.CHANNELS)
                else -> watch.info()
            }
            KeyEvent.KEYCODE_DPAD_UP -> ctl.remote("up")
            KeyEvent.KEYCODE_DPAD_DOWN -> ctl.remote("down")
            KeyEvent.KEYCODE_DPAD_LEFT -> ctl.remote("left")
            KeyEvent.KEYCODE_DPAD_RIGHT -> ctl.remote("right")
            KeyEvent.KEYCODE_PROG_RED -> ctl.remote("red")
            KeyEvent.KEYCODE_PROG_GREEN -> ctl.remote("green")
            KeyEvent.KEYCODE_PROG_YELLOW -> ctl.remote("yellow")
            KeyEvent.KEYCODE_PROG_BLUE -> ctl.remote("blue")
            KeyEvent.KEYCODE_MEDIA_REWIND -> mediaKey { ctl.remote("rw") }
            KeyEvent.KEYCODE_MEDIA_FAST_FORWARD -> mediaKey { ctl.remote("ff") }
            KeyEvent.KEYCODE_MEDIA_PREVIOUS -> mediaKey { ctl.remote("prevKey") }
            KeyEvent.KEYCODE_MEDIA_NEXT -> mediaKey { ctl.remote("nextKey") }
            KeyEvent.KEYCODE_MEDIA_STOP -> mediaKey { watch.toLive() }
            KeyEvent.KEYCODE_MEDIA_PAUSE -> if (!player.paused) watch.pause()
            KeyEvent.KEYCODE_MEDIA_PLAY -> if (player.paused) watch.pause()
            KeyEvent.KEYCODE_CHANNEL_UP, KeyEvent.KEYCODE_PAGE_UP -> watch.zap(1)
            KeyEvent.KEYCODE_CHANNEL_DOWN, KeyEvent.KEYCODE_PAGE_DOWN -> watch.zap(-1)
            KeyEvent.KEYCODE_MEDIA_PLAY_PAUSE -> mediaKey { watch.pause() }
            KeyEvent.KEYCODE_MENU -> ctl.menu()
            KeyEvent.KEYCODE_GUIDE -> ctl.act(Action.GUIDE)
            KeyEvent.KEYCODE_INFO -> watch.info()
            KeyEvent.KEYCODE_MEDIA_AUDIO_TRACK -> ctl.tracks(false)
            KeyEvent.KEYCODE_CAPTIONS -> ctl.tracks(true)
            KeyEvent.KEYCODE_LAST_CHANNEL -> watch.back()
            in KeyEvent.KEYCODE_0..KeyEvent.KEYCODE_9 -> {
                val d = code - KeyEvent.KEYCODE_0
                if (!arc && d == 0 && chs.digits.isEmpty()) watch.pause()
                else if (arc && opt.on("digits") && ctl.archiveDigit(d)) Unit else chs.digit(d)
            }
            KeyEvent.KEYCODE_BACK, KeyEvent.KEYCODE_ESCAPE -> when (opt.playbackBack(nav.bar != null)) {
                Options.Back.HIDE_INFO -> nav.hideBar()
                Options.Back.JOYSTICK -> nav.open(ctl.JoyScr())
                Options.Back.MENU -> ctl.menu()
                Options.Back.PREVIOUS -> watch.back()
                Options.Back.EXIT -> nav.choice("Выйти из программы?", listOf("Остаться", "Выйти"), null) { if (it == "Выйти") finish() }
                Options.Back.NOTHING -> Unit
            }
            else -> return false
        }
        return true
    }

    companion object {
        const val DEF_SKIN = "MX_Titanium_C"
        /** FOSS: удержание медиакнопки — одно действие, а не серия перемоток. */
        private val MEDIA_KEYS = setOf(
            KeyEvent.KEYCODE_MEDIA_REWIND, KeyEvent.KEYCODE_MEDIA_FAST_FORWARD,
            KeyEvent.KEYCODE_MEDIA_PREVIOUS, KeyEvent.KEYCODE_MEDIA_NEXT, KeyEvent.KEYCODE_MEDIA_STOP,
            KeyEvent.KEYCODE_MEDIA_PAUSE, KeyEvent.KEYCODE_MEDIA_PLAY, KeyEvent.KEYCODE_MEDIA_PLAY_PAUSE,
        )
    }
}

object BuildVersion { const val NAME = "1.1.2" }
