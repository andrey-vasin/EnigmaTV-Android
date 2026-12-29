package ru.e2tv

import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.graphics.PorterDuff
import android.graphics.PorterDuffXfermode
import android.graphics.Rect
import android.graphics.RectF
import android.text.TextPaint
import android.text.TextUtils
import android.view.KeyEvent
import kotlin.math.ceil
import kotlin.math.max
import kotlin.math.min
import kotlin.math.roundToInt

/** The four FHD layouts share data, input and positioning on Android and webOS.
 * Skin backgrounds, glass, highlights and bars are pre-rendered WebP layers.
 * Coordinates here are also the pointer targets used by the webOS adapter.
 */
internal class StudioSkin(private val osd: Osd, private val session: Session) {
    private val look get() = osd.look
    private val skin get() = osd.skin
    private val type get() = osd.design!!
    private val glass get() = type == Studio.CRYSTAL
    private val film get() = type == Studio.PREMIERE
    private val deck get() = type == Studio.DECK
    private val scale get() = look.font / Look.BASE
    private val accent get() = skin.color("ListboxSelectedForeground", Color.WHITE)
    private val white = 0xfff8fbff.toInt()
    private val muted get() = when (type) {
        Studio.CRYSTAL -> 0xffd0e3fa.toInt()
        Studio.PREMIERE -> 0xffc7c4c0.toInt()
        Studio.MOSAIC -> 0xffc1cee4.toInt()
        Studio.DECK -> 0xffd6d1e4.toInt()
    }
    private val ink get() = if (deck) 0xff311a09.toInt() else 0xff092241.toInt()
    private val palette = intArrayOf(0x79b9ff,0x74defd,0xff95ae,0x6ce3be,0xd7eaff,0xffb67c,
        0xff8992,0xffc965,0xffa066,0xff99e1,0x8edcff,0xcb9bfc,0xcf9bff,0x81befe,0xfbaad0)
    private val p = Paint(Paint.ANTI_ALIAS_FLAG or Paint.FILTER_BITMAP_FLAG)
    private val clear = Paint(Paint.ANTI_ALIAS_FLAG).apply { xfermode = PorterDuffXfermode(PorterDuff.Mode.CLEAR) }
    private val tp = TextPaint(Paint.ANTI_ALIAS_FLAG or Paint.SUBPIXEL_TEXT_FLAG)
    private fun hit(c: Canvas, scr: Scr, r: Rect, index: Int) {}
    private fun StudioLayout.Box.rect() = Rect(x, y, right, bottom)

    fun viewport(stack: List<Scr>): Rect? {
        if (!look.pig) return null
        val s = stack.lastOrNull { !it.overlay && !it.dialog } ?: return null
        return when {
            s.channels || s.guide -> osd.geometry(s).video.rect()
            s.menuPage && !s.gallery && session.channel != null -> StudioMenuLayout.video.rect()
            else -> null
        }
    }

    private fun Canvas.fill(l: Int, t: Int, r: Int, b: Int, color: Int, radius: Int = 0) {
        if (l >= r || t >= b) return
        p.color = color
        if (radius == 0) drawRect(Rect(l,t,r,b), p)
        else drawRoundRect(RectF(Rect(l,t,r,b)),radius.toFloat(),radius.toFloat(),p)
    }

    private fun Canvas.art(name: String, area: Rect, backdrop: Boolean = false) {
        val image = skin.bitmap(skin.name + "/" + name + ".webp") ?: return
        p.color = Color.WHITE
        p.alpha = if (backdrop && look.dark >= 3) (look.dark - 3) * 255 / 10 else 255
        drawBitmap(image, null, area, p)
        p.alpha = 255
        if (backdrop && look.dark in 1..2)
            fill(area.left,area.top,area.right,area.bottom,if (look.dark == 1) 0x88000000.toInt() else Color.BLACK)
    }

    private fun font(size: Float, weight: Int) {
        tp.typeface = skin.font(when (weight) {
            1 -> "Bold;28"
            2 -> "Display;28"
            3 -> "Symbols;28"
            else -> "Regular;28"
        }).face
        tp.textSize = size
    }

    private fun width(s: String, size: Float, weight: Int = 0): Int {
        font(size, weight)
        return ceil(tp.measureText(s)).toInt()
    }

    // Labels and metadata may shrink to fit. Programme names use ellipses.
    private fun Canvas.label(value: String, l: Int, r: Int, cy: Int, size: Float, color: Int = white,
                             weight: Int = 0, align: Int = 0, fit: Boolean = false): Int {
        if (r <= l || value.isBlank()) return l
        val s = if ('\n' in value) value.replace('\n',' ') else value
        font(size, weight)
        val room = (r - l).toFloat()
        var w = tp.measureText(s)
        if (w > room && fit) {
            tp.textSize = max(size * .72f, size * max(1f,room - 3) / w)
            w = tp.measureText(s)
        }
        val text = if (w > room) TextUtils.ellipsize(s, tp, room, TextUtils.TruncateAt.END).toString() else s
        if (text.isEmpty()) return l
        if (text !== s) w = tp.measureText(text)
        val x = when (align) { 1 -> l + (room - w) / 2; 2 -> r - w; else -> l.toFloat() }
        val metrics = tp.fontMetrics
        tp.color = color
        val base = cy - (metrics.ascent + metrics.descent) / 2
        drawText(text, x, base, tp)
        osd.probe?.invoke(Rect(x.toInt(), (base - tp.textSize * .78f).toInt(),
            ceil(x + w).toInt(), (base + tp.textSize * .18f).toInt()), text, s, tp.textSize, "Studio", true)
        return ceil(x + w).toInt()
    }

    /** Measure both parts separately. Never let a long date consume the seconds slot. */
    private fun Canvas.clock(t: Long, right: Int, cy: Int, size: Float, dateLeft: Int? = null): Int {
        val minutes = osd.classicTime(t)
        val seconds = osd.classicTime(t,"%S")
        val small = size * .53f
        val split = right - width(seconds, small) - 2
        val end = split - max(8, (size * .18f).roundToInt())
        val left = end - width(minutes, size, 1) - 2
        label(minutes, left, end, cy, size, white, 1, 2)
        label(seconds, split, right, cy + (size * .18f).roundToInt(), small, muted, 0, 2)
        if (dateLeft != null) {
            val date = osd.classicTime(t,"%A, %e %B").replaceFirstChar { it.uppercase() }
            label(date,dateLeft,left-31,cy,26*scale,muted,align=2,fit=true)
        }
        return left
    }

