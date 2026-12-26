package ru.e2tv

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test
import java.util.Calendar
import java.util.TimeZone

class ArchiveAndGuideTest {
    private val start = 1_800_000_000L
    private val end = start + 3600
    private val now = start + 7200

    // --- адрес записи -----------------------------------------------------

    @Test fun `без архива адреса нет`() = assertNull(ch("А").archiveUrl(start, end, now))

    @Test fun `shift - как у Edem и iLook`() {
        assertEquals("http://h/1/index.m3u8?utc=$start&lutc=$now", ch("А", days = 3, url = "http://h/1/index.m3u8", catchup = "shift").archiveUrl(start, end, now))
        assertEquals("http://h/1?token=x&utc=$start&lutc=$now", ch("А", days = 3, url = "http://h/1?token=x", catchup = "shift").archiveUrl(start, end, now))
    }

    @Test fun `тип не указан - как shift`() =
        assertEquals("http://h/1?utc=$start&lutc=$now", ch("А", days = 3, url = "http://h/1").archiveUrl(start, end, now))

    @Test fun `append дописывает шаблон`() =
        assertEquals("http://h/1?utc=$start&d=3600&e=$end&o=7200",
            ch("А", days = 3, url = "http://h/1", catchup = "append", src = "?utc=\${start}&d={duration}&e=\${end}&o={offset}").archiveUrl(start, end, now))

    @Test fun `свой адрес записи с делением длины`() =
        assertEquals("http://arc/x-$start-60.m3u8",
            ch("А", days = 3, catchup = "default", src = "http://arc/x-{utc}-{duration:60}.m3u8").archiveUrl(start, end, now))

    @Test fun flussonic() {
        assertEquals("http://h/ch/index-$start-3600.m3u8?token=1", ch("А", days = 3, url = "http://h/ch/index.m3u8?token=1", catchup = "flussonic").archiveUrl(start, end, now))
        assertEquals("http://h/ch/timeshift_abs-$start.ts", ch("А", days = 3, url = "http://h/ch/mpegts", catchup = "fs").archiveUrl(start, end, now))
    }

    @Test fun `xtream codes`() {
        val was = TimeZone.getDefault()
        TimeZone.setDefault(TimeZone.getTimeZone("UTC"))
        try {
            // 1 800 000 000 = 15.01.2027 08:00 UTC
            assertEquals("http://h:8080/timeshift/user/pass/60/2027-01-15:08-00/42.ts",
                ch("А", days = 3, url = "http://h:8080/live/user/pass/42.ts", catchup = "xc").archiveUrl(start, end, now))
        } finally { TimeZone.setDefault(was) }
    }

    // --- программа передач ---------------------------------------------------

    @Test fun `имя канала для сравнения`() {
        assertEquals("первыйканал", Epg.norm("Первый канал HD"))
        assertEquals(Epg.norm("ПЕРВЫЙ  КАНАЛ"), Epg.norm("Первый канал FHD"))
        assertEquals("матчтв", Epg.norm("Матч! ТВ"))
        assertEquals("елка", Epg.norm("Ёлка"))
        assertEquals("кино+", Epg.norm("Кино+ HD"))
    }

    @Test fun `имя из одной пометки качества не пропадает`() = assertEquals("hd", Epg.norm("HD"))

    @Test fun `время XMLTV с поясом`() {
        val c = Calendar.getInstance(TimeZone.getTimeZone("UTC")).apply { clear(); set(2026, Calendar.DECEMBER, 7, 15, 0, 0) }
        assertEquals(c.timeInMillis / 1000, Epg.time("20261207180000 +0300"))
        assertEquals(c.timeInMillis / 1000, Epg.time("20261207150000"))
        assertEquals(c.timeInMillis / 1000, Epg.time("20261207093000 -0530"))
    }

    @Test fun `битое время - ноль`() {
        assertEquals(0L, Epg.time(null)); assertEquals(0L, Epg.time("2026")); assertEquals(0L, Epg.time("сегодня в пять"))
    }
}
