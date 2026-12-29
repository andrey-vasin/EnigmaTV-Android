package ru.e2tv

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class RemindersAndOptionsTest {
    private val prefs = FakePrefs()
    private val ntv = ch("НТВ"); private val all = listOf(ch("Первый канал HD"), ntv)
    private val t = 1_800_000_000L
    private val news = Event(t, t + 1800, "Новости | вечерний выпуск", "")

    @Test fun `напоминание ставится и снимается`() {
        val r = Reminders(prefs)
        assertFalse(r.has(ntv, news)); r.toggle(ntv, news); assertTrue(Reminders(prefs).has(ntv, news))
        r.toggle(ntv, news); assertFalse(r.has(ntv, news))
    }

    @Test fun `до начала молчит, в срок срабатывает один раз`() {
        val r = Reminders(prefs); r.toggle(ntv, news)
        assertNull(r.due(t - 1, all))
        val (c, title) = r.due(t + 5, all)!!
        assertEquals(ntv, c); assertEquals("Новости | вечерний выпуск", title)
        assertNull(r.due(t + 6, all)); assertFalse(r.has(ntv, news))
    }

    @Test fun `опоздало больше чем на полчаса - пропадает молча`() {
        val r = Reminders(prefs); r.toggle(ntv, news)
        assertNull(r.due(t + 1801, all)); assertFalse(r.has(ntv, news))
    }

    @Test fun `пока каналы не прочитаны, напоминание ждёт`() {
        val r = Reminders(prefs); r.toggle(ntv, news)
        assertNull(r.due(t + 5, emptyList())); assertTrue(r.has(ntv, news))
    }

    @Test fun `канала больше нет - напоминание снимается`() {
        val r = Reminders(prefs); r.toggle(ntv, news)
        assertNull(r.due(t + 5, all.take(1))); assertFalse(r.has(ntv, news))
    }

    @Test fun simultaneousTimers() {
        val r = Reminders(prefs)
        all.forEach { r.toggle(it, news) }
        assertTrue(r.dueAll(t - 301, all, 300).isEmpty())
        assertEquals(all.toSet(), r.dueAll(t - 300, all, 300).map { it.first }.toSet())
        assertTrue(r.dueAll(t, all).isEmpty())
    }

    @Test fun localPlaybackPreferences() {
        val s = TvStore(prefs)
        val ids = listOf("a:b", "а|б", "", "🍿")
        assertEquals(ids, TvStore.decode(TvStore.encode(ids)))
        assertTrue(TvStore.decode("999999999:bad").isEmpty())
        s.remember("A", 2); s.remember("B", 2); s.remember("A", 2)
        assertEquals(listOf("A","B"), s.get("recent"))
        s.bookmark("A", t - 120, t)
        assertNull(s.resume("B", t))
        assertEquals(t - 120, s.resume("A", t + 604800))
        assertNull(s.resume("A", t + 604801))
        assertTrue(s.setStream("A", 2, "https://example.invalid/a"))
        assertFalse(s.setStream("A", 0, "http://name:pass@example.invalid"))
        assertFalse(s.setStream("A", 3, "http://example.invalid/a"))
        assertFalse(s.setStream("A", 0, "file:///test"))
        assertEquals(listOf("https://example.invalid/a"), s.streams("A"))
        assertTrue(s.streams("B").isEmpty())
    }

    // --- настройки ---------------------------------------------------------

    @Test fun `настройка по умолчанию и число из надписи`() {
        val o = Options(prefs)
        assertEquals("100 %", o.text("font")); assertEquals(100, o.num("font"))
        assertEquals(6, o.num("infoSec"))
        assertNull(o.num("sleep"))       // «выключен»
        o.set("sleep", 2); assertEquals(60, Options(prefs).num("sleep"))
    }

    @Test fun `испорченное значение не роняет программу`() {
        prefs.edit().putInt("o_font", 99).apply()
        assertEquals("130 %", Options(prefs).text("font"))
    }

    @Test fun `действия кнопок - порядок закреплён, в настройках хранится номер`() {
        assertEquals(listOf("Ничего", "Список каналов", "Категории", "Следующий канал", "Предыдущий канал", "Вернуться на прошлый канал",
            "Инфопанель", "Программа", "Записи канала", "Перемотка", "С начала передачи", "Пауза", "Звуковая дорожка", "Субтитры",
            "Формат изображения", "Джойстик", "Меню", "Тише", "Громче", "Назад на минуту", "Вперёд на минуту",
            "Предыдущая передача", "Следующая передача", "История"), Action.entries.map { it.title })
        assertEquals(Options.ACTS, Action.entries.map { it.title })
    }

    @Test fun `кнопки при просмотре - общие назначения Android и LG до ручной настройки`() {
        val o = Options(prefs)
        assertEquals(Action.NEXT, o.action("up")); assertEquals(Action.PREV, o.action("down"))
        assertEquals(Action.MENU, o.action("left")); assertEquals(Action.INFO, o.action("right")); assertEquals(Action.MENU, o.action("long"))
        assertEquals(3, o["back"]); assertEquals(2, o["okArc"])
        assertTrue(o.on("digits")); assertTrue(o.on("resume10"))
        o.set("up", Action.CHANNELS.ordinal); assertEquals(Action.CHANNELS, Options(prefs).action("up"))
    }

    @Test fun `настройки-числа читаются из каждой своей надписи`() {
        // программа берёт число прямо из надписи варианта: переименовал вариант без числа — сломал настройку
        val wordy = mapOf("rows" to "как в скине", "sleep" to "выключен")
        for (k in listOf("font", "rows", "infoSec", "sleep", "buffer", "step", "stepUD")) {
            val o = Options.ALL[k]!!
            for ((i, v) in o.values.withIndex()) {
                prefs.edit().putInt("o_$k", i).apply()
                if (v == wordy[k]) assertNull("$k: $v", Options(prefs).num(k)) else assertTrue("$k: $v", Options(prefs).num(k)!! > 0)
            }
        }
    }

    @Test fun `каждое действие кнопки есть в списке действий, ключи настроек не повторяются`() {
        val keys = listOf(Options.VIEW, Options.LISTS, Options.INFO, Options.REMOTE, Options.COLORS, Options.PLAY, Options.ADULT, Options.GUIDE).flatten().map { it.key }
        assertEquals(keys.size, keys.toSet().size)
        assertTrue(keys.all { it in Options.ALL })
    }
}