    private fun number(i: Int) = i.toString().padStart(2,'0')
    private fun hm(t: Long) = osd.classicTime(t)
    private fun minutes(t: Long) = ((max(0L,t) + 30) / 60).toString() + " " + tr("мин")
    private fun remaining(e: Event, t: Long) = tr("Осталось:").trimEnd(':') + " " + minutes(e.end - t)
    private fun fraction(e: Event, t: Long) = ((t-e.start).toFloat() / max(1L,e.end-e.start)).coerceIn(0f,1f)
    private fun Canvas.track(l: Int, r: Int, cy: Int, ratio: Float, color: Int, height: Int = 7,
                             rail: Int = 0x39ffffff, thumb: Boolean = false) {
        if (r <= l) return
        val y = cy - height/2
        val x = l + ((r-l)*ratio.coerceIn(0f,1f)).roundToInt()
        fill(l,y,r,y+height,rail,5)
        fill(l,y,x,y+height,color,5)
        if (thumb) art("dot",Rect(x-21,cy-21,x+21,cy+21))
    }
    private fun Canvas.levels(x: Int, y: Int, color: Int, h: Int = 16) {
        for (i in 0..4) {
            val a = when(i){ 1 -> h*3/4; 2 -> h; 3 -> h/2; else -> h/4 }
            fill(x+i*7,y-a,x+i*7+4,y+a,color,2)
        }
    }

    private fun Canvas.logo(ch: Channel?, box: Rect) {
        if (ch != null && !box.isEmpty) session.picon(ch)?.let { osd.fit(this,it,box) }
    }

    private fun Canvas.backdrop(g: StudioLayout) {
        val v = g.video.rect()
        if (g.guide || film) {
            val bg = if (film) 0x0b0b0c else if (deck) 0x100f17 else 0x080f20
            val a = if (look.dark >= 3) (look.dark-3)*255/10 else 255
            fill(0,0,1920,1080,(a shl 24) or if (look.dark == 2) 0 else bg)
        } else {
            // Mirror only the raster layer. Text and glyphs are always upright.
            save()
            if (g.flip && glass) { translate(1920f,0f); scale(-1f,1f) }
            art("background",Rect(0,0,1920,1080),true)
            restore()
        }
        if (look.pig) {
            val radius = if (film && !g.guide) 0f else 25f
            drawRoundRect(RectF(v),radius,radius,clear)
        }
        if (film && !g.guide) {
            save()
            if (g.flip) { translate(1920f,0f); scale(-1f,1f) }
            art("veil",Rect(606,0,1920,750))
            restore()
        }
    }

    fun draw(c: Canvas, scr: Scr, playing: Src, now: Long): Boolean {
        when {
            scr.bar -> c.live(scr,playing,now)
            scr.channels || scr.guide -> {
                val g = osd.geometry(scr)
                val src = scr.source(if (scr.guide) "Event" else "ServiceEvent") as? Src
                c.backdrop(g)
                c.header(scr,g,src,now)
                if (scr.guide) c.guide(scr,g,src,now) else {
                    rows(c,scr,g,now,false)
                    c.details(scr,g,src,now)
                }
                c.footer(scr,src,now)
            }
            scr.side -> c.legend(scr)
            scr.menuPage -> c.settings(scr, playing, now)
            scr.categories -> c.categories(scr,now)
            else -> return false
        }
        return true
    }
    private fun Canvas.header(scr: Scr, g: StudioLayout, src: Src?, now: Long) {
        val b = g.board
        val total = scr.list.items.size
        val count = if (total == 0) "0 / 0" else number(scr.list.sel+1)+"  /  "+total
        if (scr.guide) {
            hit(this,scr,Rect(34,12,1880,107),-3)
            val title = if (scr.schedule) tr("Программа и архив") else scr.title
            val end = label(title,48,680,60,37*scale,white,1,fit=true)
            if (scr.schedule) {
                val ch = src?.ch
                logo(ch,Rect(end+27,35,end+110,85))
                label(scr.title,end+125,1050,60,31*scale,white,1)
            }
            clock(now,1876,60,46*scale,1080)
            return
        }
        val category = KeyEvent.KEYCODE_PROG_BLUE
        if (film) {
            val end = b.right - 20
            val n = if (look.num) width(count,23*scale) else 0
            if (look.num) label(count,end-n-4,end,70,23*scale,muted,align=2)
            val titleEnd = label(scr.title,b.x+19,end-n-60,70,46*scale,white,1,fit=true)
            label("⌄",titleEnd+12,end-n-6,64,34*scale,accent,3)
            hit(this,scr,Rect(b.x,15,end,120),-category)
            clock(now,g.video.right-63,69,48*scale)
            return
        }
        val cy = if (deck) 49 else if (glass) 52 else 59
        val left = if (glass) {
            art("logo",Rect(38,25,106,79))
            val end = label("Enigma",130,387,cy,39*scale,white,1)
            val edge = label("TV",end+7,466,cy,39*scale,accent,1)+37
            fill(edge,cy-19,edge+2,cy+19,0x55ffffff)
            edge+38
        } else {
            for (i in 0..3) {
                val x = 46 + i%2*20
                val y = cy - 16 + i/2*20
                fill(x,y,x+15,y+15,if (i==1 || i==2) (accent and 0xffffff) or 0xab000000.toInt() else accent,4)
            }
            101
        }
        val n = if (glass || !look.num) 0 else width(count,28*scale)+65
        val end = label(scr.title,left,1020-n,cy,(if (glass) 35 else if (deck) 38 else 40)*scale,white,1)
        label("⌄",end+7,end+58,cy-5,34*scale,muted,3,1)
        hit(this,scr,Rect(left-24,12,end+65,cy*2-4),-category)
        if (n>0) {
            fill(end+77,cy-17,end+79,cy+17,0x55ffffff)
            label(count,end+105,1080,cy,28*scale,muted)
        }
        clock(now,1876,cy,(if(deck)44 else 49)*scale,1100)
        if (glass && look.num) label(count,1550,1870,1032,27*scale,muted,align=2)
    }

    private var lastTop = -1
    private var lastIndex = -1
    private var lastCapacity = 0

