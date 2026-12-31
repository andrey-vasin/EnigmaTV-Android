package ru.e2tv

import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.LinearGradient
import android.graphics.Paint
import android.graphics.Rect
import android.graphics.Shader
import android.os.Handler
import android.os.Looper
import android.util.Log
import java.io.File

/**
 * Debug-only skin audit. Render every window in each skin at each font size and check for
 * overlapping, clipped, off-screen or tiny text. Run and inspect with tools/audit.py.
 *
 *     am start -n ru.e2tv/.MainActivity --es audit "скины через запятую|*;номера размеров шрифта;окна|*;файлы 0|1"
 */
class Audit(private val core: Core, private val osd: Osd, private val out: File) {
    class Box(val ink: Rect, val drawn: String, val full: String, val size: Float, val what: String, val row: Boolean)

    private val h = Handler(Looper.getMainLooper())
    private val boxes = ArrayList<Box>()
    private val report = StringBuilder()
    private val nav = core.nav

    private val windows: List<Pair<String, (Channel) -> Unit>> = listOf(
        "none" to { _ -> },
        "bar" to { _ -> core.watch.showInfo() },
        "list" to { _ -> nav.open(core.channels.ChannelScr()) },
        "cat" to { _ -> core.channels.ChannelScr().let { nav.open(it); it.groups() } },
        "act" to { _ -> core.channels.ChannelScr().let { nav.open(it); it.long() } },
        "epg" to { c -> nav.open(core.guide.EpgScr(c)) },
        "event" to { c -> core.epg.list(c, now).firstOrNull()?.let { nav.open(core.guide.EventScr(c, it)) } },
        "menu" to { _ -> core.controls.menu() },
        "setup" to { _ -> nav.open(core.setup.SetupScr("Списки каналов", Options.LISTS)) },
        "skin" to { _ -> nav.open(core.setup.SkinScr()) },
        "ask" to { _ -> nav.choice("Выйти из программы?", listOf("Остаться", "Выйти"), null) {} },
        "joy" to { _ -> nav.open(core.controls.JoyScr()) },
        "seek" to { _ -> core.controls.seek(-600) },
        "num" to { _ -> core.channels.digit(1) },
        "movie" to { _ -> core.watch.showInfo() },
    )

    fun run(spec: String) {
        val (sk, fo, wi, save) = (spec.split(';') + listOf("*", "3", "*", "1")).take(4)
        val names = if (sk == "*") core.store.names() else sk.split(',')
        val wins = windows.filter { wi == "*" && it.first != "none" || it.first in wi.split(',') }
        out.mkdirs(); File(out, "done").delete()
        val jobs = ArrayList<() -> Unit>()
        for (s in names) for (f in fo.split(',').map { it.toInt() }) jobs.add {
            osd.useSkin(Skin(s, core.store)); core.opt.set("font", f); core.host.applyOptions()
            for ((w, open) in wins) shot(s, f, w, save.toInt(), open)
        }
        fun next(i: Int) {
            if (i == jobs.size) { File(out, "report.txt").writeText(report.toString()); File(out, "done").writeText("${jobs.size}"); Log.i(TAG, "проверка скинов: готово"); return }
            try { jobs[i]() } catch (e: Exception) { report.append("CRASH\t$i\t$e\n"); Log.w(TAG, "проверка", e) }
            h.post { next(i + 1) }
        }
        next(0)
    }

