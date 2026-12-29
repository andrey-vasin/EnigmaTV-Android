package ru.e2tv

import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.graphics.Rect
import android.os.Handler
import android.os.Looper
import java.io.File

/**
 * Offline debug fixture: --es audit studio. Uses the real View, fonts, bitmap
 * loader and Canvas. No player, account or playlist is needed by these scenes.
 */
internal class StudioAudit(ctx: Context, private val store: SkinStore, private val output: File) : Session {
    private val t = System.currentTimeMillis()/1000
    private val names = listOf("Первый канал", "Россия 1", "ТВ Центр", "НТВ", "Моя планета",
        "Матч ТВ", "Пятый канал", "СТС", "РЕН ТВ", "МУЗ-ТВ", "ТНТ", "Пятница!", "ТВ-3", "Россия 24", "Домашний",
        "Россия К", "Наука", "История", "Мир", "Карусель", "РБК", "ОТР", "Звезда", "Кино ТВ", "Евроспорт")
    private val titles = listOf("Время", "Вести. Местное время", "Детектив на все руки", "Один за всех",
        "Северное сияние", "Футбол. Обзор тура", "След. Тайна озера", "Ёлки 9", "К звёздам",
        "Народное диско", "По-братски", "Чёрный список", "Невский", "Факты", "Вероника",
        "Новости культуры", "Планета Земля", "Время открытий", "Знакомые лица", "Смешарики",
        "Рынки", "Календарь", "Военная приёмка", "Большая перемена", "Теннис")
    private val channels = (0..39).map {
        Channel(it+1,names.getOrNull(it) ?: "Очень длинное название канала $it","","Все каналы",
            null,null,null,0,null,null,if(it%6==3)0 else 7,emptyMap())
    }
    private val events = (-6..7).map {
        val start = t-1478+3600*it
        Event(start,start+3600,when(it) {
            0 -> "Северное сияние"
            1 -> "Путешествие по Норвегии"
            2 -> "Мир с высоты"
            else -> titles[it+6]
        },"На западе Исландии съёмочная группа ждёт полярное сияние у подножия горы Киркьюфетль. ".repeat(5))
    }
    override val channel = channels[4]
    private var dreamRecording = false
    private var dreamSD = false
    private val yesterday = events[6].let { Event(it.start - 86400, it.end - 86400, it.title, it.desc) }
    override fun src() = Src(channel,if (dreamRecording) yesterday else events[6],events[7],events.subList(7,9))
    override fun info(what:String) = when (what) {
        "IsWidescreen" -> !dreamSD
        "IsHD" -> !dreamRecording && !dreamSD
        "IsHDR", "Is4K", "IsMultichannel" -> dreamRecording
        else -> false
    }
    override fun detail(what:String) = when(what) {
        "Bitrate" -> if (dreamRecording) "128,5 Мбит/с" else if (dreamSD) "" else "6,4 Мбит/с"
        "VideoCodec" -> "H.264"
        "AudioCodec" -> "AAC 2.0"
        else -> ""
    }
    override val archive: LongArray? get() = if (dreamRecording) longArrayOf(1478,3600) else null
    override val seekPreview:SeekPreview? = null
    override val videoSize get() = if (dreamRecording) 3840 to 2160 else if (dreamSD) 720 to 576 else 1920 to 1080
    override fun isFav(ch:Channel) = false
    override fun protectedChannel(ch:Channel) = false
    override fun number(ch:Channel) = ch.num
    override val longest = 2
    private var status = emptyList<Triple<String,Int,Boolean>>()
    override fun badges() = status
    private val logos = channels.map { ch ->
        val b = Bitmap.createBitmap(if(ch.num%3==0)176 else 96,96,Bitmap.Config.ARGB_8888)
        val c = Canvas(b)
        val p = Paint(Paint.ANTI_ALIAS_FLAG)
        p.color=Color.HSVToColor(floatArrayOf((ch.num*47%360).toFloat(),.81f,.82f))
        c.drawRoundRect(0f,0f,b.width.toFloat(),96f,24f,24f,p)
        p.color=Color.WHITE
        p.textSize=62f
        p.textAlign=Paint.Align.CENTER
        c.drawText(ch.name.take(1),b.width/2f,71f,p)
        b
    }
    override fun picon(ch:Channel) = logos[ch.num-1]
    override fun rowEvent(ch:Channel): Event {
        if (ch == channel) return events[6]
        val start = t-400L-ch.num*210
        return Event(start,start+3600,titles[(ch.num-1)%titles.size],"")
    }
    private val osd=Osd(ctx,this).apply { layout(0,0,1920,1080) }
    private val listScreen = object: Scr("ChannelSelection") {
        override val title = "Все каналы"
        init { list.items=this@StudioAudit.channels.map { Row(emptyList(),it) };list.sel=4 }
        override val directionLinks = true
        override fun source(n:String) = src().let { if (osd.design==Studio.CRYSTAL) Src(channel,it.ev,it.next) else it }
    }
    private val guideScreen = object: Scr("EPGSelection") {
        override val title = channel.name
        override val schedule = true
        init {
            list.items=events.map { Row(listOf("", "", (if(it.start<t)"● " else "")+it.title),it) }
            list.sel=6
        }
        override fun source(n:String) = src()
        override fun text(n:String) = if(n=="key_red") "По алфавиту" else null
    }
    private val categoryScreen = object : Scr("ChoiceBox") {
        override val categories = true
        init {
            list.items = (listOf("Все каналы", "Избранное", "Общественные") +
                (1..18).map { "Категория $it" }).map { Row(listOf(it)) }
            list.sel = 2
        }
    }
    private val settingsScreen = object : Scr("Menu") {
        override val title = "Настройки"
        init {
            list.items = listOf("Провайдер и программа", "Шрифт и вид", "Списки каналов", "Инфопанель",
                "Часы", "Пульт", "Просмотр", "Каналы для взрослых", "Пункты меню", "Вернуть удалённые категории")
                .map { Row(listOf(it)) }
            list.sel = 2
        }
        override fun text(n: String) = if (n == "menuHelp") StudioHelp.LISTS else null
    }
    private val optionScreen = object : Scr("Setup") {
        override val title = "Списки каналов"
        init {
            list.items = Options.LISTS.map { Row(listOf(it.title, it.values[it.def]), it) }
            list.sel = 1
        }
    }
    private val display = Bitmap.createBitmap(1920,1080,Bitmap.Config.ARGB_8888)
    private val report = StringBuilder()
    private var frames = 0
    private val gallerySkins = listOf("Crystal", "Premiere", "Mosaic", "Deck", CLASSIC_SKIN)

