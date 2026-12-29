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
class Nav(private val act: Activity, val osd: Osd, private val opt: Options, private val canSave: () -> Boolean = { true }) {
    /** Shared deferred work queue cleared on exit. */
    val ui = Handler(Looper.getMainLooper())

    /** Page like OTT-Play FOSS, ► forward and ◄ back. */
    val dune get() = opt["listLR"] == 0

    /** Top window excluding overlays (info bar and numeric entry). */
    val top get() = osd.stack.lastOrNull { !it.overlay }
    /** Кто получает пульт: окно перемотки — прозрачный слой, но кнопки перехватывает. */
    val keyTarget get() = osd.stack.lastOrNull { !it.overlay || it.remote }

    fun open(s: Scr) { if (!s.overlay) hideBar(); osd.stack.add(s); osd.update() }
    fun close(s: Scr) { if (osd.stack.remove(s)) s.closed(); osd.update() }
    fun closeAll() { val old = osd.stack.toList(); osd.stack.clear(); old.forEach { it.closed() }; osd.update() }
    fun redraw() = osd.invalidate()

    /** Cancel pending work on exit. */
    fun dispose() { dismissEditor(); ui.removeCallbacksAndMessages(null) }

    private var editor: AlertDialog? = null
    val editing get() = editor != null
    fun dismissEditor() {
        val dialog = editor
        editor = null
        dialog?.dismiss()
    }

    /** Log time until the window appears. */
    fun measure(what: String) {
        if (Build.VERSION.SDK_INT < 29) return
        val t = clock()
        osd.viewTreeObserver.registerFrameCommitCallback { Log.i(TAG, "$what на экране через ${clock() - t} мс") }
    }

    // --- messages ---------------------------------------------------------

    private val hush = Runnable { osd.message = null; osd.invalidate() }

    /** Brief message above everything for four seconds. */
    fun say(s: String) { osd.message = tr(s); osd.invalidate(); ui.removeCallbacks(hush); ui.postDelayed(hush, 4000) }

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
    inner class ActScr(scr: String, title: String, private val acts: List<Pair<String, () -> Unit>>, sel: Int = 0,
                       private val digits: String = "", private val tools: Boolean = false,
                       override val side: Boolean = false,
                       private val keepOpen: (String) -> Boolean = { false }) : Scr(scr) {
        override val title = if (tools) title else tr(title)
        init {
            list.items = acts.map { (name, _) ->
                val label = tr(if (scr == "Menu") opt.menuLabel(name, osd.skin.name) else name)
                Row(listOf(if (tools && !opt.on("digits")) label.dropWhile { it.isDigit() || it.isWhitespace() } else label))
            }
            list.sel = sel
        }
        override fun text(n: String) = when (n) {
            "text" -> title
            "menuHelp" -> if (name == "Menu") acts.getOrNull(list.sel)?.let { StudioHelp.menu(it.first) } else null
            else -> null
        }
        override fun key(code: Int): Boolean {
            if (tools && code in listOf(KeyEvent.KEYCODE_0, KeyEvent.KEYCODE_MENU, KeyEvent.KEYCODE_PROG_YELLOW)) {
                close(this); return true
            }
            if (code in KeyEvent.KEYCODE_1..KeyEvent.KEYCODE_9) {
                val index = digits.indexOf('0' + (code - KeyEvent.KEYCODE_0))
                if (index >= 0) { list.sel = index; return key(OK) }
                return tools
            }
            if (code == OK) {
                val (item, run) = acts.getOrNull(list.sel) ?: return true
                // Keep the actual parent and its selection, including across PIN requests.
                if (!keepOpen(item)) close(this)
                run()
                return true
            }
            if (code == KeyEvent.KEYCODE_DPAD_LEFT &&
                (dune || osd.stack.any { it.name == "Menu" || it.name == "Setup" })) {
                close(this)
                return true
            }
            return false
        }
    }

    /** Choose one item with cur as initial selection. */
    fun choice(title: String, opts: List<String>, cur: String?, pick: (String) -> Unit) =
        open(ActScr("ChoiceBox", title, opts.map { o -> o to { pick(o); osd.invalidate() } }, max(0, opts.indexOf(cur))))

    /** Enter text via TV keyboard. */
    fun edit(title: String, value: String, pin: Boolean = false, secret: Boolean = false, done: (String) -> Unit) {
        val e = EditText(act).apply {
            inputType = if (pin) InputType.TYPE_CLASS_NUMBER or InputType.TYPE_NUMBER_VARIATION_PASSWORD
                else if (secret) InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_VARIATION_PASSWORD
                else InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_FLAG_NO_SUGGESTIONS
            setText(value); setSelection(value.length); setSingleLine(); textSize = 24f
        }
        dismissEditor()
        editor = AlertDialog.Builder(act).setTitle(tr(title)).setView(e)
            .setPositiveButton(tr("Сохранить")) { dialog, _ ->
                if (editor === dialog && canSave()) { done(e.text.toString().trim()); osd.invalidate() }
            }
            .setNegativeButton(tr("Отмена"), null)
            .setOnDismissListener { if (editor === it) editor = null }.show()
    }
}
