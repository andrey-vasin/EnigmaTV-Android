package ru.e2tv

import android.graphics.Bitmap
import android.graphics.Canvas
import android.net.Uri
import android.util.Log
import android.view.KeyEvent
import java.io.File
import kotlinx.coroutines.*

/** Exercise the real options page and both kinds of archive on the isolated offline emulator. */
internal object MotionAudit {
    fun run(core: Core) {
        val activity = core.host as MainActivity
        if (activity.packageName != "ru.e2tv.audit" || core.prov.ready) return
        CoroutineScope(Dispatchers.Main).launch {
            try {
                UiLanguage.init(activity.assets, "_rus")
                core.nav.closeAll()
                core.opt.set("afr", 0)
                core.opt.set("smooth", 0)
                core.host.applyOptions()
                val page = core.setup.SetupScr("Просмотр", Options.PLAY)
                fun select(key: String) {
                    page.list.sel = page.list.items.indexOfFirst { (it.data as? Opt)?.key == key }
                    check((page.list.cur?.data as? Opt)?.key == key)
                }
                fun toggle(key: String) {
                    select(key)
                    val before = core.opt.on(key)
                    check(page.key(KeyEvent.KEYCODE_DPAD_RIGHT))
                    check(before != core.opt.on(key))
                    check(!(core.opt.on("afr") && core.opt.on("smooth")))
                }
                val p = core.player
                val watch = core.watch
                for (file in listOf("motion.mp4", "motion.m3u8")) {
                    val path = File(activity.filesDir, file)
                    check(path.isFile)
                    val ch = Channel(1, "Offline", Uri.fromFile(path).toString(), "Test", null,
                        null, null, 0, "append", "", 1, emptyMap())
                    val event = Event(now - 3600, now - 60, "Test", "")
                    watch.playArchive(ch, event, 90)
                    core.nav.closeAll()
                    core.nav.open(page)
                    withTimeout(12000) { while (!p.playing || p.positionSec < 3) delay(100) }
                    check(p.seekable == file.endsWith(".mp4")) { "Unexpected seekability of $file" }
                    if (p.seekable) {
                        p.seekTo(10)
                        withTimeout(5000) { while (!p.playing || p.positionSec < 10) delay(100) }
                    }
                    p.paused = true
                    delay(200)
                    val position = p.positionSec
                    val offset = watch.arcPos()
                    for (key in listOf("smooth", "afr", "afr", "smooth", "smooth")) {
                        toggle(key)
                        delay(450)
                        check(p.paused && p.positionSec == position && watch.arcPos() == offset) {
                            "$file $key paused=${p.paused} pos=${p.positionSec}/$position offset=${watch.arcPos()}/$offset"
                        }
                    }
                    p.paused = false
                    withTimeout(5000) { while (!p.playing || p.positionSec <= position) delay(100) }
                    repeat(2) {
                        val before = p.positionSec
                        toggle("smooth")
                        delay(650)
                        check(!p.paused && p.positionSec >= before && watch.arcPos() >= offset)
                    }
                    Log.i("MotionAudit", "$file pausedAt=$position continued=${p.positionSec} archive=$offset")
                }
                p.stop()
                select("afr")
                val hint = checkNotNull(page.text("description"))
                check(hint == p.afrHint() && hint.contains("Гц") && !hint.contains("{hz}"))
                check((page.list.cur?.data as Opt).hint == hint)
                val count = checkHint(core, hint)
                Log.i("MotionAudit", "PASS $hint rendered=$count")
            } catch (e: Exception) {
                Log.e("MotionAudit", "FAIL", e)
                core.player.stop()
            }
        }
    }

    /** Read actual glyph runs, including XML skins with no description widget. */
    private suspend fun checkHint(core: Core, hint: String): Int {
        val view = core.nav.osd
        val initial = view.skin
        val scale = view.look.font
        val image = Bitmap.createBitmap(1920, 1080, Bitmap.Config.ARGB_8888)
        val canvas = Canvas(image)
        val missing = mutableListOf<String>()
        var frames = 0
        try {
            for (name in core.store.names()) {
                view.useSkin(Skin(name, core.store))
                for (percent in listOf(70, 100, 130)) {
                    view.look.font = Look.BASE * percent / 100
                    view.relayout()
                    val lines = mutableListOf<String>()
                    view.probe = { bounds, text, _, _, _, _ ->
                        if (bounds.left >= 0 && bounds.top >= 0 && bounds.right <= 1920 && bounds.bottom <= 1080)
                            lines.add(text)
                    }
                    image.eraseColor(android.graphics.Color.BLACK)
                    try { view.draw(canvas) } finally { view.probe = null }
                    if (name == "Default-FHD" && percent == 100) {
                        File(view.context.getExternalFilesDir(null), "afr-hint.png").outputStream().use {
                            check(image.compress(Bitmap.CompressFormat.PNG, 100, it))
                        }
                    }
                    val rendered = lines.joinToString("").filterNot { it.isWhitespace() }
                    if (hint.filterNot { it.isWhitespace() } !in rendered) missing.add("$name@$percent")
                    frames++
                }
                delay(1)
            }
        } finally {
            view.look.font = scale
            view.useSkin(initial)
            image.recycle()
        }
        check(missing.isEmpty()) { "AFR hint missing or truncated: $missing" }
        return frames
    }
}
