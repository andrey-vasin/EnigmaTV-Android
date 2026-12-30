package ru.e2tv

import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.graphics.Rect
import android.graphics.RectF
import android.text.TextPaint
import android.text.TextUtils
import android.view.KeyEvent
import kotlin.math.ceil
import kotlin.math.max
import kotlin.math.min
import kotlin.math.roundToInt

/**
 * Classic presentation. All screens use the existing Scr, key dispatch, player
 * and guide data. Coordinates are the Classic 1280×720 CSS grid scaled to FHD.
 */
internal class ClassicSkin(private val osd: Osd, private val session: Session) {
    private val look get() = osd.look
    private val scale get() = classicScale(skin.name, look.font / Look.BASE)
    private val skin get() = osd.skin
    private val tp = TextPaint(Paint.ANTI_ALIAS_FLAG or Paint.SUBPIXEL_TEXT_FLAG)
    private val paint = Paint(Paint.ANTI_ALIAS_FLAG)
    private val gold get() = skin.color("ListboxSelectedForeground", 0xFFFFDB26.toInt())
    private val selected get() = skin.color("ListboxSelectedBackground", 0xFF606080.toInt())
    private val fg = 0xFFF0F0F0.toInt()
    private val description = 0xFFE8E8F0.toInt()
    private val red = 0xFFD32F2F.toInt()
    private val green = 0xFF2E7D32.toInt()
    private val yellow = 0xFFFBC02D.toInt()
    private val blue = 0xFF1976D2.toInt()
    private val gray = 0xFF4A4A52.toInt()
    private val lime = 0xFF00FF00.toInt()
    private val videoScreens = setOf("ChannelSelection", "EPGSelection", "Menu", "Setup")
    private fun geometry(scr: Scr): ClassicLayout {
        val listing = scr.channels || scr.guide
        return ClassicLayout(scale, look.side == 1, if (listing) look.rows else 0, if (listing) look.gap else 0)
    }

    fun viewport(stack: List<Scr>): Rect? {
        if (!look.pig) return null
        val main = stack.lastOrNull { !it.overlay && (!it.dialog || it.categories) } ?: return null
        if (!main.categories && main.name !in videoScreens) return null
        val x = geometry(main).previewX
        return Rect(x, 93, x + 768, 525)
    }

    // The webOS bridge maps these rectangles to the Magic Remote.
    private fun hit(c: Canvas, scr: Scr, r: Rect, index: Int) {}

    private fun rect(c: Canvas, l: Int, t: Int, r: Int, b: Int, color: Int, radius: Float = 0f) {
        if (r <= l || b <= t) return
        paint.color = color
        if (radius == 0f) c.drawRect(Rect(l, t, r, b), paint)
        else c.drawRoundRect(RectF(l.toFloat(), t.toFloat(), r.toFloat(), b.toFloat()), radius, radius, paint)
    }

    private fun font(size: Float, bold: Boolean = false, symbol: Boolean = false) {
        tp.typeface = skin.font(if (symbol) "Symbols;32" else if (bold) "Bold;32" else "Regular;32").face
        tp.textSize = size
    }

    private fun width(s: String, size: Float, bold: Boolean = false, symbol: Boolean = false): Int {
        font(size, bold, symbol)
        return ceil(tp.measureText(s)).toInt()
    }

    private fun line(c: Canvas, s: String, x: Int, right: Int, center: Int, size: Float, color: Int = fg,
                     bold: Boolean = false, align: Int = 0, symbol: Boolean = false): Int {
        if (s.isEmpty() || x >= right) return x
        font(size, bold, symbol)
        val label = if ('\n' in s) s.replace('\n', ' ') else s
        val room = (right - x).toFloat()
        val rawWidth = tp.measureText(label)
        val text = if (rawWidth > room) TextUtils.ellipsize(label, tp, room, TextUtils.TruncateAt.END).toString() else label
        val w = if (text === label) rawWidth else tp.measureText(text)
        val start = when (align) { 1 -> x + (room - w) / 2; 2 -> right - w; else -> x.toFloat() }
        val metrics = tp.fontMetrics
        tp.color = color
        val baseline = center - (metrics.ascent + metrics.descent) / 2
        c.drawText(text, start, baseline, tp)
        osd.probe?.invoke(Rect(start.toInt(), (baseline + metrics.ascent).toInt(),
            ceil(start + w).toInt(), ceil(baseline + metrics.descent).toInt()), text, label, size, "Classic", true)
        return (start + w).roundToInt()
    }

