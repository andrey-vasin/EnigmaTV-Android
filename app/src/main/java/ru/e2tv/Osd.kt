package ru.e2tv

import android.content.Context
import android.graphics.Bitmap
import android.graphics.Typeface
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.LinearGradient
import android.graphics.Paint
import android.graphics.PorterDuff
import android.graphics.PorterDuffXfermode
import android.graphics.Rect
import android.graphics.RectF
import android.graphics.Shader
import android.os.Build
import android.text.Layout
import android.text.StaticLayout
import android.text.TextPaint
import android.text.TextUtils
import android.view.View
import java.util.Calendar
import kotlin.math.abs
import kotlin.math.cos
import kotlin.math.max
import kotlin.math.min
import kotlin.math.sin

/** Fixed-width bitrate badge. No number means unknown bitrate. */
const val RATE = " Мбит"

/** Channel and program data supplied as Service / Event / ServiceEvent in Enigma2. */
class Src(val ch: Channel?, val ev: Event?, val next: Event? = null, val more: List<Event> = emptyList())

/** On-screen list. */
class ListModel {
    var items: List<Row> = emptyList()
        set(v) { field = v; sel = sel.coerceIn(0, max(0, v.size - 1)) }
    var sel = 0
    var top = 0
    var rows = 1
    fun move(d: Int, wrap: Boolean) {
        if (items.isEmpty()) return
        val n = sel + d
        sel = if (wrap) ((n % items.size) + items.size) % items.size else n.coerceIn(0, items.size - 1)
    }
    val cur get() = items.getOrNull(sel)
}

/** Row with cols for templates and remaining fields for channel lists. */
class Row(val cols: List<String>, val data: Any? = null, val mark: Boolean = false, val enabled: Boolean = true)

/** Screen name in skin.xml and data for its elements. */
abstract class Scr(val name: String) {
    open val title = ""
    open val moveLegend: Scr? get() = null
    val list = ListModel()

    // Skin window type. Special renderers check these flags instead of comparing names.
    /** Selection popup sized by row count over the parent window. */
    val dialog get() = name == "ChoiceBox" || this is PinScreen
    /** Channel rows include number, logo and program progress. */
    val channels get() = name == "ChannelSelection"
    val menuPage get() = name == "Menu" || name == "Setup" || gallery || categories
    // Category selection is a full page in the four Studio skins, even under an action popup.
    val studioPage get() = !overlay && (!dialog || categories)
    /** Guide with day, time and title. */
    val guide get() = name == "EPGSelection"
    /** Info bar scales with font size and replaces skin badges with app badges. */
    val bar get() = name == "InfoBar"

    open val directionLinks = false
    open fun textForWatch() = "Смотреть"
    open fun text(n: String): String? = null
    open fun source(n: String): Any? = null
    open fun image(n: String): Bitmap? = null
    open fun key(code: Int): Boolean = false
    open fun long(): Boolean = false
    /** List selection changed. */
    open fun moved() {}
    open fun closed() {}
    open val categories = false
    open val schedule = false
    open val side = false
    open val canShuffle get() = false
    /** Transparent overlay allows channel switching. */
    open val overlay = false
    /** Прозрачный слой, который всё же первым получает кнопки пульта. */
    open val remote = false
    /** Подсказка вместо цветных кнопок — для пульта без них. */
    open val hint = ""
    /** Virtual D-pad in up, left, OK, right, down order. */
    open val cells: List<String>? = null
    /** Seek dialog with large text and explanation. */
    open val big: Pair<String, String>? = null
    /** List on left, large preview on right (skin selection). */
    open val gallery = false
    /** Long description scroll offset in lines. */
    var scroll = 0
}

/** User appearance settings. */
class Look {
    var font = BASE         // Text scale relative to skin
    var rows = 0            // Channel and guide row count, 0 for skin default
    var logos = 0           // List logos, 0 off, 1 square, 2 wide
    var archive = true      // Mark catch-up channels
    var digits = true
    var noButtons = true    // Remote without color keys
    var num = true          // Channel row content
    var prog = true
    var bar = true
    var scrollbar = true
    var pig = true          // Shrink video into skin viewport
    var side = 0
    var gap = 0
    var description = true
    var dark = 0            // 1 darker window background, 2 black

    companion object {
        /** Skins assume close viewing. 100% in settings is 1.3 times the skin size. */
        const val BASE = 1.3f
    }
}

/** Предпросмотр перемотки поверх шкалы: доля пути, целевое время и накопленный сдвиг. */
data class SeekPreview(val fraction: Float, val target: String, val offset: String)

/** Сведения для источников session.* */
interface Session {
    val channel: Channel?
    fun src(): Src
    fun info(what: String): Boolean
    fun detail(what: String): String
    val archive: LongArray?     // позиция, длина, сек
    val seekPreview: SeekPreview?
    fun picon(ch: Channel): Bitmap?
    /** Channel video dimensions. */
    val videoSize: Pair<Int, Int>?
    fun rowEvent(ch: Channel): Event?
    fun isFav(ch: Channel): Boolean
    fun protectedChannel(ch: Channel): Boolean
    /** Channel number within open category. */
    fun number(ch: Channel): Int
    /** Category size determines number column width. */
    val longest: Int
    /** Info badges with text, priority and highlighting. */
    fun badges(): List<Triple<String, Int, Boolean>>
}

class Osd(ctx: Context, private val session: Session) : View(ctx) {
    lateinit var skin: Skin
    val stack = ArrayList<Scr>()
    val look = Look()
    var message: String? = null
    /** Show channel errors only during viewing to keep windows visible. */
    var trouble: String? = null
    var subScale = 1f
    var subColor = Color.WHITE
    var subFamily = 0
    var subStroke = 2
    var subBackground = 0
    var subtitle = ""
    var subtitleImage: Bitmap? = null
    /** Video rectangle in skin coordinates or null for full screen. */
    var onPig: ((Rect?) -> Unit)? = null
    var onScreenChanged: (() -> Unit)? = null

    private val tp = TextPaint(Paint.ANTI_ALIAS_FLAG or Paint.SUBPIXEL_TEXT_FLAG)
    private val p = Paint(Paint.FILTER_BITMAP_FLAG or Paint.ANTI_ALIAS_FLAG)
    private val clear = Paint().apply { xfermode = PorterDuffXfermode(PorterDuff.Mode.CLEAR) }
    val displayTime = DisplayTime()
    private val now get() = ru.e2tv.now

    // --- layout -------------------------------------------------------

    private class El(val n: Node, val r: Rect, val z: Int, val tall: Boolean = false) {
        /** Parse converter types and arguments once for reuse across frames. */
        val conv = n.all("convert").map { it["type"].orEmpty() to it.text.trim() }
        /** Light background under the element. */
        var light = false
        val colorKey = n["pixmap"]?.let { COLOR_KEY.containsMatchIn(it) } == true
    }
    private class Layout2(val win: Rect, val els: List<El>, val pig: Rect?)
    private val cache = HashMap<String, Layout2>()

    /** Recalculate layout after appearance changes (font or buttons). */
    fun relayout() { cache.clear(); layouts.clear(); invalidate() }

    private var tall = false

    fun useSkin(s: Skin) { skin = s; cache.clear(); layouts.clear(); pig = Rect(-1, -1, -1, -1); invalidate() }

    // Default-FHD already specifies the full 1080p type sizes. Other converted skins
    // retain the established enlargement, including custom skins installed by users.
    private val xmlScale get() = if (skin.nativeMetrics) look.font / Look.BASE else look.font

    private fun layout(scr: Scr): Layout2? {
        cache[scr.name]?.let { return it }
        val n = skin.screens[scr.name] ?: return null
        val sz = (n["size"] ?: "${skin.width},${skin.height}").split(',')
        val w = extent(sz[0], skin.width); val h = extent(sz.getOrNull(1), skin.height)
        val ps = (n["position"] ?: "center,center").split(',')
        val x = coord(ps[0], skin.width, w); val y = coord(ps.getOrNull(1), skin.height, h)
        val els = ArrayList<El>()
        place(n, 0, 0, w, h, els, scr, 0)
        tidy(els, scr.bar)
        if (scr.bar && !n.flag("nativeStatus")) icons(els, w)
        markLight(els)
        els.sortBy { it.z }                                    // Stable sort preserves XML order
        if (scr.bar && xmlScale > 1f) return grow(els, x, y, w, h).also { cache[scr.name] = it }
        if (scr.channels && look.side != 0) {
            // Moving the list must not change the reference rectangle for the following labels.
            val block = els.filter(::isList).maxByOrNull { it.r.width() * it.r.height() }?.r?.let { Rect(it) }
            if (block != null && block.width() < w * 4 / 5 && (block.centerX() < w / 2) != (look.side == 1)) {
                // Swap columns as units. Do not mirror text, logos, or the footer.
                val left = block.centerX() < w / 2
                val dx = if (left) w - block.right - block.left else -block.left + w - block.right
                for (e in els) {
                    val r = e.r
                    if (r.width() > w * 4 / 5 || r.bottom <= block.top || r.top >= block.bottom) continue
                    if (e.n.tag == "eLabel" && r.width() <= 2 && r.height() >= block.height() / 2) r.offset(w - r.right - r.left, 0)
                    else if (r.centerX() in block.left..block.right) r.offset(dx, 0)
                    else r.offset(if (left) -block.right else w - block.left, 0)
                }
            }
        }
        val pr = els.firstOrNull { it.n["render"] == "Pig" }?.r?.let { Rect(it).apply { offset(x, y) } }
        return Layout2(Rect(x, y, x + w, y + h), els, pr).also { cache[scr.name] = it }
    }

    /** Keep program title clear of minutes and clock clear of seconds. */
    private fun tidy(els: MutableList<El>, bar: Boolean) {
        val k = min(xmlScale, 1.7f)
        for (e in els) if (e.conv.any { it.first == "EventName" } && e.r.height() < 140) for (o in els) {
            if (o === e || o.n["render"] != "Label" || o.conv.none { it.first == "EventTime" } || o.r.centerY() !in e.r.top..e.r.bottom || o.r.left <= e.r.left) continue
            val left = if (o.n["halign"] == "right") o.r.right - (skin.font(o.n["font"]).size * k * 4.2f).toInt() else o.r.left
            if (left <= e.r.left + 200) continue
            if (left < e.r.right && left > e.r.left + 200) e.r.right = left - 14
        }
        // Date may expand right up to its neighbor
        for (e in els) if (e.n["source"] == "global.CurrentTime" && e.n["halign"] != "right" && e.n["halign"] != "center" && e.conv.any { "%A" in it.second || "Date" in it.second }) {
            val next = els.filter { o -> o !== e && o.n["pixmap"] == null && o.r.left >= e.r.right - 4 && o.r.top < e.r.bottom && o.r.bottom > e.r.top }.minOfOrNull { it.r.left } ?: skin.width
            e.r.right = min(max(e.r.right, next - 12), e.r.left + (e.r.width() * 1.7f).toInt())
        }
        if (!bar) return
        val sec = els.firstOrNull { e -> e.conv.any { it.first == "ClockToText" && it.second.endsWith("%S") && "%H" !in it.second } } ?: return
        val clock = els.firstOrNull { e -> e !== sec && e.n["source"] == "global.CurrentTime" && e.conv.none { "Date" in it.second || "%d" in it.second } && e.r.left < sec.r.left && e.r.centerY() in sec.r.top - 30..sec.r.bottom + 30 } ?: return
        // Left-aligned clock has no room to grow next to seconds
        if (clock.n["halign"] != "right" && sec.r.left - clock.r.left < skin.font(clock.n["font"]).size * k * 2.7f) { els.remove(sec); els.removeAll { it.n["text"]?.trim() == ":" } }
    }

