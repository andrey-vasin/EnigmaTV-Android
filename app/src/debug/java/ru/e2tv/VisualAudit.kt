package ru.e2tv

import android.graphics.*
import android.os.SystemClock
import android.view.KeyEvent
import android.view.KeyEvent.*
import org.json.JSONArray
import org.json.JSONObject
import java.io.File
import kotlin.coroutines.*

/** Offline visual contract for the isolated .visual APK. Never run on the viewer's profile. */
internal class VisualAudit(private val core: Core, private val osd: Osd, private val dir: File) {
    private val host = core.host as MainActivity
    private val nav = core.nav
    private val bitmap = Bitmap.createBitmap(1920,1080,Bitmap.Config.ARGB_8888)
    private val layer = Bitmap.createBitmap(1920,1080,Bitmap.Config.ARGB_8888)
    private val canvas = Canvas(layer)
    private val clip = File(dir,"signal.mp4")
    private val signal = VisualSignal(host,osd,clip)
    private val longText = "Начало маршрута. " + (1..10).joinToString(" ") {
        "День $it. Команда проходит через горный перевал, спускается к реке и разбивает лагерь у воды."
    } + " Конец маршрута. ФИНИШ"
    private val log = File(dir, "frames.jsonl")
    private val channels = (1..32).map {
        Channel(it, listOf("Первый канал", "Россия 1", "Моя планета", "Культура", "Путешествия и приключения в самых отдалённых уголках мира HD").getOrNull(it-1)
            ?: "Телеканал $it", android.net.Uri.fromFile(clip).toString()+"?ch=$it", "Новости", null, "$it", null,
            0, "shift", null, if (it%4==0) 0 else 7, emptyMap()).apply { epgId = "$it" }
    }
    private var skin = ""
    private var percent = 100
    private var counter = 0

    fun start(full: Boolean) {
        check(host.packageName == "ru.e2tv.visual" && !core.prov.ready)
        dir.mkdirs()
        log.writeText("")
        auditEpoch = 1798740900L
        UiLanguage.init(host.assets,"_rus")
        nav.closeAll()
        signal.seed(channels)
        core.lib.set(Playlist(channels,emptyList()))
        core.lib.setGroup("Новости")
        val db = core.epg.writableDatabase
        db.beginTransaction()
        try {
            db.delete("ev", null, null)
            for (c in channels) for (i in -6..9) {
                val t = now - 900 + 1800L*i
                db.execSQL("insert into ev values(?,?,?,?,?)", arrayOf(c.epgId, t, t+1800,
                    when {
                        i != 0 -> "Путешествие " + (i+7)
                        c.num%3==0 -> "Путешествие на край света. Неизведанные острова Северного Ледовитого океана"
                        else -> "Северное сияние"
                    }, if (c.num<=2 && i in -1..0) longText else "История о жизни на севере."))
            }
            db.setTransactionSuccessful()
        } finally { db.endTransaction() }
        core.epg.loadLive(now)
        channels.forEach { core.epg.nowNext(it,now) }
        val names = if (full) core.store.names() else listOf("MX_Titanium_C","OttPlay Classic","Mosaic")
        val scales = if (full) (0..6).toList() else listOf(0,3,6)
        val jobs = names.flatMap { name -> scales.map { name to it } }
        suspend fun job(i: Int) {
            if (i==jobs.size) {
                nav.closeAll()
                signal.close()
                layer.recycle()
                bitmap.recycle()
                File(dir,"done").writeText("$counter")
                return
            }
            val (name, scale) = jobs[i]
            skin = name
            percent = 70 + 10*scale
            try {
                nav.closeAll()
                if (osd.skin.name != skin) check(host.loadSkin(skin))
                core.prefs.edit().putString("skin",skin).apply()
                core.opt.set("logos",2)
                core.opt.set("noSmall",0)
                core.opt.set("font",scale)
                core.opt.set("preview",0)
                remote(0)
                runScreens()
                if (scale==3) for (mode in 0..3) controls(mode)
            } catch (e: Exception) {
                record("error",listOf(e.toString().take(160)+" · "+e.stackTrace.firstOrNull()))
            }
        }
        val run: suspend () -> Unit = {
            signal.ready(channels)
            for (i in 0..jobs.size) {
                signal.delay(1)
                job(i)
            }
        }
        run.startCoroutine(object : Continuation<Unit> {
            override val context = EmptyCoroutineContext
            override fun resumeWith(result: Result<Unit>) {
                result.exceptionOrNull()?.let { e ->
                    record("error",listOf(e.toString().take(180)))
                    File(dir,"done").writeText("$counter")
                }
            }
        })
    }

    private fun remote(mode: Int) {
        core.opt.set("digits",mode and 1)
        core.opt.set("colors",mode shr 1)
        host.applyOptions()
        osd.relayout()
    }