    fun draw(c: Canvas, scr: Scr, playing: Src, now: Long) {
        when {
            scr.bar -> info(c, scr, playing, now)
            scr.big != null -> Unit // seek target is part of the playback timeline
            scr.cells != null -> joystick(c, scr, scr.cells!!.map(::tr))
            scr.side -> legend(c, scr)
            scr.categories -> list(c, scr, now)
            scr.dialog -> choice(c, scr)
            scr.name == "NumberZap" -> {
                val value = listOfNotNull(scr.text("number"), scr.text("servicename")).joinToString("  ")
                val right = min(1890, 60 + width(value, 34 * scale))
                rect(c, 30, 30, right, 110, 0xB3000000.toInt())
                line(c, value, 45, right - 15, 70, 34 * scale)
            }
            scr.name == "EventView" -> details(c, scr)
            else -> list(c, scr, now)
        }
    }

    private fun clock(c: Canvas, now: Long, right: Int, cy: Int, color: Int) {
        val seconds = osd.classicTime(now, ":%S")
        val split = right - width(seconds, 24 * scale, true)
        line(c, osd.classicTime(now), split - 175, split, cy, 33 * scale, color, true, 2)
        line(c, seconds, split, right, cy + (3 * scale).toInt(), 24 * scale, color, true, 2)
    }

    private fun list(c: Canvas, scr: Scr, now: Long) {
        val g = geometry(scr)
        val x = g.previewX
        if (look.pig && (scr.name in videoScreens || scr.categories)) {
            rect(c, 0, 0, 1920, 93, Color.BLACK)
            rect(c, 0, 525, 1920, 1080, Color.BLACK)
            rect(c, 0, 93, x, 525, Color.BLACK)
            rect(c, x + 768, 93, 1920, 525, Color.BLACK)
        } else rect(c, 0, 0, 1920, 1080, Color.BLACK)
        // The header, detail panel and list are separate pointer targets.
        hit(c, scr, Rect(15, 15, 1905, 93), -3)
        hit(c, scr, Rect(g.detailX, if (look.pig) 525 else 94, g.detailX + 772, 986), -4)
        val title = when {
            scr.channels -> tr("Список каналов. Категория:") + " " + scr.title
            scr.schedule -> tr("Программа и архив. Канал:") + " " + scr.title
            scr.categories -> tr("Выбор категории")
            scr.name == "Menu" && scr.title == tr("Главное меню") -> tr("Меню")
            else -> scr.title
        }
        line(c, title, 33, 1660, 54, 33.3f * scale, Color.WHITE, true)
        clock(c, now, 1905, 54, 0xFF949494.toInt())
        rect(c, 15, 91, 1905, 93, gold)
        rect(c, 15, 987, 1905, 988, gold)
        rows(c, scr, now, false)
        val src = when {
            scr.channels -> scr.source("ServiceEvent") as? Src
            scr.guide -> scr.source("Event") as? Src
            else -> null
        }
        if (scr.gallery) {
            scr.image("preview")?.let { osd.fit(c, it, Rect(g.detailX, 100, g.detailX + 768, 975)) }
        } else if (src != null) {
            programme(c, scr, src, g, now)
        } else {
            val text = scr.text("description") ?: scr.text("introduction") ?: ""
            osd.classicBody(c, scr, Rect(g.detailX + 21, if (look.pig) 526 else 110, g.detailX + 751, 970),
                text, 30f * scale, description)
        }
        footer(c, scr, src)
    }