    /** Replace irrelevant skin badges (teletext, encryption, HbbTV…) with resolution, bitrate and audio. */
    private fun icons(els: MutableList<El>, w: Int) {
        val old = els.filter { e -> e.n["pixmap"]?.let { ICON.containsMatchIn(it) } == true }
        val artwork = SkinStatus(old.mapNotNull { it.n["pixmap"] },
            hasSize = els.any { it.n["render"] == "VideoSize" ||
                it.n["render"] == "Label" && it.conv.any { c -> c.second in setOf("VideoWidth", "ResolutionString") } },
            hasGroup = els.any { e -> e.n["render"] == "Label" && e.conv.any {
                it.first == "ServiceName" && it.second == "Provider" ||
                    it.first == "TransponderInfo" || it.first == "ServiceOrbitalPosition"
            } })
        // A skin-defined slot takes precedence over free space inferred from satellite icons.
        els.firstOrNull { it.n["name"] == "e2_badges" }?.let {
            it.n.status = artwork
            els.removeAll(old)
            return
        }
        fun isName(e: El) = e.conv.any { it.first == "ServiceName" && it.second.startsWith("Name") }
        val row = old.groupBy { it.r.centerY() / 24 }.maxByOrNull { g -> g.value.map { it.r.left }.distinct().size }?.value
        // Without badges align the row with the channel name
        val y = row?.map { it.r.centerY() }?.average()?.toInt() ?: els.firstOrNull(::isName)?.r?.centerY() ?: return
        els.removeAll(old)
        // Occupied space at this height. Channel name rarely uses its whole allocation
        val k = min(look.font, 1.7f)
        val busy = els.filter { e -> e.r.top < y + 14 && e.r.bottom > y - 14 && e.r.width() < w * 2 / 3 && (e.n["render"] in BUSY || e.n["pixmap"] != null || e.n.tag == "eLabel" && !e.n["text"].isNullOrBlank()) }.map { e ->
            val est = (skin.font(e.n["font"]).size * k * 0.56f * (if (isName(e)) 18 else if (e.conv.any { "%d" in it.second || "Date" in it.second }) 13 else 9)).toInt()
            if (e.n["render"] == "Label" && e.r.width() > est) when (e.n["halign"]) { "right" -> e.r.right - est to e.r.right; "center" -> e.r.centerX() - est / 2 to e.r.centerX() + est / 2; else -> e.r.left to e.r.left + est } else e.r.left to e.r.right
        }.sortedBy { it.first }
        val back = els.filter { e -> (e.n.tag == "ePixmap" || e.n.tag == "eLabel") && e.r.width() > w / 2 && e.r.top <= y && e.r.bottom >= y }.maxByOrNull { it.r.width() }?.r
        val start = max(back?.left ?: 0, 0) + 40; val end = min(back?.right ?: w, w) - 40
        var best = 0 to 0
        if (row != null) {
            // Skin badge area extends left to the channel name if on the same row
            var a = row.minOf { it.r.left }; var b = row.maxOf { it.r.right }
            val onRow = busy.filter { it.first < a }.maxOfOrNull { it.second }
            if (els.any { isName(it) && it.r.top < y + 14 && it.r.bottom > y - 14 && it.r.left < a }) a = onRow ?: a else if (b - a < 260) a = max(onRow ?: start, b - 700)
            busy.filter { it.first >= a + 120 && it.first < b + 30 }.minOfOrNull { it.first }?.let { b = min(b, it) }
            busy.filter { it.second in a + 1..b - 160 && it.first < a + 40 }.maxOfOrNull { it.second }?.let { a = it }
            best = a to b
        } else {
            var x = start
            for ((a, b) in busy + (end to end)) { if (a - x > best.second - best.first) best = x to a; x = max(x, b) }
        }
        if (best.second - best.first < 150) return
        els.add(El(Node("widget").apply { attrs["name"] = "e2_badges"; status = artwork }, Rect(best.first + 14, y - 22, best.second - 14, y + 22), 20))
    }

    private fun badges(c: Canvas, n: Node, r: Rect) {
        val h = (r.height() * 0.8f).coerceIn(34f, 44f); val pad = h * 0.30f; val gap = h * 0.2f
        val f = skin.font("Regular;24")
        tp.typeface = f.face; tp.textSize = h * 0.58f; tp.isFakeBoldText = true
        // Skip badges already provided by the skin
        var l = session.badges().filterNot { n.status?.hasSize == true && '×' in it.first || n.status?.hasGroup == true && it.second == 1 }
        val rate = tp.measureText("88,8 Мбит")
        fun w(t: Triple<String, Int, Boolean>) = max(if (t.first.endsWith(RATE)) rate else 0f, tp.measureText(t.first)) + pad * 2
        // Preserve the measured resolution, bitrate and transport state on narrow panels.
        // Never stretch the original skin bitmaps to fill a generic text badge.
        val art = n.status?.active(session::info).orEmpty().mapNotNull { skin.bitmap(it) }
        fun iconWidth(b: Bitmap) = min(h * 3, h * b.width / b.height)
        fun textWidth() = l.sumOf { (w(it) + gap).toDouble() }.toFloat()
        var right = r.right.toFloat()
        val y = r.exactCenterY() - h / 2
        val reserve = l.filter { it.second >= 7 && it.second != 8 }.sumOf { (w(it) + gap).toDouble() }
        val visible = art.takeWhile {
            val width = iconWidth(it)
            if (right - r.left < width + reserve) false
            else { right -= width + gap; true }
        }
        var left = right + gap
        for (b in visible) {
            val width = iconWidth(b)
            fit(c, b, Rect(left.toInt(), y.toInt(), (left + width).toInt(), (y + h).toInt()))
            left += width + gap
        }
        while (l.isNotEmpty() && textWidth() - gap > right - r.left) {
            val least = l.minOf { it.second }
            l = l.filter { it.second != least }
        }
        var x = right - textWidth() + gap
        val fm = tp.fontMetrics
        for (b in l) {
            if (b.first == RATE) { x += w(b) + gap; continue }       // Reserve space for unknown bitrate
            val q = RectF(x, y, x + w(b), y + h)
            p.shader = LinearGradient(0f, y, 0f, y + h, if (b.third) 0xFF1E7FD6.toInt() else 0xFF4A5058.toInt(), if (b.third) 0xFF0A3F7A.toInt() else 0xFF15181C.toInt(), Shader.TileMode.CLAMP)
            c.drawRoundRect(q, 7f, 7f, p); p.shader = null
            p.style = Paint.Style.STROKE; p.strokeWidth = 1.5f; p.color = if (b.third) 0xFF7CC4FF.toInt() else 0xFF6C747E.toInt()
            c.drawRoundRect(q, 7f, 7f, p); p.style = Paint.Style.FILL; p.color = Color.BLACK
            tp.color = Color.WHITE
            val left = q.centerX() - tp.measureText(b.first) / 2
            val base = q.centerY() - (fm.ascent + fm.descent) / 2
            c.drawText(b.first, left, base, tp)
            probe?.let { note(c, b.first, null, left, base, tp.textSize) }
            x += w(b) + gap
        }
        tp.isFakeBoldText = false
    }

    /** Grow the bar upward with larger fonts to preserve visual padding. */
    private fun grow(els: List<El>, x: Int, y: Int, w: Int, h: Int): Layout2 {
        val k = min(xmlScale, 1.7f)
        // On full-screen panels only the bottom section grows upward. Keep corner clock and other elements fixed
        if (h > skin.height / 2) return Layout2(Rect(x, y, x + w, y + h), els.map { e ->
            if (e.r.top < h / 2) e else El(e.n, Rect(e.r.left, h - ((h - e.r.top) * k).toInt(), e.r.right, h - ((h - e.r.bottom) * k).toInt()), e.z, true)
        }, null)
        // Expand time columns rightward and move program title accordingly
        val x0 = els.filter { e -> e.conv.any { it.first == "EventTime" && it.second == "StartTime" } }.minOfOrNull { it.r.left } ?: 0
        val x1 = els.filter { e -> e.conv.any { it.first == "EventName" && it.second == "Name" } }.minOfOrNull { it.r.left } ?: 0
        fun sx(v: Int) = x0 + ((v - x0) * k).toInt()
        // Seconds grow rightward from the frame edge. Shift the whole clock left by that amount
        val sec = els.firstOrNull { e -> e.n["halign"] != "right" && e.conv.any { it.first == "ClockToText" && it.second.endsWith("%S") && "%H" !in it.second } }
        val room = if (sec == null) 0 else ((k - 1) * skin.font(sec.n["font"]).size * 1.45f).toInt()
        val clock = if (sec == null) emptyList() else els.filter { e -> e === sec || e.conv.any { it.first == "ClockToText" } && e.n["source"] == "global.CurrentTime" && abs(e.r.right - sec.r.left) < 16 }
        val out = els.map { e ->
            val r = Rect(e.r.left, (e.r.top * k).toInt(), e.r.right, (e.r.bottom * k).toInt())
            // Keep bars and images aligned with the skin frame
            val words = e.n["pixmap"] == null && e.n["render"] != "Progress"
            if (words && x1 > x0 && e.r.left in x0..x1) { r.left = sx(e.r.left); if (e.r.right <= x1 + 10) r.right = sx(e.r.right) }
            if (e in clock || room > 0 && e.n["source"] == "global.CurrentTime" && clock.any { abs(it.r.left - e.r.right) < 60 && it.r.centerY() in e.r.top..e.r.bottom }) r.offset(-room, 0)
            else if (room > 0 && e.n["name"] == "e2_badges" && clock.any { it.r.left >= e.r.centerX() && it.r.centerY() in e.r.top - 20..e.r.bottom + 20 }) r.right -= room
            El(e.n, r, e.z, true).also { it.light = e.light }
        }
        return Layout2(Rect(x, y + h - (h * k).toInt(), x + w, y + h), out, null)
    }

    private fun place(n: Node, ox: Int, oy: Int, pw: Int, ph: Int, out: MutableList<El>, scr: Scr, depth: Int) {
        for (c in n.children) {
            // conditional elements require a matching source on screen
            if (c["conditional"]?.split(',')?.any { scr.text(it.trim()).isNullOrEmpty() } == true) continue
            when (c.tag) {
                "panel" -> {
                    if (depth > 6) continue
                    val pn = c["name"]
                    if (c["position"] != null && c["size"] != null) {
                        val s = c["size"]!!.split(','); val pw2 = extent(s[0], pw); val ph2 = extent(s.getOrNull(1), ph)
                        val q = c["position"]!!.split(',')
                        val bx = ox + coord(q[0], pw, pw2); val by = oy + coord(q.getOrNull(1), ph, ph2)
                        place(c, bx, by, pw2, ph2, out, scr, depth + 1)
                        pn?.let { skin.screens[it] }?.let { place(it, bx, by, pw2, ph2, out, scr, depth + 1) }
                    } else {
                        place(c, ox, oy, pw, ph, out, scr, depth + 1)
                        pn?.let { skin.screens[it] }?.let { place(it, ox, oy, pw, ph, out, scr, depth + 1) }
                    }
                }
                "widget", "eLabel", "ePixmap" -> {
                    if (dead(c, scr)) continue
                    var w = 0; var h = 0
                    val s = c["size"]?.split(',')
                    if (s != null) { w = extent(s[0], pw); h = extent(s.getOrNull(1), ph) }
                    else skin.bitmap(c["pixmap"])?.let { w = it.width; h = it.height }
                    val q = (c["position"] ?: "0,0").split(',')
                    val x = ox + coord(q[0], pw, w); val y = oy + coord(q.getOrNull(1), ph, h)
                    if (w > 0 && h > 0) out.add(El(c, Rect(x, y, x + w, y + h), c.int("zPosition", 0)))
                }
            }
        }
    }

