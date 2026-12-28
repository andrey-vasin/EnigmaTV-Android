package ru.e2tv

import android.view.KeyEvent
import ru.e2tv.Library.Companion.ALL
import ru.e2tv.Library.Companion.FAV
import kotlin.math.max

/** Channel windows, categories, channel actions and numeric entry. */
class ChannelWindows(private val core: Core) {
    private val nav = core.nav
    private val lib = core.lib
    private val opt = core.opt
    private val epg = core.epg
    private val watch = core.watch
    private val ui = nav.ui

    /** Refresh open lists after channel or category changes. */
    fun reload() = nav.osd.stack.forEach { (it as? ChannelScr)?.reload() }

    /** Size the number column by the channel count in the open list. */
    val longest get() = nav.osd.stack.firstNotNullOfOrNull { (it as? ChannelScr)?.list?.items?.size } ?: 0

    /** Add a channel to a custom category or create one. */
    private fun addTo(ch: Channel, done: () -> Unit) {
        fun put(g: String) { lib.add(ch, g); nav.say("${ch.name} → $g"); done() }
        val fav = listOfNotNull(FAV.takeIf { opt.on("gFav") })
        nav.choice("Добавить в категорию", lib.ownWithout(ch) + fav + NEW, null) { g ->
            when (g) {
                NEW -> nav.edit("Название категории", "") { if (lib.hasGroup(it)) nav.say("Такая категория уже есть") else if (it.isNotEmpty()) put(it) }
                FAV -> { lib.toggleFav(ch); nav.say(ch.name + tr(if (lib.isFav(ch)) ": в избранном" else ": убран из избранного")); done() }
                else -> put(g)
            }
        }
    }

    /** Prompt for a name and display matching channels as a category. */
    fun searchChannel(then: () -> Unit) = nav.edit("Название канала", "") { q -> lib.search(q); then() }

    fun restoreGroups() { lib.restore(); nav.say("Категории возвращены") }

    // --- channel list ------------------------------------------------------