    private var lastTop = -1
    private var lastSelection = -1
    fun rows(c: Canvas, scr: Scr, now: Long, rapid: Boolean) {
        val g = geometry(scr)
        val m = scr.list
        m.rows = g.rows
        m.top = g.page(m.sel)
        val scroll = m.items.size > g.rows && look.scrollbar
        val right = g.listX + if (scroll) 1080 else 1102
        val partial = rapid && lastTop == m.top
        if (rapid) hit(c, scr, Rect(15, 15, 1905, 93), -3)
        hit(c, scr, Rect(g.listX, 94, g.listX + 1107, 986), -4)
        if (!partial) rect(c, g.listX, 94, g.listX + 1107, 986, Color.BLACK)
        val numberWidth = width("9", g.font) * m.items.size.toString().length + 9
        val inArchive = if (scr.guide) session.archive?.let { session.src().ev?.start?.plus(it[0]) } else null
        for (i in m.top until min(m.items.size, m.top + g.rows)) {
            val y = g.top(i - m.top)
            val r = Rect(g.listX, y, right, y + g.height)
            hit(c, scr, r, i)
            if (partial && i != lastSelection && i != m.sel) continue
            val row = m.items[i]
            val active = i == m.sel
            if (partial) rect(c, r.left, r.top, r.right, r.bottom, Color.BLACK)
            if (active) rect(c, r.left, r.top, r.right, r.bottom, selected, 3f)
            else rect(c, r.left, r.bottom - 1, r.right, r.bottom, 0xFF151515.toInt())
            val color = if (active) gold else if (!row.enabled) 0xFF999999.toInt() else fg
            c.save()
            c.clipRect(r)
            when {
                scr.channels && row.data is Channel -> channel(c, r, row.data, i, numberWidth, g.font, color, now)
                scr.guide -> guide(c, r, row, g.font, color, if (scr.schedule) inArchive ?: now else now)
                else -> option(c, r, row, g.font, color, scr.gallery)
            }
            c.restore()
        }
        if (scroll && !partial) {
            val pages = g.pages(m.items.size)
            val start = 94 + 892 * (m.top / g.rows) / pages
            val x = g.listX + 1090
            rect(c, x, 94, x + 17, 986, 0xFF101010.toInt())
            rect(c, x + 1, start + 1, x + 16, min(985, start + max(3, 892 / pages)), 0xFF9090A2.toInt(), 2f)
        }
        lastTop = m.top
        lastSelection = m.sel
    }

    private fun channel(c: Canvas, r: Rect, ch: Channel, index: Int, numberWidth: Int, size: Float, color: Int, now: Long) {
        var x = r.left + 10
        val y = r.centerY()
        if (look.num) {
            line(c, (index + 1).toString(), x, x + numberWidth, y, size,
                if (osd.classicLocked(ch)) 0xFFAA0000.toInt() else color, align = 2)
            x += numberWidth
        }
        if (look.archive) {
            if (ch.hasArchive) rect(c, x + 5, r.top + 5, x + 10, r.bottom - 4, lime)
            x += 14
        }
        if (look.logos > 0) {
            val w = if (look.logos == 2) (r.height() * 1.5f).toInt() else r.height() - 2
            x += 9
            session.picon(ch)?.let { osd.fit(c, it, Rect(x, r.top + 1, x + w, r.bottom - 1)) }
            x += w + 8
        }
        val event = if (look.prog || look.bar) session.rowEvent(ch) else null
        val right = r.right - 10
        val textRight = right - if (look.bar) 60 else 0
        val space = width(" ", size)
        val end = line(c, ch.name, x + space, textRight, y, size)
        if (look.prog && event != null) line(c, event.title, end + space, textRight, y, size, gold)
        if (look.bar) {
            val h = max(1, (r.height() / 3.5f).toInt())
            val top = y - h / 2
            rect(c, right - 60, top, right, top + h, 0xFF252538.toInt(), 3f)
            if (event != null) {
                val ratio = fraction(now, event)
                rect(c, right - 60, top, right - 60 + (60 * ratio).roundToInt(), top + h, gold, 3f)
            }
        }
    }

    private fun fraction(t: Long, e: Event) = ((t - e.start).toFloat() / max(1L, e.end - e.start)).coerceIn(0f, 1f)