    /** Skip unsupported elements (tuners, signal, recording). */
    private fun dead(n: Node, scr: Scr): Boolean {
        if (n["source"] in DEAD && n.children.none { it.tag == "convert" && "Invert" in it.text }) return true
        // Clusters of squares are tuner indicators
        if (scr.bar && n.tag == "eLabel" && n["text"].isNullOrEmpty() && n["size"]?.split(',')?.mapNotNull { it.trim().toIntOrNull() }?.let { it.size == 2 && it[0] in 6..18 && it[1] in 6..18 } == true) return true
        return scr.overlay && (n["text"]?.let { SAT_TEXT.matches(it.trim()) } == true && (n["render"] == null || n["render"] == "FixedLabel") || n["pixmap"]?.let { SAT_PIX.containsMatchIn(it) } == true)
    }

    // --- drawing -------------------------------------------------------

    /** Fetch channel and program once per frame for all elements. */
    private var frameSrc = Src(null, null)
    private val classic by lazy { ClassicSkin(this, session) }
    private val studio by lazy { StudioSkin(this, session) }
    internal val design get() = Studio.find(skin.name)
    internal val tiledChannels get() = design?.tiled == true
    internal fun geometry(scr: Scr) = StudioLayout(design!!, look.font / Look.BASE, look.side, look.rows, look.gap, scr.guide)
    private val classicMode get() = skin.name == CLASSIC_SKIN
    internal fun classicTime(t: Long, pattern: String = "%H:%M") = displayTime.strftime(pattern, t)
    internal fun classicDay(t: Long) = displayTime.day(t)
    internal fun classicLocked(c: Channel) = session.protectedChannel(c)
    private val classicSlot = Node("description")
    internal fun classicBody(c: Canvas, scr: Scr, area: Rect, body: String, size: Float, color: Int, src: Src? = null, spacing: Float = 1.45f) {
        if (area.height() <= 0 || body.isBlank()) return
        val font = Skin.Font(skin.font("Regular;28").face, size)
        val auto = if (src == null) null else description(scr, classicSlot, src, body)
        text(c, body, area, font, color, "left", "top", false, if (scr.name == "EventView") scr else null, auto, spacing)
    }
    private val descriptions = DescriptionScroll()
    private val painter = DescriptionPainter(this)
    private data class Description(val screen: Scr, val slot: Node, val channel: Channel?, val start: Long?, val text: String, val bodyStart: Int)

    private fun description(scr: Scr, n: Node, src: Src?, text: String): Description? {
        if ((probe != null && auditTimeMs == null) || scr !== stack.lastOrNull() || !(scr.channels || scr.guide || scr.bar || scr.menuPage && design != null)) return null
        val title = src?.ev?.title
        val bodyStart = if (!title.isNullOrEmpty() && text.startsWith(title + "\n\n")) title.length + 2 else 0
        return Description(scr, n, src?.ch, src?.ev?.start, text, bodyStart)
    }

    private var pig = Rect(-1, -1, -1, -1)
    internal val auditViewport get() = pig.takeUnless { it.isEmpty }?.let { Rect(it) }
    internal var auditTimeMs: Long? = null
    internal var auditIcon: ((Bitmap, Rect) -> Unit)? = null
    internal var auditScroll: ((Int, Int, Boolean) -> Unit)? = null

    private var warm: Scr? = null

    /** Prerender window invisibly for instant opening. */
    fun warm(s: Scr) { warm = s; invalidate() }

    /** The clock is placed against the full video even with a settings page underneath. */
    var clockEditor = false
        set(value) {
            if (value == field) return
            field = value
            update()
        }

    /** Reposition video in the skin viewport on screen change. */
    fun update() {
        val r = if (clockEditor) null else if (design != null) studio.viewport(stack) else if (classicMode) classic.viewport(stack) else stack.lastOrNull { !it.overlay && !it.dialog }?.takeIf { !it.gallery }?.let { s -> layout(s)?.takeIf { !smallMenu(s, it) && !smallEvent(s, it) }?.pig }?.takeIf { look.pig }
        if (r == null && !pig.isEmpty) { pig = Rect(); onPig?.invoke(null) }
        else if (r == null && pig.left == -1) { pig = Rect(); onPig?.invoke(null) }
        else if (r != null && r != pig) { pig = r; onPig?.invoke(r) }
        onScreenChanged?.invoke()
        invalidate()
    }

    override fun onDraw(c: Canvas) {
        if (!::skin.isInitialized) return
        val t0 = System.nanoTime()
        painter.beginFrame()
        descriptions.beginFrame()
        if (stack.isNotEmpty()) frameSrc = session.src()
        c.save()
        c.scale(width / skin.width.toFloat(), height / skin.height.toFloat())
        warm?.let { w ->
            warm = null
            // Alpha 1/255 invisibly preloads images and glyphs on the GPU
            if (stack.all { it.overlay }) { c.saveLayerAlpha(0f, 0f, skin.width.toFloat(), skin.height.toFloat(), 1); safe(c, w); c.restore() }
        }
        if (stack.all { it.overlay }) subtitles(c)
        // Show only the top window to avoid bleed through translucent skins. Selection popups overlay their parent.
        val win = if (design != null) stack.indexOfLast { it.studioPage }
            else stack.indexOfLast { !it.overlay && !it.dialog }
        val dlg = stack.indexOfLast { it.dialog && !it.side }
        for ((i, s) in stack.withIndex()) if (if (s.overlay) i > maxOf(win, dlg) else i == win || i == dlg && dlg > win || s.side && i == stack.lastIndex) {
            // Dim everything behind selection popups for contrast
            if (i == dlg && win >= 0 && !classicMode && design == null) { fill(c, Rect(0, 0, skin.width, skin.height), 0xC4000000.toInt()); probe?.invoke(Rect(), "", "", 0f, "dim", false) }
            safe(c, s)
            if (i == stack.lastIndex) s.moveLegend?.let { safe(c, it) }
        }
        (message ?: trouble?.takeIf { stack.all { it.overlay } })?.let { drawMessage(c, it) }
        c.restore()
        val ms = (System.nanoTime() - t0) / 1000000
        if (ms >= 40) android.util.Log.i("E2TV", "экран ${stack.lastOrNull()?.name} рисовался $ms мс")
    }

    /** Keep playback and controls working on skin rendering failure. */
    private fun safe(c: Canvas, scr: Scr) {
        val n = c.saveCount
        fullVideo = false
        try { draw(c, scr) } catch (e: RuntimeException) {
            if (probe != null) throw e          // Surface errors during audits
            c.restoreToCount(n)
            tall = false; cut = false; probing = null
            android.util.Log.e("E2TV", "окно ${scr.name}, скин ${skin.name}, шрифт ${look.font}", e)
        }
    }

    private fun draw(c: Canvas, scr: Scr) {
        probing = null
        if (scr is PinScreen) return pin(c, scr)
        if (design != null && studio.draw(c, scr, frameSrc, now)) return
        if (classicMode || design != null) {
            classic.draw(c, scr, frameSrc, now)
            return
        }
        if (scr.side) return legend(c, scr)
        scr.cells?.let { return joystick(c, scr, it.map(::tr)) }
        scr.big?.let { return seek(c, scr, it) }
        said.clear()
        if (scr.gallery) return gallery(c, scr)
        if (scr.name == "NumberZap") return number(c, scr)
        // All skins use selection popups with skin frame and height based on row count
        if (scr.dialog) return panel(c, scr, 1000, 800, false)
        val l = layout(scr) ?: return panel(c, scr, 1100, 820, false)
        if (smallMenu(scr, l)) return panel(c, scr, 800, 860, true)
        if (smallEvent(scr, l)) return event(c, scr)
        val n = skin.screens[scr.name]!!
        val win = l.win
        val els = l.els
        fullVideo = !look.pig && (scr.channels || scr.guide || scr.menuPage)
        if (fullVideo) c.drawColor(look.veil) else frame(c, n, win, scr.title)
        c.save(); c.translate(win.left.toFloat(), win.top.toFloat())
        if (!scr.overlay) c.clipRect(0, 0, win.width(), win.height())
        val main = els.filter(::isList).maxByOrNull { it.r.width() * it.r.height() }
        originY = win.top; winW = win.width()
        for (e in els) {
            if (isList(e) && e !== main) continue                      // Unsupported Dreambox submenu
            tall = e.tall; cut = e.conv.any { it.first == "EventName" }; probing = e.n.takeIf { !isList(e) }; el(c, e, scr)
        }
        tall = false; cut = false; probing = null
        if (scr.bar) seekPreview(c, l)
        c.restore()
    }

    private var fullVideo = false
    private var originY = 0
    private var winW = 1920

    /** Main menu fallback for skins allocating too little list space. */
    private fun smallMenu(scr: Scr, l: Layout2) = scr.name == "Menu" &&
        l.els.filter(::isList).maxByOrNull { it.r.width() * it.r.height() }.let { it == null || it.r.width() < 480 || it.r.height() < (if (l.pig != null) 580 else 620) }

    /** Program description fallback for skins allocating only two or three lines. */
    private fun smallEvent(scr: Scr, l: Layout2) = scr.name == "EventView" && l.els.none { it.n["name"] in DESC && it.r.height() >= 320 }

    /** Dedicated program description window. */
    private fun event(c: Canvas, scr: Scr) {
        val r = boxAt(c, Rect(260, 190, 1660, 890), scr.title)
        val face = skin.font("Regular;32").face; val grey = Skin.Font(face, INFO * look.font)
        text(c, listOfNotNull(scr.text("channel"), scr.text("datetime"), scr.text("duration")).joinToString("    "), Rect(r.left + 36, r.top + 24, r.right - 36, r.top + 84), grey, Color.LTGRAY, "left", "center", true)
        text(c, scr.text("FullDescription").orEmpty(), Rect(r.left + 36, r.top + 104, r.right - 36, r.bottom - 84), Skin.Font(face, 30 * look.font), Color.WHITE, "left", "top", false, scr)
        text(c, tr(scr.hint), Rect(r.left + 36, r.bottom - 72, r.right - 36, r.bottom - 16), grey, Color.LTGRAY, "left", "center", true)
    }

    /** Source skin.xml element for row colors and selection background. */
    private fun listNode(): Node = listOf("ChoiceBox", "Menu", "ChannelSelection").firstNotNullOfOrNull { s ->
        var r: Node? = null
        fun walk(n: Node) { for (x in n.children) { if (r == null && (x["name"] == "list" || x["render"] == "Listbox")) r = x; walk(x) } }
        skin.screens[s]?.let(::walk); r
    } ?: PLAIN_LIST

    /** Custom list window inside skin frame. */
    private fun panel(c: Canvas, scr: Scr, w: Int, maxH: Int, left: Boolean) {
        val step = ROW * look.font
        val h = (min(scr.list.items.size, (maxH / step).toInt()).coerceAtLeast(1) * step).toInt() + 26
        val x = if (left) 90 else (skin.width - w) / 2
        val r = boxAt(c, Rect(x, (skin.height - h) / 2, x + w, (skin.height + h) / 2), scr.title)
        originY = 0
        listbox(c, listNode(), Rect(r.left + 12, r.top + 12, r.right - 12, r.bottom - 12), scr)
    }

    /** Override numeric entry popups that may be tiny or transparent in skins. */
    private fun number(c: Canvas, scr: Scr) {
        val r = box(c, 760, 130, 440, tr("Канал"))
        text(c, listOfNotNull(scr.text("number"), scr.text("servicename")).joinToString("  "), r, Skin.Font(skin.font("Regular;40").face, 44 * look.font), Color.WHITE, "center", "center", true)
    }

    /** List on left, large preview on right. */
    private fun gallery(c: Canvas, scr: Scr) {
        val r = boxAt(c, Rect(60, 114, 1860, 1008), scr.title)
        originY = 0
        listbox(c, listNode(), Rect(r.left + 12, r.top + 12, r.left + 562, r.bottom - 12), scr)
        scr.image("preview")?.let { fit(c, it, Rect(r.left + 590, r.top + 16, r.right - 20, r.bottom - 16)) }
    }