    /** During key repeat the LG bridge only repaints changed cells. */
    fun rows(c: Canvas, scr: Scr, g: StudioLayout, now: Long, rapid: Boolean) {
        val m = scr.list
        m.rows = g.capacity
        m.top = g.start(m.sel,m.items.size)
        val b = g.board
        val partial = rapid && lastTop == m.top && lastCapacity == m.rows
        if (rapid) {
            c.save()
            c.clipRect(b.x-9,b.y-8,b.right+9,b.bottom+8)
            if (!partial) {
                c.drawRect(Rect(0,0,1920,1080),clear)
                c.backdrop(g)
            }
        }
        for (i in m.top until min(m.top+m.rows,m.items.size)) {
            val box = g.cell(i-m.top)
            val r = box.rect()
            hit(c,scr,r,i)
            if (partial && i != lastIndex && i != m.sel) continue
            if (partial) {
                c.save()
                val pad = if (g.tiled) 8 else 0
                val dy = min(pad,g.gap/2)
                c.clipRect(r.left-pad,r.top-dy,r.right+pad,r.bottom+dy)
                c.drawRect(Rect(0,0,1920,1080),clear)
                c.backdrop(g)
                c.restore()
            }
            val ch = m.items[i].data as? Channel ?: continue
            val event = if (look.prog || look.bar) session.rowEvent(ch) else null
            val on = i == m.sel
            if (g.tiled) c.tile(r,ch,event,i,on,now,g.gap)
            else c.row(r,ch,event,i,on,now)
        }
        if (!partial) c.scrollbar(scr,g)
        if (rapid) c.restore()
        lastTop = m.top
        lastIndex = m.sel
        lastCapacity = m.rows
    }

    private fun Canvas.scrollbar(scr: Scr, g: StudioLayout) {
        val m = scr.list
        if (!look.scrollbar || m.items.size <= m.rows) return
        val b = g.board
        val x = b.right + if (g.tiled) 11 else 6
        val h = max(10,b.h*m.rows/m.items.size)
        val y = b.y + (b.h-h)*m.top.coerceAtMost(m.items.size-m.rows)/(m.items.size-m.rows)
        fill(x,y,x+4,y+h,(accent and 0xffffff) or 0x86000000.toInt(),2)
    }

    private fun Canvas.row(r: Rect, ch: Channel, e: Event?, i: Int, on: Boolean, now: Long) {
        val h = r.height()
        val y = r.centerY()
        if (on) art("focus",r) else fill(r.left+22,r.bottom-1,r.right-23,r.bottom,0x18ffffff)
        val two = film && h >= 53 && look.prog && e != null
        val f = min(31f*scale, h * if (two) .4f else .7f)
        val cols = if (two) y - (h*.175f).toInt() else y
        val num = number(i+1)
        var x = r.left+14
        val locked = osd.classicLocked(ch)
        if (look.num || locked) {
            val n = max(if (glass) 48 else 44,width(num,f*.81f)+7)
            label(num,x,x+n,y,f*.81f,if(locked)0xffff7777.toInt() else if(on && film)accent else muted,align=1)
            x += n+7
        }
        if (look.logos>0) {
            val logoH = min(h-7,if(glass)45 else 48)
            val w = if (look.logos==2) (logoH*2.08f).roundToInt() else (logoH*1.17f).roundToInt()
            session.picon(ch)?.let {
                osd.fit(this,it,Rect(x,y-logoH/2,x+w,y+(logoH+1)/2))
                x += w+14
            }
        }
        val arc = look.archive && ch.hasArchive
        val right = r.right - if (look.archive || film) 63 else 18
        if (film && on) levels(right+14,y,accent,min(17,h/3))
        else if (arc) archiveIcon(right+29,y,min(f,27f),on)
        val withEvent = e != null && look.prog
        val cw = when {
            film && !two && withEvent -> (right-x)/2
            glass && withEvent -> min((right-x)/2, (266*scale).toInt())
            glass && look.bar && e!=null -> right-x-78
            else -> right-x
        }
        label(ch.name,x,x+cw-5,cols,f,white,1,fit=film)
        if (film) {
            if (two && withEvent) label(e!!.title,x,right,y+(h*.2f).toInt(),f*.79f,if(on)accent else muted)
            else if (withEvent) label(e!!.title,x+cw+9,right,y,f,muted)
        } else {
            x += cw
            if (look.bar && e != null) {
                if (!withEvent) x = right-69
                track(x,right.coerceAtMost(x+67),y,fraction(e,now),if(on)accent else 0xff92c4e6.toInt(),6)
                x += 87
            }
            if (withEvent) label(e!!.title,x+5,right,y,.96f*f,if(on) white else muted)
        }
    }

    private fun Canvas.tile(r: Rect, ch: Channel, e: Event?, i: Int, on: Boolean, now: Long, gap: Int) {
        val h = r.height()
        val index = if (deck) 0 else i % palette.size
        val pad = minOf(8,h/12,gap/2)
        art(if (on) "focus" else "tile$index", Rect(r.left-8,r.top-pad,r.right+8,r.bottom+pad))
        val color = if (on) ink else white
        val hint = if (on) ink else if (deck) muted else Color.BLACK or palette[index]
        val small = h < 90
        val f = min(30f*scale,h*(if (small) .78f else .215f))
        val margin = if (small) 9 else if (deck) 17 else 22
        val y = if (small || !look.prog && !look.bar) r.centerY() else r.top + (h*.23f).roundToInt()
        var x = r.left+margin
        val right = r.right-margin
        val id = number(i+1)
        val locked = osd.classicLocked(ch)
        val edge = if (look.num || locked) right - width(id,f*.86f) - 13 else right
        if (look.num || locked) label(id,edge+7,right,y,f*.86f,if(locked)0xffeb5757.toInt() else if(on)ink else muted,align=2)
        if (look.logos>0) {
            val icon = session.picon(ch)
            val lh = min((f*1.49f).roundToInt(),(h*if(small).78f else .38f).toInt())
            val w = if (look.logos==2 && (icon==null || icon.width>icon.height*1.35)) (lh*1.87f).toInt() else lh
            if (icon != null) osd.fit(this,icon,Rect(x,y-lh/2,x+w,y+(lh+1)/2))
            if (icon != null) x += w+min(margin,lh/3)
        }
        val archive = look.archive && ch.hasArchive
        if (small) {
            val limit = edge - if (archive) 28 else 0
            val mid = if (e != null && look.prog) x+(limit-x)*48/100 else limit
            label(ch.name,x,mid,y,f,color,1,fit=true)
            if (look.prog && e != null) label(e.title,mid+11,limit,y,f,color)
            if (archive) archiveIcon(edge-12,y,min(20f,f),on)
            if (look.bar && e != null) track(r.left+16,right,r.bottom-2,fraction(e,now),hint,2)
            return
        }
        label(ch.name,x,edge,y,f,color,1,fit=true)
        if (look.prog && e!=null) label(e.title,r.left+margin,right,r.top+(h*.55f).roundToInt(),f*.98f,color)
        val t = r.top+(h*.827f).roundToInt()
        val end = if (archive) right-(f*1.4f).roundToInt() else right
        if (archive) archiveIcon(right-(f*.42f).toInt(),t,f*.86f,on)
        if (look.bar && e!=null) {
            val size = f*.79f
            val span = width("00:00",size)+2
            val fg = if (on) ink else 0xffe6e5f5.toInt()
            label(hm(e.start),r.left+margin,r.left+margin+span,t,size,fg)
            label(hm(e.end),end-span,end,t,size,fg,align=2)
            track(r.left+margin+span+11,end-span-11,t,fraction(e,now),
                if (on && !deck) 0xff096efa.toInt() else hint,6,if (on) 0x43244265 else 0x39ffffff)
        }
    }
    private fun Canvas.archiveIcon(x: Int, y: Int, size: Float, selected: Boolean) {
        val d = (size / 2).roundToInt()
        art(if (selected) "archive-on" else "archive", Rect(x-d,y-d,x+d,y+d))
    }