    private fun guide(c: Canvas, r: Rect, row: Row, size: Float, color: Int, now: Long) {
        val e = row.data as? Event ?: (row.data as? Pair<*, *>)?.second as? Event
        val current = e != null && now >= e.start && now < e.end
        val title = row.cols.lastOrNull().orEmpty()
        val cy = r.centerY()
        var x = r.left + 10 + width("  ", size)
        val mark = min(r.height() - 2, size.roundToInt())
        fun badge(bg: Int) {
            rect(c, x, cy - mark / 2, x + mark, cy - mark / 2 + mark, bg, 6f)
            x += mark + 2
        }
        if (title.startsWith("⏰ ") || title.startsWith("● ⏰ ")) badge(yellow)
        if (!current && title.startsWith("● ")) {
            badge(green)
            x = line(c, tr("Архив"), x, r.right, cy, min(11 * scale, size), lime, true) + 5
        }
        if (current) badge(red)
        if (row.cols.size >= 3) x = line(c, row.cols[0] + " " + row.cols[1], x, r.right, cy, size, color) + width(" ", size)
        line(c, title.removePrefix("● ").removePrefix("⏰ "), x, r.right - 10, cy, size, if (current) gold else color)
    }

    private fun option(c: Canvas, r: Rect, row: Row, size: Float, color: Int, gallery: Boolean) {
        val offset = if (gallery && row.cols.size >= 3) 1 else 0
        val name = row.cols.getOrNull(offset).orEmpty()
        val value = row.cols.getOrNull(offset + 1).orEmpty()
        val w = min((r.width() * .42f).toInt(), width(value, size) + 4)
        val x = r.right - 12 - w
        line(c, name, r.left + 10 + width("  ", size), x - 10, r.centerY(), size, color)
        if (value.isNotEmpty()) line(c, value, x, r.right - 10, r.centerY(), size, color, align = 2)
    }

    private fun programme(c: Canvas, scr: Scr, src: Src, g: ClassicLayout, now: Long) {
        val x = g.detailX
        val left = x + 21
        val right = x + 751
        val top = if (look.pig) 526 else 110
        val titleSize = 33.3f * scale
        val size = 27.75f * scale
        val event = src.ev
        val lineH = (size * 1.45f).roundToInt()
        var y = top
        if (event != null) {
            val lh = (titleSize * 1.45f).roundToInt()
            val title = wrap(event.title, right - left, titleSize, 3)
            for (s in title) {
                line(c, s, left, right, y + lh / 2, titleSize, gold)
                y += lh
            }
            val day = if (scr.guide) osd.classicDay(event.start) + " " else ""
            val elapsed = if (scr.channels && now > event.start + 29) "${((now - event.start + 30) / 60)}/" else ""
            val time = day + osd.classicTime(event.start) + " - " + osd.classicTime(event.end)
            val duration = (event.end - event.start + 30) / 60
            line(c, "$time ($elapsed$duration ${tr("минут")})", left, right, y + lineH / 2, size, description)
            y += lineH + (21 * scale).roundToInt()
        }
        val body = event?.desc.orEmpty()
        val hasBody = body.isNotBlank() && (scr.guide || look.description)
        val upcoming = if (!scr.channels) emptyList() else src.more.ifEmpty { listOfNotNull(src.next) }
        val step = (size * 1.35f).roundToInt()
        val count = g.upcomingRows(upcoming.size, 986 - y, step, hasBody)
        val bottom = if (count > 0) 986 - step * count - 8 else 986
        if (count > 0) {
            rect(c, x, bottom, x + 772, 986, 0xFF08080E.toInt())
            for (i in 0 until count) {
                val e = upcoming[i]
                val cy = bottom + i * step + step / 2 + 5
                val end = line(c, osd.classicTime(e.start), x + 12, right, cy, size, description)
                line(c, e.title, end + width(" ", size), right, cy, size, gold)
            }
        }
        if (hasBody) {
            osd.classicBody(c, scr, Rect(left, y, right, bottom - 8), body, 23.125f * scale, description, src)
        }
    }