    /** Color visible on a dark window. */
    private fun bright(col: Int) = if (Color.red(col) * 3 + Color.green(col) * 6 + Color.blue(col) < 1000) Color.WHITE else col

    private fun isList(e: El) = e.n["render"] == "Listbox" || e.n["name"] in LISTS

    private fun frame(c: Canvas, n: Node, w: Rect, title: String) {
        val noBorder = n["flags"]?.contains("wfNoBorder") == true
        val bg = skin.color(n["backgroundColor"], skin.styleColor("Background", Color.BLACK))
        fill(c, w, if (look.dark < 3) bg else (bg and 0xffffff) or (((look.dark - 3) * 255 / 10) shl 24))
        if (noBorder) return
        if (look.dark in 1..2) fill(c, w, if (look.dark == 1) 0xA0000000.toInt() else Color.BLACK)
        val tl = skin.borderBitmap("bpTopLeft"); val t = skin.borderBitmap("bpTop"); val tr = skin.borderBitmap("bpTopRight")
        val lf = skin.borderBitmap("bpLeft"); val rt = skin.borderBitmap("bpRight")
        val bl = skin.borderBitmap("bpBottomLeft"); val b = skin.borderBitmap("bpBottom"); val br = skin.borderBitmap("bpBottomRight")
        val o = Rect(w.left - (lf?.width ?: 0), w.top - (t?.height ?: 0), w.right + (rt?.width ?: 0), w.bottom + (b?.height ?: 0))
        fun blit(bm: Bitmap?, x: Int, y: Int) { if (bm != null) c.drawBitmap(bm, x.toFloat(), y.toFloat(), p) }
        fun tile(bm: Bitmap?, x0: Int, y0: Int, x1: Int, y1: Int) {
            if (bm == null || x1 <= x0 || y1 <= y0) return
            c.save(); c.clipRect(x0, y0, x1, y1)
            var y = y0
            while (y < y1) { var x = x0; while (x < x1) { blit(bm, x, y); x += bm.width }; y += bm.height }
            c.restore()
        }
        blit(tl, o.left, o.top); blit(tr, o.right - (tr?.width ?: 0), o.top)
        tile(t, o.left + (tl?.width ?: 0), o.top, o.right - (tr?.width ?: 0), w.top)
        blit(bl, o.left, o.bottom - (bl?.height ?: 0)); blit(br, o.right - (br?.width ?: 0), o.bottom - (br?.height ?: 0))
        tile(b, o.left + (bl?.width ?: 0), w.bottom, o.right - (br?.width ?: 0), o.bottom)
        val y0 = o.top + (tl?.height ?: 0); val y1 = o.bottom - (bl?.height ?: 0)
        tile(lf, o.left, y0, w.left, y1); tile(rt, w.right, y0, o.right, y1)
        // Consistent title height capped by allocated skin header
        val f0 = skin.font(skin.titleFont)
        val f = Skin.Font(f0.face, min(30 * look.font, max(f0.size, (w.top - o.top - skin.titleY) * 0.8f)))
        text(c, title, Rect(o.left + skin.titleX, o.top + skin.titleY, o.right - 20, w.top + 10), f,
            skin.styleColor("WindowTitleForeground", Color.WHITE), "left", "top", true)
    }

    private fun fill(c: Canvas, r: Rect, col: Int) {
        if (Color.alpha(col) == 0) return
        p.style = Paint.Style.FILL; p.color = col; c.drawRect(r, p); p.color = Color.BLACK
    }

    private fun drawBorder(c: Canvas, n: Node, r: Rect) {
        val bw = n.int("borderWidth", 0); if (bw <= 0) return
        p.style = Paint.Style.STROKE; p.strokeWidth = bw.toFloat(); p.color = skin.color(n["borderColor"], Color.GRAY)
        c.drawRect(RectF(r).apply { inset(bw / 2f, bw / 2f) }, p)
        p.style = Paint.Style.FILL; p.color = Color.BLACK
    }

    private fun el(c: Canvas, e: El, scr: Scr) {
        val n = e.n; val r = e.r
        val name = n["name"]; val render = n["render"]
        val key = name ?: n["source"]
        if (look.noButtons) {
            if (e.colorKey) return
            if (key == "key_red") { hint(c, n, r, scr); return }
            if (key == "key_green" || key == "key_yellow" || key == "key_blue") return
        }
        // Avoid baked-in empty video frames. Preserve button glyphs, focus and all text.
        if (fullVideo && !e.colorKey && (n.tag == "ePixmap" || n.tag == "eLabel" &&
                n["text"].isNullOrEmpty() || render == "Pixmap" && r.width() > 320)) return
        if (n.tag == "ePixmap") {
            // Button availability can change as the cursor crosses from past to future EPG events.
            n["keyLabel"]?.let { if (scr.text(it).isNullOrEmpty()) return }
            return pixmap(c, n, r)
        }
        // Hide separators and brackets between times when guide data is missing
        if (n["aspectFallback"] == "4:3" && !session.info("IsNotWidescreen")) return
        if (n.tag == "eLabel" && scr.overlay && frameSrc.ev == null && n["text"]?.trim() in MARKS) return
        if (n.tag == "eLabel") { back(c, n, r); label(c, n, r, rus(n["text"].orEmpty())); if (n["text"].isNullOrEmpty()) drawBorder(c, n, r); return }
        if (name != null) {
            when (name) {
                in LISTS -> return listbox(c, n, r, scr)
                "preview", "Preview", "pixmap" -> { scr.image(name.lowercase())?.let { fit(c, it, r) }; return }
            }
            if (name == "e2_badges") return badges(c, n, r)
            val t = scr.text(name)?.let { if (name.startsWith("key_")) tr(it) else it } ?: return
            if (name == "description" && scr.text("inlineHelp") != null) {
                back(c, n, r)
                return setupHelp(c, r, t, skin.font(n["font"]), skin.color(n["foregroundColor"], skin.styleColor("LabelForeground", Color.WHITE)))
            }
            val auto = if (name in DESC) description(scr, n, frameSrc, t) else null
            val manual = if (name in DESC && !scr.overlay && auto == null) scr else null
            back(c, n, r); label(c, n, r, t, manual, auto)
            return
        }
        val source = n["source"] ?: return
        if (scr.name == "EventView" && source == "session.Event_Now" && e.conv.any { it.second == "Remaining" }) return
        if (scr.channels && !look.description && e.conv.any { "Description" in it.second }) return
        if (render == "Pig") { if (look.pig) c.drawRect(r, clear); return }
        if (render == "Listbox") return listbox(c, n, r, scr)
        val raw = value(source, scr)
        var v: Any? = raw
        var visible = true
        for ((type, arg) in e.conv) {
            if (type == "ConditionalShowHide") {
                visible = truthy(v) != (arg.contains("Invert"))
                if (visible && arg.contains("Blink") && now % 2 == 0L) visible = false
            } else v = convert(type, arg, v)
        }
        if (!visible) return
        fun renderedLabel() {
            val text = str(v)
            if (text.isBlank()) return
            // Some skins also show a separate one-line summary or the next programme.
            val body = e.conv.any { it.first == "EventName" && (it.second == "FullDescription" || it.second == "ExtendedDescription") }
            back(c, n, r)
            label(c, n, r, text, auto = if (body) description(scr, n, raw as? Src, text) else null)
        }
        when (render) {
            "Label", "VRunningText", "RunningText" -> renderedLabel()
            "FixedLabel" -> { back(c, n, r); label(c, n, r, rus(n["text"].orEmpty())) }
            "ChannelNumber" -> label(c, n, r, (scr.source("Service") as? Src ?: frameSrc).ch?.let { session.number(it).toString() }.orEmpty())
            "Pixmap" -> pixmap(c, n, r)
            "Picon", "MetrixHDXPicon" -> (v as? Channel ?: (v as? Src)?.ch)?.let { session.picon(it) }?.let { if (e.light) plate(c, r); fit(c, it, r) }
            "Progress" -> progress(c, n, r, (v as? Number)?.toFloat())
            "PositionGauge" -> progress(c, n, r, (v as? Number)?.toFloat())
            "NextEpgInfo" -> (v as? Src)?.next?.let { label(c, n, r, "${tr("Далее:")} ${displayTime.hm(it.start)} ${it.title}") }
            "Bhclock", "BhAnalogic", "AnalogClock" -> hand(c, n, r, v)
            "VideoSize" -> session.videoSize?.let { (w, h) -> label(c, n, r, "${w}x$h") }
            "MetrixHDSingleEpgList" -> str(convert("EventList", "eventcount=5", value(source, scr))).let { if (it.isNotBlank()) { back(c, n, r); label(c, n, r, it) } }
            "EventListDisplay" -> label(c, n, r, str(v))
            else -> if (render != null && (render.endsWith("RunningText") || render.endsWith("EmptyEpg"))) renderedLabel()
        }
    }

    /** Hint replacing the red button. */
    private fun hint(c: Canvas, n: Node, r: Rect, scr: Scr) {
        if (originY + r.top >= skin.height || originY + r.bottom < 0) return
        if (tr(scr.hint).isEmpty() || said.any { it.first == tr(scr.hint) }) return
        said.add(tr(scr.hint) to Rect(r))
        val x = max(r.left - 50, 24); val f = skin.font(n["font"])
        val q = Rect(x, r.top, min(x + 1150, winW - 20), r.bottom)
        var size = (f.size * 0.85f * min(look.font, 1.4f)).coerceIn(24f, max(24f, 26 * look.font))
        tp.typeface = f.face; tp.textSize = size
        tp.measureText(tr(scr.hint)).let { if (it > q.width()) size *= q.width() / it * 0.99f }
        text(c, tr(scr.hint), q, Skin.Font(f.face, size), plainColor(skin.color(n["foregroundColor"], Color.WHITE)), "left", "center", true)
    }

    private fun rus(s: String) = tr(RUS[s.trim()] ?: s)

    /** Use skin black or white for the hint replacing the red button, ignoring button color. */
    private fun plainColor(col: Int): Int {
        val r = Color.red(col); val g = Color.green(col); val b = Color.blue(col)
        return if (maxOf(r, g, b) - minOf(r, g, b) > 90) Color.WHITE else col
    }

    private fun back(c: Canvas, n: Node, r: Rect) {
        if (fullVideo || n.flag("transparent")) return
        fill(c, r, skin.color(n["backgroundColor"], Color.TRANSPARENT))
    }

    private fun pixmap(c: Canvas, n: Node, r: Rect) {
        val b = skin.bitmap(n["pixmap"]) ?: return
        if (n.flag("fitIcon")) {
            // Keep the original icon proportions and fixed horizontal slots at larger font scales.
            val alpha = p.alpha
            p.alpha = n.int("iconAlpha", 255)
            try { fit(c, b, r) } finally { p.alpha = alpha }
            return
        }
        if (tall) {
            // Stretch wide backgrounds vertically and center icons in their slots
            if (b.width >= 600 || r.height() > b.height * 3) c.drawBitmap(b, null, Rect(r.left, r.top, r.left + b.width, r.bottom), p)
            else c.drawBitmap(b, r.left.toFloat(), r.exactCenterY() - b.height / 2f, p)
            return
        }
        c.save(); c.clipRect(r)
        if (n.flag("scale")) c.drawBitmap(b, null, r, p) else c.drawBitmap(b, r.left.toFloat(), r.top.toFloat(), p)
        c.restore()
    }

    /** Dark backdrop for white logos on light backgrounds. */
    private fun plate(c: Canvas, r: Rect) {
        p.color = 0xE0262A30.toInt(); c.drawRoundRect(RectF(r), 10f, 10f, p); p.color = Color.BLACK
    }