    private fun Canvas.flag(g: StudioLayout, nowLive: Boolean) {
        if (!look.pig) return
        val x = g.video.x + if (film && !g.guide) 99 else 21
        val y = g.video.y + if (film && !g.guide) 68 else 44
        val title = tr(if (nowLive) "Эфир" else "Запись").uppercase()
        val f = 21*scale
        val w = width(title,f,1)
        if (film && !g.guide) fill(x,y-7,x+14,y+7,0xffff5d51.toInt(),7)
        else {
            fill(x,y-23,x+w+75,y+23,0xaa0e1729.toInt(),22)
            levels(x+13,y,accent,12)
        }
        val l = x + if (film && !g.guide) 26 else 54
        label(title,l,l+w+3,y,f,white,1)
    }

    private fun Canvas.details(scr: Scr, g: StudioLayout, src: Src?, now: Long) {
        flag(g,session.archive == null)
        val ch = src?.ch ?: return
        val e = src.ev
        val v = g.video
        val l = when {
            film -> v.x+100
            glass -> v.x+14
            deck -> if (g.flip) 43 else 653
            else -> v.x+6
        }
        val r = when {
            film -> v.right-72
            glass -> v.right-14
            deck -> l+747
            else -> v.right-6
        }
        val y = if (film) 524 else if (deck) 145 else if (glass) 558 else 499
        val f = min(if (deck) 1.16f else 1.26f,scale)
        val titleY = y + if (film) 88 else if (deck) 66 else 64
        val bottom = if (glass) 959 else if (deck) 421 else 969
        val right = if (e == null) r else {
            val left = r - min((r-l)*47/100,width(remaining(e,now),25*f)+8)
            label(remaining(e,now),left,r,y,25*f,muted,align=2,fit=true)
            left - 12
        }
        if (film) {
            val end = label(ch.name.uppercase(),l,min(l+500,right-228),y,26*scale,accent,1)
            if (e!=null) label(hm(e.start)+" – "+hm(e.end),end+34,right,y,26*scale,white,fit=true)
        } else {
            levels(l,y,accent)
            val hd = session.videoSize?.second?.takeIf { ch === session.channel && it >= 720 }
            val arc = deck && look.archive && ch.hasArchive
            val end = label(ch.name,l+46,right-(if(hd!=null)61 else 0)-(if(arc)136 else 0),y,28*f,accent,1,fit=true)
            var px = end+16
            if (hd!=null) {
                fill(px,y-14,px+50,y+14,accent,6)
                fill(px+2,y-12,px+48,y+12,0xff152035.toInt(),5)
                label(if(hd>=2160)"UHD" else "HD",px,px+50,y,18f,accent,1,1)
                px+=70
            }
            if (arc) {
                archiveIcon(px+11,y,22*f,false)
                val endX = label(tr("Архив"),px+32,right,y,22*f,accent,fit=true)
                hit(this,scr,Rect(px-6,y-23,endX+9,y+23),-KeyEvent.KEYCODE_GUIDE)
            }
        }
        if (e==null) return
        val titleSize = when { film->87f; deck->55f; glass->49f; else->51f }
        label(e.title,l,r,titleY,titleSize*f,white,if(film)2 else 1,fit=true)
        val cy = titleY + if (film) 87 else if (deck) 65 else 59
        if (film) track(l,r,cy,fraction(e,now),accent,5)
        else timeline(l,r,cy,e,fraction(e,now),25*f)
        val top = cy + if (film) 29 else 33
        val upcoming = src.more.ifEmpty { listOfNotNull(src.next) }
        val body = if (look.description) e.desc.orEmpty() else ""
        val step = (46*f).roundToInt()
        val keep = if (body.isBlank()) 0 else (66*f).roundToInt()
        val reserve = max(0,bottom-top-keep)
        val count = if (deck) min(upcoming.size,if (scale>1.18f) 2 else 3)
            else if (film) min(upcoming.size,2) else min(upcoming.size,max(0,(reserve-31)/step))
        val inline = film || glass && count == 1
        val start = when {
            count == 0 || deck -> bottom
            inline -> bottom - if (film) 94 else 64
            else -> bottom-count*step-55
        }
        if (body.isNotEmpty()) osd.classicBody(this,scr,Rect(l,top,r,start-6),body,
            (if (film || deck) 29 else if(glass)27 else 28)*scale,white,src,1.19f)
        if (count==0) return
        if (deck) {
            val x = if (g.flip) r+65 else 1479
            val end = if(g.flip)v.x-30 else 1875
            val dy = min((96*f).toInt(),251/count)
            val y0 = 252 - (dy*count+46)/2
            fill(x-34,y0,x-32,y0+dy*count+41,0x33ffffff)
            label(tr("Далее на канале"),x,end,y0+17,24*f,muted,fit=true)
            for (i in 0 until count) {
                val yy = y0+60+dy*i
                label(hm(upcoming[i].start),x,end,yy,25*f,accent,1)
                label(upcoming[i].title,x,end,yy+dy*38/100,27*f,white,1,fit=true)
            }
        } else if (inline) {
            val y0 = start+40
            if (glass) fill(l,start,r,start+1,0x55ffffff)
            val x = label(tr("Далее").uppercase(),l,l+152,y0,20*f,muted,1,fit=true)+20
            val room = (r-x)/count
            for (i in 0 until count) following(upcoming[i],x+room*i,x+room*(i+1)-8,y0,26*f)
        } else {
            fill(l,start,r,start+1,0x45ffffff)
            label(tr("Далее на канале"),l,r,start+31,23*f,muted)
            for (i in 0 until count) following(upcoming[i],l,r,start+56+step*i+step/2,27*f)
        }
    }

