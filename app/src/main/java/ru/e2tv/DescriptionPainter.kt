package ru.e2tv

import android.graphics.Canvas
import android.graphics.Rect
import android.text.StaticLayout
import android.view.View

internal class DescriptionPainter(private val view: View) {
    fun now() = System.nanoTime() / 1000000L

    private val refresh = Runnable { view.invalidate() }
    private var pending = 0L

    fun beginFrame() {
        if (pending > 0) view.removeCallbacks(refresh)
        pending = 0
    }

    fun draw(c: Canvas, r: Rect, layout: StaticLayout, motion: DescriptionScroll.Motion, now: Long, pinned: Int) {
        val offset = motion.offset(now)
        c.save()
        c.translate(r.left.toFloat(), r.top.toFloat())
        if (pinned > 0) {
            c.save()
            c.clipRect(0, 0, r.width(), pinned)
            layout.draw(c)
            c.restore()
        }
        c.clipRect(0, pinned, r.width(), r.height())
        c.translate(0f, -offset.toFloat())
        layout.draw(c)
        c.restore()
        val delay = motion.nextDelay(now, offset)
        if (delay > 0 && (pending == 0L || delay < pending)) {
            if (pending > 0) view.removeCallbacks(refresh)
            view.postDelayed(refresh, delay)
            pending = delay
        }
    }
}
