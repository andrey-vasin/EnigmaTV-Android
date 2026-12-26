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
    private val prov = core.prov
    private val lib = core.lib
    private val store = core.store

    inner class SkinScr : Scr("SkinSelector") {
        override val title get() = "Выбор скина   (ОК — включить)"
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
                    if (core.host.loadSkin(s)) prefs.edit().putString("skin", s).apply()
                    nav.osd.update(); core.watch.showInfo(); core.host.warmUp()
                }
                KeyEvent.KEYCODE_PROG_RED -> nav.close(this)
                else -> return false
            }
            return true
        }
    }

    /** Полный текст политики встроен в APK: открывается на ТВ даже без браузера и сети. */
    inner class PrivacyScr : Scr("EventView") {
        override val title = "Политика конфиденциальности"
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
    inner class SetupScr(override val title: String, private val opts: List<Opt>?) : Scr("Setup") {
        override val hint get() = "◄ ► Изменить    ОК Выбрать"
        init { reload() }
        private fun row(o: Opt) = Row(listOf(o.title, opt.text(o.key)), o)
        private fun provider() = listOf(Row(listOf("Провайдер", prov.kind.title), "provider")) + prov.fields().map { Row(listOf(it.title, it.shown), it) } + listOf(
            Row(listOf("Программа передач (XMLTV)", prefs.getString("epg", "")!!.ifEmpty { "от провайдера" }), "epg"),
            row(Options.GUIDE[0]),
            Row(listOf("User-Agent", prefs.getString("ua", "")!!.ifEmpty { "обычный" }), "ua"),
        )
        private fun page(opts: List<Opt>): List<Row> {
            val l = opts + if (opts === Options.REMOTE && opt.on("colors")) Options.COLORS else emptyList()
            return (if (opts === Options.VIEW) listOf(Row(listOf("Скин", nav.osd.skin.name.replace('_', ' ')), "skin")) else emptyList()) + l.map { row(it) } +
                (if (opts === Options.ADULT) listOf(Row(listOf("PIN-код", "••••"), "pin")) else emptyList())
        }
        fun reload() { list.items = if (opts == null) provider() else page(opts); nav.redraw() }
        override fun text(n: String) = when (n) {
            "key_red" -> "Закрыть"; "key_green" -> "Изменить"
            "description" -> when (val d = list.cur?.data) {
                is Opt -> d.hint
                "provider" -> prov.kind.hint
                is Source.Field -> d.hint
                "epg" -> "Адрес XMLTV, можно .gz. Пусто — взять у провайдера"
                "ua" -> "Менять, только если этого требует поставщик каналов"
                "pin" -> "Сначала 0000"
                else -> ""
            }
            else -> null
        }
        private fun set(o: Opt, v: Int) { opt.set(o.key, v); core.host.applyOptions(); reload(); core.channels.reload() }
        /** Adult channel settings require PIN. */
        private fun guarded(o: Opt, f: () -> Unit) = if (o.key != "adult" || opt["adult"] == 0 || lib.unlocked) f() else pin(f)
        private fun pin(f: () -> Unit) = nav.edit("PIN-код", "", true) { if (lib.unlock(it)) f() else nav.say("Неверный PIN-код") }
        private fun turn(d: Int) { (list.cur?.data as? Opt)?.let { o -> guarded(o) { set(o, (opt[o.key] + d + o.values.size) % o.values.size) } } }
        /** Invalidate previous channels on provider or credential change. */
        private fun changed() { prov.forget(); lib.clear(); reload(); if (prov.ready) core.updater.refresh(true) }
        private fun field(f: Source.Field) {
            val save = { v: String -> if (prov.set(f, v)) changed() else reload() }
            val files = if (f.files) prov.localFiles() else emptyList()
            when {
                f.options.isNotEmpty() -> nav.choice(f.title, f.options, f.shown) { save(f.options.indexOf(it).toString()) }
                files.isNotEmpty() -> nav.open(nav.ActScr("ChoiceBox", f.title,
                    listOf("Ввести адрес" to { nav.edit(f.title, f.value, false, save) }) + files.map { x -> "Файл: ${x.name}" to { save(x.path) } }))
                else -> nav.edit(f.title, f.value, false, save)
            }
        }
        private fun ok() {
            when (val d = list.cur?.data) {
                is Opt -> guarded(d) { nav.choice(d.title, d.values, opt.text(d.key)) { set(d, d.values.indexOf(it)) } }
                "provider" -> nav.choice("Провайдер", Source.Kind.entries.map { it.title }, prov.kind.title) { t ->
                    if (prov.select(Source.Kind.entries.first { it.title == t })) changed()
                }
                is Source.Field -> field(d)
                "epg" -> nav.edit("Адрес программы XMLTV", prefs.getString("epg", "")!!) { prefs.edit().putString("epg", it).apply(); reload(); core.updater.refresh(true) }
                "ua" -> nav.edit("User-Agent", prefs.getString("ua", "")!!) { prefs.edit().putString("ua", it).apply(); Http.userAgent = userAgent(prefs); reload() }
                "skin" -> nav.open(SkinScr())
                "pin" -> pin {
                    nav.edit("Новый PIN-код", "", true) { if (it.length >= 4) { lib.setPin(it); nav.say("PIN-код изменён") } else nav.say("Нужно хотя бы 4 цифры") }
                }
            }
        }
        override fun key(code: Int): Boolean {
            when (code) {
                KeyEvent.KEYCODE_DPAD_LEFT -> turn(-1)
                KeyEvent.KEYCODE_DPAD_RIGHT -> turn(1)
                KeyEvent.KEYCODE_PROG_RED -> nav.close(this)
                OK, KeyEvent.KEYCODE_PROG_GREEN -> ok()
                else -> return false
            }
            return true
        }
    }
}
