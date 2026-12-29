package ru.e2tv

import android.content.Context
import android.content.SharedPreferences
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.graphics.Path
import android.graphics.Typeface
import android.os.SystemClock
import android.view.KeyEvent
import android.view.View
import kotlin.math.abs
import kotlin.math.roundToInt

/** A separate layer above video and OSD. Only the editor handles keys. */
internal class ClockOverlay(
    ctx: Context, prefs: SharedPreferences, private val osd: Osd, store: SkinStore,
    private val canShow: () -> Boolean
) : View(ctx) {
    private val editor = ClockEditor(prefs)
    val editing get() = editor.editing
    private val paint by lazy {
        Paint(Paint.ANTI_ALIAS_FLAG or Paint.SUBPIXEL_TEXT_FLAG).apply {
            typeface = store.open("fonts/tiny.ttf")?.let { store.typeface(it, "tiny.ttf") } ?: Typeface.SANS_SERIF
        }
    }
    private var minute = Long.MIN_VALUE
    private var zone = osd.displayTime.zone
    private var digits = ""
    private val shadows = listOf("Выкл", "Мягкая", "Чёткая")
    private val arrow = Path().apply { moveTo(0f, -12f); lineTo(12f, 11f); lineTo(-12f, 11f); close() }

    init { visibility = INVISIBLE }

    fun sync() {
        osd.clockEditor = editing
        val show = editing || (editor.value.on && canShow())
        if (!show) {
            if (visibility != INVISIBLE) visibility = INVISIBLE
            return
        }
        if (visibility != VISIBLE) visibility = VISIBLE
        val t = now
        if (minute != t / 60 || zone != osd.displayTime.zone) {
            minute = t / 60
            zone = osd.displayTime.zone
            digits = osd.displayTime.hm(t)
            invalidate()
        }
    }

    fun cancel() {
        if (!editing) return
        stopMotion()
        while (editing) editor.back()
        osd.visibility = VISIBLE
        sync()
    }

    fun open() {
        osd.visibility = INVISIBLE
        editor.open()
        sync()
        invalidate()
    }

    private var motion: ClockMotion? = null
    private val move = object : Runnable {
        override fun run() {
            val m = motion ?: return
            val step = m.advance(SystemClock.uptimeMillis())
            if (step > 0) adjust(m.key, step)
            handler?.postAtTime(this, m.nextAt())
        }
    }

    fun stopMotion() {
        motion = null
        removeCallbacks(move)
    }

    private fun adjust(code: Int, step: Int) {
        when (code) {
            KeyEvent.KEYCODE_DPAD_LEFT -> editor.arrow(-step, 0)
            KeyEvent.KEYCODE_DPAD_RIGHT -> editor.arrow(step, 0)
            KeyEvent.KEYCODE_DPAD_UP -> editor.arrow(0, -step)
            KeyEvent.KEYCODE_DPAD_DOWN -> editor.arrow(0, step)
        }
        invalidate()
    }

    fun handle(e: KeyEvent): Boolean {
        val code = e.keyCode
        if (e.action == KeyEvent.ACTION_UP) {
            if (motion?.key == code) stopMotion()
            return code in handled
        }
        if (e.action != KeyEvent.ACTION_DOWN || code !in handled) return false
        if (code in arrows) {
            if (editor.mode == ClockMode.MOVE) {
                if (e.repeatCount > 0 || motion?.key == code) return true
                stopMotion()
                val next = ClockMotion(code, SystemClock.uptimeMillis())
                motion = next
                handler.postAtTime(move, next.nextAt())
            }
            adjust(code, 1)
        } else if (e.repeatCount == 0) {
            stopMotion()
            if (code == KeyEvent.KEYCODE_BACK || code == KeyEvent.KEYCODE_ESCAPE) editor.back() else editor.ok()
            if (!editing) osd.visibility = VISIBLE
            sync()
            invalidate()
        }
        return true
    }

    override fun onDraw(c: Canvas) {
        c.save()
        c.scale(width / 1920f, height / 1080f)
        paint.textSize = editor.value.size.toFloat()
        val w = paint.measureText(digits).roundToInt()
        val v = editor.position(w)
        val x = v.x.toFloat()
        val center = v.y + v.size / 2f
        val y = baseline(center)
        if (v.shadow == 1) {
            paint.setShadowLayer(7f, 1f, 4f, 0xbf000000.toInt())
            text(c, digits, x, y, Color.BLACK)
            paint.setShadowLayer(2f, 0f, 1f, 0x8c000000.toInt())
        } else if (v.shadow == 2) text(c, digits, x + 3f, y + 3f, Color.BLACK)
        text(c, digits, x, y, ClockPalette.colors[v.color])
        paint.clearShadowLayer()
        if (editing) {
            if (editor.mode == ClockMode.MOVE) guides(c, x, center, w, v.size)
            val high = center > 540f
            val compact = editor.mode == ClockMode.COLOR && abs(center - 540f) < 235f + v.size / 2f
            panel(c, v, if (compact) !high else high, compact)
            if (editor.mode == ClockMode.COLOR) palette(c, v.color, high, compact)
        }
        c.restore()
    }

    private fun baseline(center: Float) = center - (paint.ascent() + paint.descent()) / 2f
    private fun text(c: Canvas, s: String, x: Float, y: Float, color: Int) {
        paint.color = color
        c.drawText(s, x, y, paint)
    }

    private fun guides(c: Canvas, x: Float, cy: Float, w: Int, size: Int) {
        val cx = x + w / 2f
        fun line(d: Float, start: Float, end: Float, vertical: Boolean) {
            if (d > 20f) return
            paint.color = if (d <= .5f) 0xffa0efff.toInt() else 0x73a0efff
            if (vertical) {
                c.drawRect(959f, 0f, 961f, start, paint)
                c.drawRect(959f, end, 961f, 1080f, paint)
            } else {
                c.drawRect(0f, 539f, start, 541f, paint)
                c.drawRect(end, 539f, 1920f, 541f, paint)
            }
        }
        val top = cy - size / 2f
        line(abs(cx - 960f), top - 45, top + size + 45, true)
        line(abs(cy - 540f), x - 45, x + w + 45, false)
        fun triangle(left: Float, mid: Float, degrees: Float) {
            c.save()
            c.translate(left, mid)
            c.rotate(degrees)
            paint.color = Color.WHITE
            paint.setShadowLayer(3f, 1f, 2f, 0xff000011.toInt())
            c.drawPath(arrow, paint)
            paint.clearShadowLayer()
            c.restore()
        }
        triangle(cx, top - 21, 0f)
        triangle(cx, top + size + 21, 180f)
        triangle(x - 22, cy, -90f)
        triangle(x + w + 22, cy, 90f)
    }

    private fun box(c: Canvas, x: Float, y: Float, w: Float, h: Float, radius: Float, color: Int, stroke: Float = 0f) {
        paint.color = color
        if (stroke > 0f) { paint.style = Paint.Style.STROKE; paint.strokeWidth = stroke }
        c.drawRoundRect(x, y, x + w, y + h, radius, radius, paint)
        paint.style = Paint.Style.FILL
    }

    private fun background(c: Canvas, x: Float, y: Float, w: Float, h: Float) {
        box(c, x, y, w, h, 12f, 0xf00f1114.toInt())
        box(c, x, y, w, h, 12f, 0x47ffffff, 1f)
    }

    private fun panel(c: Canvas, v: ClockSettings, high: Boolean, compact: Boolean) {
        val scale = osd.look.font
        paint.textSize = (31 * scale).roundToInt().toFloat()
        val menu = editor.mode == ClockMode.MENU || editor.mode == ClockMode.COLOR
        val size = "Размер" to (v.size.toString() + " px")
        val shadow = "Тень" to shadows[v.shadow]
        val labels = (if (menu) listOf("Часы" to (if (v.on) "Вкл" else "Выкл"), "Положение" to "", size,
            "Цвет" to "", shadow, "Готово" to "")
        else listOf(when (editor.mode) {
            ClockMode.MOVE -> "Стрелки" to "Двигать"
            ClockMode.SIZE -> size
            else -> shadow
        }, "ОК" to "Сохранить", "Назад" to "Отменить")).map { (k, v) -> tr(k) to tr(v) }

        // Measure the actual typeface. Keep the space within a label smaller than between buttons.
        val gap = 7f
        val inner = paint.textSize * .38f
        val dot = paint.textSize * .85f
        val contents = labels.mapIndexed { i, (name, value) ->
            paint.measureText(name) + when {
                i == 3 -> inner + dot
                value.isNotEmpty() -> inner + paint.measureText(value)
                else -> 0f
            }
        }
        val fixed = contents.sum() + gap * (labels.size - 1) + 20
        val pad = ((1824f - fixed) / (2 * labels.size)).coerceIn(12f, 22f)
        val w = fixed + 2 * pad * labels.size
        val h = paint.textSize * 1.17f + if (scale > 1.5f) 48 else 52
        val clearance = if (high) v.y else 1080 - v.y - v.size
        val margin = if (compact) (clearance - h - 10).coerceIn(4f, 40f) else 48f
        val y = if (high) margin else 1080f - margin - h
        val x = 960f - w / 2
        c.save()
        if (w > 1824) c.scale(1824f / w, 1f, 960f, y)
        background(c, x, y, w, h)
        var left = x + 10
        val base = baseline(y + h / 2)
        for ((i, item) in labels.withIndex()) {
            val (name, value) = item
            val selected = menu && i == editor.focus
            val width = contents[i] + 2 * pad
            if (selected) {
                box(c, left, y + 10, width, h - 20, 6f, 0xff09546d.toInt())
                box(c, left, y + 10, width, h - 20, 6f, 0xff62d6fb.toInt(), 2f)
            }
            val key = !menu && (i > 0 || editor.mode == ClockMode.MOVE)
            val color = if (selected) Color.WHITE else 0xffe3e3e3.toInt()
            text(c, name, left + pad, base, if (key) 0xffa0e9fa.toInt() else color)
            if (value.isNotEmpty()) text(c, value, left + pad + paint.measureText(name) + inner, base, color)
            if (i == 3) {
                paint.color = ClockPalette.colors[v.color]
                c.drawCircle(left + width - pad - dot / 2, base + 2 - dot / 2, dot / 2, paint)
            }
            left += width + gap
        }
        c.restore()
    }

    private fun palette(c: Canvas, selected: Int, high: Boolean, compact: Boolean) {
        val font = (34 * osd.look.font).roundToInt().toFloat()
        val cell = if (compact) 27f else 41f
        val pad = if (compact) 11f else 25f
        val gap = if (compact) 8f else 18f
        val w = if (compact) 1321f else 1339f
        val h = pad * 2 + font * 2.04f + gap * 2 + (cell + 11) * ClockPalette.ROWS
        val margin = if (compact) 24f else 184f
        val y = if (high) margin else 1080f - margin - h
        val x = 960f - w / 2
        background(c, x, y, w, h)
        paint.textSize = font
        text(c, tr("Цвет цифр"), 326.5f, baseline(y + pad + font * .585f), Color.WHITE)
        val top = y + pad + font * 1.17f + gap + 5.5f
        for ((i, color) in ClockPalette.colors.withIndex()) {
            val left = 326.5f + i % ClockPalette.COLS * 71f
            val row = top + i / ClockPalette.COLS * (cell + 11)
            box(c, left, row, 60f, cell, 4f, color)
            if (selected == i) {
                box(c, left + 1.5f, row + 1.5f, 57f, cell - 3, 3f, Color.BLACK, 3f)
                box(c, left - 3.5f, row - 3.5f, 67f, cell + 7, 7f, Color.WHITE, 3f)
            }
        }
        paint.textSize = font * .74f
        val hints = listOf("Стрелки — цвет", "ОК — применить", "Назад — отменить").map(::tr)
        val total = hints.sumOf { paint.measureText(it).toDouble() }.toFloat()
        if (total > 1203f) paint.textSize *= 1203f / total
        val labelWidth = hints.map { paint.measureText(it) }
        val spacing = minOf(90f, (1267f - labelWidth.sum()) / 2)
        var left = 960f - labelWidth.sum() / 2 - spacing
        for ((i, hint) in hints.withIndex()) {
            text(c, hint, left, baseline(y + h - pad - font * .435f), 0xffc5d3d8.toInt())
            left += labelWidth[i] + spacing
        }
    }

    companion object {
        private val arrows = setOf(KeyEvent.KEYCODE_DPAD_LEFT, KeyEvent.KEYCODE_DPAD_RIGHT, KeyEvent.KEYCODE_DPAD_UP, KeyEvent.KEYCODE_DPAD_DOWN)
        private val handled = arrows + setOf(OK, KeyEvent.KEYCODE_ENTER, KeyEvent.KEYCODE_NUMPAD_ENTER, KeyEvent.KEYCODE_BACK, KeyEvent.KEYCODE_ESCAPE)
    }
}