    private fun Canvas.following(e: Event, l: Int, r: Int, y: Int, size: Float) {
        val x = label(hm(e.start),l,r,y,size,accent,1)
        label(e.title,x+19,r,y,size,white,fit=true)
    }

    private fun Canvas.timeline(l: Int, r: Int, y: Int, e: Event, part: Float, size: Float) {
        val n = width("00:00",size,1)+5
        label(hm(e.start),l,l+n,y,size,white,1)
        label(hm(e.end),r-n,r,y,size,white,1,2)
        track(l+n+14,r-n-14,y,part,accent,if (film) 5 else 8,thumb=glass)
    }

    private fun Canvas.guide(scr: Scr, g: StudioLayout, src: Src?, now: Long) {
        val b = g.board
        val v = g.video
        val m = scr.list
        m.rows = g.capacity
        m.top = g.start(m.sel,m.items.size)
        val bg = if (deck || film) 0xff22202d.toInt() else 0xff142346.toInt()
        fill(b.x-14,125,b.right+14,958,bg,27)
        val selected = src?.ev
        val day = selected?.let { osd.classicDay(it.start) }.orEmpty()
        label(day,b.x+23,b.right-29,157,28*scale,white,1)
        for (i in m.top until min(m.top+m.rows,m.items.size)) {
            val row = m.items[i]
            val r = g.cell(i-m.top).rect()
            val e = row.data as? Event ?: (row.data as? Pair<*, *>)?.second as? Event
            val title = row.cols.lastOrNull().orEmpty()
            val live = e!=null && now>=e.start && now<e.end
            val rec = title.startsWith("● ") || e!=null && !scr.schedule && e.end<=now && src?.ch?.hasArchive==true
            val on = i==m.sel
            val color = if(on) ink else if(!row.enabled) muted else white
            val cy = r.centerY()
            val f = min(30*scale,r.height()*.64f)
            if (on) {
                if (type.tiled) art("guide",r)
                else fill(r.left,r.top+2,r.right,r.bottom-2,accent,12)
            } else fill(r.left+19,r.bottom-1,r.right-19,r.bottom,0x16ffffff)
            hit(this,scr,r,i)
            val date = e?.let { osd.classicDay(it.start) }.orEmpty()
            val stamp = if (e==null) row.cols.dropLast(1).joinToString(" ")
                else (if (day==date) "" else "$date  ") + hm(e.start)
            val end = label(stamp,r.left+19,r.left+300,cy,f,color,fit=true)
            val status = when {
                "⏰ " in title -> tr("Таймер")
                live -> tr("Эфир")
                rec && look.archive -> tr("Запись")
                else -> ""
            }
            val x = if (status.isEmpty()) r.right-14 else r.right-30-width(status,f*.8f)-24
            label(title.removePrefix("● ").removePrefix("⏰ "),max(end+33,r.left+145),x,cy,f,color,if(on)1 else 0)
            label(status,x+7,r.right-20,cy,f*.8f,if(on)ink else muted,align=2)
            if (on && e != null && live) track(r.left+22,r.right-22,r.bottom-8,fraction(e,now),ink,4,0x44634b31)
        }
        scrollbar(scr,g)
        if (selected!=null) {
            val nowShowing = now>=selected.start && now<selected.end
            val status = if(nowShowing) "Сейчас в эфире" else if(selected.start>now) "Далее" else "Запись"
            label(tr(status),v.x,v.right-255,567,28*scale,accent,1,fit=true)
            label(hm(selected.start)+" – "+hm(selected.end),v.right-250,v.right,567,27*scale,white,align=2,fit=true)
            label(selected.title,v.x,v.right,635,49*scale,white,1,fit=true)
            osd.classicBody(this,scr,Rect(v.x,688,v.right,946),selected.desc.orEmpty(),30*scale,white,src,1.18f)
        }
    }
    private class Hint(val key: String, val name: String, val code: Int, val color: Int = 0, val hold: Boolean = false)

