package ru.e2tv

import android.view.KeyEvent
import kotlin.math.max

/** Guide windows for channel schedules, recordings, program details and search. */
class GuideWindows(private val core: Core) {
    private val nav = core.nav
    private val time = nav.osd.displayTime
    private val lib = core.lib
    private val epg = core.epg
    private val watch = core.watch
    private val reminders = core.reminders

    /** Refresh cached labels without moving the selection when Android changes its timezone. */
    fun refreshTimes() {
        for (window in nav.osd.stack) if (window.guide) {
            window.list.items = window.list.items.map { row ->
                val data = row.data
                val event = (if (data is Pair<*, *>) data.second else data) as? Event ?: return@map row
                Row(listOf(time.day(event.start), time.hm(event.start)) + row.cols.drop(2), data, row.mark, row.enabled)
            }
        }
    }

    /** Channel schedule. In records mode show only recordings, newest first. */
    inner class EpgScr(private val c: Channel, private var records: Boolean = false) : Scr("EPGSelection") {
        override val schedule get() = !records
        override val title get() = if (records) "${c.name}: ${tr("записи канала")}" else c.name
        private var alpha = false
        init { refresh() }
        fun refresh() {
            val keep = e?.start
            val timeline = epg.list(c, now - c.archiveSeconds)
            val ev = when {
                records -> recorded(c, timeline)
                alpha -> timeline.sortedBy { it.title.lowercase() }
                else -> timeline
            }
            list.items = ev.map { e ->
                val marks = (if (rec(e) && !records) "● " else "") + (if (reminders.has(c, e)) "⏰ " else "")
                Row(listOf(time.day(e.start), time.hm(e.start), marks + e.title), e, enabled = e.end > now || rec(e))
            }
            // FOSS: ОК в записи открывает программу и архив на текущей позиции воспроизведения, а не на эфирной передаче.
            val playing = watch.arcEvent?.takeIf { c == watch.cur }?.let { it.start + watch.arcPos() }
            list.sel = when {
                playing != null -> max(0, ev.indexOfFirst { playing >= it.start && playing < it.end })
                records -> 0
                else -> max(0, ev.indexOfFirst { it.end > now })
            }
            if (keep != null) ev.indexOfFirst { it.start == keep }.takeIf { it >= 0 }?.let { list.sel = it }
            list.top = max(0, list.sel - 4)
            if (ev.isEmpty()) nav.say(if (records) "Записей нет" else "Для канала нет программы передач")
        }
        /** Available for catch-up playback. */
        private fun rec(e: Event) = c.hasArchive && e.start < now && e.start > now - c.archiveSeconds
        private val e get() = list.cur?.data as? Event
        override val hint get() = (if (e?.let(::rec) == true) tr("ОК Смотреть    ") else if (nav.dune) "" else tr("ОК Подробно    ")) +
            (if (nav.dune) tr("◄ Каналы    ► Подробно") else "") +
            (if (e?.let { it.start > now } == true) tr("    держать ОК — напомнить") else "")
        override fun text(n: String) = when (n) {
            "key_red" -> if (records) "Программа" else if (alpha) "Записи канала" else "По алфавиту"
            "key_green" -> if (e?.let { it.start > now } == true) "Напомнить" else ""
            "key_yellow" -> "Список каналов"; "key_blue" -> "Категории"
            else -> null
        }
        override fun source(n: String): Any? = if (n == "Event" || n == "ServiceEvent" || n == "Service") Src(c, e) else null
        private fun play(): Boolean { val x = e ?: return false; if (!rec(x)) return false; nav.closeAll(); watch.playArchive(c, x, 0); return true }
        private fun details() { e?.let { nav.open(EventScr(c, it)) } }
        override fun key(code: Int): Boolean {
            when (code) {
                OK -> if (!play()) details()
                KeyEvent.KEYCODE_DPAD_LEFT -> if (nav.dune) channels(false) else return false
                KeyEvent.KEYCODE_DPAD_RIGHT -> if (nav.dune) details() else return false
                KeyEvent.KEYCODE_PROG_GREEN, KeyEvent.KEYCODE_8 -> return long()
                KeyEvent.KEYCODE_PROG_YELLOW -> channels(false)
                KeyEvent.KEYCODE_PROG_BLUE -> channels(true)
                KeyEvent.KEYCODE_5 -> searchEvent()
                KeyEvent.KEYCODE_INFO -> details()
                KeyEvent.KEYCODE_PROG_RED -> {
                    val wasRecords = records
                    records = alpha && c.hasArchive
                    alpha = !alpha && !records && !wasRecords
                    refresh(); nav.redraw()
                }
                KeyEvent.KEYCODE_GUIDE -> nav.close(this)
                else -> return false
            }
            return true
        }
        /** Hold OK to toggle a reminder. */
        override fun long(): Boolean {
            val x = e ?: return true
            if (x.start <= now) { nav.say("Напоминать можно только о будущих передачах"); return true }
            val title = if (reminders.has(c, x)) "Снять напоминание?" else "Напомнить"
            nav.choice("${tr(title)}  ${time.hm(x.start)}  ${x.title}", listOf("Да", "Нет"), null) {
                if (it == "Да") { reminders.toggle(c, x); refresh(); nav.redraw() }
            }
            return true
        }
        private fun channels(groups: Boolean) {
            nav.close(this)
            val prior = nav.top as? ChannelWindows.ChannelScr
            val list = prior ?: core.channels.ChannelScr().also { nav.open(it) }
            if (groups) list.groups()
        }
    }