    private fun wrap(value: String, room: Int, size: Float, limit: Int): List<String> {
        val lines = mutableListOf<String>()
        var current = ""
        for (word in value.replace('\n', ' ').split(' ')) {
            if (word.isEmpty()) continue
            val joined = if (current.isEmpty()) word else "$current $word"
            if (current.isNotEmpty() && lines.size < limit - 1 && width(joined, size) > room) {
                lines.add(current)
                current = word
            } else current = joined
        }
        if (current.isNotEmpty()) lines.add(current)
        return lines
    }

    private class Hint(val code: Int, val caption: String, val badges: List<String>, val color: Int)

    private fun footer(c: Canvas, scr: Scr, src: Src?) {
        val actions = ArrayList<Hint>()
        fun add(code: Int, caption: String, color: Int, vararg labels: String) {
            if (caption.isBlank()) return
            val badges = labels.filter { it.isNotEmpty() && (look.digits || it.toIntOrNull() == null) }
            actions.add(Hint(code, tr(caption), badges, if (look.noButtons) 0 else color))
        }
        if (scr.channels) {
            add(KeyEvent.KEYCODE_PROG_RED, "Программа", red, "EPG")
            add(KeyEvent.KEYCODE_PROG_BLUE, "Категории", blue, "▶Ⅱ")
            add(KeyEvent.KEYCODE_PROG_YELLOW, "Действия", yellow, "☰", "0")
            add(KeyEvent.KEYCODE_INFO, "Описание", 0, "INFO", "2")
        } else if (scr.guide && scr.text("key_red") != null) {
            add(KeyEvent.KEYCODE_PROG_RED, scr.text("key_red").orEmpty(), red, "■", "0")
            add(KeyEvent.KEYCODE_PROG_BLUE, "Категории", blue, "▶Ⅱ", "1")
            add(KeyEvent.KEYCODE_PROG_YELLOW, "Список каналов", yellow, "3")
            add(KeyEvent.KEYCODE_INFO, "Описание", 0, "INFO", "2")
            if (!scr.text("key_green").isNullOrEmpty()) add(KeyEvent.KEYCODE_PROG_GREEN, "Таймер", green, "☰", "8")
        } else {
            add(KeyEvent.KEYCODE_BACK, "Закрыть", 0, "✖")
            if (scr.categories) add(KeyEvent.KEYCODE_MENU, "Действия", yellow, "☰", "0")
            if (scr.gallery) add(KeyEvent.KEYCODE_DPAD_CENTER, "Выбрать", green, "ENTER")
            if (scr.name == "Setup") add(KeyEvent.KEYCODE_DPAD_CENTER, "Изменить", green, "ENTER")
        }
        val archive = if (scr.schedule && src?.ch?.hasArchive == true) tr("Архив: ENTER на прошедшей передаче") else ""
        hints(c, scr, actions, 33, 1887, 1026, archive)
    }

    private fun symbol(label: String) = label in listOf("☰", "▶Ⅱ", "■", "✖", "▲", "▼", "◀", "▶")
    private fun hints(c: Canvas, scr: Scr, actions: List<Hint>, left: Int, right: Int, cy: Int, extra: String = "") {
        fun span(size: Float): Int {
            var w = 0
            for (a in actions) {
                if (a.color != 0) w += (size * 1.35f).roundToInt()
                for (s in a.badges) w += badgeWidth(s, size) + (size * .35f).roundToInt()
                w += width(a.caption, size) + (size * .88f).roundToInt()
            }
            return w + width(extra, 12 * scale)
        }
        var size = 33.3f * scale
        val room = right - left
        repeat(2) {
            val w = span(size)
            if (w > room) size *= room.toFloat() / w
        }
        val gap = (size * .35f).roundToInt()
        var x = left
        for (a in actions) {
            val start = x
            if (a.color != 0) x = badge(c, x, cy, "", size, a.color) + gap
            for (key in a.badges) x = badge(c, x, cy, key, size, gray) + gap
            x = line(c, a.caption, x, right, cy, size, 0xFFF2F2F8.toInt())
            hit(c, scr, Rect(start, cy - 33, x + gap, cy + 33), -a.code)
            x += (size * .88f).roundToInt()
        }
        if (extra.isNotEmpty()) line(c, extra, x, right, cy + 6, 12 * scale, lime)
    }