    /** --es audit dream-fhd. Exercise the XML renderer, including cursor detail and remote hints. */
    fun captureDreamFhd(gallery: Scr) {
        output.mkdirs()
        val result = File(output, "dream-fhd.txt")
        result.delete()
        val channelsPage = object : Scr("ChannelSelection") {
            override val title = "Все каналы"
            override val hint = "► Программа    ◄ Категории    ОК держать — действия"
            init {
                list.items = this@StudioAudit.channels.map { Row(emptyList(), it) }
                list.sel = 4
            }
            override fun source(n: String) = src()
            override fun text(n: String) = when (n) {
                "key_red" -> "Программа"
                "key_yellow" -> "Действия"
                "key_blue" -> "Категории"
                else -> null
            }
        }
        val bar = object : InfoBar("InfoBar") {
            override fun text(n: String) = Options.COLORS.firstOrNull { "key_" + it.key == n }?.let { it.values[it.def] }
        }
        val guide = object : Scr("EPGSelection") {
            override val title = channel.name
            override val schedule = true
            val film = events[6].let { Event(it.start, it.end, "Художественный фильм «Большое путешествие на север»", it.desc) }
            init {
                val time = osd.displayTime
                list.items = events.map {
                    val e = if (it === events[6]) film else it
                    Row(listOf(time.day(e.start), time.hm(e.start), (if (e.start < t) "● " else "") + e.title), e)
                }
                list.sel = 6
            }
            override fun source(n: String) = Src(channel, film)
            override fun text(n: String) = when (n) {
                "key_red" -> "По алфавиту"
                "key_green" -> ""
                "key_yellow" -> "Список каналов"
                "key_blue" -> "Категории"
                else -> null
            }
        }
        val setup = object : Scr("Setup") {
            override val title = optionScreen.title
            init {
                list.items = optionScreen.list.items
                list.sel = Options.LISTS.indexOfFirst { it.key == "rows" }
            }
            override fun text(n: String) = when (n) {
                "key_red" -> "Закрыть"
                "key_green" -> "Изменить"
                "description" -> (list.cur?.data as? Opt)?.hint
                else -> null
            }
        }
        // A visible generic badge here would mean the native skin row has been bypassed.
        status = listOf(Triple("UNEXPECTED", 9, true))
        channels.forEach { it.epgId = it.name }
        val jobs = mutableListOf<() -> Unit>()
        osd.useSkin(Skin("Default-FHD", store))
        for (size in 70..130 step 10) for (mode in 0..2) jobs.add {
            osd.look.apply {
                font = Look.BASE * size / 100
                logos = mode
                noButtons = mode != 0
                side = if (mode == 2) 2 else 0
                rows = if (mode == 2) 12 else 0
                gap = if (mode == 2) 6 else 0
                this.bar = mode != 2
            }
            osd.relayout()
            for (s in listOf(channelsPage, bar)) {
                val id = "Default-FHD-$size-$mode-${s.name}"
                val ink = shot(s, size, mode, id, save = mode != 2 || s.channels)
                if (s.channels) {
                    if (mode == 0 && size == 100) check(s.list.rows == 16) { "$id row count" }
                    if (mode == 2) check(s.list.rows == 12) { "$id explicit row count" }
                    val percentages = ink.filter { it.second.endsWith('%') }
                    check(percentages.size == if (mode == 2) 0 else s.list.rows) { "$id percentages" }
                    check(ink.any { (b, text) -> text == channel.name && b.top < 250 &&
                        (if (mode == 2) b.right < 600 else b.left > 1300) }) { "$id details" }
                } else {
                    check(ink.any { it.second == events[6].title } && ink.any { it.second == events[7].title }) { "$id now/next" }
                    check(ink.any { it.second == "1920×1080" } && ink.any { it.second == "6,4 Мбит/с" })
                    checkDreamIcons(size)
                }
                check(ink.any { it.second == "Категории" } == (mode == 0)) { "$id remote labels" }
            }
            if (mode == 0) {
                val ink = shot(guide, size)
                check(ink.any { (b, text) -> b.left > 1300 && text.endsWith("север»") }) { "guide $size: clipped film title" }
                shot(settingsScreen, size)
                check(shot(setup, size).any { it.second == "Меньше строк — крупнее шрифт" }) { "setup $size: missing hint" }
            }
        }
        // The layout is cached. State changes must still light and dim the same slots.
        val recording = "Запись " + osd.displayTime.day(yesterday.start)
        val recordingBar = object : InfoBar("InfoBar") {
            override val hint get() = if (osd.look.digits) "STOP / 8 — вернуться в эфир" else "Меню → Прямой эфир"
            override fun text(n: String) = if (n == "speed") "Пауза" else bar.text(n)
        }
        for (size in 70..130 step 10) for (keys in 0..3) jobs.add {
            val colors = keys and 2 != 0
            osd.look.apply {
                font = Look.BASE * size / 100
                noButtons = !colors
                digits = keys and 1 != 0
                side = 0; rows = 0; gap = 0; logos = 1; this.bar = true
            }
            osd.relayout()
            dreamRecording = true
            dreamSD = false
            val id = "Default-FHD-$size-remote-$keys"
            for (s in listOf(channelsPage, guide, setup, recordingBar)) {
                val boxes = shot(s, size, keys, "$id-${s.name}", save = s.bar && size == 130 || keys == 3 && s.channels)
                check(videoRect == null) { "$id unexpected miniature video" }
                val labels = boxes.map { it.second }
                check((s.text("key_red") in labels) == colors) { "$id ${s.name}: color captions" }
                if (s.hint.isNotEmpty()) check((s.hint in labels) == !colors) { "$id ${s.name}: hint" }
                if (!s.bar) continue
                check(listOf(recording, "3840×2160", "128,5 Мбит/с").all { it in labels }) { "$id $labels" }
                check("UNEXPECTED" !in labels && "Пауза" !in labels)
                checkDreamIcons(size)
            }
            dreamRecording = false
            dreamSD = true
            val sd = shot(bar, size, keys, "$id-SD", save = false).map { it.second }
            check("720×576" in sd && recording !in sd && sd.none { "Мбит" in it })
            checkDreamIcons(size)
            dreamSD = false
        }
        jobs.add { checkGallery(gallery, "Default-FHD") }
        val handler = Handler(Looper.getMainLooper())
        fun run(i: Int) {
            if (i == jobs.size) {
                result.writeText("frames=$frames\n$report")
                display.recycle()
                return
            }
            try { jobs[i]() } catch (e: Exception) { report.append("ERROR $i $e\n") }
            handler.post { run(i + 1) }
        }
        run(0)
    }