    inner class ChannelScr : Scr("ChannelSelection") {
        override val title get() = lib.shownGroup(lib.group)
        init { reload(); list.sel = max(0, list.items.indexOfFirst { it.data === watch.cur }); list.top = max(0, list.sel - 4) }
        fun reload() { list.items = lib.view().map { Row(emptyList(), it) } }
        private val ch get() = list.cur?.data as? Channel
        private val list0 get() = list
        override val hint get() = (if (nav.dune && watch.arcEvent != null && ch == watch.cur) tr("ОК Прямой эфир    ") else "") +
            (if (nav.dune) tr("► Программа    ◄ Категории    ОК держать — действия") else tr("ОК держать — действия"))
        override fun text(n: String) = when (n) { "key_red" -> "Все"; "key_green" -> "Категории"; "key_yellow" -> "Программа"; "key_blue" -> "Избранное"; else -> null }
        override fun source(n: String): Any? = when (n) {
            "ServiceEvent", "Service", "Event" -> ch?.let { val (a, b) = epg.nowNext(it, now); Src(it, a, b, epg.upcoming(it, now)) }
            else -> null
        }
        private fun shown() {
            list.sel = 0; reload(); list.sel = max(0, lib.view().indexOf(watch.cur)); nav.redraw()
            if (list.items.isEmpty()) nav.say(if (lib.group == FAV) "В избранном пусто: держите ОК на канале" else "Нет каналов")
        }
        fun show(g: String) { lib.setGroup(g); shown() }
        fun groups() = nav.open(CatScr(pick = { show(it) }))
        private fun guide() { ch?.let { nav.open(core.guide.EpgScr(it)) } }

        /** Tune after hovering over a channel if list preview is enabled. */
        private val look = Runnable { ch?.let { if (nav.top === this && it != watch.cur && it.origin == core.prov.id && !lib.locked(it)) watch.play(it, false) } }
        override fun moved() { if (opt["preview"] == 1) { ui.removeCallbacks(look); ui.postDelayed(look, 700) } }

        private fun toggleLock() {
            val c = ch ?: return
            ui.removeCallbacks(look)
            core.parental.guard(true) {
                if (ch === c && lib.access.channels) {
                    lib.access.toggle(c, lib.flagged(c))
                    nav.redraw()
                }
            }
        }

        private fun ok() {
            val c = ch ?: return
            ui.removeCallbacks(look)
            if (opt["preview"] == 2 && c != watch.cur) return watch.play(c, false)
            nav.closeAll()
            if (c != watch.cur || watch.arcEvent != null) watch.play(c, true) else watch.showInfo()
        }

        override fun key(code: Int): Boolean {
            when (code) {
                OK -> ok()
                KeyEvent.KEYCODE_4, KeyEvent.KEYCODE_NUMPAD_4 -> if (lib.access.channels) toggleLock() else return false
                KeyEvent.KEYCODE_DPAD_LEFT -> if (nav.dune) groups() else return false
                KeyEvent.KEYCODE_DPAD_RIGHT -> if (nav.dune) guide() else return false
                KeyEvent.KEYCODE_PROG_RED -> show(ALL)
                KeyEvent.KEYCODE_PROG_GREEN -> groups()
                KeyEvent.KEYCODE_0 -> return long()
                KeyEvent.KEYCODE_PROG_YELLOW -> if (!opt.on("digits")) return long() else guide()
                KeyEvent.KEYCODE_GUIDE, KeyEvent.KEYCODE_INFO -> guide()
                KeyEvent.KEYCODE_PROG_BLUE -> show(FAV)
                else -> return false
            }
            return true
        }
        override fun long(): Boolean { ui.removeCallbacks(look); if (ch != null) nav.open(Actions()); return true }

        /** Actions (≡ in FOSS). ▲▼ move, ◄ remove or sort, OK add to category, ≡ again to search. */
        inner class Actions : Scr("ChoiceBox") {
            private val mine get() = lib.isOwn(lib.group) || lib.group == FAV
            override val title get() = tr("Действия   (держать ОК — поиск)")
            private val lock get() = if (lib.access.channels) "Родительский контроль" else ""
            override val cells get() = if (mine) listOf("Вверх", "Удалить", "В категорию", lock, "Вниз")
                else listOf("", if (opt["sort"] == 1) "Сортировка: как есть" else "Сортировка: по алфавиту", "В категорию", lock, "")
            private fun move(d: Int) {
                val c = ch ?: return
                if (lib.move(c, d)) { reload(); list0.sel = list0.items.indexOfFirst { it.data === c } }
            }
            private fun delete() {
                val c = ch ?: return
                val empty = lib.drop(c); reload()
                if (empty) nav.close(this)
            }
            override fun key(code: Int): Boolean {
                when (code) {
                    KeyEvent.KEYCODE_DPAD_UP -> move(-1)
                    KeyEvent.KEYCODE_DPAD_DOWN -> move(1)
                    KeyEvent.KEYCODE_DPAD_LEFT -> if (mine) delete() else { nav.close(this); opt.set("sort", 1 - opt["sort"]); shown() }
                    KeyEvent.KEYCODE_DPAD_RIGHT, KeyEvent.KEYCODE_4 -> if (lib.access.channels) toggleLock()
                    OK -> { nav.close(this); ch?.let { addTo(it) { reload() } } }
                    else -> return false
                }
                return true
            }
            override fun long(): Boolean { nav.close(this); searchChannel { shown() }; return true }
        }
    }

    // --- categories -----------------------------------------------------------

