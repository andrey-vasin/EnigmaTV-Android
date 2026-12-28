package ru.e2tv

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import ru.e2tv.Library.Companion.ALL
import ru.e2tv.Library.Companion.FAV
import ru.e2tv.Library.Companion.FOUND

class LibraryTest {
    private val prefs = FakePrefs()
    private val opt = Options(prefs)
    private val first = ch("Первый канал HD"); private val russia = ch("Россия 1"); private val ntv = ch("НТВ")
    private val film = ch("Кино ТВ", "Кино"); private val xxx = ch("Ночной", "Взрослые 18+")
    private val list = Playlist(listOf(first, russia, ntv, film, xxx), listOf("http://epg/x.gz"))

    private fun lib() = Library(prefs, opt).apply { set(list) }
    private fun names(l: List<Channel>) = l.map { it.name }

    @Test fun `категории - общие, избранное, потом от провайдера`() =
        assertEquals(listOf(ALL, FAV, "Общие", "Кино", "Взрослые 18+"), lib().groups())

    @Test fun `своя категория встаёт перед избранным и хранит порядок каналов`() {
        val l = lib()
        l.add(ntv, "Мои"); l.add(first, "Мои"); l.add(ntv, "Мои")
        assertEquals(listOf(ALL, "Мои", FAV, "Общие", "Кино", "Взрослые 18+"), l.groups())
        l.setGroup("Мои")
        assertEquals(listOf("НТВ", "Первый канал HD"), names(l.view()))
        assertTrue(l.move(first, -1))
        assertEquals(listOf("Первый канал HD", "НТВ"), names(l.view()))
        // после перезапуска всё на месте
        assertEquals(listOf("Первый канал HD", "НТВ"), names(lib().view()))
    }

    @Test fun `канал убран из своей категории - сообщает, что она опустела`() {
        val l = lib(); l.add(ntv, "Мои"); l.add(first, "Мои"); l.setGroup("Мои")
        assertFalse(l.drop(ntv)); assertTrue(l.drop(first))
        assertTrue(l.isOwn("Мои")); assertTrue(l.view().isEmpty())
    }

    @Test fun providerEditsSurviveRefresh() {
        val l = lib()
        l.setGroup("Общие")
        assertTrue(l.move(first, 1))
        l.add(film, "Общие"); l.add(film, "Общие")
        l.drop(first)
        val fresh = lib()
        val new = ch("Новый")
        fresh.set(Playlist(list.channels + new, emptyList()))
        assertEquals(listOf(russia, ntv, film, new), fresh.view())
        assertTrue(first in fresh.channelsOf(ALL))
        assertEquals(listOf(film), fresh.channelsOf("Кино"))
        fresh.add(first, "Общие")
        assertEquals(first, fresh.view().last())
        fresh.setGroup(ALL); assertFalse(fresh.drop(first)); assertTrue(first in fresh.view())
    }

    @Test fun wrapShuffleAndFavorites() {
        val l = lib()
        l.setGroup("Общие"); l.move(first, -1); assertEquals(first, l.view().last())
        l.move(first, 1); assertEquals(first, l.view().first())
        val old = l.view()
        l.shuffle(false); lib().shuffle(true); assertEquals(old, lib().view())
        l.add(ntv, FAV); l.add(ntv, FAV)
        assertTrue(l.isFav(ntv))
        l.nameFavorite("Другой", false)
        assertTrue(l.channelsOf(FAV).isEmpty())
        l.add(first, FAV); l.nameFavorite("Семья", true)
        val r = lib()
        assertTrue(r.isFav(first)); r.deleteFavorite(); assertTrue(r.isFav(ntv))
        assertFalse(r.isFav(first))
    }

    @Test fun `категорию провайдера можно убрать и вернуть`() {
        val l = lib()
        l.remove("Кино"); assertFalse("Кино" in l.groups()); assertFalse("Кино" in lib().groups())
        l.remove(ALL); assertFalse(ALL in l.groups())
        l.restore(); assertEquals(listOf(ALL, FAV, "Общие", "Кино", "Взрослые 18+"), l.groups())
    }

    @Test fun `открытая категория удалена - встаём на первую не взрослую`() {
        val l = lib(); l.setGroup("Кино"); l.remove("Кино")
        assertTrue(l.fixGroup()); assertEquals(ALL, l.group); assertFalse(l.fixGroup())
    }

