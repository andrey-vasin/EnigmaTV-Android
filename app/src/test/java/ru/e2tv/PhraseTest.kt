package ru.e2tv

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class PhraseTest {
    private val view = listOf("Первый канал HD", "Россия 1 HD", "ТВ Центр HD", "НТВ HD", "Пятый канал", "Матч ТВ HD", "Домашний HD", "СТС HD", "РЕН ТВ HD", "МУЗ-ТВ", "ТНТ HD",
        "Пятница! HD", "ТВ-3 HD", "Че!", "Звезда HD", "РБК HD", "Москва 24", "Россия 24", "Известия HD").map { ch(it) }
    private val all = view + listOf("Первый канал FHD", "Первый канал", "Первый канал +2", "Россия 1", "Россия К", "РТР Планета", "НТВ", "НТВ Мир", "НТВ +2", "Discovery Channel HD", "Viasat History HD",
        "National Geographic", "Animal Planet HD", "Eurosport 1 HD", "Eurosport 2 HD", "TLC HD", "FOX HD", "Nat Geo Wild HD", "Карусель", "2x2", "ТНТ4 HD", "Матч! Футбол 1 HD", "Матч! Футбол 2 HD",
        "Матч! Премьер HD", "Кинопремьера HD", "Мульт", "Моя планета HD", "Охота и рыбалка", "Дом Кино Премиум HD", "Мир 24", "Спас", "Ю", "Суббота! HD", "BBC World News", "Nickelodeon HD", "СТС Love", "Viju Nature").map { ch(it) }

    private fun tune(s: String) = (Phrase.parse(s, view, all) as? Order.Tune)?.ch?.name
    private fun check(vararg p: Pair<String, String?>) = assertEquals(p.joinToString("\n") { "${it.first} → ${it.second}" }, p.joinToString("\n") { "${it.first} → ${tune(it.first)}" })

    @Test fun `каналы по имени`() = check(
        "НТВ" to "НТВ HD", "включи НТВ" to "НТВ HD", "Салют, переключи на нтв, пожалуйста" to "НТВ HD", "нтв мир" to "НТВ Мир",
        "включи первый канал" to "Первый канал HD", "первый" to "Первый канал HD", "поставь первый" to "Первый канал HD", "включи 1 канал" to "Первый канал HD",
        "россия" to "Россия 1 HD", "россия один" to "Россия 1 HD", "россия 24" to "Россия 24", "россия двадцать четыре" to "Россия 24", "россия к" to "Россия К",
        "тв центр" to "ТВ Центр HD", "твц" to null, "пятый канал" to "Пятый канал", "5 канал" to "Пятый канал", "5-й канал" to "Пятый канал",
        "матч" to "Матч ТВ HD", "матч тв" to "Матч ТВ HD", "матч премьер" to "Матч! Премьер HD", "матч футбол два" to "Матч! Футбол 2 HD", "футбол один" to "Матч! Футбол 1 HD",
        "домашний" to "Домашний HD", "стс" to "СТС HD", "стс лав" to "СТС Love", "рен тв" to "РЕН ТВ HD", "рен" to "РЕН ТВ HD", "муз тв" to "МУЗ-ТВ", "тнт" to "ТНТ HD", "тнт четыре" to "ТНТ4 HD", "тнт4" to "ТНТ4 HD",
        "пятница" to "Пятница! HD", "тв три" to "ТВ-3 HD", "тв3" to "ТВ-3 HD", "че" to "Че!", "звезда" to "Звезда HD", "включи звезду" to "Звезда HD", "рбк" to "РБК HD", "москва двадцать четыре" to "Москва 24",
        "известия" to "Известия HD", "ю" to "Ю", "суббота" to "Суббота! HD", "дважды два" to "2x2", "2х2" to "2x2", "мир двадцать четыре" to "Мир 24")

    @Test fun `английские имена русской речью`() = check(
        "дискавери" to "Discovery Channel HD", "включи дискавери" to "Discovery Channel HD", "discovery" to "Discovery Channel HD", "виасат хистори" to "Viasat History HD",
        "энимал планет" to "Animal Planet HD", "евроспорт один" to "Eurosport 1 HD", "евроспорт 2" to "Eurosport 2 HD", "евроспорт" to "Eurosport 1 HD", "ти эл си" to "TLC HD", "tlc" to "TLC HD", "фокс" to "FOX HD",
        "нэшнл географик" to "National Geographic", "никелодеон" to "Nickelodeon HD", "карусель" to "Карусель", "моя планета" to "Моя планета HD", "охота и рыбалка" to "Охота и рыбалка", "дом кино" to "Дом Кино Премиум HD")

    @Test fun `чего нет - не выдумываем`() = check("включи свет" to null, "какая погода" to null, "привет" to null, "бугага" to null, "ттт" to null)

    private fun num(s: String) = (Phrase.parse(s, view, all) as? Order.Num)?.n

    @Test fun `номера`() {
        for ((s, n) in listOf("канал 5" to 5, "включи канал двенадцать" to 12, "25" to 25, "сто двадцать три" to 123, "номер один" to 1, "включи пять" to 5, "двадцать пятый канал" to 25, "канал сорок" to 40, "двести" to 200))
            assertEquals(s, n, num(s))
    }

    @Test fun `команды из инструкции на демо-плейлисте`() {
        val demo = listOf("Первый канал", "Второй канал", "Тестовая таблица").map { ch(it) }
        assertEquals("Первый канал", (Phrase.parse("включи первый канал", demo, demo) as Order.Tune).ch.name)
        assertEquals(2, (Phrase.parse("канал два", demo, demo) as Order.Num).n)
        assertEquals(Action.CHANNELS, (Phrase.parse("список каналов", demo, demo) as Order.Do).a)
        assertEquals("next", (Phrase.parse("следующий канал", demo, demo) as Order.Cmd).name)
        assertEquals("stop", (Phrase.parse("пауза", demo, demo) as Order.Cmd).name)
        assertEquals("continue", (Phrase.parse("продолжи", demo, demo) as Order.Cmd).name)
    }

    @Test fun `команды`() {
        fun act(s: String) = (Phrase.parse(s, view, all) as? Order.Do)?.a
        fun cmd(s: String) = (Phrase.parse(s, view, all) as? Order.Cmd)?.name
        assertEquals(Action.FROM_START, act("включи с начала")); assertEquals(Action.FROM_START, act("сначала"))
        assertEquals(Action.GUIDE, act("покажи программу передач")); assertEquals(Action.GUIDE, act("программа"))
        assertEquals(Action.CHANNELS, act("список каналов")); assertEquals(Action.BACK, act("прошлый канал"))
        assertEquals(Action.INFO, act("что сейчас идёт")); assertEquals(Action.RECORDS, act("архив"))
        assertEquals("live", cmd("вернись в эфир")); assertEquals("live", cmd("прямой эфир"))
        assertEquals("stop", cmd("пауза")); assertEquals("continue", cmd("продолжи")); assertEquals("next", cmd("следующий канал"))
    }

    @Test fun `перемотка`() {
        fun sec(s: String) = (Phrase.parse(s, view, all) as? Order.Shift)?.sec
        assertEquals(-600L, sec("отмотай на десять минут")); assertEquals(-600L, sec("перемотай назад на 10 минут")); assertEquals(300L, sec("перемотай вперёд на пять минут"))
        assertEquals(-30L, sec("назад на тридцать секунд")); assertEquals(-3600L, sec("отмотай час назад")); assertEquals(1800L, sec("вперед на полчаса"))
        assertNull(sec("назад"))
    }

    @Test fun `тысячи каналов разбираются быстро и с первого раза`() {
        val many = List(4000) { ch("Канал кино Premium номер $it HD") } + all
        val t = System.nanoTime(); assertEquals("Discovery Channel HD", (Phrase.parse("дискавери", many, many) as Order.Tune).ch.name)
        val ms = (System.nanoTime() - t) / 1_000_000
        assertTrue("$ms мс", ms < 250)
    }
}