    private fun badgeWidth(label: String, size: Float): Int {
        if (label.isEmpty()) return size.roundToInt()
        return width(label, size * .82f, true, symbol(label)) + (size * .78f).roundToInt()
    }

    private fun badge(c: Canvas, x: Int, cy: Int, label: String, size: Float, color: Int): Int {
        val right = x + badgeWidth(label, size)
        val h = (size * .55f).roundToInt()
        rect(c, x, cy - h, right, cy + h, color, 6f)
        if (label.isNotEmpty()) line(c, label, x, right, cy, size * .82f, Color.WHITE, true, 1, symbol(label))
        return right
    }

    private fun info(c: Canvas, scr: Scr, src: Src, now: Long) {
        val k = scale
        val size = 33.3f * k
        val h = (44 * k).roundToInt()
        val base = 1050 - 3 * h - 27
        val x = 60 + (133 * k).roundToInt()
        val right = 1890 - (227 * k).roundToInt()
        val bottom = Rect(0, base - 31, 1920, 1080)
        hit(c, scr, bottom, -1)
        rect(c, 0, bottom.top, 1920, 1080, 0xB3000000.toInt())
        rect(c, 0, bottom.top, 1920, bottom.top + 1, 0x33FFFFFF)
        val box = Rect(30, base, x - 30, base + (120 * k).roundToInt())
        rect(c, box.left, box.top, box.right, box.bottom, 0x40000000, 8f)
        val channel = src.ch
        val event = src.ev
        if (channel != null) {
            session.picon(channel)?.let { osd.fit(c, it, box) }
            val nameX = x + (152 * k).roundToInt()
            line(c, session.number(channel).toString(), x, nameX - 10, base + h / 2, size, bold = true)
            line(c, channel.name, nameX, right, base + h / 2, size, bold = true)
        }
        clock(c, now, 1890, base + h / 2, fg)
        val status = scr.text("speed") ?: session.videoSize?.let { "${it.second}p" }.orEmpty()
        line(c, status, right + 26, 1890, base + h + (16 * k).roundToInt(), 24 * k, fg, align = 2)
        val archive = session.archive
        val time = if (event != null && archive != null) event.start + archive[0] else now
        val progress = when {
            archive != null && archive[1] > 0 -> (archive[0].toFloat() / archive[1]).coerceIn(0f, 1f)
            event != null -> fraction(time, event)
            else -> 0f
        }
        val top = base + h + 9
        rect(c, x, top, right, top + 12, if (archive == null) 0x8C444466.toInt() else 0xFF444466.toInt(), 3f)
        rect(c, x, top, x + ((right - x) * progress).roundToInt(), top + 12, gold, 3f)
        fun programme(e: Event, cy: Int, first: Boolean) {
            val col = if (first) fg else 0xFFBDBDBD.toInt()
            val t = (177 * k).roundToInt()
            line(c, osd.classicTime(e.start), x, x + t, cy, size, col)
            line(c, e.title, x + t, right - t, cy, size, col)
            val duration = if (first) "+" + max(0L, (e.end - time + 30) / 60) else ((e.end - e.start + 30) / 60).toString()
            line(c, duration, right - t, right - 4, cy, size, col, align = 2)
        }
        if (event != null) programme(event, top + 18 + h / 2, true)
        src.next?.let { programme(it, top + 18 + h + h / 2, false) }
        session.seekPreview?.let { seek ->
            val px = (x + (right - x) * seek.fraction).roundToInt().coerceIn(x + 13, right - 13)
            paint.color = gold
            c.drawCircle(px.toFloat(), top + 1f, 13f, paint)
            paint.color = 0xFF660000.toInt()
            c.drawCircle(px.toFloat(), top + 1f, 9f, paint)
            val label = osd.classicTime(time, "%T")
            val w = width(label, size) + 26
            val badgeX = (px - 13).coerceIn(0, 1920 - w)
            rect(c, badgeX, top - h - 17, badgeX + w, top - 15, selected, 7f)
            line(c, label, badgeX, badgeX + w, top - 16 - h / 2, size, gold, align = 1)
        }
    }