    private fun lightAt(b: Bitmap?, x0: Int, y0: Int, w: Int, h: Int): Boolean? {
        if (b == null) return null
        var sum = 0; var n = 0
        for (i in 1..4) for (j in 1..4) {
            val x = x0 + w * i / 5; val y = y0 + h * j / 5
            if (x !in 0 until b.width || y !in 0 until b.height) continue
            val q = b.getPixel(x, y); if (Color.alpha(q) < 120) continue
            sum += (Color.red(q) * 3 + Color.green(q) * 6 + Color.blue(q)) / 10; n++
        }
        return if (n < 5) null else sum / n > 135
    }

    /** Topmost image underneath the logo. */
    private fun markLight(els: List<El>) {
        for (e in els) if (e.n["render"] == "Picon") for (o in els) {
            if (o.n.tag != "ePixmap" || o.z > e.z || !o.r.contains(e.r.centerX(), e.r.centerY())) continue
            lightAt(skin.bitmap(o.n["pixmap"]), e.r.left - o.r.left, e.r.top - o.r.top, e.r.width(), e.r.height())?.let { e.light = it }
        }
    }

    internal fun fit(c: Canvas, b: Bitmap, r: Rect) {
        val k = min(r.width() / b.width.toFloat(), r.height() / b.height.toFloat())
        val w = b.width * k; val h = b.height * k
        val x = r.left + (r.width() - w) / 2; val y = r.top + (r.height() - h) / 2
        c.drawBitmap(b, null, RectF(x, y, x + w, y + h), p)
        auditIcon?.let { report ->
            val area = RectF(x, y, x+w, y+h)
            @Suppress("DEPRECATION")
            c.getMatrix(probeM)
            probeM.mapRect(area)
            report(b, Rect().also { area.round(it) })
        }
    }

    private fun progress(c: Canvas, n: Node, r: Rect, v: Float?) {
        if (v == null) return
        val x = r.left + (r.width() * v.coerceIn(0f, 1f)).toInt()
        c.save(); c.clipRect(r.left, r.top, x, r.bottom)
        val b = skin.bitmap(n["pixmap"] ?: n["pointer"]?.substringBefore(':'))
        if (b != null && tall) c.drawBitmap(b, null, Rect(r.left, r.top, r.left + b.width, r.bottom), p)
        else if (b != null) c.drawBitmap(b, r.left.toFloat(), r.top.toFloat(), p)
        else if (n["render"] == "PositionGauge") fill(c, Rect(r.left, r.centerY() - 4, r.right, r.centerY() + 4), bright(skin.styleColor("ListboxSelectedBackground", Color.WHITE)))
        else fill(c, r, skin.color(n["foregroundColor"], Color.WHITE))
        c.restore()
        drawBorder(c, n, r)
    }

    private fun hand(c: Canvas, n: Node, r: Rect, v: Any?) {
        val cal = Calendar.getInstance(displayTime.zone).apply { timeInMillis = now * 1000L }
        val h = cal.get(Calendar.HOUR); val m = cal.get(Calendar.MINUTE); val s = cal.get(Calendar.SECOND)
        val sec = v == "sec"
        val turn = when (v) { "hour" -> (h + m / 60.0) / 12; "min" -> (m + s / 60.0) / 60; else -> s / 60.0 }
        val a = turn * 2 * Math.PI - Math.PI / 2
        val cx = r.exactCenterX(); val cy = r.exactCenterY(); val len = min(r.width(), r.height()) / 2f
        p.style = Paint.Style.STROKE; p.strokeCap = Paint.Cap.ROUND
        p.strokeWidth = if (sec) 2f else if (v == "hour") 5f else 4f
        p.color = skin.color(n["borderColor"] ?: n["foregroundColor"], Color.WHITE)
        c.drawLine(cx, cy, cx + (len * cos(a)).toFloat(), cy + (len * sin(a)).toFloat(), p)
        p.style = Paint.Style.FILL; p.color = Color.BLACK
    }

    private val layouts = HashMap<String, StaticLayout>()

    private fun scaled(f: Skin.Font, k: Float) = Skin.Font(f.face, f.size * k)

    /** Font size that fits the allocated space. */
    private fun fitSize(f0: Skin.Font, r: Rect, s: String, want: Float): Float {
        val size = min(want, max(f0.size, r.height() * 1.05f))
        if (cut && tall) return size
        tp.typeface = f0.face; tp.textSize = size
        val w = tp.measureText(s); val room = r.width() * 0.94f
        // Shrink short text until it fits. Stop at skin size for long text and use ellipsis
        return if (w <= room) size else if (s.length <= 46) max(size * room / w, f0.size * 0.55f) else max(size * room / w, f0.size)
    }

    /** Track text already drawn. Legacy and newer skin elements often overlap with identical text. */
    private val said = ArrayList<Pair<String, Rect>>()

    /** Fixed-size program title in bar with ellipsis on overflow. */
    private var cut = false

    /** Scale skin text to font preference within its allocated area. */
    private fun label(c: Canvas, n: Node, r: Rect, s: String, scroll: Scr? = null, auto: Description? = null) {
        val f0 = skin.font(n["font"])
        val col = skin.color(n["foregroundColor"], skin.styleColor("LabelForeground", Color.WHITE)).let { if (fullVideo) bright(it) else it }
        val scale = xmlScale
        val ha = n["halign"] ?: "left"; val va = n["valign"] ?: "top"; val one = n.flag("noWrap") || n["source"] == "global.CurrentTime" || r.height() < f0.size * (if (tall) scale * 2 else 2f)
        if (s.isBlank() || s.length > 2 && said.any { it.first == s && Rect.intersects(it.second, r) }) return
        said.add(s to Rect(r))
        if (n.flag("twoLines")) return twoLines(c, r, s.replace('\n', ' '), f0, col, scale)
        val user = look.font / Look.BASE
        val size = when {
            // Clock and dates sit against neighbors. Cap at 100% in windows and 110% in bar
            one && n["source"] == "global.CurrentTime" -> fitSize(f0, r, s, f0.size * min(scale, if (tall) 1.43f else 1.25f))
            one -> fitSize(f0, r, s, max(f0.size * scale, 24 * user))
            // Consistent description limits across skins
            else -> (f0.size * scale).coerceIn(28 * user, 40 * user)
        }
        val q = if (one && !tall && size > f0.size && va == "top") Rect(r).apply { offset(0, (-(size - f0.size) * 0.58f).toInt()) } else r
        text(c, s, q, Skin.Font(f0.face, size), col, ha, va, one, scroll, auto)
    }

    /** Keep an EPG title clear of the times below it. Fit two balanced lines before ellipsizing. */
    private fun twoLines(c: Canvas, r: Rect, title: String, font: Skin.Font, col: Int, scale: Float) {
        val full = scaled(font, scale)
        tp.typeface = full.face; tp.textSize = full.size
        val mid = title.length / 2
        val split = listOf(title.lastIndexOf(' ', mid), title.indexOf(' ', mid))
            .filter { it > 0 && it < title.lastIndex }.minByOrNull { abs(it - mid) }
        if (split == null || tp.measureText(title) <= r.width())
            return text(c, title, r, full, col, "left", "center", true)
        val a = title.take(split).trimEnd()
        val b = title.drop(split + 1).trimStart()
        val width = max(tp.measureText(a), tp.measureText(b))
        val fm = tp.fontMetrics
        val ratio = min(1f, min(r.height() * .5f / (fm.descent - fm.ascent), r.width() / width))
        val f = Skin.Font(full.face, max(min(full.size, 24f), full.size * ratio))
        text(c, a, Rect(r.left, r.top, r.right, r.centerY()), f, col, "left", "center", true)
        text(c, b, Rect(r.left, r.centerY(), r.right, r.bottom), f, col, "left", "center", true)
    }

    /** Text bounds for skin audits (Audit). Normally null. */
    var probe: ((Rect, String, String, Float, String, Boolean) -> Unit)? = null
    private var probing: Node? = null
    private val probeM = android.graphics.Matrix()

    @Suppress("DEPRECATION")
    private fun note(c: Canvas, drawn: String, full: String?, x: Float, base: Float, size: Float) {
        val b = Rect(); tp.getTextBounds(drawn, 0, drawn.length, b); b.offset(x.toInt(), base.toInt())
        val f = RectF(b); c.getMatrix(probeM); probeM.mapRect(f); f.round(b)
        val n = probing
        val what = n?.let { listOfNotNull(it.tag, it["name"], it["source"], it["render"]).joinToString("/") + it.all("convert").joinToString("") { c -> " ${c["type"]}:${c.text.trim().take(24)}" } } ?: "строка"
        probe?.invoke(b, drawn, full ?: drawn, size, what, n == null)
    }

    private fun text(c: Canvas, s: String, r: Rect, f: Skin.Font, col: Int, ha: String, va: String, oneLine: Boolean, scroll: Scr? = null, auto: Description? = null, spacing: Float = 0f, fitHelp: Boolean = false) {
        if (s.isEmpty() || r.width() <= 0) return
        tp.typeface = f.face; tp.textSize = f.size; tp.color = col
        if (oneLine || auto == null && r.height() < f.size * 2) {
            val line = s.replace('\n', ' ')
            val t = if (tp.measureText(line) <= r.width()) line else TextUtils.ellipsize(line, tp, r.width().toFloat(), TextUtils.TruncateAt.END).toString()
            val w = tp.measureText(t)
            val x = when (ha) { "right" -> r.right - w; "center" -> r.left + (r.width() - w) / 2; else -> r.left.toFloat() }
            val fm = tp.fontMetrics; val th = fm.descent - fm.ascent
            val y = when (va) { "center" -> r.top + (r.height() - th) / 2; "bottom" -> r.bottom - th; else -> r.top.toFloat() }
            c.drawText(t, x, y - fm.ascent, tp)
            probe?.let { note(c, t, line, x, y - fm.ascent, f.size) }
            return
        }
        val al = when (ha) { "right" -> Layout.Alignment.ALIGN_OPPOSITE; "center" -> Layout.Alignment.ALIGN_CENTER; else -> Layout.Alignment.ALIGN_NORMAL }
        // Cache recent description layouts because wrapping is expensive
        val sk = "${f.size}/${r.width()}/$col/$ha/$spacing/$s"
        val sl = layouts.getOrPut(sk) {
            if (layouts.size > 12) layouts.clear()
            val builder = StaticLayout.Builder.obtain(s, 0, s.length, TextPaint(tp), r.width()).setAlignment(al).setIncludePad(false)
            if (spacing > 0) {
                val fm = tp.fontMetrics
                builder.setLineSpacing(f.size * spacing - (fm.descent - fm.ascent), 1f)
            }
            builder.build()
        }
        if (fitHelp && sl.height > r.height() && f.size > 18f) {
            return text(c, s, r, Skin.Font(f.face, max(18f, f.size - 2f)), col, ha, va, false, fitHelp = true)
        }
        if (auto != null) {
            val ms = auditTimeMs ?: painter.now()
            val motion = descriptions.show(auto, sl.getLineBottom(sl.lineCount - 1), r.height(), auto.screen.bar, ms)
            if (motion != null) {
                // FullDescription stores both the heading and the scrolling body in one layout.
                var pinned = 0
                if (auto.bodyStart > 0) {
                    var i = 0
                    while (i < sl.lineCount && sl.getLineStart(i) < auto.bodyStart) i++
                    if (i < sl.lineCount && sl.getLineBottom(i) + 10 <= r.height()) pinned = sl.getLineTop(i)
                }
                painter.draw(c, r, sl, motion, ms, pinned)
                auditScroll?.let { observe ->
                    val offset = motion.offset(ms)
                    val bottom = sl.getLineBottom(sl.lineCount - 1) - offset
                    observe(offset, motion.distance, bottom <= r.height() && bottom > pinned)
                }
                return
            }
        }
        // Skip partially visible lines
        val fit = max(1, r.height() / max(1, sl.getLineBottom(0)))
        val first = if (scroll == null) 0 else scroll.scroll.coerceIn(0, max(0, sl.lineCount - fit)).also { scroll.scroll = it }
        val top = sl.getLineTop(first)
        var last = sl.lineCount
        while (last > first + 1 && sl.getLineBottom(last - 1) - top > r.height()) last--
        val h = sl.getLineBottom(last - 1) - top
        val y = when (va) { "center" -> r.top + max(0, (r.height() - h) / 2); "bottom" -> r.bottom - h; else -> r.top }
        c.save(); c.translate(r.left.toFloat(), y.toFloat()); c.clipRect(0, 0, r.width(), h); c.translate(0f, -top.toFloat()); sl.draw(c); c.restore()
        probe?.let { for (i in first until last) note(c, s.substring(sl.getLineStart(i), sl.getLineEnd(i)).trim(), null, r.left + sl.getLineLeft(i), (y - top + sl.getLineBaseline(i)).toFloat(), f.size) }
    }