    private fun recorded(c: Channel, events: List<Event>) = events
        .filter { it.end <= now && it.start >= now - c.archiveSeconds }
        .sortedByDescending { it.start }.distinctBy { it.title.trim().lowercase() }.sortedBy { it.title.lowercase() }

    fun categoryRecords() {
        val channels = lib.view().filter { it.hasArchive && !lib.locked(it) }
        val group = lib.group
        val window = object : Scr("EPGSelection") {
            override val title get() = tr("Записи категории")
        }
        nav.open(window)
        // Let the UI process Back and paint between batches of guide queries.
        val hits = ArrayList<Pair<Channel,Event>>()
        var i = 0
        fun next() {
            if (nav.top !== window || group != lib.group) return
            val end = minOf(channels.size, i + 8)
            while (i < end) {
                val ch = channels[i++]
                for (event in recorded(ch, epg.list(ch, now - ch.archiveSeconds))) hits.add(ch to event)
            }
            if (i < channels.size) nav.ui.postDelayed(Runnable { next() }, 1)
            else {
                nav.close(window)
                hits.sortBy { it.second.title.lowercase() }
                if (hits.isEmpty()) nav.say("Ничего не нашлось") else nav.open(Found(lib.shownGroup(group), hits, true))
            }
        }
        next()
    }

    /** Program details. */
    inner class EventScr(private val c: Channel, private val e: Event) : Scr("EventView") {
        override val title get() = e.title
        override val hint get() = "▲▼ Листать    ОК Закрыть"
        override fun text(n: String) = when (n) {
            "channel" -> c.name
            "datetime" -> "${time.day(e.start)}  ${time.hm(e.start)}"
            "duration" -> "${(e.end - e.start) / 60} ${tr("мин")}"
            "FullDescription", "epg_description" -> e.title + "\n\n" + e.desc
            "key_red" -> "Закрыть"
            else -> null
        }
        private val after by lazy { core.epg.list(c, e.end + 1).filter { it.start >= e.end }.take(5) }
        override fun source(n: String): Any? = if (n == "Event" || n == "Service") Src(c, e, after.firstOrNull(), after) else null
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

    /** Prompt for a title and show matches across channels. */
    fun searchEvent() = nav.edit("Название передачи", "") { q ->
        if (q.length < 2) return@edit
        val by = lib.all.filter { !lib.locked(it) }.groupBy { it.epgId }
        val hits = epg.search(q, now - 4 * 86400L)
            .mapNotNull { (id, e) -> by[id]?.let { l -> (l.firstOrNull { it.hasArchive } ?: l.first()) to e } }
            .filter { (c, e) -> e.end > now || c.hasArchive }
        if (hits.isEmpty()) nav.say("Ничего не нашлось") else nav.open(Found(q, hits))
    }

    private inner class Found(private val q: String, hits: List<Pair<Channel, Event>>, private val archive: Boolean = false) : Scr("EPGSelection") {
        override val title get() = if (archive) q else "${tr("Поиск передачи")}: $q"
        init {
            list.items = hits.map { (c, e) -> Row(listOf(time.day(e.start), time.hm(e.start), (if (e.start < now) "● " else "") + "${e.title}  —  ${c.name}"), c to e) }
            list.sel = max(0, hits.indexOfFirst { it.second.end > now })
        }
        @Suppress("UNCHECKED_CAST") private val x get() = list.cur?.data as? Pair<Channel, Event>
        override val hint get() = "ОК Открыть    ОК держать — подробно"
        override fun source(n: String): Any? = x?.let { Src(it.first, it.second) }
        override fun key(code: Int): Boolean {
            val (c, e) = x ?: return false
            if (code != OK) return false
            if (e.start > now) nav.open(EventScr(c, e)) else if (e.end > now && !c.hasArchive) { nav.closeAll(); watch.play(c, true) } else { nav.closeAll(); watch.playArchive(c, e, 0) }
            return true
        }
        override fun long(): Boolean { x?.let { nav.open(EventScr(it.first, it.second)) }; return true }
    }
}
