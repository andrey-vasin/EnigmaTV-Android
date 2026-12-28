package ru.e2tv

import java.io.ByteArrayInputStream
import java.io.ByteArrayOutputStream
import java.io.File
import java.io.InterruptedIOException
import java.io.RandomAccessFile
import java.nio.charset.Charset
import java.util.TimeZone
import org.junit.Assert.*
import org.junit.Test

class AuditRegressionTest {
    private val prefs = ProfilePrefs(FakePrefs())
    private val options = Options(prefs)
    private fun library(vararg channels: Channel) =
        Library(prefs, options).apply { set(Playlist(channels.toList(), emptyList())) }

    @Test fun lockedChannelsRequireAccessEvenInEmptyCategoryFallbackOrMixedFavorites() {
        val safe = ch("A", "Live")
        val adult = ch("X", "Для дорослих")
        val marked = ch("Y", "Live").apply { restricted = true }
        val l = library(safe, adult, marked)
        listOf(adult, marked).forEach(l::toggleFav)
        l.setGroup(Library.FAV)
        options.set("adult", 1)
        assertTrue(l.view().all(l::locked))
        l.create("Empty")
        l.setGroup("Empty")
        assertEquals(listOf(safe), l.zapList().filterNot(l::locked))
        l.setGroup(Library.FAV)
        assertTrue(l.protectedChannel(marked))
        assertFalse(l.access.matches("wrong"))
        assertTrue(l.access.matches("0000"))
        l.access.grant()
        assertFalse(l.locked(adult))
        assertEquals(listOf(adult, marked), l.view())
        options.set("adult", 2)
        assertTrue(l.view().isEmpty())
        assertTrue(library(adult).zapList().isEmpty())
    }

    @Test fun legacyOrderThenAlphaThenManualAcrossRestart() {
        val channels = (12 downTo 1).map { ch(it.toString().padStart(2, '0')) }
        prefs.edit().putStringSet("favs",channels.map { it.legacyKey }.toHashSet()).apply()
        val l = library(*channels.toTypedArray())
        l.setGroup(Library.FAV)
        assertEquals(channels, l.view())
        options.set("sort", 1)
        assertEquals(channels.reversed(), l.view())
        assertTrue(l.move(channels.last(), 1))
        assertEquals("02", library(*channels.toTypedArray()).view().first().name)
        assertEquals("01", l.channelsOf(Library.ALL).first().name)
    }

    @Test fun duplicatesResolveTheSameWayInFavoritesAndCustomGroups() {
        val a = ch("A|B", "C", url="https://test/one")
        val b = ch("A|B", "C", url="https://test/two")
        val l = library(a,b)
        l.toggleFav(b)
        l.copy(Library.FAV, "Test")
        assertFalse(l.isFav(a))
        assertSame(b, l.find(b.key))
        val next = library(a,b)
        assertSame(b,next.channelsOf(Library.FAV).single())
        assertSame(b,next.channelsOf("Test").single())
    }

    @Test fun mixedSourceCopyAndPortableExport() {
        val local = ch("A", "B|C")
        val remote = ch("A", "B|C").apply { origin = "m3u2" }
        val l = library(local)
        l.toggleFav(local); l.toggleFav(remote)
        l.copy(Library.FAV, "Both")
        prefs.edit().putStringSet("hideMenu", setOf("Поиск канала")).apply()
        val other = ProfilePrefs(FakePrefs())
        SettingsFile.prepare(other, SettingsFile.export(prefs)).apply()
        val restored = Library(other, Options(other))
        restored.set(Playlist(listOf(local), emptyList()))
        assertEquals(listOf("m3u1","m3u2"), restored.channelsOf("Both").map { it.origin })
        assertEquals(setOf("Поиск канала"), other.getStringSet("hideMenu",null))
        assertNull(ChannelRef.decode("ref:" + "[".repeat(5000)))
    }

    @Test fun shortRefreshDoesNotReplacePreferredGroup() {
        val a = ch("A", "First")
        val b = ch("B", "Second")
        val l = library(a,b)
        l.setGroup("Second")
        l.set(Playlist(listOf(a),emptyList()))
        assertNotEquals("Second",l.group)
        l.set(Playlist(listOf(a,b),emptyList()))
        assertEquals("Second",l.group)
    }

    @Test fun itvSkipsIncompleteRecordsAndRetainsTokenAcrossAllModes() {
        val list = """{"channels":[{"ch_id":"a"},{"ch_id":"a","server_cdn":"cdn.test","token":"ok","rec_time":24}]}"""
        val expected = listOf("index-100-100.m3u8", "timeshift_abs/100", "video-100-100.m3u8")
        val recent = listOf("timeshift_abs-100.m3u8","timeshift_abs/100","timeshift_abs_video-100.m3u8")
        for (i in 0..2) {
            val c = M3u.parse(Provider.catalog("itv",mapOf("mode" to "$i"),list)).channels.single()
            assertEquals("http://cdn.test/a/${expected[i]}?token=ok",c.archiveUrl(100,200,900))
            assertEquals("http://cdn.test/a/${recent[i]}?token=ok",c.archiveUrl(100,200,180))
        }
    }