    // --- lists ----------------------------------------------------------

    private fun setupHelp(c: Canvas, area: Rect, help: String, font: Skin.Font, fg: Int) {
        if (area.width() <= 0 || area.height() <= 0) return
        val size = min(30f * look.font / Look.BASE, area.height() * .39f)
        text(c, help, area, Skin.Font(font.face, size), fg, "left", "center", false, fitHelp = true)
    }

    private fun listbox(c: Canvas, n: Node, area: Rect, scr: Scr) {
        val r = Rect(area).apply { bottom = min(bottom, skin.height - originY - 8) }
        val m = scr.list
        // Legacy XML skins without a description slot need space inside their own list.
        val help = if (scr.name == "Setup") scr.text("inlineHelp") else null
        val inline = if (help != null && layout(scr)?.els?.none { it.n["name"] == "description" } != false) {
            val bottom = r.bottom
            r.bottom -= min((120 * look.font / Look.BASE).toInt(), r.height() / 3)
            Rect(r.left + 15, r.bottom, r.right - 15, bottom)
        } else null
        // Consistent row and text sizes across skins with configurable row counts
        val long = scr.channels || scr.guide
        val rowHeight = if (long && skin.nativeMetrics) n.int("serviceItemHeight", 51).coerceAtLeast(1).toFloat() else ROW
        val scale = if (long) xmlScale else look.font
        val want = rowHeight * scale + (if (long) look.gap else 0)
        val fit = max(1, if (!long) (r.height() / want).toInt() else if (look.rows > 0) look.rows else Math.round(r.height() / want))
        val step = if (long) r.height() / fit.toFloat() else want
        val k = if (long && look.rows > 0) max(1f, step - look.gap) / rowHeight else scale
        m.rows = fit
        if (m.sel < m.top) m.top = m.sel
        if (m.sel >= m.top + m.rows) m.top = m.sel - m.rows + 1
        m.top = m.top.coerceIn(0, max(0, m.items.size - m.rows))
        val fg = skin.color(n["foregroundColor"], skin.styleColor("ListboxForeground", Color.WHITE)).let { if (fullVideo) bright(it) else it }
        val fgSel = skin.color(n["foregroundColorSelected"], skin.styleColor("ListboxSelectedForeground", Color.WHITE))
        val bgPix = if (fullVideo) null else skin.bitmap(n["backgroundPixmap"]); val selPix = skin.bitmap(n["selectionPixmap"])
        if (!fullVideo && !n.flag("transparent")) fill(c, if (inline == null) r else area, skin.color(n["backgroundColor"], skin.styleColor("ListboxBackground", Color.BLACK)))
        if (inline != null && help != null) setupHelp(c, inline, help, skin.font(n["font"]), fg)
        rowLight = if (fullVideo) false else lightAt(bgPix, 0, 0, bgPix?.width ?: 0, bgPix?.height ?: 0) ?: (!n.flag("transparent") && skin.color(n["backgroundColor"], skin.styleColor("ListboxBackground", Color.BLACK)).let { Color.red(it) + Color.green(it) + Color.blue(it) > 420 })
        if (scr.channels) style = ChannelRowStyle(n)
        bars = m.items.any { (it.data as? Channel)?.epgId != null }
        val mark = n["backgroundPixmap"]?.contains("MenuSelectionBarBackground") == true      // Arrow drawn on left side of strip
        c.save(); c.clipRect(r)
        for (i in m.top until min(m.items.size, m.top + m.rows)) {
            val y = r.top + ((i - m.top) * step).toInt()
            val rr = Rect(r.left, y, r.right, r.top + ((i - m.top + 1) * step).toInt() - if (long) look.gap else 0)
            val sel = i == m.sel
            val pix = if (sel) selPix else bgPix
            if (pix != null) c.drawBitmap(pix, null, if (pix.width < r.width()) rr else Rect(rr.left, rr.top, rr.left + pix.width, rr.bottom), p)
            else if (sel) fill(c, rr, skin.color(n["backgroundColorSelected"], skin.styleColor("ListboxSelectedBackground", Color.DKGRAY)))
            val row = m.items[i]
            val col = if (sel) fgSel else if (!row.enabled) skin.color(n["foregroundColorServiceNotAvail"], Color.GRAY) else fg
            when {
                row.data is Channel && scr.channels -> channelRow(c, n, rr, row.data, i + 1, sel, col, k)
                else -> {
                    val f = Skin.Font(skin.font(n["font"] ?: n["setEventItemFont"]).face, TEXT * k)
                    val q = Rect(rr.left + if (mark) 45 else 15, rr.top, rr.right - 15, rr.bottom)
                    if (row.cols.size >= 3 && scr.guide) {
                        tp.typeface = f.face; tp.textSize = f.size
                        val c1 = max((150 * k).toInt(), tp.measureText("Вт 08.08  ").toInt()); val c2 = c1 + max((110 * k).toInt(), tp.measureText("08:08  ").toInt())
                        text(c, row.cols[0], Rect(q.left, q.top, q.left + c1, q.bottom), f, col, "left", "center", true)
                        text(c, row.cols[1], Rect(q.left + c1, q.top, q.left + c2, q.bottom), f, col, "left", "center", true)
                        text(c, row.cols[2], Rect(q.left + c2, q.top, q.right, q.bottom), f, col, "left", "center", true)
                    } else {
                        // Three columns (skin selection), first reserved for templates
                        val (lt, rt) = row.cols.drop(if (row.cols.size >= 3) 1 else 0).let { (it.getOrNull(0).orEmpty()) to (it.getOrNull(1).orEmpty()) }
                        tp.typeface = f.face; tp.textSize = f.size
                        val rw = if (rt.isEmpty()) 0 else min(tp.measureText(rt), q.width() * 0.6f).toInt()
                        text(c, lt, Rect(q.left, q.top, q.right - rw - 20, q.bottom), f, col, "left", "center", true)
                        if (rw > 0) text(c, rt, Rect(q.right - rw - 1, q.top, q.right, q.bottom), f, col, "right", "center", true)
                    }
                }
            }
        }
        if (m.items.size > m.rows && n["scrollbarMode"] != "showNever" && look.scrollbar) {
            val h = r.height() * m.rows / m.items.size; val y = r.top + r.height().toLong() * m.top / m.items.size
            fill(c, Rect(r.right - 6, y.toInt(), r.right - 2, y.toInt() + max(h, 12)), fgSel)
        }
        c.restore()
    }

    private var style = ChannelRowStyle(Node("widget"))
    private var bars = true
    private var rowLight = false

    /** Use separate columns to keep channel names vertically aligned. */
    private fun channelRow(c: Canvas, n: Node, r: Rect, ch: Channel, num: Int, sel: Boolean, col: Int, k: Float) {
        val mg = (n.int("fieldMargins", 10) * min(k, 1.4f)).toInt()
        val percentLayout = style.percent
        val nameFont = skin.font(n["serviceNameFont"])
        val nameF = Skin.Font(nameFont.face, (if (percentLayout) nameFont.size else TEXT) * k)
        val infF = Skin.Font(skin.font(n["serviceInfoFont"]).face, INFO * k)
        var x = r.left + mg
        if (look.num) {
            tp.typeface = nameF.face; tp.textSize = nameF.size
            val w = tp.measureText(if (session.longest > 999) "0000" else if (session.longest > 99) "000" else "00").toInt() + 4
            text(c, num.toString(), Rect(x, r.top, x + w, r.bottom), nameF, col, "right", "center", true); x += w + mg
        }
        if (look.archive) {
            val width = (style.marker * k).toInt().coerceIn(2, 9)
            val pad = min(width, r.height() / 4)
            if (ch.hasArchive) fill(c, Rect(x, r.top + pad, x + width, r.bottom - pad),
                skin.color(style.color, Color.GREEN))
            x += width + mg
        }
        if (look.logos > 0) {
            val h = max(1, r.height() - 4)
            val w = style.logoWidth(h, look.logos == 2, (r.right - x) / 3)
            session.picon(ch)?.let {
                val q = Rect(x, r.top + 2, x + w, r.top + 2 + h)
                if (rowLight) plate(c, q.apply { inset(0, 2) })
                fit(c, it, q.apply { if (rowLight) inset(4, 2) })
            }
            x += w + mg
        }
        val ev = session.rowEvent(ch)
        tp.typeface = nameF.face; tp.textSize = nameF.size
        val edge = r.right - mg
        val bw = when {
            !look.bar || !bars -> 0
            percentLayout -> tp.measureText("100%").toInt() + 2
            else -> style.barWidth(k, edge - x)
        }
        val middle = style.position == ChannelRowStyle.Position.AFTER_NAME && look.prog && bars
        val bx = when {
            style.position == ChannelRowStyle.Position.BEFORE_NAME -> x
            middle -> style.middle(r.left, edge, x, bw, mg, k)
            else -> edge - bw
        }
        if (ev != null && bw > 0) {
            val elapsed = (now - ev.start).coerceIn(0L, max(1L, ev.end - ev.start))
            val duration = max(1L, ev.end - ev.start)
            if (percentLayout) {
                text(c, "${elapsed * 100 / duration}%", Rect(bx, r.top, bx + bw, r.bottom),
                    nameF, col, "right", "center", true)
            } else {
                val bh = min(r.height()/4, (n.int("progressbarHeight", 12) * k / 2).toInt())
                val bar = Rect(bx, r.centerY() - bh, bx + bw, r.centerY() + bh)
                p.style = Paint.Style.STROKE
                p.strokeWidth = n.int("progressbarBorderWidth", 1).coerceIn(0, 4).toFloat()
                p.color = col
                if (p.strokeWidth > 0f) c.drawRect(bar, p)
                p.style = Paint.Style.FILL; p.color = Color.BLACK
                val key = if (sel) "colorEventProgressbarSelected" else "colorEventProgressbar"
                bar.right = bx + (bw * elapsed / duration).toInt()
                fill(c, bar, skin.color(n[key], col))
            }
        }
        val beforeName = style.position == ChannelRowStyle.Position.BEFORE_NAME
        if (beforeName && bw > 0) x += bw + mg
        val textEnd = if (middle || beforeName || bw == 0) edge else bx - mg
        val favorite = session.isFav(ch)
        val star = if (favorite) (32 * k).toInt() else 0
        val nameEnd = (if (middle) bx else textEnd) - star
        if (session.protectedChannel(ch)) {
            val size = min(20f * k, r.height() * .52f)
            val cy = r.exactCenterY()
            p.color = col; p.style = Paint.Style.STROKE; p.strokeWidth = size * .14f
            c.drawRoundRect(x + size * .22f, cy - size * .56f, x + size * .78f, cy + size * .25f,
                size * .28f, size * .28f, p)
            p.style = Paint.Style.FILL
            c.drawRoundRect(x.toFloat(), cy - size * .08f, x + size, cy + size * .62f, 3f, 3f, p)
            p.color = Color.BLACK; x += size.toInt() + mg
        }
        val nw = min(tp.measureText(ch.name).toInt() + 2, nameEnd - x - mg).coerceAtLeast(0)
        text(c, ch.name, Rect(x, r.top, x + nw, r.bottom), nameF, col, "left", "center", true)
        x += nw + mg
        if (favorite) { text(c, "★", Rect(x, r.top, x + star, r.bottom), scaled(skin.font("Regular;26"), k), 0xFFFFC83C.toInt(), "left", "center", true); x += star }
        if (middle) x = bx + bw + mg
        if (ev != null && look.prog && x < textEnd - 60) {
            var dc = if (sel) skin.color(n["colorServiceDescriptionSelected"], col) else skin.color(n["colorServiceDescription"], Color.LTGRAY)
            if (!sel && !rowLight && Color.red(dc) * 3 + Color.green(dc) * 6 + Color.blue(dc) < 900) dc = 0xFF9AA0A6.toInt()      // Dark text on dark background
            text(c, ev.title, Rect(x, r.top, textEnd, r.bottom), infF, dc, "left", "center", true)
        }
    }