    private fun checkDreamIcons(size: Int) {
        val k = maxOf(1f, osd.look.font / Look.BASE)
        val top = 1050 - (225 * k).toInt()
        // Empty margins beside the logo, programme rows, format icons and remote hints.
        // All must look like the Dreambox graphic over black even on our bright backdrop.
        for ((x,y) in listOf(1909 to 55, 12 to 104, 1909 to 144, 12 to 208)) {
            val pixel = display.getPixel(x, top + (y*k).toInt())
            check(Color.red(pixel) in 9..13 && Color.green(pixel) in 20..24 && Color.blue(pixel) in 48..53) {
                "$size background leak at $x,$y: ${Integer.toHexString(pixel)}"
            }
        }
        fun bright(x: Int, y: Int = 40, w: Int = 74, h: Int = 35): Boolean {
            for (j in top + (y*k).toInt() until top + ((y+h)*k).toInt())
                for (i in x until x+w) {
                    val pixel = display.getPixel(i,j)
                    if (Color.red(pixel) > 200 && Color.green(pixel) > 180) return true
                }
            return false
        }
        val actual = listOf(bright(1522), bright(1597), bright(1677), bright(1752, w=79), bright(1832), bright(944,17,28,30))
        check(actual == listOf(dreamRecording, !dreamSD, false, !dreamSD, dreamRecording, dreamRecording)) {
            "$size recording=$dreamRecording sd=$dreamSD indicators=$actual"
        }
    }

