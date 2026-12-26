package ru.e2tv

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.nio.charset.Charset

class M3uTest {
    private val text = """
        #EXTM3U url-tvg="http://epg.example/a.xml.gz, http://epg.example/b.xml" catchup="shift"
        #EXTINF:-1 tvg-id="first" tvg-logo="http://l/1.png" group-title="Общие" tvg-shift="2",Первый канал HD
        http://host/1/index.m3u8
        #EXTINF:-1 tvg-name="Имя, с запятой" group-title="Кино, сериалы",Кино, HD
        #EXTVLCOPT:http-user-agent=Test UA
        #EXTVLCOPT:http-referrer=http://ref/
        http://host/2
        #EXTINF:-1 catchup="none",Без архива
        udp://@239.0.0.1:1234
        #EXTINF:0,Радио
        #EXTGRP:Музыка
        http://host/4
    """.trimIndent()

    private val p = M3u.parse(text)

    @Test fun `каналы по порядку`() = assertEquals(listOf("Первый канал HD", "Кино, HD", "Без архива", "Радио"), p.channels.map { it.name })

    @Test fun `номера с единицы`() = assertEquals(listOf(1, 2, 3, 4), p.channels.map { it.num })

    @Test fun `адреса программы из заголовка`() = assertEquals(listOf("http://epg.example/a.xml.gz", "http://epg.example/b.xml"), p.epgUrls)

    @Test fun `свойства канала`() {
        val c = p.channels[0]
        assertEquals("Общие", c.group); assertEquals("first", c.tvgId); assertEquals("http://l/1.png", c.logo)
        assertEquals(7200L, c.shift)
        assertEquals("Первый канал HD|Общие", c.key)
    }

    @Test fun `архив из заголовка плейлиста - три дня, если не сказано иначе`() {
        assertEquals("shift", p.channels[0].catchup); assertEquals(3, p.channels[0].catchupDays); assertTrue(p.channels[0].hasArchive)
    }

    @Test fun `catchup none выключает архив`() {
        assertNull(p.channels[2].catchup); assertFalse(p.channels[2].hasArchive)
    }

    @Test fun `запятая в кавычках не обрывает название`() {
        assertEquals("Кино, HD", p.channels[1].name); assertEquals("Кино, сериалы", p.channels[1].group); assertEquals("Имя, с запятой", p.channels[1].tvgName)
    }

    @Test fun `заголовки VLC относятся только к своему каналу`() {
        assertEquals(mapOf("User-Agent" to "Test UA", "Referer" to "http://ref/"), p.channels[1].headers)
        assertTrue(p.channels[0].headers.isEmpty()); assertTrue(p.channels[2].headers.isEmpty())
    }

    @Test fun `канал без категории берёт категорию предыдущего`() = assertEquals("Кино, сериалы", p.channels[2].group)

    @Test fun `EXTGRP задаёт категорию`() = assertEquals("Музыка", p.channels[3].group)

    @Test fun `udp без собаки`() = assertEquals("udp://239.0.0.1:1234", p.channels[2].url)

    @Test fun `метка порядка байтов в начале не мешает`() = assertEquals(1, M3u.parse("﻿#EXTM3U\n#EXTINF:-1,А\nhttp://a").channels.size)

    @Test fun `страница вместо плейлиста - каналов нет`() {
        assertTrue(M3u.parse("<html><body>Доступ ограничен</body></html>").channels.isEmpty())
        assertTrue(M3u.parse("<html>\n<body>\nОплатите интернет: <a href='http://pay.example/'>тут</a>\nhttp нет\n</body></html>").channels.isEmpty())
    }

    @Test fun `простой список адресов без описаний - тоже плейлист`() =
        assertEquals(listOf("http://a/1", "rtsp://b/2"), M3u.parse("http://a/1\nrtsp://b/2\nпросто текст").channels.map { it.url })

    @Test fun `после описания годится и путь к файлу`() = assertEquals("video/1.ts", M3u.parse("#EXTINF:-1,Файл\nvideo/1.ts").channels.single().url)

    @Test fun `старая кодировка Windows читается`() {
        assertEquals("Первый канал", M3u.decode("Первый канал".toByteArray(Charset.forName("windows-1251"))))
        assertEquals("Первый канал", M3u.decode("Первый канал".toByteArray(Charsets.UTF_8)))
    }
}