    // --- windows absent from skins ----------------------------------------

    private val plain = Node("screen")
    private fun box(c: Canvas, w: Int, h: Int, top: Int, title: String): Rect {
        return boxAt(c, Rect((skin.width - w) / 2, top, (skin.width + w) / 2, top + h), title)
    }

    private fun boxAt(c: Canvas, r: Rect, title: String): Rect {
        fill(c, r, 0xF0000000.toInt())
        if ((skin.borderBitmap("bpTop")?.height ?: 0) >= 36) { frame(c, plain, r, title); return r }
        // Create a header if missing from skin frame
        val w = Rect(r.left, r.top - 64, r.right, r.bottom)
        fill(c, w, 0xF0101418.toInt()); frame(c, plain, w, "")
        text(c, title, Rect(r.left + 24, r.top - 60, r.right - 24, r.top), Skin.Font(skin.font(skin.titleFont).face, 30 * look.font), Color.WHITE, "left", "center", true)
        return r
    }

    private fun pin(c: Canvas, scr: PinScreen) {
        val w = min(1100, skin.width - 80)
        val r = box(c, w, 248, (skin.height - 248) / 2, scr.title)
        val k = look.font.coerceIn(.7f,1.35f)
        text(c, scr.mask, Rect(r.left + 20,r.top + 10,r.right - 20,r.top + 120),
            scaled(skin.font("Regular;50"),k),Color.WHITE,"center","center",true)
        val step = (w - 40) / 10
        for (i in 0..9) {
            val digit = (i + 1) % 10
            val x = r.left + 20 + i * step
            val rect = Rect(x + 4,r.top + 126,x + step - 4,r.bottom - 24)
            val selected = scr.cursor == digit
            fill(c, rect, if (selected) skin.styleColor("ListboxSelectedBackground",0xff156c92.toInt()) else 0xff29323b.toInt())
            text(c, digit.toString(), rect, scaled(skin.font("Regular;36"),k),
                if (selected) skin.styleColor("ListboxSelectedForeground", Color.YELLOW) else Color.WHITE,"center","center",true)
        }
    }

    private fun legend(c: Canvas, scr: Scr) {
        val parent = stack.lastOrNull { !it.side } ?: return
        val l = if (parent.channels) layout(parent) else null
        val area = l?.els?.filter(::isList)?.maxByOrNull { it.r.width() * it.r.height() }?.r
        val left = if (area == null) (skin.width - 1000) / 2 else l.win.left + area.left
        val right = if (area == null) left + 1000 else l.win.left + area.right
        val space = max(left, skin.width - right)
        val w = min(660, (space - 20).coerceAtLeast(1))
        val x = if (left > skin.width - right) 12 else skin.width - w - 12
        val step = min((56 * look.font).toInt(), (skin.height - 80) / max(1, scr.list.items.size))
        val top = (skin.height - step * scr.list.items.size) / 2
        scr.list.rows = scr.list.items.size
        val face = skin.font("Regular;32").face
        for ((i, row) in scr.list.items.withIndex()) {
            val y = top + i * step
            val cell = Rect(x, y, x + w, y + step)
            val label = row.cols.first()
            fill(c, cell, if (i == scr.list.sel) 0xFF156C92.toInt() else 0xF0101418.toInt())
            tp.typeface = face; tp.textSize = 30 * look.font
            val room = (w - 22).coerceAtLeast(1)
            val split = if (tp.measureText(label) > room * 1.3f) label.indices
                .filter { it >= 5 && label[it] == ' ' }.minByOrNull {
                    max(tp.measureText(label.take(it)), tp.measureText(label.drop(it + 1)))
                } else null
            val lines = if (split == null) listOf(label) else listOf(label.take(split), label.drop(split + 1))
            val lineHeight = step / lines.size
            var size = minOf(tp.textSize, lineHeight * .82f,
                tp.textSize * room / lines.maxOf { tp.measureText(it) }.coerceAtLeast(1f))
            // Font hinting can round glyphs up after scaling. Measure the final size.
            if (scr.list.sel < 0) {
                tp.textSize = size
                while (size > 1f && lines.any { tp.measureText(it) > room }) {
                    size -= 1f
                    tp.textSize = size
                }
            }
            for ((j, line) in lines.withIndex()) {
                val yy = y + lineHeight * j
                text(c, line, Rect(x + 12, yy, x + w - 8, yy + lineHeight), Skin.Font(face, size), Color.WHITE, "left", "center", true)
            }
        }
    }

    private fun joystick(c: Canvas, scr: Scr, t: List<String>) {
        val h = min(516,skin.height - 160)
        val r = box(c, min(1320,skin.width - 80), h, (skin.height - h) / 2, scr.title)
        val f = scaled(skin.font("Regular;36"), min(look.font, 1.4f)); val a = skin.font("Regular;44")
        val cw = r.width() / 3; val rh = r.height() / 3
        val keys = listOf("▲", "◄", "ОК", "►", "▼")
        val at = listOf(1 to 0, 0 to 1, 1 to 1, 2 to 1, 1 to 2)
        val blue = bright(skin.styleColor("ListboxSelectedForeground", 0xFF008CFF.toInt()))
        if (scr.canShuffle) {
            for ((column, legend) in listOf(0 to ("2  " + tr("Перемешать")), 2 to ("5  " + tr("Сбросить порядок")))) {
                val x = r.left + column * cw
                val q = Rect(x + 12, r.top + 6, x + cw - 12, r.top + rh - 6)
                text(c, legend, q, Skin.Font(f.face, fitSize(f, q, legend, f.size * .8f)), blue, "center", "center", true)
            }
        }
        for (i in 0..4) {
            if (t[i].isEmpty()) continue
            val x = r.left + at[i].first * cw; val y = r.top + at[i].second * rh
            text(c, keys[i], Rect(x, y + 12, x + cw, y + 12 + 50), a, blue, "center", "center", true)
            // With a compact remote all actions must be readable in the D-pad itself.
            tp.typeface = f.face
            tp.textSize = f.size
            val label = t[i]
            val room = (cw - 28).toFloat()
            val split = if (tp.measureText(label) > room) label.indices.filter { label[it] == ' ' }
                .minByOrNull { max(tp.measureText(label,0,it), tp.measureText(label,it + 1,label.length)) } else null
            val lines = if (split == null) listOf(label) else listOf(label.take(split),label.drop(split + 1))
            val size = minOf(f.size, (rh - 68) / (lines.size * 1.24f),
                f.size * room / lines.maxOf { tp.measureText(it) }.coerceAtLeast(1f))
            for ((j, line) in lines.withIndex()) {
                val top = y + 64 + (j * size * 1.21f).toInt()
                text(c, line, Rect(x + 8,top,x + cw - 8,y + rh), Skin.Font(f.face,size), Color.WHITE, "center", "top", true)
            }
        }
    }

    /** Кружок и целевое время FOSS поверх самой широкой шкалы конкретного скина. */
    private fun seekPreview(c: Canvas, l: Layout2) {
        val s = session.seekPreview ?: return
        val gauge = l.els.filter { it.n["render"] in setOf("Progress", "PositionGauge") && it.r.width() >= 120 }
            .maxByOrNull { it.r.width() }?.r
        val r = gauge?.let(::Rect) ?: Rect(70, l.win.height() - 42, l.win.width() - 70, l.win.height() - 30)
        if (r.width() < 120) return
        if (gauge == null) {
            val q = RectF(r)
            p.color = 0xAA20242A.toInt(); c.drawRoundRect(q, 6f, 6f, p)
            val e = frameSrc.ev
            if (e != null) {
                val at = session.archive?.let { e.start + it[0] } ?: now
                val current = ((at - e.start).toFloat() / max(1, e.end - e.start)).coerceIn(0f, 1f)
                q.right = r.left + r.width() * current
                p.color = 0xFFDDDDDD.toInt(); c.drawRoundRect(q, 6f, 6f, p)
            }
        }
        val x = r.left + r.width() * s.fraction.coerceIn(0f, 1f)
        val y = r.exactCenterY()
        val radius = max(9f, min(16f, r.height() * 0.65f))
        p.color = 0x99000000.toInt(); c.drawCircle(x, y, radius + 3f, p)
        p.color = 0xFF660000.toInt(); c.drawCircle(x, y, radius, p)
        p.style = Paint.Style.STROKE; p.strokeWidth = 2f; p.color = 0xCCFFFFFF.toInt()
        c.drawCircle(x, y, radius, p); p.style = Paint.Style.FILL

        val f = scaled(skin.font("Regular;28"), min(look.font, 1.4f))
        tp.typeface = f.face; tp.textSize = f.size; tp.isFakeBoldText = true
        val tw = tp.measureText(s.target); val w = tw + 28f; val h = f.size * 1.55f
        val screenLeft = -l.win.left + 8f; val screenRight = skin.width - l.win.left - 8f
        val cx = x.coerceIn(screenLeft + w / 2, screenRight - w / 2)
        var top = r.top - radius - h - 10f
        if (l.win.top + top < 8) top = r.bottom + radius + 10f
        top = top.coerceIn(-l.win.top + 8f, skin.height - l.win.top - h - 8f)
        val q = RectF(cx - w / 2, top, cx + w / 2, top + h)
        p.color = 0xFF444466.toInt(); c.drawRoundRect(q, 8f, 8f, p)
        val fm = tp.fontMetrics
        tp.color = Color.WHITE
        c.drawText(s.target, cx - tw / 2, q.centerY() - (fm.ascent + fm.descent) / 2, tp)
        tp.isFakeBoldText = false
    }

    /** Компактный сдвиг FOSS; шкала и кружок остаются видны в инфопанели под этим слоем. */
    private fun seek(c: Canvas, scr: Scr, t: Pair<String, String>) {
        val r = box(c, 700, 140, skin.height / 4, scr.title)
        text(c, t.first, Rect(r.left, r.top + 4, r.right, r.top + 86), skin.font("Regular;54"), Color.WHITE, "center", "center", true)
        text(c, t.second, Rect(r.left + 16, r.top + 88, r.right - 16, r.bottom - 8), scaled(skin.font("Regular;24"), min(look.font, 1.4f)), Color.LTGRAY, "center", "center", true)
    }

    // --- Enigma2 sources and converters -------------------------------

    private fun value(source: String, scr: Scr): Any? = when (source) {
        "global.CurrentTime" -> now
        "e2.resolution" -> session.videoSize?.takeIf { it.first > 0 && it.second > 0 }?.let { (w, h) -> "${w}×${h}" }
        "e2.archive" -> if (session.archive == null) null else {
            val date = frameSrc.ev?.let { displayTime.day(it.start) }
            if (date == null || date == displayTime.day(now)) tr("Запись") else tr("Запись ") + date
        }
        "session.CurrentService", "session.Event_Now" -> frameSrc
        "session.Event_Next" -> Src(frameSrc.ch, frameSrc.next)
        "Title" -> scr.title
        "session.FrontendStatus", "session.FrontendInfo", "session.RecordState", "global.OnlineStableUpdateState" -> null
        "session.TunerInfo" -> 0
        else -> scr.source(source) ?: scr.text(source)
    }