    // Same three inputs as tools/audit.py, without depending on a running subscription.
    fun capturePreviews() {
        output.mkdirs()
        try {
            for (name in gallerySkins) {
                osd.useSkin(Skin(name,store))
                osd.look.apply {
                    font = Look.BASE
                    logos = if (name == CLASSIC_SKIN) 1 else 2
                    noButtons = osd.design?.tiled == true
                    digits = name == CLASSIC_SKIN
                }
                for ((part, screen) in listOf("none" to null, "list" to listScreen, "bar" to InfoBar("InfoBar"))) {
                    osd.stack.clear()
                    if (screen != null) osd.stack.add(screen)
                    osd.update()
                    render(screen != null)
                    File(output, "$name.3.$part.png").outputStream().use {
                        check(display.compress(Bitmap.CompressFormat.PNG, 100, it))
                    }
                }
            }
            File(output,"report.txt").writeText("")
            File(output,"done").writeText(gallerySkins.size.toString())
        } finally {
            display.recycle()
        }
    }

    private fun render(withScreen: Boolean = true): Boolean {
        val c = Canvas(display)
        c.drawPaint(Paint().apply {
            shader = android.graphics.LinearGradient(0f,0f,1920f,1080f,
                intArrayOf(0xff132547.toInt(),0xff446c93.toInt(),0xffb67d65.toInt(),0xff103955.toInt()),
                null, android.graphics.Shader.TileMode.CLAMP)
        })
        val center = display.getPixel(1520,320)
        if (withScreen) {
            c.saveLayer(null,null)
            osd.draw(c)
            c.restore()
        }
        return center == display.getPixel(1520,320)
    }