    @Test fun ottClubAndShuraArchiveParameters() {
        val c = M3u.parse(Provider.catalog("ottclub",mapOf("host" to "test.invalid"),
            """{"a":{"ch_id":"a","name":"One","rec":true}}""")).channels.single()
        assertEquals("${c.url}?archive=100&archive_end=200", c.archiveUrl(100,200,300))
        assertEquals("${c.url}?timeshift=100&timenow=180", c.archiveUrl(100,200,180))
        val s = M3u.parse(Provider.shura(emptyMap()) { """[{"id":1,"name":"A","archive":24}]""" }).channels.single()
        assertEquals("${s.url}?archive=100",s.archiveUrl(100,200,300))
    }

    @Test fun xtreamUsesServerTimeAndAdultFlag() {
        val list = Provider.xtream(mapOf("xtServer" to "host:80","xtUser" to "a","xtPass" to "b")) {
            when {
                it.endsWith("categories") -> "[]"
                it.endsWith("streams") -> """[{"name":"TV","stream_id":1,"is_adult":1,"tv_archive":1,"tv_archive_duration":1}]"""
                else -> """{"server_info":{"timezone":"Asia/Tokyo"}}"""
            }
        }
        val c = M3u.parse(list).channels.single()
        assertTrue(c.restricted)
        val before = TimeZone.getDefault()
        try {
            TimeZone.setDefault(TimeZone.getTimeZone("America/New_York"))
            assertEquals("http://host:80/timeshift/a/b/1/1970-01-01:09-00/1.ts",c.archiveUrl(0,60,180))
        } finally { TimeZone.setDefault(before) }
    }

    @Test fun normalizeProviderAndPlaylistAddresses() {
        assertTrue(Provider.web("HTTPS://a_b.test/List A|B"))
        assertEquals("https://a_b.test/List%20A%7CB",Provider.normalize("HTTPS://a_b.test/List A|B"))
        assertEquals("http://tv.test:8080",Provider.server("tv.test:8080/"))
        assertFalse(Provider.web("not a URL"))
        assertFalse(Provider.web("http://bad host/path"))
    }

    @Test fun boundedPlaylistReadAndFallbackEncoding() {
        val f = File.createTempFile("playlist", ".m3u")
        try {
            RandomAccessFile(f,"rw").use { it.setLength(259L * 1024 * 1024) }
            assertTrue(runCatching { PlaylistIO.read(f) }.isFailure)
            f.writeText("a".repeat(PlaylistIO.LINE+1))
            assertTrue(runCatching { PlaylistIO.read(f) }.isFailure)
            f.writeText("#EXTINF:-1,One\n\u0000")
            assertTrue(runCatching { PlaylistIO.read(f) }.isFailure)
            f.writeText("#EXTINF:-1,Канал\r\nhttp://test/live", Charset.forName("windows-1251"))
            assertEquals("Канал",PlaylistIO.read(f).channels.single().name)
        } finally { f.delete() }
    }

    @Test fun interruptedAndOversizedTransfersStopBeforeWriting() {
        val output = ByteArrayOutputStream()
        fun transfer() = PlaylistIO.copy(ByteArrayInputStream(ByteArray(16)),output,8)
        assertTrue(runCatching { transfer() }.isFailure)
        Thread.currentThread().interrupt()
        try { assertTrue(runCatching { transfer() }.exceptionOrNull() is InterruptedIOException) }
        finally { Thread.interrupted() }
        assertEquals(0,output.size())
    }

    @Test fun multilingualRestrictionsAndLegacyPipes() {
        val l = library()
        for (name in listOf("+18", "Erwachsene", "Erotik", "Dla dorosłych", "Pro dospělé", "Yetişkin",
                "Pentru adulți", "За възрастни", "Дарослыя", "Érotique", "Erotica", "Для дорослих")) {
            assertTrue(name, l.adult(name))
        }
        options.set("adult",2)
        assertTrue(l.locked(ChannelRef.decode("m3u2|Late|XXX | HD")!!))
    }

    @Test fun providerAndCustomGroupWithSameNameRemainAccessible() {
        val a = ch("A","Test")
        val b = ch("B","Home")
        val l = library(b)
        l.add(b,"Test")
        l.set(Playlist(listOf(a,b),emptyList()))
        assertEquals(listOf(b),l.channelsOf("Test"))
        val provider = l.groups().single { l.shownGroup(it) == "Test (TV)" }
        assertEquals(listOf(a),l.channelsOf(provider))
    }

    @Test fun errorTextDoesNotExposeUrlsOrTokens() {
        assertFalse("SECRET" in Source.error(java.io.IOException("https://test/SECRET")))
        assertTrue("404" in Source.error(java.io.IOException("HTTP 404")))
        assertEquals("Плейлист слишком большой", Source.error(PlaylistIO.TooLarge()))
    }
}