    private fun details(c: Canvas, scr: Scr) {
        val src = scr.source("Event") as? Src
        val e = src?.ev
        val size = 33.3f * scale
        val r = Rect(0, 130, 1920, 1080)
        hit(c, scr, r, -4)
        hit(c, scr, Rect(0, 130, 1920, 225), -3)
        rect(c, 0, r.top, 1920, 1080, 0xD9000000.toInt())
        line(c, scr.title, 193, 1720, 181, size, gold, true)
        val time = listOfNotNull(scr.text("datetime"), scr.text("duration")).joinToString("   ")
        line(c, time, 193, 1720, 239, size * .84f, description)
        val body = e?.desc ?: scr.text("FullDescription").orEmpty()
        osd.classicBody(c, scr, Rect(193, 289, 1720, 966), body, size, fg)
        line(c, src?.ch?.name.orEmpty(), 193, 920, 1022, size, fg, true)
        line(c, tr(scr.hint), 930, 1720, 1022, size * .82f, fg, align = 2)
    }

    private fun box(c: Canvas, scr: Scr, r: Rect) {
        hit(c, scr, r, -4)
        rect(c, r.left, r.top, r.right, r.bottom, 0xB3000000.toInt(), 10f)
        paint.style = Paint.Style.STROKE
        paint.strokeWidth = 1f
        rect(c, r.left, r.top, r.right, r.bottom, gold, 10f)
        paint.style = Paint.Style.FILL
    }

    private fun choice(c: Canvas, scr: Scr) {
        val m = scr.list
        val size = 33.3f * scale
        val step = (size * 1.5f).roundToInt()
        m.rows = min(m.items.size.coerceAtLeast(1), 800 / step)
        m.top = m.sel / m.rows * m.rows
        val h = (m.rows + 1) * step + 46
        val top = (1080 - h) / 2
        val inMenu = osd.design != null && osd.stack.lastOrNull { it.studioPage }?.menuPage == true
        val w = (width(scr.title, size, true) + 60).coerceIn(920, if (inMenu) 1050 else 1536)
        val left = ((if (inMenu) 1166 else 1920) - w) / 2
        val right = left + w
        if (inMenu) rect(c, left, top, right, top+h, 0xff172335.toInt(), 10f)
        box(c, scr, Rect(left, top, right, top + h))
        hit(c, scr, Rect(left, top, right, top + step + 14), -3)
        line(c, scr.title, left + 24, right - 24, top + 16 + step / 2, size, gold, true, 1)
        for (i in m.top until min(m.top + m.rows, m.items.size)) {
            val y = top + 24 + (i - m.top + 1) * step
            val r = Rect(left + 18, y, right - 18, y + step)
            hit(c, scr, r, i)
            if (i == m.sel) rect(c, r.left, y, r.right, r.bottom, selected, 3f)
            option(c, r, m.items[i], size, if (i == m.sel) gold else fg, false)
        }
    }

    /** Number-key editing leaves the list and the row being moved visible. */
    private fun legend(c: Canvas, scr: Scr) {
        val m = scr.list
        val x = if (look.side == 1) 1122 else 15
        val step = (51 * scale).roundToInt()
        val h = m.items.size * step + 32
        val y = (1080 - h) / 2
        m.rows = m.items.size.coerceAtLeast(1)
        box(c, scr, Rect(x + 15, y, x + 756, y + h))
        for ((i, row) in m.items.withIndex()) {
            val top = y + 16 + i * step
            val r = Rect(x + 32, top, x + 740, top + step)
            hit(c, scr, r, i)
            if (i == m.sel) rect(c, r.left, top, r.right, r.bottom, selected, 3f)
            val text = row.cols.first()
            val size = 31 * scale
            val start = badge(c, r.left + 10, r.centerY(), text.substringBefore(' '), size, gray)
            val caption = text.substringAfter(' ').trim()
            val fit = if (m.sel < 0) min(size, size * (r.right - start - 26) / max(1, width(caption, size))) else size
            line(c, caption, start + 18, r.right - 6, r.centerY(), fit, if (i == m.sel) gold else fg)
        }
    }