    // Load the shipped image via the real selector and check its lower strip on the final canvas.
    private fun checkGallery(gallery: Scr, name: String) {
        osd.useSkin(Skin(name, store))
        osd.look.apply { font = Look.BASE; side = 0 }
        gallery.list.sel = gallery.list.items.indexOfFirst { it.data == name }.also { check(it >= 0) }
        osd.stack.clear()
        osd.stack.add(gallery)
        osd.update()
        val image = checkNotNull(gallery.image("preview")) { "$name: no preview" }
        // Check the actual selector (including its cached selection) independently of the layout.
        val expected = osd.context.assets.open("skins/$name/prev.png").use { BitmapFactory.decodeStream(it) }
        check(expected != null && image.sameAs(expected)) { "$name: wrong picker asset" }
        expected.recycle()
        val listEnd = image.width * 9 / 16
        val bar = listEnd + 12
        check(image.height - bar >= image.width / 10) { "$name: missing playback bar" }
        render()
        val box = if (name == CLASSIC_SKIN) {
            val x = ClassicLayout(1f, false, 0, 0).detailX
            Rect(x, 100, x + 768, 975)
        } else if (name == "Default-FHD") {
            Rect(650, 130, 1840, 992) // XML skin selector in Osd.gallery
        } else StudioMenuLayout.video.run { Rect(x, y, right, bottom) }
        val k = minOf(box.width().toFloat()/image.width, box.height().toFloat()/image.height)
        // Classic uses an odd-height rectangle. Rounding its centre before scaling shifts
        // every text edge by half a pixel compared with the bitmap at the picker position.
        val x0 = box.exactCenterX() - image.width*k/2
        val y0 = box.exactCenterY() - image.height*k/2
        val divider = (y0 + (listEnd + 6)*k).toInt()
        val px = (x0 + 2).toInt() until (x0 + image.width*k - 2).toInt()
        check(px.all { Color.green(display.getPixel(it, divider)) < 24 }) { "$name: missing divider" }
        val bottom = (y0 + image.height*k).toInt()
        // Compare both parts on the final screen. Dense edges alone would pass for a cropped
        // or repeated list, a stretched half-bar or the correct bitmap hidden behind another one.
        val reference = Bitmap.createBitmap(box.width(),box.height(),Bitmap.Config.ARGB_8888)
        val canvas = Canvas(reference)
        canvas.drawBitmap(image, null, android.graphics.RectF(x0-box.left, y0-box.top,
            x0-box.left + image.width*k, y0-box.top + image.height*k), Paint(Paint.FILTER_BITMAP_FLAG))
        fun compare(part: String, from: Int, to: Int) {
            var count = 0
            var bad = 0
            for (y in from + 2 until to - 2 step 2) for (x in px step 2) {
                val a = display.getPixel(x,y)
                val b = reference.getPixel(x-box.left,y-box.top)
                if (kotlin.math.abs(Color.red(a)-Color.red(b)) + kotlin.math.abs(Color.green(a)-Color.green(b)) +
                    kotlin.math.abs(Color.blue(a)-Color.blue(b)) > 36) bad++
                count++
            }
            check(count > 0 && bad * 100 < count) { "$name: $part mismatch ($bad/$count)" }
        }
        try {
            compare("channel list", y0.toInt(), (y0 + listEnd*k).toInt())
            compare("playback bar", (y0 + bar*k).toInt(), bottom)
        } finally { reference.recycle() }
        val edges = ((y0 + bar*k).toInt() until bottom).sumOf { y ->
            px.count { x ->
                kotlin.math.abs(Color.green(display.getPixel(x,y)) - Color.green(display.getPixel(x-1,y))) > 50
            }
        }
        check(edges > px.count()) { "$name: blank or clipped playback bar" }
        File(output, "$name-gallery.png").outputStream().use { display.compress(Bitmap.CompressFormat.PNG,100,it) }
    }