    private fun truthy(v: Any?) = when (v) { null -> false; is Boolean -> v; is Number -> v.toDouble() != 0.0; is String -> v.isNotEmpty(); else -> true }
    private fun str(v: Any?) = when (v) { null, is Boolean, 0 -> ""; is Src -> v.ch?.name.orEmpty(); is Channel -> v.name; else -> v.toString() }

    private fun convert(type: String, arg: String, v: Any?): Any? = when (type) {
        "MetrixHDExtServiceInfo" -> (v as? Src)?.ch?.let { if (arg == "ServiceNumberAndName") "${session.number(it)}. ${it.name}" else if (arg == "ServiceNumber") session.number(it).toString() else it.name }
        "ServiceName", "ServiceName2", "MovieReference" -> (v as? Src)?.ch?.let { when (if (type == "MovieReference") "Reference" else arg.substringBefore(' ')) { "Reference" -> it; "Provider" -> it.group; "Number" -> it.num.toString(); else -> it.name } }
        "EventName" -> (v as? Src)?.let { s ->
            val e = s.ev
            when (arg) {
                "Name", "", "NameNow", "NowName" -> e?.title
                "ShortDescription" -> e?.desc?.substringBefore('\n')
                "ExtendedDescription" -> e?.desc
                "FullDescription" -> e?.let { if (it.desc.isEmpty()) it.title else it.title + "\n\n" + it.desc }
                "NextName" -> s.next?.title
                "NameNext" -> s.next?.let { displayTime.hm(it.start) + " " + it.title }
                "NextDescription" -> s.next?.desc
                "ThirdName" -> s.more.getOrNull(1)?.let { displayTime.hm(it.start) + " " + it.title }
                "ThirdDescription" -> s.more.getOrNull(1)?.desc
                "Description" -> e?.desc
                else -> null
            }
        }
        "EventTime" -> (v as? Src)?.let { s -> when {
            arg.startsWith("Next") -> s.next
            arg.startsWith("Third") -> s.more.getOrNull(1)
            else -> s.ev
        }?.let { e ->
            // For recordings use current playback position as now
            val at = if (e === frameSrc.ev) session.archive?.let { e.start + it[0] } ?: now else now
            when (arg.removePrefix("Next").removePrefix("Third")) {
                "StartTime" -> e.start
                "EndTime" -> e.end
                "Duration" -> e.end - e.start
                "Times" -> displayTime.hm(e.start) + " - " + displayTime.hm(e.end)
                "Remaining" -> if (at >= e.start) max(0L, e.end - at) else e.end - e.start
                "Progress" -> if (at < e.start) 0f else ((at - e.start).toFloat() / max(1, e.end - e.start)).coerceIn(0f, 1f)
                else -> null
            }
        } }
        "EventPosition" -> convert("EventTime", "Progress", v)
        "EventList" -> if ("primetime=yes" in arg) null else (v as? Src)?.more?.drop(if ("eventcount=5" in arg) 0 else 1)?.take(10)?.joinToString("\n") { displayTime.hm(it.start) + "  " + if (it.title.length > 44) it.title.take(43) + "…" else it.title }
        "ClockToText" -> (v as? Long)?.let { clock(arg, it) }
        "RemainingToText" -> (v as? Long)?.let { "+${(it + 59) / 60} ${tr("мин")}" }
        "ServiceInfo" -> if (v !is Src) null else when (arg) {
            "VideoWidth" -> session.videoSize?.first ?: 0
            "VideoHeight" -> session.videoSize?.second ?: 0
            "IsHighDefinition" -> session.info("IsHD") || session.info("Is4K")
            else -> session.info(arg)
        }
        "ServicePosition" -> session.archive?.let { (pos, len) ->
            when (arg.substringBefore(',')) { "Position" -> hms(pos); "Length" -> hms(len); "Remaining" -> "-" + hms(max(0, len - pos)); "Gauge" -> if (len > 0) pos.toFloat() / len else 0f; else -> null }
        }
        "TransponderInfo", "ServiceOrbitalPosition" -> (v as? Src)?.ch?.group
        "PliExtraInfo", "VAudioInfo", "BhStreamInfo", "StreamInfo" -> session.detail(arg)
        "AnalogClock2", "BhAnalogic", "AnalogClock" -> when (arg) { "Hours" -> "hour"; "Minutes" -> "min"; "Seconds" -> "sec"; else -> null }
        "ValueRange" -> (v as? Number)?.let { x -> arg.split(',').mapNotNull { it.trim().toDoubleOrNull() }.let { it.size == 2 && x.toDouble() in it[0]..it[1] } } ?: false
        "ValueBitTest" -> (v as? Number)?.let { it.toLong() and (arg.toLongOrNull() ?: 0L) != 0L } ?: false
        "StringList" -> v
        else -> null
    }

    private fun clock(arg: String, t: Long): String = when {
        arg == "InMinutes" -> "${t / 60} ${tr("мин")}"
        arg.startsWith("AsLength") -> hms(t)
        arg == "WithSeconds" -> displayTime.strftime("%H:%M:%S", t)
        arg == "Date" || arg == "FullDate" || arg.startsWith("Long") || arg == "Full" -> displayTime.strftime("%A, %d %B", t)
        arg == "ShortDate" -> displayTime.strftime("%a %d.%m", t)
        arg.startsWith("Format") -> displayTime.strftime(arg.substring(7), t)
        else -> displayTime.hm(t)
    }

    private fun hms(t: Long) = if (t >= 3600) "%d:%02d:%02d".format(t / 3600, t / 60 % 60, t % 60) else "%02d:%02d".format(t / 60, t % 60)

    // --- fallback appearance ------------------------------------------------------

    /** Keep playback usable with a simple list window for missing skin screens. */
    private fun subtitles(c: Canvas) {
        val bottom = skin.height - 60
        subtitleImage?.let { b -> val k = min(1.5f, skin.width * 0.8f / b.width); val w = b.width * k; val h = b.height * k
            c.drawBitmap(b, null, RectF((skin.width - w) / 2, bottom - h, (skin.width + w) / 2, bottom.toFloat()), p); return }
        if (subtitle.isEmpty()) return
        val base = skin.font("Regular;46")
        val type = when (subFamily) {
            1 -> Typeface.SANS_SERIF
            2 -> Typeface.SERIF
            3 -> Typeface.MONOSPACE
            else -> base.face
        }
        val f = Skin.Font(type, if (subFamily == 0 && subScale == 1f) base.size * look.font else skin.height * .04f * subScale)
        val lines = subtitle.split('\n'); val lh = (f.size * 1.2f).toInt()
        for ((i, l) in lines.withIndex()) {
            val y = bottom - (lines.size - i) * lh
            if (subBackground > 0) {
                tp.typeface = f.face; tp.textSize = f.size
                val dx = min(skin.width / 2, (tp.measureText(l) / 2).toInt() + 12)
                fill(c, Rect(skin.width / 2 - dx, y, skin.width / 2 + dx, y + lh), (subBackground * 255 / 100) shl 24)
            }
            val w = subStroke
            if (w > 0) for (d in listOf(-w to 0, w to 0, 0 to -w, 0 to w)) text(c, l, Rect(100 + d.first, y + d.second, skin.width - 100 + d.first, y + lh + d.second), f, Color.BLACK, "center", "center", true)
            text(c, l, Rect(100, y, skin.width - 100, y + lh), f, subColor, "center", "center", true)
        }
    }

    private fun drawMessage(c: Canvas, s: String) {
        val f = scaled(skin.font("Regular;32"), look.font)
        tp.typeface = f.face; tp.textSize = f.size
        val w = min(tp.measureText(s).toInt() + 80, skin.width * 3 / 4)
        val r = Rect((skin.width - w) / 2, 60, (skin.width + w) / 2, 140)
        fill(c, r, 0xDD101010.toInt())
        text(c, s, Rect(r.left + 40, r.top, r.right - 40, r.bottom), f, Color.WHITE, "center", "center", true)
    }

    companion object {
        private val BUSY = setOf("Label", "ChannelNumber", "Picon", "Progress", "PositionGauge", "FixedLabel")
        /** At 100% multiply row, title and explanation text by Look.BASE. */
        private const val ROW = 45f
        private const val TEXT = 32f
        private const val INFO = 28f
        private val MARKS = setOf("-", "–", "(", ")", "/")
        private val DESC = setOf("FullDescription", "epg_description")
        private val LISTS = setOf("list", "config", "SkinList", "bouquetlist")
        private val PLAIN_LIST = Node("widget").apply { attrs["name"] = "list"; attrs["transparent"] = "1" }
        private val ICON = Regex("/icon?_(?!mp)[^/]*$", RegexOption.IGNORE_CASE)
        private val DEAD = setOf("session.TunerInfo", "session.FrontendInfo", "session.FrontendStatus", "session.RecordState", "global.OnlineStableUpdateState")
        private val SAT_TEXT = Regex("(SNR|AGC|BER|TUN|Tuners?|Tuner [A-D]|Lock|Ch|CAM|CPU|MEM|HDD|Clients|TP|ND|CO|CW|RC|BR|NO VPN|FTA|Caid Info|Crypt Info|HBBTV Info|" +
            "Extensions|Subservices|Plugins|Record|Timeshift|Teletext|DREAMBOX EPG|[A-TVX/])[ ]?:?")
        /** English labels embedded in skins. */
        private val RUS = mapOf("Next" to "Далее", "Next:" to "Далее:", "NEXT" to "ДАЛЕЕ", "UP NEXT" to "Далее", "PLAYING NEXT" to "ДАЛЕЕ",
            "NOW" to "СЕЙЧАС", "ON NOW" to "СЕЙЧАС", "NOW PLAYING" to "СЕЙЧАС", "PLAYING NOW" to "СЕЙЧАС", "Now Playing" to "Сейчас",
            "PRIME TIME" to "", "Channel Selection" to "Каналы", "MyChannelSelection" to "Каналы", "MyChannels" to "Каналы", "TV Guide" to "Каналы",
            "MyGuide" to "Каналы", "MyMenu" to "Меню", "Home" to "Меню", "Input" to "", "MySetup" to "Выбор", "MySkins" to "Скины", "Setup" to "Настройки", "Choose your Skin" to "Выберите скин",
            "Eventview" to "Передача", "EPG Selection" to "Программа", "Single EPG" to "Программа", "Start:" to "Начало:", "End:" to "Конец:",
            "Start Time :" to "Начало:", "Duration:" to "Длина:", "Position:" to "Место:", "Length:" to "Длина:", "Remaining:" to "Осталось:",
            "Provider" to "", "Provider:" to "", "Press SELECT to view" to "", "Preview" to "", "CURRENT TIME:" to "", "Channels" to "Каналы", "Time" to "Время",
            "@" to "", "DREAMBOX EPG" to "", "System" to "Настройки", "Info" to "Инфо", "-------------- Next --------------" to "— Далее —", "---------- NEXT ----------" to "— Далее —", "mins" to "мин", "Min." to "мин")
        private val SAT_PIX = Regex("/(snr|agc|ber|bar_snr|bar_ber|iptv_hide|tunbg|key_grey|greypanel|endback|end\\.png|relief|scan-|nim_|signalbar|button_(red|green|yellow|blue))[^/]*$", RegexOption.IGNORE_CASE)
        private val COLOR_KEY = Regex("dTV-HD-Reloaded/button\\.png|(buttons|menu)/(key_)?(red|green|yellow|blue)|(^|[/_])(button_?|key_?|aura_|tile_)?(red|green|yellow|blue)(2|_off|_sm|panel|35x35|_?button)?\\.png$", RegexOption.IGNORE_CASE)
    }

    init { setLayerType(LAYER_TYPE_NONE, null); if (Build.VERSION.SDK_INT >= 26) focusable = NOT_FOCUSABLE }
}
