package ru.e2tv

import android.view.KeyEvent
import kotlin.math.abs
import kotlin.math.max

/** Seek offset in seconds for remote digits during recorded playback. */
val DIGIT_SEEK = mapOf(
    KeyEvent.KEYCODE_1 to -15L, KeyEvent.KEYCODE_3 to 15L, KeyEvent.KEYCODE_4 to -180L,
    KeyEvent.KEYCODE_6 to 180L, KeyEvent.KEYCODE_7 to -600L, KeyEvent.KEYCODE_9 to 600L,
)

/** Playback controls, key actions, main menu, virtual D-pad, seeking and track selection. */
class Controls(private val core: Core) {
    private val nav = core.nav
    private val opt = core.opt
    private val epg = core.epg
    private val watch = core.watch
    private val player = core.player
    private val ui = nav.ui

    /** Assigned key action. */
    fun act(a: Action) {
        val c = watch.cur
        when (a) {
            Action.NONE -> {}
            Action.CHANNELS -> { nav.measure("список"); nav.open(core.channels.ChannelScr()) }
            Action.GROUPS -> core.channels.ChannelScr().let { nav.open(it); it.groups() }
            Action.NEXT -> watch.zap(1)
            Action.PREV -> watch.zap(-1)
            Action.BACK -> watch.back()
            Action.INFO -> watch.info()
            Action.GUIDE -> if (c != null) nav.open(core.guide.EpgScr(c))
            Action.RECORDS -> if (c != null) { if (c.hasArchive) nav.open(core.guide.EpgScr(c, true)) else nav.say("У этого канала нет архива") }
            Action.SEEK -> seek(0)
            Action.FROM_START -> if (c != null) watch.playFromStart(c)
            Action.PAUSE -> watch.pause()
            Action.AUDIO -> tracks(false)
            Action.SUBS -> tracks(true)
            Action.ASPECT -> pickOpt(Options.ALL["aspect"]!!)
            Action.JOYSTICK -> nav.open(JoyScr())
            Action.MENU -> menu()
        }
    }

    // --- menu ---------------------------------------------------------------

    private fun menuItems(): List<Pair<String, () -> Unit>> {
        val arc = watch.cur?.hasArchive == true
        return listOfNotNull(
            "Список каналов" to { act(Action.CHANNELS) },
            "Категории" to { act(Action.GROUPS) },
            "Программа передач" to { act(Action.GUIDE) },
            if (arc) "Записи канала" to { act(Action.RECORDS) } else null,
            if (arc || watch.arcEvent != null) "Перемотка" to { act(Action.SEEK) } else null,
            if (arc) "С начала передачи" to { act(Action.FROM_START) } else null,
            if (watch.arcEvent != null) "Вернуться в эфир (STOP / 8)" to { watch.toLive() } else null,
            "Прошлый канал" to { act(Action.BACK) },
            "Звуковая дорожка" to { act(Action.AUDIO) },
            "Субтитры" to { act(Action.SUBS) },
            "Формат изображения" to { act(Action.ASPECT) },
            "Перезапустить канал" to { watch.restart() },
            "Поиск передачи" to { core.guide.searchEvent() },
            "Поиск канала" to { core.channels.searchChannel { nav.open(core.channels.ChannelScr()) } },
            "Обновить каналы и программу" to { core.updater.refresh(true) },
            "Сменить скин" to { core.parental.settings { nav.open(core.setup.SkinScr()) } },
            "Таймер сна" to { pickOpt(Options.ALL["sleep"]!!) },
            "Настройки" to { settings() },
            "Выход" to { core.host.finish() },
        )
    }

    fun menu() {
        val hidden = core.prefs.getStringSet("hideMenu", emptySet())!!
        nav.open(nav.ActScr("Menu", "Главное меню", menuItems().filter { it.first !in hidden }))
    }