    private fun key(code: Int, long: Boolean = false) {
        if (code == KEYCODE_DPAD_LEFT || code == KEYCODE_DPAD_RIGHT) {
            val t = SystemClock.uptimeMillis()
            host.dispatchKeyEvent(KeyEvent(t,t,ACTION_DOWN,code,0))
            host.dispatchKeyEvent(KeyEvent(t,t + if (long) 610 else 35,ACTION_UP,code,0))
            return
        }
        host.dispatchKeyEvent(KeyEvent(ACTION_DOWN,code))
        if (long) host.dispatchKeyEvent(KeyEvent(0L,600L,ACTION_DOWN,code,1))
        host.dispatchKeyEvent(KeyEvent(ACTION_UP,code))
    }

    private fun screen(name: String): Scr = checkNotNull(nav.keyTarget) { "Ожидался $name" }.also {
        check(it.name==name) { "Ожидался $name, открыт " + it.name }
    }

    private fun find(label: String) {
        val list = checkNotNull(nav.keyTarget).list
        repeat(list.items.size) {
            if (list.cur?.cols?.firstOrNull()==label) return
            key(KEYCODE_DPAD_DOWN)
        }
        error("Нет пункта «$label»")
    }

    // Applying a setting invalidates the EPG cache. Its independent SQLite worker
    // returns titles first and details later. Wait for both selected channels.
    private fun awaitDetails() {
        val deadline = SystemClock.uptimeMillis() + 1500
        for (c in channels.take(2)) {
            while (core.epg.nowNext(c,now).first?.desc.isNullOrEmpty()) {
                check(SystemClock.uptimeMillis() < deadline) { "Не загружено описание передачи" }
                SystemClock.sleep(2)
            }
        }
    }

    private suspend fun runScreens() {
        awaitDetails()
        core.watch.play(channels.first(),false)
        key(OK,true)
        screen("Menu")
        find("Настройки")
        capture("menu")
        key(OK)
        find("Списки каналов")
        key(OK)
        val setup = screen("Setup")
        find("Предпросмотр в списке")
        capture("setup",required="Предпросмотр в списке")
        check(setup.list.sel in setup.list.top until setup.list.top + setup.list.rows)
        key(OK)
        find("по ОК")
        key(OK)
        check(core.opt["preview"]==2)
        awaitDetails()
        repeat(3) { key(KEYCODE_BACK) }
        check(nav.keyTarget==null)
        key(OK)
        screen("ChannelSelection")
        // Use the real options for each variant and warm the title/description cache again.
        fun variant(logos: Int, noSmall: Int = 0) {
            core.opt.set("logos",logos)
            core.opt.set("noSmall",noSmall)
            host.applyOptions()
            osd.relayout()
            osd.update()
            awaitDetails()
        }
        variant(0)
        capture("none")
        variant(1)
        capture("normal")
        variant(2)
        capture("list")
        capture("listEnd")
        variant(2,1)
        capture("backdrop")
        variant(2)
        key(KEYCODE_INFO)
        val detail = screen("EventView")
        capture("detail")
        for (i in 0..70) {
            val old = detail.scroll
            key(KEYCODE_DPAD_DOWN)
            layer.eraseColor(Color.TRANSPARENT)
            osd.draw(canvas)
            if (detail.scroll<=old) break
        }
        capture("detailEnd")
        key(KEYCODE_BACK)
        screen("ChannelSelection")
        key(if (osd.design?.tiled==true) KEYCODE_DPAD_RIGHT else KEYCODE_DPAD_DOWN)
        key(OK)
        screen("ChannelSelection")
        check(core.watch.previewChannel===channels[1])
        signal.delay(140)
        signal.readFrame(core.player)
        capture("preview")
        signal.delay(155)
        signal.readFrame(core.player)
        capture("motion")
        key(OK)
        check(nav.keyTarget==null && core.watch.cur===channels[1])
        core.watch.showInfo(true)
        signal.readFrame(core.player)
        check(host.info("IsHD") && host.info("IsWidescreen")) { "Ожидался ролик HD 16:9" }
        capture("live")
        key(OK)
        key(OK,true)
        screen("ChoiceBox")
        capture("actions")
        key(KEYCODE_BACK)
        key(KEYCODE_DPAD_RIGHT, osd.design?.tiled==true)
        screen("EPGSelection")
        capture("guide")
        capture("guideEnd")
        key(KEYCODE_DPAD_UP)
        key(OK)
        check(core.watch.arcEvent!=null && nav.keyTarget==null)
        capture("archive")
        key(KEYCODE_MEDIA_PAUSE)
        capture("paused", if (core.player.paused) emptyList() else listOf("Не включилась пауза"))
        key(KEYCODE_MEDIA_PLAY)
        check(!core.player.paused)
        key(KEYCODE_MEDIA_FAST_FORWARD)
        capture("seek",if (core.controls.preview!=null) emptyList() else listOf("Нет шкалы перемотки"))
        if (core.controls.preview!=null) key(KEYCODE_BACK)
        key(OK,true)
        val menu = screen("Menu")
        find("Перемотка")
        val pause = menu.list.items.any { it.cols.first()=="Пауза" }
        capture("pause",if (pause) emptyList() else listOf("Нет пункта «Пауза» при просмотре записи"))
        if (pause) {
            find("Пауза")
            key(OK)
            check(core.player.paused)
            key(OK,true)
            screen("Menu")
            find("Продолжить")
            key(OK)
            check(!core.player.paused)
            key(KEYCODE_MEDIA_PAUSE)
            check(core.player.paused)
            key(OK)
            check(!core.player.paused)
        }
        nav.closeAll()
        core.opt.set("preview",0)
    }