    private fun Canvas.footer(scr: Scr, src: Src?, now: Long) {
        val actions = ArrayList<Hint>()
        val left = if (glass) 54 else 44
        val right = if (scr.menuPage || glass && scr.channels && look.num) 1610 else if (film && scr.channels) 1640 else 1876
        val y = if (deck) 1034 else 1029
        val keys = look.digits
        val color = !look.noButtons
        fun add(k: String, text: String, code: Int, dot: Int = 0, long: Boolean = false) {
            if (text.isNotBlank()) actions.add(Hint(k,tr(text),code,if (color) dot else 0,long))
        }
        val red = 0xffff5766.toInt()
        val blue = 0xff5096ff.toInt()
        val yellow = 0xffffcb42.toInt()
        val green = 0xff49c790.toInt()
        val channel = src?.ch
        val guide = if (channel?.hasArchive==true) "Архив" else "Программа"
        val back = KeyEvent.KEYCODE_BACK
        val ok = KeyEvent.KEYCODE_DPAD_CENTER
        val groups = KeyEvent.KEYCODE_PROG_BLUE
        val epg = KeyEvent.KEYCODE_GUIDE
        val menu = KeyEvent.KEYCODE_MENU
        val desc = KeyEvent.KEYCODE_INFO
        if (scr.channels && type.tiled) {
            add("✥","Каналы",0)
            add("OK",scr.textForWatch(),ok)
            add("←","Категории",groups,blue,true)
            add("→",guide,epg,red,true)
            add("OK","Действия",menu,yellow,true)
            if (keys) add("2","Описание",desc)
            add("↶","Назад",back)
        } else if (scr.channels) {
            val linked = scr.directionLinks
            add(if (color) "" else if(linked) "→" else "EPG","Программа",epg,red)
            add(if (color) "" else if(linked) "←" else "▶Ⅱ","Категории",groups,blue)
            add(if (color) "" else if(keys) "0" else "OK","Действия",menu,yellow,!color&&!keys)
            if (color || keys) add(if (!color) "2" else "INFO","Описание",desc)
            add("OK",scr.textForWatch(),ok)
        } else if (scr.guide) {
            val event = src?.ev
            val guideKeys = scr.text("key_red") != null
            val past = event != null && channel?.hasArchive == true && event.start < now && event.start > now-channel.archiveSeconds
            val action = when {
                !guideKeys -> "Открыть"
                event==null || !past -> "Подробно"
                event.end>now -> "Смотреть с начала"
                else -> "Смотреть"
            }
            if (color || keys) {
                if (guideKeys) {
                    add(if(color)"" else "0",scr.text("key_red").orEmpty(),KeyEvent.KEYCODE_PROG_RED,red)
                    add(if(color)"" else "1","Категории",groups,blue)
                    add(if(color)"" else "3","Каналы",KeyEvent.KEYCODE_PROG_YELLOW,yellow)
                }
            } else add("↑↓","Передачи",0)
            if (event != null) add("OK",action,ok)
            if (!scr.text("key_green").isNullOrEmpty())
                add(if(color)"" else if(keys)"8" else "OK","Напомнить",KeyEvent.KEYCODE_PROG_GREEN,green,!color&&!keys)
            if (!guideKeys) add("OK","Подробно",0,long=true)
            add("↶","Назад",back)
        } else {
            add("↑↓","Выбор",0)
            add("OK",when {
                scr.name == "Menu" -> "Открыть"
                scr.name == "Setup" && scr.list.cur?.data is Opt -> "Выбрать значение"
                else -> "Выбрать"
            },ok)
            if (scr.name == "Setup" && scr.list.cur?.data is Opt)
                add("→","Изменить", KeyEvent.KEYCODE_DPAD_RIGHT)
            if (scr.categories) add(if(keys)"0" else "OK","Действия",menu,yellow,!keys)
            add(if (scr.categories) "↶" else "← / ↶","Назад",back)
        }
        if (actions.isEmpty()) return
        if (film) {
            fill(58,977,1860,979,0x33ffffff)
            if (scr.channels) label("Enigma TV",1650,1860,y,29*scale,white,1,2,true)
        }
        val title = tr("Удерживайте")
        val first = actions.indexOfFirst { it.hold }
        val last = actions.indexOfLast { it.hold }
        val room = right-left
        var f = 27*scale
        fun keyWidth(a: Hint): Int = (if (a.color!=0) (f*1.35f).toInt() else 0) +
            if(a.key.isBlank()) 0 else max((2.3f*f).toInt(),width(a.key,f*.79f,1)+29)
        fun span(a: Hint) = keyWidth(a)+width(a.name,f,1)+3
        fun heldTitle() = if (first<0) 0 else width(title,f,1)+68
        fun total() = actions.sumOf { span(it) } + heldTitle()
        repeat(3) {
            val need = total()+max(0,actions.size-1)*35
            if (need>room) f *= room.toFloat()/need
        }
        val gap = min(if (scr.menuPage) 45 else if (actions.size>4 && !type.tiled) 57 else 500,
            (room-total())/max(1,actions.size-1))
        var x = left
        for ((i,a) in actions.withIndex()) {
            val start = x
            if (i==first) {
                val end = x+heldTitle()+actions.subList(first,last+1).sumOf { span(it) }+gap*(last-first)
                fill(x-14,y-32,end+14,y+32,(accent and 0xffffff) or 0x23000000,17)
                val mid = x+heldTitle()-28
                label(title,x+6,mid-10,y,f,accent,1,fit=true)
                fill(mid,y-16,mid+1,y+16,0x65ffffff)
                x += heldTitle()
            }
            val tx = x+keyWidth(a)
            if (a.color!=0) {
                val size = (f*.76f).roundToInt()
                fill(x,y-size/2,x+size,y+(size+1)/2,a.color,size)
                x += (f*1.35f).toInt()
            }
            if (a.key.isNotEmpty()) {
                val h = max(15,(f*.7f).toInt())
                fill(x,y-h,tx-11,y+h,if(a.hold)accent else 0x55ffffff,10)
                if(!a.hold) fill(x+1,y-h+1,tx-12,y+h-1,0xff292835.toInt(),9)
                val mid = (x+tx-11)/2
                val sym = a.key.any { it.code > 127 }
                when (a.key) {
                    "↶" -> art("back",Rect(mid-13,y-13,mid+13,y+13))
                    "✥" -> art("arrows",Rect(mid-17,y-14,mid+17,y+14))
                    else -> label(a.key,x+2,tx-13,y,if(sym)f else f*.78f,if(a.hold)ink else white,if(sym)3 else 1,1,true)
                }
            }
            x = label(a.name,tx,min(right,tx+width(a.name,f,1)+4),y,f,if(a.hold)accent else white,1)
            if(a.code>0) hit(this,scr,Rect(start,y-35,x+11,y+35),-a.code)
            x+=gap+3
        }
    }

