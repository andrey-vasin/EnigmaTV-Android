package ru.e2tv

import android.content.Context
import android.graphics.Bitmap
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
        "Матч ТВ", "Пятый канал", "СТС", "РЕН ТВ", "МУЗ-ТВ", "ТНТ", "Пятница!", "ТВ-3", "Россия 24", "Домашний")
    private val titles = listOf("Время", "Вести. Местное время", "Детектив на все руки", "Один за всех",
        "Северное сияние", "Футбол. Обзор тура", "След. Тайна озера", "Ёлки 9", "К звёздам",
        "Народное диско", "По-братски", "Чёрный список", "Невский", "Факты", "Вероника")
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
    override fun src() = Src(channel,events[6],events[7],events.subList(7,9))
    override fun info(what:String) = false
    override fun detail(what:String) = when(what) {
        "Bitrate" -> "6,4 Мбит/с"
        "VideoCodec" -> "H.264"
        "AudioCodec" -> "AAC 2.0"
        else -> ""
    }
    override val archive:LongArray? = null
    override val seekPreview:SeekPreview? = null
    override val videoSize = 1920 to 1080
    override fun isFav(ch:Channel) = false
    override fun protectedChannel(ch:Channel) = false
    override fun number(ch:Channel) = ch.num
    override val longest = 2
    override fun badges() = emptyList<Triple<String,Int,Boolean>>()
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

    fun start() {
        output.mkdirs()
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
    private fun shot(screen: Scr, percent:Int, mode:Int = 0) {
        osd.stack.clear()
        if (screen.categories) osd.stack.add(listScreen)
        osd.stack.add(screen)
        osd.onPig = { videoRect = it }
        osd.update()
        val id="${osd.skin.name}-$percent-" + if (screen.categories) "categories-$mode" else screen.name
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
        val c=Canvas(display)
        c.drawPaint(Paint().apply {
            shader = android.graphics.LinearGradient(0f,0f,1920f,1080f,
                intArrayOf(0xff132547.toInt(),0xff446c93.toInt(),0xffb67d65.toInt(),0xff103955.toInt()),
                null, android.graphics.Shader.TileMode.CLAMP)
        })
        val center = display.getPixel(1520,320)
        c.saveLayer(null,null)
        osd.draw(c)
        c.restore()
        check(boxes.isNotEmpty())
        if (screen.categories) {
            check(videoRect == Rect(1170,123,1870,517) && center == display.getPixel(1520,320)) { "$id video hidden" }
            check(boxes.any { (b,s) -> b.right < 1140 && s == "Общественные" }) { "$id missing selection" }
            check(boxes.any { (b,s) -> b.left > 1150 && b.top > 600 && s == "Общественные" }) { "$id missing heading" }
            check(boxes.any { (b,s) -> b.left > 1150 && b.top > 685 && s.isNotBlank() && b.bottom < 960 }) { "$id missing help" }
        }
        frames++
        if (screen.channels && percent==100)
            File(output,"preview-${osd.skin.name}.png").outputStream().use {
                val thumbnail=Bitmap.createScaledBitmap(display,768,432,true)
                thumbnail.compress(Bitmap.CompressFormat.PNG,100,it)
                thumbnail.recycle()
            }
        if(percent in listOf(70,100,130) && (!screen.categories || mode == 0))
            File(output,"$id.png").outputStream().use { display.compress(Bitmap.CompressFormat.PNG,100,it) }
    }
}