    private fun settings() = core.parental.settings {
        fun page(title: String, opts: List<Opt>?) = title to { nav.open(core.setup.SetupScr(title, opts)) }
        nav.open(nav.ActScr("Menu", "Настройки", listOf(
            "Сменить провайдера" to { core.sources.choose() },
            "Настройки провайдера" to { core.sources.settings() },
            "Управление настройками" to { core.sources.manage() },
            "Программа передач (XMLTV)" to { nav.open(core.setup.SetupScr("Программа передач (XMLTV)", null)) },
            "Язык интерфейса" to { core.sources.languages() },
            page("Шрифт и вид", Options.VIEW),
            page("Списки каналов", Options.LISTS),
            page("Инфопанель", Options.INFO),
            "Часы" to { core.host.editClock() },
            page("Пульт", Options.REMOTE),
            page("Просмотр", Options.PLAY),
            "Родительский контроль" to { core.parental.open() },
            "Пункты меню" to { hideMenu(0) },
            "Вернуть удалённые категории" to { core.channels.restoreGroups() },
            "Политика конфиденциальности" to { nav.open(core.setup.PrivacyScr()) },
        )))
    }

    /** Visible main menu items. */
    private fun hideMenu(sel: Int) {
        val hidden = HashSet(core.prefs.getStringSet("hideMenu", emptySet())!!)
        val names = menuItems().map { it.first }.filter { it != "Настройки" }
        nav.open(nav.ActScr("ChoiceBox", "Что показывать в меню", names.mapIndexed { i, n ->
            ((if (n in hidden) "      " else "✓  ") + tr(n)) to {
                if (!hidden.remove(n)) hidden.add(n)
                core.prefs.edit().putStringSet("hideMenu", HashSet(hidden)).apply(); hideMenu(i)
            }
        }, sel))
    }

    private fun pickOpt(o: Opt) = nav.choice(o.title, o.values, opt.text(o.key)) { opt.set(o.key, o.values.indexOf(it)); core.host.applyOptions() }

    /** Audio track or subtitle selection. */
    fun tracks(text: Boolean) {
        val t = player.tracks(text)
        if (t.isEmpty()) nav.say(if (text) "Субтитров нет" else "Звуковых дорожек нет")
        else nav.open(nav.ActScr("ChoiceBox", if (text) "Субтитры" else "Звуковая дорожка", t.map { it.first to it.third }, max(0, t.indexOfFirst { it.second })))
    }

    /** Virtual D-pad for limited remotes, like the joystick in OTT-Play FOSS. */
    inner class JoyScr : Scr("Joystick") {
        override val title get() = watch.cur?.name.orEmpty()
        override val cells get() = listOf("Перемотка", "Меню", if (player.paused) "Продолжить" else "Пауза", "Звук", if (watch.arcEvent != null) "Эфир" else "Прошлый канал")
        override fun key(code: Int): Boolean {
            val f: () -> Unit = when (code) {
                KeyEvent.KEYCODE_DPAD_UP -> { { seek(0) } }
                KeyEvent.KEYCODE_DPAD_LEFT -> { { menu() } }
                OK -> { { watch.pause() } }
                KeyEvent.KEYCODE_DPAD_RIGHT -> { { tracks(false) } }
                KeyEvent.KEYCODE_DPAD_DOWN -> { { if (watch.arcEvent != null) watch.toLive() else watch.back() } }
                else -> return false
            }
            nav.close(this); f(); return true
        }
        override fun long(): Boolean { nav.close(this); menu(); return true }
    }

    // --- seeking and timeshift ------------------------------------------------

    fun previousProgram() = watch.previousProgram()
    /** В записи ▲/▼ сразу начинают минутную перемотку, а не переключают канал. */
    fun verticalSeek(direction: Int) = seek(direction * (opt.num("stepUD") ?: 60).toLong())
    /** В эфире FOSS открывает ручную перемотку на минуту назад, в записи — следующую передачу. */
    fun nextProgram() { if (watch.arcEvent == null) seek(-60) else watch.nextProgram() }
    fun fastForward() { if (watch.arcEvent == null) seek(-60) else seek(60) }

    /** Цифры в архиве FOSS. true — кнопка использована, набор номера канала не нужен. */
    fun archiveDigit(d: Int): Boolean {
        when (d) {
            0 -> watch.pause()
            2 -> previousProgram()
            5 -> nextProgram()
            8 -> watch.toLive()
            else -> seek(DIGIT_SEEK[KeyEvent.KEYCODE_0 + d] ?: return false)
        }
        return true
    }

