package ru.e2tv

import android.view.KeyEvent
import java.util.concurrent.Executors

/** The classic ten-key strip also works on remotes without number keys. */
class PinScreen(
    override val title: String, private val length: Int, private val nav: Nav,
    private val complete: (String) -> Unit
) : Scr("ParentalPin") {
    var cursor = 1
        private set
    private var input = ""
    val mask get() = if (busy) "…" else "# ".repeat(input.length).trim()
    private var busy = false
    // Belongs to this challenge only. Back, a bad PIN or destruction discards it.
    internal var afterGrant: (() -> Unit)? = null

    override fun key(code: Int): Boolean {
        if (code == KeyEvent.KEYCODE_BACK || code == KeyEvent.KEYCODE_ESCAPE) {
            input = ""
            nav.close(this)
            return true
        }
        if (busy) return true
        when (code) {
            KeyEvent.KEYCODE_DPAD_LEFT, KeyEvent.KEYCODE_DPAD_UP -> cursor = (cursor + 9) % 10
            KeyEvent.KEYCODE_DPAD_RIGHT, KeyEvent.KEYCODE_DPAD_DOWN -> cursor = (cursor + 1) % 10
            OK -> input += cursor
            in KeyEvent.KEYCODE_0..KeyEvent.KEYCODE_9 -> input += code - KeyEvent.KEYCODE_0
            in KeyEvent.KEYCODE_NUMPAD_0..KeyEvent.KEYCODE_NUMPAD_9 -> input += code - KeyEvent.KEYCODE_NUMPAD_0
        }
        if (input.length == length) {
            busy = true
            val result = input
            input = ""
            complete(result)
        }
        return true
    }
}

class ParentalWindows(private val core: Core) {
    private val nav = core.nav
    private val access = core.lib.access
    private val io = Executors.newSingleThreadExecutor()
    fun close() { io.shutdownNow() }

    private fun prompt(label: String, digits: Int = 4, completed: (PinScreen,String) -> Unit) {
        lateinit var screen: PinScreen
        screen = PinScreen(tr(label), digits, nav) { completed(screen,it) }
        nav.open(screen)
    }

    /** Cancelled screens and old activities must never dispatch a delayed privileged action. */
    private fun <T> compute(screen: PinScreen, work: () -> T, done: (T) -> Unit) {
        io.execute {
            val result = runCatching(work)
            nav.ui.post {
                if (!io.isShutdown && nav.top === screen) {
                    nav.close(screen)
                    result.fold(done) { nav.say("Ошибка PIN-кода") }
                }
            }
        }
    }

    fun document(required: Boolean, action: () -> Unit) {
        val current = nav.top as? PinScreen
        if (current != null) current.afterGrant = action else guard(required, action)
    }

    fun guard(required: Boolean, action: () -> Unit) {
        if (!required || access.granted) return action()
        val active = nav.top as? PinScreen
        if (active != null) {
            // The picker result and channel resume may arrive in either order.
            if (active.afterGrant == null) active.afterGrant = action
            return
        }
        prompt("Введите родительский код", access.digits) { screen, input ->
            compute(screen, {
                val ok = access.matches(input)
                ok to if (ok && access.needsMigration()) PinProof.create(input) else null
            }) { (ok, proof) ->
                if (!ok) nav.say("Неверный PIN-код") else {
                    proof?.let(access::migrate)
                    access.grant()
                    action()
                    if (access.granted && !io.isShutdown) screen.afterGrant?.invoke()
                }
            }
        }
    }

    fun channel(c: Channel, action: () -> Unit) {
        if (core.lib.hiddenChannel(c)) return nav.say("Канал закрыт PIN-кодом")
        val fallback = if (core.watch.cur == null && nav.top == null && core.lib.locked(c))
            core.channels.ChannelScr().also(nav::open) else null
        guard(core.lib.protectedChannel(c)) {
            if (fallback != null) nav.close(fallback)
            action()
        }
    }

    fun settings(action: () -> Unit) = guard(access.settings, action)
    fun provider(action: () -> Unit) = guard(access.providers, action)
    fun open() = guard(access.enabled) { nav.open(Setup()) }

    private inner class Setup : Scr("Setup") {
        override val title get() = tr("Родительский контроль")
        private val labels = listOf("Родительский контроль", "Защитить каналы для взрослых",
            "Защитить настройки", "Защитить смену провайдера")
        private val values = access.values()
        init { reload() }
        private fun reload() {
            list.items = labels.mapIndexed { i, label ->
                Row(listOf(tr(label),tr(if (values[i]) "Да" else "Нет")))
            } + Row(listOf(tr("Сохранить настройки"),""))
            nav.redraw()
        }
        override fun text(n: String) = when (n) {
            "key_red" -> "Закрыть"
            "key_green" -> "Сохранить"
            else -> null
        }
        private fun finish(proof: String? = null) {
            if (nav.top !== this || access.enabled && !access.granted) return
            access.save(values, proof)
            nav.close(this)
            core.channels.reload()
            core.watch.checkAccess()
            nav.say("Настройки сохранены")
        }
        private fun save() {
            if (!values[0] || access.enabled) return finish()
            prompt("Установите родительский код") { first, value ->
                nav.close(first)
                prompt("Повторите родительский код") { second, repeat ->
                    if (repeat != value) {
                        nav.close(second)
                        nav.say("Неверный PIN-код")
                    } else compute(second, { PinProof.create(value) }, ::finish)
                }
            }
        }
        override fun key(code: Int): Boolean {
            when (code) {
                KeyEvent.KEYCODE_PROG_GREEN -> save()
                KeyEvent.KEYCODE_PROG_RED -> nav.close(this)
                OK, KeyEvent.KEYCODE_DPAD_LEFT, KeyEvent.KEYCODE_DPAD_RIGHT -> {
                    val i = list.sel
                    if (i in values.indices) { values[i] = !values[i]; reload() }
                    else if (code == OK) save()
                }
                else -> return false
            }
            return true
        }
    }
}
