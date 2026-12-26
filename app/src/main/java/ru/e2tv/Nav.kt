package ru.e2tv

import android.app.Activity
import android.app.AlertDialog
import android.os.Build
import android.os.Handler
import android.os.Looper
import android.text.InputType
import android.util.Log
import android.view.KeyEvent
import android.widget.EditText
import kotlin.math.max

/** Temporary video overlay (info bar) allows channel switching and hides automatically. */
open class InfoBar(name: String) : Scr(name) {
    override val overlay get() = true
}

/** Window stack, info bar, messages, prompts and text entry. */
class Nav(private val act: Activity, val osd: Osd, private val opt: Options) {
    /** Shared deferred work queue cleared on exit. */
    val ui = Handler(Looper.getMainLooper())

    /** Page like OTT-Play FOSS, ► forward and ◄ back. */
    val dune get() = opt["listLR"] == 0

    /** Top window excluding overlays (info bar and numeric entry). */
    val top get() = osd.stack.lastOrNull { !it.overlay }
    /** Кто получает пульт: окно перемотки — прозрачный слой, но кнопки перехватывает. */
    val keyTarget get() = osd.stack.lastOrNull { !it.overlay || it.remote }

    fun open(s: Scr) { if (!s.overlay) hideBar(); osd.stack.add(s); osd.update() }
    fun close(s: Scr) { osd.stack.remove(s); osd.update() }
    fun closeAll() { osd.stack.clear(); osd.update() }
    fun redraw() = osd.invalidate()

    /** Cancel pending work on exit. */
    fun dispose() = ui.removeCallbacksAndMessages(null)

    /** Log time until the window appears. */
    fun measure(what: String) {
        if (Build.VERSION.SDK_INT < 29) return
        val t = clock()
        osd.viewTreeObserver.registerFrameCommitCallback { Log.i(TAG, "$what на экране через ${clock() - t} мс") }
    }

    // --- messages ---------------------------------------------------------

    private val hush = Runnable { osd.message = null; osd.invalidate() }

    /** Brief message above everything for four seconds. */
    fun say(s: String) { osd.message = s; osd.invalidate(); ui.removeCallbacks(hush); ui.postDelayed(hush, 4000) }

    // --- info bar --------------------------------------------------------

    private val hide = Runnable { hideBar() }
    val bar get() = osd.stack.lastOrNull { it is InfoBar }
    fun hideBar() { ui.removeCallbacks(hide); if (osd.stack.removeAll { it is InfoBar }) osd.update() }

    /** Show only without an open window. Use stay to disable timeout while paused. */
    fun showBar(b: InfoBar, stay: Boolean) {
        if (top != null) return
        hideBar(); osd.stack.add(b); osd.update()
        if (!stay) ui.postDelayed(hide, (opt.num("infoSec") ?: 6) * 1000L)
    }

    // --- prompts -----------------------------------------------------------

    /** Action list for menus and selection. */
    inner class ActScr(scr: String, override val title: String, private val acts: List<Pair<String, () -> Unit>>, sel: Int = 0) : Scr(scr) {
        init { list.items = acts.map { Row(listOf(it.first)) }; list.sel = sel }
        override fun text(n: String) = if (n == "text") title else null
        override fun key(code: Int): Boolean {
            if (code == OK) { val a = acts.getOrNull(list.sel) ?: return true; close(this); a.second(); return true }
            if (code == KeyEvent.KEYCODE_DPAD_LEFT && dune) { close(this); return true }
            return false
        }
    }

    /** Choose one item with cur as initial selection. */
    fun choice(title: String, opts: List<String>, cur: String?, pick: (String) -> Unit) =
        open(ActScr("ChoiceBox", title, opts.map { o -> o to { pick(o); osd.invalidate() } }, max(0, opts.indexOf(cur))))

    /** Enter text via TV keyboard. */
    fun edit(title: String, value: String, pin: Boolean = false, done: (String) -> Unit) {
        val e = EditText(act).apply {
            inputType = if (pin) InputType.TYPE_CLASS_NUMBER or InputType.TYPE_NUMBER_VARIATION_PASSWORD
                else InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_FLAG_NO_SUGGESTIONS
            setText(value); setSelection(value.length); setSingleLine(); textSize = 24f
        }
        AlertDialog.Builder(act).setTitle(title).setView(e)
            .setPositiveButton("Сохранить") { _, _ -> done(e.text.toString().trim()); osd.invalidate() }
            .setNegativeButton("Отмена", null).show()
    }
}