    private fun Canvas.settings(scr: Scr, playing: Src, now: Long) {
        val m = scr.list
        val g = StudioMenuLayout(scale, m.items.size)
        val v = StudioMenuLayout.video.rect()
        val video = look.pig && playing.ch != null && !scr.gallery
        if (glass) art("background", Rect(0,0,1920,1080), true)
        else {
            val bg = when { film -> 0x100f10; deck -> 0x14131b; else -> 0x091328 }
            val a = if (look.dark >= 3) (look.dark-3)*255/10 else 255
            fill(0,0,1920,1080,(a shl 24) or if (look.dark == 2) 0 else bg)
            fill(32,106,1136,978,0x0effffff,22)
            fill(1150,106,1889,978,0x0effffff,22)
        }
        if (video) drawRoundRect(RectF(v),25f,25f,clear)
        val start = if (glass) {
            art("logo",Rect(38,25,106,79))
            130
        } else 48
        val end = label("Enigma",start,420,52,39*scale,white,1)
        val edge = label("TV",end+7,495,52,39*scale,accent,1)+37
        fill(edge,33,edge+2,71,0x55ffffff)
        val right = clock(now,1876,52,48*scale)-30
        val parent = osd.stack.lastOrNull { it !== scr && it.name == "Menu" }
        val path = if (scr.name == "Setup" && parent != null) parent.title + "    ›    " + scr.title else scr.title
        label(path,edge+38,right,52,35*scale,white,1,fit=true)
        hit(this,scr,Rect(20,14,1876,104),-3)
        m.rows = g.capacity
        m.top = m.sel/m.rows*m.rows
        for (i in m.top until min(m.top+m.rows,m.items.size)) {
            val row = m.items[i]
            val t = g.y(i-m.top)
            val b = g.y(i-m.top+1)
            val y = (t+b)/2
            val on = i == m.sel
            val f = min((b-t)*.58f,34*scale)
            val color = if (on && !glass) ink else if (row.enabled) white else muted
            if (on) {
                if (glass) art("focus",Rect(46,t,1121,b))
                else fill(48,t,1118,b-2,accent,13)
            } else if (i+1 < m.items.size) fill(63,b-1,1107,b,0x2295b5d6)
            val index = if (scr.gallery) 1 else 0
            val value = if (scr.name == "Menu") "›" else row.cols.getOrNull(index+1).orEmpty()
            val x = 1070 - min(405,width(value,f,1)+12)
            label(row.cols.getOrNull(index).orEmpty(),88,x-16,y,f,color,if(on)1 else 0,fit=true)
            label(value,x,1070,y,f,if(on)color else muted,if(on)1 else 0,2,true)
            hit(this,scr,Rect(44,t,1118,b),i)
        }
        if (look.scrollbar && m.items.size > m.rows) {
            val h = max(10,748*m.rows/m.items.size)
            val y = 165 + (748-h)*m.top.coerceAtMost(m.items.size-m.rows)/(m.items.size-m.rows)
            fill(1121,165,1126,913,0x55a0c6dc,2)
            fill(1121,y,1126,y+h,accent,2)
        }
        val item = m.cur
        val heading = item?.cols?.getOrNull(if (scr.gallery) 1 else 0).orEmpty()
        if (scr.gallery) scr.image("preview")?.let { osd.fit(this,it,v) }
        if (video) {
            val live = session.archive == null
            val flag = tr(if (live) "Эфир" else "Запись").uppercase()
            val w = width(flag,22*scale,1)
            fill(v.left+21,v.top+19,v.left+87+w,v.top+68,0xbe081428.toInt(),24)
            fill(v.left+38,v.top+37,v.left+51,v.top+50,accent,6)
            label(flag,v.left+62,v.left+75+w,v.top+43,22*scale,white,1)
            val ch = playing.ch!!
            val x = label(ch.name,1182,if (playing.ev == null)1856 else 1508,555,28*scale,accent,1,fit=true)
            label(playing.ev?.title.orEmpty(),x+35,1856,555,28*scale,white)
            fill(1172,596,1869,598,0x358da7d5)
        }
        val cy = when { video -> 648; scr.gallery -> 574; else -> 178 }
        label(heading,1182,1857,cy,44*scale,white,1,fit=true)
        val help = when {
            scr.gallery -> tr(scr.hint)
            item?.data is Opt -> StudioHelp.option(item.data)
            else -> scr.text("menuHelp") ?: scr.text("description")?.takeIf { it.isNotBlank() } ?: tr(scr.hint)
        }
        osd.classicBody(this,scr,Rect(1182,cy+47,1857,949),help,33*scale,white,playing,1.26f)
        if (m.items.isNotEmpty())
            label(number(m.sel+1)+"   /   "+m.items.size,1622,1870,1032,27*scale,muted,align=2,fit=true)
        footer(scr,null,now)
    }

    private fun Canvas.categories(scr: Scr, now: Long) {
        val m = scr.list
        val bg = if (deck || film) 0xff14131b.toInt() else 0xff0a1429.toInt()
        fill(0,0,1920,1080,bg)
        hit(this,scr,Rect(20,14,1876,104),-3)
        label(scr.title,48,1480,58,39*scale,white,1,fit=true)
        clock(now,1872,58,46*scale)
        val top = 121
        val end = 1876
        m.rows = min(m.items.size.coerceAtLeast(1),max(1,(830/(60*scale)).toInt()))
        m.top = m.sel/m.rows*m.rows
        val step = min(830/m.rows,(66*scale).toInt())
        for (i in m.top until min(m.top+m.rows,m.items.size)) {
            val row = m.items[i]
            val y = top + (i-m.top)*step
            val on = i==m.sel
            val color = if (on) ink else if (row.enabled) white else muted
            val f = min(step*.56f,31*scale)
            val value = row.cols.getOrNull(1).orEmpty()
            val x = end - min(405,width(value,f,1)+24)
            if (on) fill(44,y,end,y+step-2,accent,13)
            label(row.cols.firstOrNull().orEmpty(),68,x-12,y+step/2,f,color,if(on)1 else 0,fit=true)
            label(value,x,end-18,y+step/2,f,color,if(on)1 else 0,2,true)
            hit(this,scr,Rect(44,y,end,y+step),i)
        }
        footer(scr,null,now)
    }