    private fun joystick(c: Canvas, scr: Scr, cells: List<String>) {
        val size = 33.3f * scale
        val cw = min((380 * scale).roundToInt(), 482)
        val rh = (150 * scale).roundToInt()
        val l = (1920 - cw * 3) / 2
        val t = (1080 - rh * 3 - 70) / 2
        box(c, scr, Rect(l - 24, t - 22, l + 3 * cw + 24, t + 3 * rh + 86))
        val buttons = listOf("▲", "◀", "ENTER", "▶", "▼")
        val codes = listOf(KeyEvent.KEYCODE_DPAD_UP, KeyEvent.KEYCODE_DPAD_LEFT, KeyEvent.KEYCODE_DPAD_CENTER,
            KeyEvent.KEYCODE_DPAD_RIGHT, KeyEvent.KEYCODE_DPAD_DOWN)
        val at = listOf(1 to 0, 0 to 1, 1 to 1, 2 to 1, 1 to 2)
        for ((i, caption) in cells.withIndex()) {
            if (caption.isEmpty()) continue
            val x = l + at[i].first * cw
            val y = t + at[i].second * rh
            val label = buttons[i]
            hit(c, scr, Rect(x, y, x + cw, y + rh), -codes[i])
            badge(c, x + (cw - badgeWidth(label, size)) / 2, y + rh / 6, label, size, gray)
            val lines = when {
                caption == tr("В категорию") -> wrap(tr("Добавить в категорию"), cw - 14, size, 2)
                caption == tr("По алфавиту") || caption == tr("Как есть") -> listOf(tr("Сортировать каналы") + ":", caption)
                else -> wrap(caption, cw - 14, size, 2)
            }
            for ((j, part) in lines.withIndex())
                line(c, part, x + 7, x + cw - 7, y + rh / 2 + j * rh / 3, size, fg, align = 1)
        }
        val close = Hint(KeyEvent.KEYCODE_BACK, tr("Закрыть"), listOf("✖"), 0)
        val find = Hint(KeyEvent.KEYCODE_MENU, tr("Поиск"), listOf("☰"), if (look.noButtons) 0 else yellow)
        val actions = arrayListOf(close)
        if (scr.dialog) {
            actions.add(find)
            if (scr.canShuffle) {
                actions.add(Hint(KeyEvent.KEYCODE_2, tr("Перемешать"), listOf("2"), 0))
                actions.add(Hint(KeyEvent.KEYCODE_5, tr("Сбросить порядок"), listOf("5"), 0))
            }
        }
        hints(c, scr, actions, l + 15, l + 3 * cw - 15, t + rh * 3 + 40)
    }

    companion object {
        /** Keys printed by the Classic footer are local to the two lists. */
        fun shortcut(screen: Scr, code: Int, digits: Boolean): Int {
            if (!screen.channels && (!screen.guide || screen.text("key_red") == null)) return code
            if (code == KeyEvent.KEYCODE_MEDIA_PLAY_PAUSE || code == KeyEvent.KEYCODE_MEDIA_PLAY ||
                code == KeyEvent.KEYCODE_MEDIA_PAUSE) return KeyEvent.KEYCODE_PROG_BLUE
            if (screen.guide && code == KeyEvent.KEYCODE_MEDIA_STOP) return KeyEvent.KEYCODE_PROG_RED
            if (screen.guide && code == KeyEvent.KEYCODE_MENU && !screen.text("key_green").isNullOrEmpty())
                return KeyEvent.KEYCODE_PROG_GREEN
            if (!digits) return code
            return when {
                code == KeyEvent.KEYCODE_2 -> KeyEvent.KEYCODE_INFO
                screen.guide && code == KeyEvent.KEYCODE_0 -> KeyEvent.KEYCODE_PROG_RED
                screen.guide && code == KeyEvent.KEYCODE_1 -> KeyEvent.KEYCODE_PROG_BLUE
                screen.guide && code == KeyEvent.KEYCODE_3 -> KeyEvent.KEYCODE_PROG_YELLOW
                else -> code
            }
        }
    }
}