    /** As in FOSS, ► or OK opens channels and ◄ opens the menu. */
    inner class CatScr(private val at: Int = -1, private val pick: (String) -> Unit) : Scr("ChoiceBox") {
        override val title get() = if (opt.on("digits")) tr("Категории   (0 — действия)")
            else tr("Категории") + " · " + tr("ОК держать — действия")
        private val g get() = list.cur?.data as? String
        private fun rows(l: List<String>) = l.map { Row(listOf(lib.shownGroup(it)), it) }
        init {
            val l = lib.groups()
            list.items = rows(l)
            list.sel = if (at >= 0) at.coerceIn(0, max(0, l.size - 1)) else max(0, l.indexOf(lib.group))
        }
        override fun text(n: String) = if (n == "text") title else null
        override fun key(code: Int): Boolean {
            when (code) {
                KeyEvent.KEYCODE_0, KeyEvent.KEYCODE_MENU, KeyEvent.KEYCODE_PROG_YELLOW -> actions(0)
                in KeyEvent.KEYCODE_1..KeyEvent.KEYCODE_9 -> {
                    val index = code - KeyEvent.KEYCODE_1
                    if (index in list.items.indices) { list.sel = index; return key(OK) }
                }
                OK -> { val x = g ?: return true; nav.close(this); pick(x) }
                KeyEvent.KEYCODE_DPAD_RIGHT -> if (nav.dune) return key(OK) else return false
                KeyEvent.KEYCODE_DPAD_LEFT -> if (nav.dune) { nav.closeAll(); core.controls.menu() } else return false
                else -> return false
            }
            return true
        }
        /** Reopen the updated category list at the same position. */
        private fun again(sel: Int = list.sel) {
            if (lib.fixGroup()) reload()
            nav.close(this); nav.open(CatScr(sel, pick))
        }
        private fun move(d: Int) {
            val i = list.sel
            lib.moveGroup(i, d)?.let { list.items = rows(it); list.sel = i + d }
            actions(if (d < 0) 0 else 1)
        }
        private fun name(start: String, done: (String) -> Unit) = nav.edit("Название категории", start) { n ->
            if (n.isNotEmpty()) { if (lib.hasGroup(n)) nav.say("Такая категория уже есть") else done(n) }
        }
        private fun rename(x: String) = name(lib.shownGroup(x)) { n -> lib.rename(x, n); again() }
        private fun copy(x: String) = name(lib.shownGroup(x) + tr(" (копия)")) { n -> lib.copy(x, n); again(lib.groups().indexOf(n)) }
        private fun remove(x: String) {
            if (list.items.size <= 1) return nav.say("Последнюю категорию удалить нельзя")
            nav.choice("${tr("Удалить категорию")} «${lib.shownGroup(x)}»?", listOf("Нет", "Да"), null) { if (it == "Да") { lib.remove(x); again() } }
        }
        private fun actions(sel: Int) {
            val x = g ?: return
            nav.open(nav.ActScr("ChoiceBox", lib.shownGroup(x), listOf(
                "1   Переместить вверх" to { move(-1) }, "7   Переместить вниз" to { move(1) },
                "3   Создать категорию" to { name("") { n -> lib.create(n); again(lib.groups().indexOf(n)) } },
                "6   Переименовать" to { rename(x) }, "9   Копировать" to { copy(x) }, "8   Удалить категорию" to { remove(x) },
            ), sel, digits = "173698", tools = true))
        }
        override fun long(): Boolean { actions(0); return true }
    }

    // --- channel number entry ------------------------------------------------

    /** Digits entered, empty when idle. */
    var digits = ""
        private set

    private val zapNum = Runnable {
        val n = digits.toIntOrNull(); digits = ""
        nav.osd.stack.removeAll { it.name == "NumberZap" }; nav.osd.update()
        val c = n?.let { lib.view().getOrNull(it - 1) }
        when {
            n == 0 -> watch.back()
            c == null -> nav.say(tr("Канала %d нет").format(UiLanguage.locale, n))
            else -> watch.play(c, true)
        }
    }

    /** OK submits immediately. */
    fun zapNow() { ui.removeCallbacks(zapNum); zapNum.run() }

    fun digit(d: Int) {
        digits = (digits + d).takeLast(4)
        nav.hideBar()
        if (nav.osd.stack.none { it.name == "NumberZap" }) nav.osd.stack.add(object : Scr("NumberZap") {
            override val overlay get() = true
            override val title get() = "Канал:"
            private val ch get() = digits.toIntOrNull()?.let { lib.view().getOrNull(it - 1) }
            override fun text(n: String) = when (n) { "number" -> digits; "servicename" -> ch?.name; else -> null }
            override fun source(n: String): Any? = if (n == "Service") ch?.let { Src(it, epg.nowNext(it, now).first) } else null
        })
        nav.osd.update()
        ui.removeCallbacks(zapNum); ui.postDelayed(zapNum, 1800)
    }

    companion object {
        const val NEW = "Новая категория…"
    }
}