    private val seekScr get() = nav.osd.stack.lastOrNull { it is SeekScr } as? SeekScr
    val preview: SeekPreview? get() = seekScr?.model
    val previewSrc: Src? get() = seekScr?.src
    val previewArchive: LongArray? get() = seekScr?.archive

    /** Как в FOSS: переход по ОК или через 3 секунды после последнего нажатия. */
    fun seek(d: Long) {
        val c = watch.cur ?: return
        if (watch.arcEvent == null && !c.hasArchive) return nav.say("У этого канала нет архива")
        val s = SeekScr(c)
        watch.showInfo(true)
        nav.open(s)
        if (d != 0L) s.add(d)
    }

    /** Нажатия копятся; кружок на шкале заранее показывает целевую позицию. */
    inner class SeekScr(private val c: Channel) : Scr("Seek") {
        private val base = watch.arcEvent?.let { it.start + watch.arcPos() } ?: now
        private var off = 0L
        private val go = Runnable { apply() }
        override val overlay get() = true
        override val remote get() = true
        override val title get() = tr("Перемотка")
        private val target get() = (base + off).coerceIn(now - c.archiveSeconds, now)
        private val shift: String get() {
            val a = abs(target - base); val sign = if (target < base) "−" else "+"
            val s = if (a >= 3600) "%d:%02d:%02d".format(a / 3600, a / 60 % 60, a % 60) else "%d:%02d".format(a / 60, a % 60)
            return "$sign$s"
        }
        override val big: Pair<String, String> get() = shift to tr("ОК — перейти    Назад — отмена")

        /** Передача и шкала следуют за ползунком, в том числе через границы передач. */
        private var shownEvent: Event? = null
        private var shownSrc: Src? = null
        private fun event(): Event {
            val t = target; val old = shownEvent
            if (old == null || t < old.start || t >= old.end) {
                val e = watch.arcEvent?.takeIf { t >= it.start && t < it.end } ?: epg.at(c, t)
                    ?: (t / 3600 * 3600).let { Event(it, it + 3600, c.name, "") }
                val following = epg.list(c, e.end + 1).filter { it.start >= e.end }.take(5)
                shownEvent = e; shownSrc = Src(c, e, following.firstOrNull(), following)
            }
            return shownEvent!!
        }
        val src: Src get() { event(); return shownSrc!! }
        val archive: LongArray get() = event().let { e ->
            longArrayOf((target - e.start).coerceIn(0, max(1, e.end - e.start)), max(1, e.end - e.start))
        }
        val model: SeekPreview get() = archive.let { a ->
            SeekPreview(a[0].toFloat() / a[1], nav.osd.displayTime.hm(target), shift)
        }
        fun add(d: Long, delay: Long = 3000) {
            off = target + d - base
            ui.removeCallbacks(go); ui.postDelayed(go, delay); nav.redraw()
        }
        private fun apply() {
            if (this !in nav.osd.stack) return
            ui.removeCallbacks(go); nav.close(this)
            if (off != 0L) watch.playAt(c, target) else nav.hideBar()
        }
        private fun cancel() { ui.removeCallbacks(go); nav.close(this); nav.hideBar() }
        private val lr get() = (opt.num("step") ?: 10).toLong()
        private val ud get() = (opt.num("stepUD") ?: 60).toLong()
        override fun key(code: Int): Boolean {
            when (code) {
                KeyEvent.KEYCODE_DPAD_LEFT -> add(-lr)
                KeyEvent.KEYCODE_DPAD_RIGHT -> add(lr)
                KeyEvent.KEYCODE_DPAD_UP, KeyEvent.KEYCODE_MEDIA_FAST_FORWARD -> add(ud)
                KeyEvent.KEYCODE_DPAD_DOWN, KeyEvent.KEYCODE_MEDIA_REWIND -> add(-ud)
                in DIGIT_SEEK -> add(DIGIT_SEEK[code]!!)
                OK -> apply()
                KeyEvent.KEYCODE_BACK, KeyEvent.KEYCODE_ESCAPE -> cancel()
                else -> return false
            }
            return true
        }
    }
}