    fun start(gallery: Scr) {
        output.mkdirs()
        File(output, "studio.txt").delete()
        val jobs=ArrayList<() -> Unit>()
        for (skin in listOf("Crystal","Premiere","Mosaic","Deck")) {
            jobs.add { osd.useSkin(Skin(skin,store)) }
            for (percent in 70..130 step 10) jobs.add {
                osd.look.apply {
                    font=Look.BASE*percent/100
                    logos=2
                    side=if(percent==80)2 else 0
                    digits=false
                    noButtons=osd.design!!.tiled
                }
                for (s in listOf(listScreen,guideScreen,InfoBar("InfoBar"),settingsScreen,optionScreen)) shot(s,percent)
                for (mode in 0..3) {
                    osd.look.digits = mode and 1 != 0
                    osd.look.noButtons = mode and 2 == 0
                    shot(categoryScreen, percent, mode)
                }
            }
        }
        for (name in gallerySkins) jobs.add { checkGallery(gallery, name) }
        val handler=Handler(Looper.getMainLooper())
        fun run(i:Int) {
            if(i==jobs.size) {
                File(output,"studio.txt").writeText("frames=$frames\n$report")
                display.recycle()
                return
            }
            try { jobs[i]() } catch(e:Exception) { report.append("ERROR $i $e\n") }
            handler.post { run(i+1) }
        }
        run(0)
    }

    private var videoRect: Rect? = null
    private fun shot(screen: Scr, percent: Int, mode: Int = 0,
                     id: String = "${osd.skin.name}-$percent-" + if (screen.categories) "categories-$mode" else screen.name,
                     save: Boolean = !screen.categories || mode == 0): List<Pair<Rect, String>> {
        osd.stack.clear()
        if (screen.categories) osd.stack.add(listScreen)
        osd.stack.add(screen)
        osd.onPig = { videoRect = it }
        osd.update()
        val boxes=mutableListOf<Pair<Rect,String>>()
        osd.probe = { bounds, text, _, _, _, _ ->
            if (bounds.left<0 || bounds.top<0 || bounds.right>1920 || bounds.bottom>1080)
                report.append("$id edge $bounds $text\n")
            for ((before,s) in boxes) {
                val r=Rect(bounds)
                if (r.intersect(before) && r.width()>3 && r.height()>3)
                    report.append("$id overlap $r $s | $text\n")
            }
            boxes.add(bounds to text)
        }
        val centerClear = try { render() } finally { osd.probe = null }
        check(boxes.isNotEmpty())
        if (screen.categories) {
            check(videoRect == Rect(1170,123,1870,517) && centerClear) { "$id video hidden" }
            check(boxes.any { (b,s) -> b.right < 1140 && s == "Общественные" }) { "$id missing selection" }
            check(boxes.any { (b,s) -> b.left > 1150 && b.top > 600 && s == "Общественные" }) { "$id missing heading" }
            check(boxes.any { (b,s) -> b.left > 1150 && b.top > 685 && s.isNotBlank() && b.bottom < 960 }) { "$id missing help" }
        }
        frames++
        if (percent in listOf(70, 100, 130) && save)
            File(output,"$id.png").outputStream().use { display.compress(Bitmap.CompressFormat.PNG,100,it) }
        return boxes
    }
}
