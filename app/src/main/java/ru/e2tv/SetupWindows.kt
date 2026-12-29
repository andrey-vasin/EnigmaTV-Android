package ru.e2tv

import android.content.SharedPreferences
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.view.KeyEvent
import kotlin.math.max

/** Server-facing User-Agent. Users can override it for provider requirements. */
fun userAgent(prefs: SharedPreferences) = prefs.getString("ua", null)?.ifBlank { null } ?: "E2TV/${BuildVersion.NAME}"

/** Skin selection and settings pages. */
class SetupWindows(private val core: Core) {
    private val nav = core.nav
    private val opt = core.opt
    private val prefs = core.prefs
    private val store = core.store

    inner class SkinScr : Scr("SkinSelector") {
        override val title get() = tr("Выбор скина   (ОК — включить)")
        override val hint get() = "ОК — включить скин"
        override val gallery get() = true
        private var shown: String? = null
        private var pic: Bitmap? = null
        init {
            val names = store.names(); val cur = nav.osd.skin.name
            list.items = names.map { Row(listOf(it, it.replace('_', ' '), if (it == cur) "✓" else ""), it) }
            list.sel = max(0, names.indexOf(cur))
        }
        override fun image(n: String): Bitmap? {
            val s = list.cur?.data as? String ?: return null
            if (s != shown) { shown = s; pic = store.open("$s/prev.png")?.use { BitmapFactory.decodeStream(it) } }
            return pic
        }
        override fun text(n: String) = when (n) { "key_red" -> "Отмена"; "key_green" -> "Выбрать"; "description", "introduction" -> "ОК — включить скин"; else -> null }
        override fun key(code: Int): Boolean {
            when (code) {
                OK, KeyEvent.KEYCODE_PROG_GREEN -> {
                    val s = list.cur?.data as? String ?: return true
                    nav.closeAll()
                    if (core.host.loadSkin(s)) {
                        prefs.edit().putString("skin", s).apply()
                        core.host.applyOptions()
                    }
                    nav.osd.update(); core.watch.showInfo(); core.host.warmUp()
                }
                KeyEvent.KEYCODE_DPAD_LEFT, KeyEvent.KEYCODE_PROG_RED -> nav.close(this)
                else -> return false
            }
            return true
        }
    }

    /** Полный текст политики встроен в APK: открывается на ТВ даже без браузера и сети. */
    inner class PrivacyScr : Scr("EventView") {
        override val title = tr("Политика конфиденциальности")
        override val hint = "▲▼ Листать    ОК Закрыть"
        private val body = core.host.assetText("privacy.txt")
        override fun text(n: String) = when (n) {
            "FullDescription", "epg_description" -> body
            "key_red" -> "Закрыть"
            else -> null
        }
        override fun key(code: Int): Boolean {
            when (code) {
                OK, KeyEvent.KEYCODE_PROG_RED, KeyEvent.KEYCODE_DPAD_LEFT -> nav.close(this)
                KeyEvent.KEYCODE_DPAD_UP -> scroll = max(0, scroll - 2)
                KeyEvent.KEYCODE_DPAD_DOWN -> scroll += 2
                else -> return false
            }
            return true
        }
    }

    /** Страница настроек: opts — таблица вариантов, null — провайдер. */
    inner class SetupScr(title: String, private val opts: List<Opt>?) : Scr("Setup") {
        override val title = tr(title)
        override val hint get() = "◄ ${tr("Назад")}    ► ${tr("Изменить")}    ${tr("ОК Выбрать")}"
        init { reload() }
        private fun row(o: Opt): Row {
            // Both the XML layouts and the studio skins read help from the row's option.
            val hint = if (o.key == "afr") core.player.afrHint() else null
            val option = if (hint == null) o else Opt(o.key, o.title, o.values, o.def, hint)
            return Row(listOf(tr(o.title), tr(opt.text(o.key))), option)
        }
        private fun provider() = listOf(
            Row(listOf(tr("Программа передач (XMLTV)"), Source.masked(prefs.getString("epg", "")!!).ifEmpty { tr("от провайдера") }), "epg"),
            row(Options.GUIDE[0]),
            Row(listOf("User-Agent", prefs.getString("ua", "")!!.ifEmpty { tr("обычный") }), "ua"),
        )
        private fun page(opts: List<Opt>): List<Row> {
            val l = opts + if (opts === Options.REMOTE && opt.on("colors")) Options.COLORS else emptyList()
            return (if (opts === Options.VIEW) listOf(Row(listOf(tr("Скин"), nav.osd.skin.name.replace('_', ' ')), "skin")) else emptyList()) + l.map { row(it) }
        }
        fun reload() { list.items = if (opts == null) provider() else page(opts); nav.redraw() }
        override fun text(n: String) = when (n) {
            "key_red" -> "Закрыть"; "key_green" -> "Изменить"
            "inlineHelp" -> (list.cur?.data as? Opt)?.takeIf { it.key == "afr" }?.let { tr(it.hint) }
            "description" -> when (val d = list.cur?.data) {
                is Opt -> tr(d.hint)
                "epg" -> tr("Адрес XMLTV, можно .gz. Пусто — взять у провайдера")
                "ua" -> tr("Менять, только если этого требует поставщик каналов")
                else -> ""
            }
            else -> null
        }
        private fun set(o: Opt, v: Int) { opt.set(o.key, v); core.host.applyOptions(); reload(); core.channels.reload() }
        private fun turn(d: Int) { (list.cur?.data as? Opt)?.let { o -> set(o, (opt[o.key] + d + o.values.size) % o.values.size) } }
        private fun ok() {
            when (val d = list.cur?.data) {
                is Opt -> nav.choice(d.title, d.values, opt.text(d.key)) { set(d, d.values.indexOf(it)) }
                "epg" -> nav.edit("Адрес программы XMLTV", prefs.getString("epg", "")!!) { prefs.edit().putString("epg", it).apply(); reload(); core.updater.refresh(true) }
                "ua" -> nav.edit("User-Agent", prefs.getString("ua", "")!!) { prefs.edit().putString("ua", it).apply(); Http.userAgent = userAgent(prefs); reload() }
                "skin" -> nav.open(SkinScr())

            }
        }
        override fun key(code: Int): Boolean {
            when (code) {
                KeyEvent.KEYCODE_DPAD_LEFT -> nav.close(this)
                KeyEvent.KEYCODE_DPAD_RIGHT -> turn(1)
                KeyEvent.KEYCODE_PROG_RED -> nav.close(this)
                OK, KeyEvent.KEYCODE_PROG_GREEN -> ok()
                else -> return false
            }
            return true
        }
    }
}