    @Test fun `порядок категорий запоминается, новые от провайдера - в конце`() {
        val l = lib()
        assertEquals(listOf(ALL, FAV, "Кино", "Общие", "Взрослые 18+"), l.moveGroup(2, 1))
        assertEquals(ALL, l.moveGroup(0, -1)?.last()); l.moveGroup(4, 1)
        val more = Library(prefs, opt).apply { set(Playlist(list.channels + ch("Спорт 1", "Спорт"), emptyList())) }
        assertEquals(listOf(ALL, FAV, "Кино", "Общие", "Взрослые 18+", "Спорт"), more.groups())
    }

    @Test fun `категории провайдера меняем только надпись`() {
        val l = lib(); l.setGroup("Кино"); l.rename("Кино", "Фильмы")
        assertEquals("Фильмы", l.shownGroup("Кино")); assertTrue("Кино" in l.groups()); assertEquals("Кино", l.group)
        assertTrue(l.hasGroup("Фильмы")); assertTrue(l.hasGroup("Кино")); assertFalse(l.hasGroup("Сериалы"))
    }

    @Test fun `своя категория переименовывается целиком, с местом и каналами`() {
        val l = lib(); l.add(ntv, "Мои"); l.setGroup("Мои"); l.moveGroup(1, 1)
        l.rename("Мои", "Любимые")
        assertEquals("Любимые", l.group); assertEquals(listOf("НТВ"), names(l.view()))
        assertEquals(listOf(ALL, FAV, "Любимые", "Общие", "Кино", "Взрослые 18+"), l.groups())
        assertFalse(l.isOwn("Мои"))
    }

    @Test fun `копия категории - своя, с теми же каналами`() {
        val l = lib(); l.copy("Общие", "Общие (копия)")
        assertTrue(l.isOwn("Общие (копия)")); assertEquals(names(l.channelsOf("Общие")), names(l.channelsOf("Общие (копия)")))
    }

    @Test fun `каналы для взрослых - по PIN`() {
        opt.set("adult", 1)
        val l = lib()
        // FOSS keeps protected channels visible and requests the code when tuning.
        assertTrue(xxx in l.channelsOf(ALL))
        assertEquals(listOf(xxx),l.channelsOf("Взрослые 18+"))
        assertTrue(l.locked(xxx))
        assertFalse(l.access.matches("1234"))
        assertTrue(l.access.matches("0000"))
        l.access.grant()
        assertFalse(l.locked(xxx))
        assertTrue(lib().locked(xxx))
        prefs.edit().putString("pin","4321").apply()
        assertFalse(lib().access.matches("0000")); assertTrue(lib().access.matches("4321"))
    }

    @Test fun `каналы для взрослых скрыты - категории нет`() { opt.set("adult", 2); assertFalse("Взрослые 18+" in lib().groups()) }

    @Test fun `по алфавиту - по-русски, без учёта регистра`() {
        opt.set("sort", 1)
        assertEquals(listOf("НТВ", "Первый канал HD", "Россия 1"), names(lib().channelsOf("Общие")))
    }

    @Test fun `избранное запоминается`() {
        val l = lib(); l.toggleFav(ntv)
        assertTrue(l.isFav(ntv)); assertEquals(listOf("НТВ"), names(lib().channelsOf(FAV)))
        l.toggleFav(ntv); assertTrue(lib().channelsOf(FAV).isEmpty())
    }

    @Test fun `поиск канала - без регистра и пометок качества, как категория на время`() {
        val l = lib(); l.setGroup("Кино")
        l.search("первый hd")
        assertEquals(FOUND, l.group); assertEquals(listOf("Первый канал HD"), names(l.view()))
        assertEquals("Кино", lib().group)        // после перезапуска — прежняя категория
        l.search("  "); assertTrue(l.view().isEmpty())
    }

    @Test fun `пустая открытая категория после обновления списка - показываем все`() {
        prefs.edit().putString("group", "Нет такой").apply()
        assertEquals(ALL, lib().group)
    }

    @Test fun `перенос настроек из файла`() {
        val f = java.io.File.createTempFile("e2tv", ".json")
        f.writeText("""{"groups":{"Мои":["НТВ","Россия 1"]},"group":"Мои","options":{"sort":1,"нет такой":5}}""")
        Library.importFile(prefs, f)
        assertFalse(f.exists())
        val l = lib()
        assertEquals("Мои", l.group); assertEquals(listOf("НТВ", "Россия 1"), names(l.view())); assertEquals(1, opt["sort"])
    }
}