    private fun shot(skin: String, font: Int, w: String, save: Int, open: (Channel) -> Unit) {
        val ch = core.watch.cur ?: return
        nav.closeAll(); nav.osd.message = null; open(ch); nav.osd.message = null
        val b = Bitmap.createBitmap(1920, 1080, Bitmap.Config.ARGB_8888); val c = Canvas(b)
        c.drawPaint(Paint().apply { shader = LinearGradient(0f, 0f, 1920f, 1080f, intArrayOf(0xFF1B3A57.toInt(), 0xFF6A7F8F.toInt(), 0xFF3A2A4A.toInt()), null, Shader.TileMode.CLAMP) })
        boxes.clear()
        osd.probe = { ink, drawn, full, size, what, row -> if (what == "dim") boxes.clear() else boxes.add(Box(ink, drawn, full, size, what, row)) }
        c.saveLayer(null, null)         // Separate layer so the skin video window can cut through to the background
        osd.draw(c)
        c.restore()
        osd.probe = null
        nav.ui.removeCallbacksAndMessages(null)        // Prevent channel entry and seeking
        val tag = "$skin\t${Options.ALL["font"]!!.values[font]}\t$w"
        fun rep(kind: String, t: String) { report.append("$kind\t$tag\t$t\n") }
        fun q(x: Box) = "«${x.full.take(34)}» [${x.ink.left},${x.ink.top} ${x.ink.width()}x${x.ink.height()}] ${x.what}"
        for ((i, x) in boxes.withIndex()) {
            if (x.ink.left < 0 || x.ink.top < 0 || x.ink.right > 1920 || x.ink.bottom > 1080) rep("OFF", q(x))
            if (x.drawn != x.full && !x.row && "EventName" !in x.what) rep("CUT", q(x) + " → «${x.drawn}»")
            if (x.size < 21 && x.full.length > 2) rep("TINY", q(x) + " ${x.size.toInt()}")
            for (j in i + 1 until boxes.size) {
                val y = boxes[j]; val r = Rect(x.ink)
                if (r.intersect(y.ink) && r.width() > 3 && r.height() > 3) rep("OVER", q(x) + "  ×  " + q(y))
            }
        }
        if (save > 0) {
            val s = Bitmap.createScaledBitmap(b, if (save == 2) 1280 else 960, if (save == 2) 720 else 540, true)
            File(out, "$skin.$font.$w.jpg").outputStream().use { s.compress(Bitmap.CompressFormat.JPEG, if (save == 2) 96 else 85, it) }
            s.recycle()
        }
        b.recycle()
    }

    companion object {
        /** MainActivity loads this class by name. Release builds omit it. */
        @JvmStatic fun start(core: Core, osd: Osd, out: File, spec: String) {
            val h = Handler(Looper.getMainLooper())
            if (spec.substringBefore(';') == "previews") {
                UiLanguage.init(osd.context.assets, "_rus")
                StudioAudit(osd.context, core.store, out).capturePreviews()
                return
            }
            if (spec == "dream-fhd") {
                UiLanguage.init(osd.context.assets, "_rus")
                StudioAudit(osd.context, core.store, out).captureDreamFhd(core.setup.SkinScr())
                return
            }
            if (spec == "visual" || spec == "visual-full") {
                if (osd.context.packageName == "ru.e2tv.visual") {
                    h.postDelayed({ VisualAudit(core, osd, out).start(spec == "visual-full") }, 1500)
                }
                return
            }
            if (spec == "remote") {
                h.postDelayed({ RemoteAudit(core, osd).run() }, 1500)
                return
            }
            if (spec == "afr-local") {
                h.postDelayed({ LocalRateAudit.run(core) }, 1500)
                return
            }
            if (spec == "afr-motion") {
                h.postDelayed({ MotionAudit.run(core) }, 1500)
                return
            }
            if (spec == "studio" || spec == "studio-ru") {
                if (spec == "studio-ru") UiLanguage.init(osd.context.assets,"_rus")
                StudioAudit(osd.context, core.store, out).start(core.setup.SkinScr())
                return
            }
            // say=phrase|phrase simulates voice input at five-second intervals
            if (spec.startsWith("say=")) { spec.substring(4).split('|').forEachIndexed { i, p -> h.postDelayed({ (core.host as Voice.Host).said(p) }, 8000L + i * 5000) }; return }
            // Start on a catch-up channel so both recording playback and seeking are available
            core.lib.view().firstOrNull { it.hasArchive && it.epgId != null }?.let { c ->
                core.watch.play(c, false)
                core.lib.view().forEach { core.epg.nowNext(it, now) }
                h.postDelayed({ core.epg.list(c, now - 7200).firstOrNull { it.end < now }?.let { if ("movie" in spec || spec.split(';').getOrElse(2) { "*" } == "*") core.watch.playArchive(c, it, 900) } }, 2500)
            }
            h.postDelayed({ Audit(core, osd, out).run(spec) }, 7000)
        }
    }
}
