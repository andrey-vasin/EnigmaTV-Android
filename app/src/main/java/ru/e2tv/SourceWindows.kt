package ru.e2tv

import android.view.KeyEvent

class SourceWindows(private val core: Core) {
    private val source = core.prov
    private val prefs = source.prefs
    private val nav = core.nav

    fun choose() {
        val ids = Profiles.basic.keys + Profiles.recent(prefs) + Profiles.operators.keys
        val current = if (source.m3u) "m3u" else source.id
        val labels = Profiles.basic + Profiles.operators
        nav.open(nav.ActScr("ChoiceBox", "Сменить провайдера", ids.map { id ->
            labels.getValue(id) to {
                if (id == "m3u") slots() else {
                    val target = source.forId(id)
                    if (target.ready && id != current) load(target) else edit(target)
                }
            }
        }, ids.indexOf(current)))
    }

    fun configure(id: String) = edit(source.forId(id))

    fun settings() = if (source.m3u) slots() else edit(source.forId(source.id))

    private fun slots(at: String? = null) {
        val last = at ?: prefs.getString("lastSlot", "m3u1")
        val rows = Profiles.slots.mapIndexed { i, id ->
            val draft = source.forId(id)
            val label = "${i+1}    ${draft.label}" + if (source.id == id && draft.ready) "   ✓" else ""
            label to { if (id == source.id || !draft.ready) edit(draft) else load(draft) }
        }
        nav.open(nav.ActScr("ChoiceBox", "Выберите плейлист", rows, Profiles.slots.indexOf(last).coerceAtLeast(0), "123456"))
    }

    private var selecting = false
    private fun load(draft: Source) {
        if (!draft.ready) return nav.say("Проверьте данные провайдера")
        if (selecting) return
        val window = nav.top
        val input = draft.snapshot()
        selecting = true
        nav.say("Обновляю каналы и программу…")
        core.updater.select(draft.detached(), {
            selecting = false
            nav.top === window && input == draft.snapshot()
        }) { error ->
            if (error == null) {
                Profiles.activate(prefs, draft.id)
                core.host.restart()
            } else nav.say(error)
        }
    }

    fun resumeFile(id: String, name: String, hours: String, uri: String) {
        val draft = source.forId(id)
        draft.set("slotName", name)
        draft.set("hours", hours)
        draft.set("playlist", uri)
        edit(draft)
    }

    private fun edit(draft: Source) = nav.open(Editor(draft))

    private inner class Editor(val draft: Source) : Scr("Setup") {
        override val title = if (draft.m3u) tr("Редактирование данных плейлиста") else draft.title
        override val hint get() = "ОК Выбрать"
        init { reload() }
        fun reload() {
            list.items = draft.fields().map { Row(listOf(tr(it.title), if (it.id == "slotName") draft.shown(it) else tr(draft.shown(it))), it) } +
                Row(listOf(tr(if (draft.m3u) "Загрузить плейлист" else "Загрузить каналы"), ""))
            nav.redraw()
        }
        override fun text(n: String) = when (n) {
            "key_red" -> "Закрыть"
            "key_green" -> "Выбрать"
            "description" -> if (draft.m3u) tr("После изменения загрузите плейлист") else draft.title
            else -> null
        }
        private fun field(f: Source.Field) {
            fun save(key: String, value: String) {
                try { draft.set(key, value); reload() } catch (_: IllegalArgumentException) { nav.say("Проверьте данные провайдера") }
            }
            when {
                f.id == "file" -> {
                    val files = draft.localFiles()
                    val pick = { core.host.pickPlaylist(draft) { save("playlist", it) } }
                    if (files.isEmpty()) pick() else nav.open(nav.ActScr("ChoiceBox", f.title,
                        listOf("Выбрать…" to pick) + files.map { x -> x.name to { save("playlist", x.path) } }))
                }
                f.options.isNotEmpty() -> nav.choice(f.title, f.options, draft.shown(f)) { save(f.id, f.options.indexOf(it).toString()) }
                else -> nav.edit(f.title, draft[f.id].takeUnless { it.startsWith("content:") || it == "imported:" }.orEmpty(),
                    secret = f.id in setOf("xtPass","xtUser","edemKey","access","mac")) { save(f.id, it) }
            }
        }
        override fun key(code: Int): Boolean {
            when (code) {
                OK, KeyEvent.KEYCODE_PROG_GREEN -> (list.cur?.data as? Source.Field)?.let { field(it) } ?: load(draft)
                KeyEvent.KEYCODE_BACK, KeyEvent.KEYCODE_ESCAPE, KeyEvent.KEYCODE_PROG_RED -> {
                    nav.close(this)
                    if (draft.m3u) slots(draft.id)
                }
                else -> return false
            }
            return true
        }
    }

    fun manage() = nav.open(nav.ActScr("ChoiceBox", "Управление настройками", listOf(
        "Экспорт настроек" to { core.host.transfer(true) },
        "Импорт настроек" to { core.host.transfer(false) }
    )))

    fun languages() {
        val languages = UiLanguage.names
        val code = prefs.getString("language", "")
        nav.open(nav.ActScr("ChoiceBox", "Язык интерфейса", languages.map { (id, name) ->
            name to { prefs.edit().putString("language", id).apply(); core.host.restart() }
        }, languages.keys.indexOf(code).coerceAtLeast(0)))
    }
}