    private fun controls(mode: Int) {
        remote(mode)
        awaitDetails()
        nav.closeAll()
        core.watch.play(channels.first(),false)
        key(OK)
        screen("ChannelSelection")
        val issues = mutableListOf<String>()
        check(core.epg.liveNow(channels.first(),now)!=null) { "Не готова тестовая программа" }
        if (mode and 1 == 1) {
            key(KEYCODE_2)
            if (nav.keyTarget?.name!="EventView") issues.add("2 в списке не открывает описание")
            else key(KEYCODE_BACK)
        }
        capture("keys$mode",issues)
        issues.clear()
        key(KEYCODE_GUIDE)
        screen("EPGSelection")
        if (mode and 1 == 1) {
            key(KEYCODE_2)
            if (nav.keyTarget?.name!="EventView") issues.add("2 в программе не открывает описание")
            else key(KEYCODE_BACK)
        }
        capture("remote$mode",issues)
        nav.closeAll()
        key(OK)
        key(KEYCODE_DPAD_LEFT, osd.design?.tiled==true)
        check(screen("ChoiceBox").categories)
        capture("groups$mode")
        key(KEYCODE_BACK)
        val list = screen("ChannelSelection")
        val initial = list.list.cur?.data
        key(OK,true)
        val digits = mode and 1 == 1
        if (!digits) check(screen("ChoiceBox").canShuffle) { "Нет действий с порядком каналов" }
        val down = if (digits) KEYCODE_7 else KEYCODE_DPAD_DOWN
        val up = if (digits) KEYCODE_1 else KEYCODE_DPAD_UP
        repeat(2) { key(down) }
        check(list.list.sel==2 && list.list.cur?.data===initial)
        capture("move$mode")
        repeat(2) { key(up) }
        key(if (digits) KEYCODE_0 else OK)
        check(nav.keyTarget===list && list.list.sel==0 && list.moveLegend==null)
        nav.closeAll()
    }

    private fun record(page: String,issues: List<String>, boxes: JSONArray=JSONArray(),file: String="",
                       video: JSONObject?=null, icons: JSONArray=JSONArray(), scroll: JSONArray=JSONArray()) {
        log.appendText(JSONObject().put("skin",skin).put("scale",percent).put("page",page)
            .put("issues",JSONArray(issues)).put("boxes",boxes).put("video",video).put("icons",icons)
            .put("scroll",scroll).put("file",file).toString()+"\n")
    }

    private fun capture(page: String,issues: List<String> = emptyList(),required: String?=null) {
        val boxes = JSONArray()
        val icons = JSONArray()
        val scroll = JSONArray()
        val problems = issues.toMutableList()
        var found = false
        osd.message = null
        osd.trouble = null
        osd.probe = { r,drawn,full,_,kind,_ ->
            if (kind=="dim") boxes.clearBoxes()
            else if (drawn.isNotBlank() && !r.isEmpty) {
                boxes.put(JSONArray(listOf(r.left,r.top,r.right,r.bottom,drawn,full)))
                if (drawn==required) found=true
            }
        }
        osd.auditIcon = { image,r ->
            if (signal.icon(image)) icons.put(JSONArray(listOf(r.left,r.top,r.right,r.bottom)))
        }
        osd.auditScroll = { offset,distance,last ->
            scroll.put(JSONArray(listOf(offset,distance,last)))
        }
        osd.auditTimeMs = if (page=="listEnd" || page=="guideEnd") 3600000L else 0L
        layer.eraseColor(Color.TRANSPARENT)
        try { osd.draw(canvas) } finally {
            osd.probe=null;osd.auditIcon=null;osd.auditScroll=null;osd.auditTimeMs=null
        }
        val video = signal.compose(layer,bitmap,page,problems)
        if (required!=null && !found) problems.add("Не видна полная строка «$required»")
        if (page=="list" || page=="normal") {
            if (icons.length()<2) problems.add("Нет логотипов в строках списка")
        }
        if (page=="none" && icons.length()>1) problems.add("Логотипы остались после отключения")
        if (page=="listEnd" || page=="guideEnd") {
            for (i in 0 until scroll.length()) {
                val row=scroll.getJSONArray(i)
                if (!row.getBoolean(2)) problems.add("Не видна последняя строка после автопрокрутки")
            }
        }
        if (page=="detailEnd" && "ФИНИШ" !in boxes.toString()) problems.add("Не виден конец описания передачи")
        val file = "frame${counter++}.jpg"
        File(dir,file).outputStream().use { check(bitmap.compress(Bitmap.CompressFormat.JPEG,88,it)) }
        record(page,problems,boxes,file,video,icons,scroll)
    }

    private fun JSONArray.clearBoxes() { while (length()>0) remove(length()-1) }
}