    // Numeric editing never covers the channel that is being reordered.
    private fun Canvas.legend(scr: Scr) {
        val parent = osd.stack.lastOrNull { it.channels || it.categories } ?: return
        val area = if (parent.categories) Rect(1070,126,1860,946)
            else osd.geometry(parent).let { g ->
                if (deck) Rect(47,96,1870,430)
                else Rect(g.video.x,140,g.video.right,932)
            }
        val m = scr.list
        m.rows = max(1,m.items.size)
        val cols = if (deck && !parent.categories) 3 else 1
        val lines = (m.rows+cols-1)/cols
        val step = min((56*scale).roundToInt(),(area.height()-36)/lines)
        val w = (area.width()-32)/cols
        val top = area.centerY()-step*lines/2
        fill(area.left,top-16,area.right,top+step*lines+16,0xff161827.toInt(),18)
        for ((i,row) in m.items.withIndex()) {
            val l = area.left+16+(i/lines)*w
            val t = top+i%lines*step
            if(i==m.sel) fill(l,t,l+w-3,t+step,accent,9)
            label(row.cols.first(),l+14,l+w-15,t+step/2,min(step*.62f,29*scale),if(i==m.sel)ink else white,fit=true)
            hit(this,scr,Rect(l,t,l+w,t+step),i)
        }
    }
    private fun Canvas.live(scr: Scr, src: Src, now: Long) {
        val ch = src.ch ?: return
        val e = src.ev
        val next = src.next
        val arc = session.archive
        val seek = session.seekPreview
        val t = if (arc!=null && e!=null) e.start+arc[0] else now
        val part = seek?.fraction ?: when {
            arc!=null && arc[1]>0 -> (arc[0].toFloat()/arc[1]).coerceIn(0f,1f)
            e!=null -> fraction(e,t)
            else -> 0f
        }
        val badge = session.badges()
        val status = badge.firstOrNull { it.second==11 }?.first ?:
            if (arc==null) tr("Эфир") else tr("Запись")
        val id = number(session.number(ch))
        val f = min(scale,1.21f)
        val name = if(film) ch.name.uppercase() else ch.name
        val title = e?.title.orEmpty()
        val left = e?.let { remaining(it,t) }.orEmpty()
        val rect = when {
            glass -> Rect(54,760,1866,1032)
            film -> Rect(0,528,1920,1080)
            else -> Rect(46,if(deck)814 else 816,1874,1036)
        }
        hit(this,scr,Rect(rect.left,if(film)750 else rect.top,rect.right,rect.bottom),-1)
        art("live",rect,true)
        val speed = scr.text("speed").orEmpty()
        val state = speed.ifEmpty { status.uppercase() }
        val subtitle = next?.title.orEmpty()
        val other = if (next!=null) minutes(next.end-next.start) else ""
        val channelX: Int
        val upper: Int
        val statusX: Int
        val streamEnd: Int
        val stateSize = 21*f
        val badgeWidth = width(state,stateSize,1)+60
        when {
            glass || film -> {
                upper = if(glass)818 else 802
                channelX = if(glass)293 else 149
                val size = (if(glass)40 else 29)*f
                logo(ch,if(glass)Rect(117,837,237,957) else Rect(76,776,129,829))
                val x = label(id,channelX,channelX+168,upper,size,accent,1)+22
                val channelEnd = label(name,x,1100-badgeWidth,upper,size,if(glass)white else accent,1,fit=true)
                statusX = channelEnd+29
                streamEnd = clock(now,if(glass)1815 else 1844,upper,48*f)-38
                if(glass) {
                    if(e!=null) {
                        val end = 1813 - width(left,27*f)-12
                        label(hm(e.start),293,423,892,31*f,accent,1)
                        label(title,433,end-12,892,38*f,white,1,fit=true)
                        label(left,end,1813,892,27*f,muted,align=2)
                    }
                    track(293,1813,939,part,accent,9,thumb=true)
                    if(next!=null) {
                        label(hm(next.start),293,423,980,31*f,muted)
                        label(subtitle,433,1588,980,32*f,muted)
                        label(other,1600,1813,980,27*f,muted,align=2)
                    }
                } else {
                    label(title,73,if (next==null)1844 else 1230,916,78*f,0xfffff9ed.toInt(),2,fit=true)
                    if(next!=null) {
                        fill(1265,867,1267,950,0x55ffffff)
                        val x1 = label(tr("Далее").uppercase(),1310,1640,883,21*f,accent,1)
                        label(hm(next.start),x1+25,1844,883,26*f,accent,1)
                        label(subtitle,1310,1844,932,33*f,white,1,fit=true)
                    }
                    if (e!=null) {
                        val end = 1844-width(left,27*f)-58
                        timeline(76,end,1006,e,part,28*f)
                        fill(end+25,987,end+27,1025,0x44ffffff)
                        label(left,end+39,1844,1006,27*f,muted,align=2)
                    }
                }
            }
            else -> {
                upper = 863
                channelX = if(deck)251 else 420
                if(deck) {
                    logo(ch,Rect(88,864,208,984))
                    val edge = channelX+width(id,28*f,1)+30
                    fill(channelX,upper-23,edge,upper+23,accent,11)
                    label(id,channelX,edge,upper,28*f,ink,1,1)
                    val channelEnd = label(name,edge+17,907-badgeWidth,upper,32*f,white,1,fit=true)
                    statusX = channelEnd+21
                } else {
                    logo(ch,Rect(79,843,174,938))
                    val light = look.dark == 0 || look.dark >= 10
                    label(id,187,342,891,69*f,if(light)0xff123963.toInt() else white,1,2,true)
                    label(name,78,342,980,39*f,if(light)ink else white,1,fit=true)
                    statusX = channelX
                }
                val split = if(deck)1286 else 1310
                streamEnd = split-40
                if(deck) fill(split,840,split+2,1010,0x40ffffff)
                val right = 1840
                val edge = clock(now,right,upper,44*f)
                if (e!=null) {
                    val end = streamEnd-width(left,25*f)-3
                    label(title,channelX,end-18,924,47*f,white,1,fit=true)
                    label(left,end,streamEnd,930,25*f,muted,align=2)
                    timeline(channelX,streamEnd,994,e,part,26*f)
                }
                if(next!=null) {
                    val x = split+34
                    val tint = if(deck)accent else 0xffe6d5ff.toInt()
                    label(tr(if(deck)"Далее" else "Далее на канале"),x,edge-20,upper,26*f,tint,fit=true)
                    label(subtitle,x,right,927,35*f,white,1,fit=true)
                    label(hm(next.start)+" – "+hm(next.end),x,right-134,994,26*f,tint,1,fit=true)
                    label(other,right-142,right,994,25*f,muted,align=2,fit=true)
                }
            }
        }
        if(glass) fill(statusX-10,upper-22,statusX+badgeWidth-4,upper+22,0x316ceaff,21)
        if(film) fill(statusX,upper-7,statusX+14,upper+7,0xffff5749.toInt(),7)
        else levels(statusX+2,upper,accent,12)
        val labelEnd = label(state,statusX+if(film)24 else 44,statusX+badgeWidth,upper,stateSize,if(film)white else accent,1)
        val sound = badge.firstOrNull { it.second==8 }?.first.orEmpty()
        val video = session.videoSize?.second?.takeIf { it>0 }?.let { it.toString()+"p" }
            ?: badge.firstOrNull { it.second==9 }?.first.orEmpty()
        val codec = session.detail("VideoCodec")
        val audio = badge.firstOrNull { it.second==6 }?.first?.let { "$it $sound".trim() } ?: session.detail("AudioCodec")
        val stats = listOf(session.detail("Bitrate"), video, codec, audio).filter { it.isNotBlank() }.joinToString("  |  ")
        if (stats.isNotEmpty()) {
            val size = min(24*f, max(17f, 24*f*(streamEnd-labelEnd-66)/width(stats,24*f,0)))
            val start = streamEnd-width(stats,size)-38
            if (start>labelEnd+10 && session.detail("Bitrate").isNotEmpty())
                art("signal",Rect(start,upper-12,start+24,upper+12))
            label(stats,labelEnd+26,streamEnd,upper,size,white,align=2,fit=true)
        }
        if (seek!=null) {
            val text = seek.target+"   "+seek.offset
            val x = 960-min(820,width(text,35*f,1)/2+29)
            val y = if (film || glass) 696 else 753
            fill(x,y-38,1920-x,y+38,0xf2121724.toInt(),16)
            label(text,x+15,1905-x,y,35*f,accent,1,1)
        }
    }
}
