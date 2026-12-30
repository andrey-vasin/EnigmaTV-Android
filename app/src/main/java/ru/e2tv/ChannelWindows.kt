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

    private fun addTo(ch: Channel, done: () -> Unit) {
        val targets = lib.groups().filter { it != ALL && it != Library.FOUND &&
            (it == FAV || lib.isOwn(it) || ch.origin == core.prov.id) }
        nav.open(nav.ActScr("ChoiceBox", "Добавить в категорию", targets.map { group ->
            lib.shownGroup(group) to { lib.add(ch, group); done() }
        }))
    }

    fun favorites() {
        fun changed() { reload(); nav.redraw() }
        fun name(rename: Boolean) = nav.edit("Избранное", if (rename) lib.activeFavorite else "") {
            if (it.isNotBlank()) {
                if (!lib.nameFavorite(it, rename)) nav.say("Такая категория уже есть") else changed()
            }
        }
        val items = lib.favoriteNames.map { n -> n to { lib.selectFavorite(n); changed() } }.toMutableList()
        items.add("Создать" to { name(false) })
        items.add("Переименовать" to { name(true) })
        if (lib.favoriteNames.size > 1) items.add("Удалить" to {
            nav.choice("Удалить «${lib.activeFavorite}»?", listOf("Нет", "Да"), null) {
                if (it == "Да") { lib.deleteFavorite(); changed() }
            }
        })
        nav.open(nav.ActScr("ChoiceBox", "Избранное", items, lib.favoriteNames.indexOf(lib.activeFavorite).coerceAtLeast(0)))
    }

    /** The digit legend stays alongside the live list. LG can also click a line. */
    private inner class Legend(private val entries: List<Pair<Int, String>>, val run: (Int) -> Unit) : Scr("ChoiceBox") {
        override val side = true
        init { list.items = entries.map { Row(listOf("${it.first}   ${tr(it.second)}")) } }
        override fun key(code: Int): Boolean {
            val digit = when (code) {
                OK -> entries.getOrNull(list.sel)?.first ?: return true
                KeyEvent.KEYCODE_PROG_YELLOW, KeyEvent.KEYCODE_MENU -> 0
                in KeyEvent.KEYCODE_0..KeyEvent.KEYCODE_9 -> code - KeyEvent.KEYCODE_0
                else -> return false
            }
            if (digit == 0) nav.close(this)
            else if (entries.any { it.first == digit }) {
                if (digit != 1 && digit != 7) nav.close(this)
                run(digit)
            }
            return true
        }
        override fun long() = key(KeyEvent.KEYCODE_0)
    }

    /** Prompt for a name and display matching channels as a category. */
    fun searchChannel(then: () -> Unit) = nav.edit("Название канала", "") { q -> lib.search(q); then() }

    fun restoreGroups() { lib.restore(); nav.say("Категории возвращены") }

    // --- channel list ------------------------------------------------------

    inner class ChannelScr : Scr("ChannelSelection") {
        override val title get() = lib.shownGroup(lib.group)
        private var moving: Channel? = null
        // Use the skin's number-key legend without opening another interactive window.
        private val moveHelp by lazy {
            object : Scr("ChoiceBox") {
                override val side = true
                init {
                    list.items = listOf(
                        Row(listOf("↑   " + tr("Переместить вверх"))),
                        Row(listOf("↓   " + tr("Переместить вниз"))),
                        Row(listOf("OK   " + tr("Закончить"))),
                        Row(listOf("←   " + tr("Назад — закончить")))
                    )
                    list.sel = -1
                }
            }
        }
        override val moveLegend: Scr? get() = if (moving != null && moving === ch) moveHelp else null
        init { reload(); list.sel = max(0, list.items.indexOfFirst { it.data === watch.cur }); list.top = max(0, list.sel - 4) }
        fun reload() {
            moving = null
            list.items = lib.view().map { Row(emptyList(), it) }
        }
        private val ch get() = list.cur?.data as? Channel
        override val hint get() = (if (nav.dune && watch.arcEvent != null && ch == watch.cur) tr("ОК Прямой эфир    ") else "") +
            (if (nav.dune) tr("► Программа    ◄ Категории    ОК держать — действия") else tr("ОК держать — действия"))
        override fun text(n: String) = when (n) { "key_red" -> "Программа"; "key_green" -> ""; "key_yellow" -> "Действия"; "key_blue" -> "Категории"; else -> null }
        override fun source(n: String): Any? = when (n) {
            "ServiceEvent", "Service", "Event" -> ch?.let { val (a, b) = epg.nowNext(it, now); Src(it, a, b.takeIf { opt["upcoming"] > 0 }, epg.upcoming(it, now).take(opt["upcoming"])) }
            else -> null
        }
        override fun closed() { ui.removeCallbacks(look); watch.cancelPreview() }
        private fun shown() {
            ui.removeCallbacks(look); watch.cancelPreview()
            list.sel = 0; reload(); list.sel = max(0, lib.view().indexOf(watch.cur)); nav.redraw()
            if (list.items.isEmpty()) nav.say(if (lib.group == FAV) "В избранном пусто: держите ОК на канале" else "Нет каналов")
        }
        fun show(g: String) { lib.setGroup(g); shown() }
        fun groups() = nav.open(CatScr(pick = { show(it) }))
        fun cycle(d: Int) {
            val groups = lib.groups()
            if (groups.isEmpty()) return
            show(groups[(groups.indexOf(lib.group) + d + groups.size) % groups.size])
        }
        private fun guide() { ch?.let { nav.open(core.guide.EpgScr(it)) } }
        override val directionLinks get() = nav.dune
        override fun textForWatch(): String {
            val c = ch ?: return ""
            return when {
                opt["preview"] == 2 && c != watch.cur && watch.previewChannel !== c && !lib.locked(c) -> "Предпросмотр"
                c == watch.cur && watch.arcEvent != null -> "Прямой эфир"
                else -> "Смотреть"
            }
        }

        /** Tune after hovering over a channel if list preview is enabled. */
        private val look = Runnable {
            if (nav.top !== this) return@Runnable
            val it = ch ?: return@Runnable
            if (it === watch.cur || lib.locked(it)) watch.cancelPreview()
            else if (it.origin == core.prov.id) watch.preview(it)
        }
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
            if (opt["preview"] == 2 && c != watch.cur && watch.previewChannel !== c && !lib.locked(c)) return watch.preview(c)
            if (c === watch.previewChannel) { watch.acceptPreview(); nav.closeAll(); watch.showInfo(); return }
            nav.closeAll()
            if (c != watch.cur || watch.arcEvent != null) watch.play(c, true) else watch.showInfo()
        }

        override fun key(code: Int): Boolean {
            when (code) {
                OK -> ok()
                KeyEvent.KEYCODE_4, KeyEvent.KEYCODE_NUMPAD_4 -> if (lib.access.channels) toggleLock() else return false
                KeyEvent.KEYCODE_DPAD_LEFT -> if (nav.dune) groups() else return false
                KeyEvent.KEYCODE_DPAD_RIGHT -> if (nav.dune) guide() else return false
                KeyEvent.KEYCODE_PROG_RED, KeyEvent.KEYCODE_GUIDE -> guide()
                KeyEvent.KEYCODE_0, KeyEvent.KEYCODE_PROG_YELLOW, KeyEvent.KEYCODE_MENU -> return long()
                KeyEvent.KEYCODE_INFO -> ch?.let { c -> epg.nowNext(c, now).first?.let { nav.open(core.guide.EventScr(c, it)) } }
                KeyEvent.KEYCODE_PROG_BLUE -> groups()
                else -> return false
            }
            return true
        }

        private val alphabetTitle get() = if (lib.alphabetical) "Как есть" else "По алфавиту"
        private val removable get() = lib.group != ALL && lib.group != Library.FOUND
        private val control get() = lib.access.channels
        override fun long(): Boolean {
            moving = null
            ui.removeCallbacks(look)
            if (ch == null) return true
            if (!opt.on("digits")) nav.open(Actions())
            else nav.open(Legend(listOfNotNull(
                if (lib.group != Library.FOUND) 1 to "Переместить вверх" else null,
                if (lib.group != Library.FOUND) 7 to "Переместить вниз" else null,
                3 to "Добавить в категорию", if (removable) 8 to "Удалить" else null,
                if (control) 4 to "Родительский контроль" else null, 6 to "Поиск канала",
                if (lib.group != Library.FOUND) 9 to alphabetTitle else null,
                if (lib.group != Library.FOUND) 2 to "Перемешать" else null,
                if (lib.group != Library.FOUND) 5 to "Вернуть порядок" else null,
                0 to "Закрыть"
            ), ::action))
            return true
        }

        // The list owns compact-remote moves once the actions dialog has closed.
        // Handle them before a tiled skin can turn an arrow into a whole-row jump.
        fun moveKey(code: Int): Boolean {
            val selected = moving ?: return false
            moving = null
            if (ch !== selected) return false
            when (code) {
                KeyEvent.KEYCODE_DPAD_UP -> action(1)
                KeyEvent.KEYCODE_DPAD_DOWN -> action(7)
                OK, KeyEvent.KEYCODE_BACK, KeyEvent.KEYCODE_ESCAPE -> return true
                else -> return false
            }
            return true
        }

        private fun action(digit: Int) {
            val c = ch ?: return
            when (digit) {
                1, 7 -> if (!lib.move(c, if (digit == 1) -1 else 1)) return
                3 -> return addTo(c) { reload() }
                8 -> if (removable) lib.drop(c)
                4 -> if (control) toggleLock()
                6 -> return searchChannel { shown() }
                9 -> lib.alphabet()
                2, 5 -> lib.shuffle(digit == 5)
            }
            reload()
            list.items.indexOfFirst { it.data === c }.takeIf { it >= 0 }?.let { list.sel = it }
            if ((digit == 1 || digit == 7) && !opt.on("digits") && ch === c) moving = c
            nav.redraw()
        }

        inner class Actions : Scr("ChoiceBox") {
            override val canShuffle get() = nav.osd.skin.name == CLASSIC_SKIN &&
                lib.group != Library.FOUND && this@ChannelScr.list.items.size > 1
            override val title get() = tr("Действия   (держать ОК — поиск)")
            override val cells get() = listOf("Вверх", if (removable) "Удалить" else alphabetTitle,
                "В категорию", if (control) "Родительский контроль" else "", "Вниз")
            override fun key(code: Int): Boolean {
                val digit = when (code) {
                    KeyEvent.KEYCODE_DPAD_UP -> 1
                    KeyEvent.KEYCODE_DPAD_DOWN -> 7
                    KeyEvent.KEYCODE_DPAD_LEFT -> if (removable) 8 else 9
                    KeyEvent.KEYCODE_DPAD_RIGHT -> if (control) 4 else return true
                    KeyEvent.KEYCODE_MENU, KeyEvent.KEYCODE_PROG_YELLOW -> 6
                    KeyEvent.KEYCODE_2, KeyEvent.KEYCODE_5 -> if (canShuffle) code - KeyEvent.KEYCODE_0 else return false
                    OK -> 3
                    else -> return false
                }
                nav.close(this)
                action(digit)
                return true
            }
            override fun long() = key(KeyEvent.KEYCODE_MENU)
        }
    }

    // --- categories -----------------------------------------------------------

    /** As in FOSS, ► or OK opens channels and ◄ opens the menu. */
    inner class CatScr(private val at: Int = -1, private val pick: (String) -> Unit) : Scr("ChoiceBox") {
        override val categories get() = true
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
            lib.moveGroup(i, d)?.let { list.items = rows(it); list.sel = (i + d + it.size) % it.size }; nav.redraw()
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
            val entries = listOf(1 to "Переместить вверх", 7 to "Переместить вниз", 3 to "Создать категорию",
                6 to "Переименовать", 9 to "Копировать", 8 to "Удалить категорию").filter { x != ALL && x != FAV || it.first == 3 || it.first == 9 }
            fun run(key: Int) {
                when (key) {
                    1 -> move(-1)
                    7 -> move(1)
                    3 -> name("") { n -> lib.create(n); again(lib.groups().indexOf(n)) }
                    6 -> rename(x)
                    9 -> copy(x)
                    8 -> remove(x)
                }
            }
            if (opt.on("digits")) nav.open(Legend(entries + (0 to "Закрыть"), ::run))
            else nav.open(nav.ActScr("ChoiceBox", lib.shownGroup(x), entries.map { (n, t) -> t to { run(n) } },
                sel, side = nav.osd.design != null))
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


}
