package ru.e2tv

import android.content.ContextWrapper
import java.io.File
import org.junit.Assert.*
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder

class OperatorStreamsTest {
    @get:Rule val folder = TemporaryFolder()
    private val base = "https://video.test/live/"
    private val query = "?token=a%2Fb&x=1&x=2"
    private val raw = base + "index.m3u8" + query

    // The three Only4 variants and four non-Dune cases in OTT-Play FOSS 1.1.76
    // tests/fixtures/archive/providers.json, using the player's integer seconds.
    @Test fun allOnly4ArchiveRoutes() {
        fun check(mode: String, live: String, past: String, recent: String, boundary: String, unknownEnd: String) {
            val url = OperatorStreams.only4Live(raw, mode)
            assertEquals(base + live + query, url)
            val channel = ch("A", days = 7, url = url, catchup = "flussonic").apply { origin = "only4" }
            fun route(start: Long, end: Long, expected: String) =
                assertEquals("$mode $start $end", base + expected + query, channel.archiveUrl(start, end, 1770000000L))
            route(1769996400, 1769996500, past)
            route(1769999401, 1769999501, recent)
            route(1769999400, 1769999500, boundary)
            route(1769996400, 1769996399, unknownEnd)
        }
        check("0", "mpegts", "timeshift_abs/1769996400", "timeshift_abs/1769999401",
            "timeshift_abs/1769999400", "timeshift_abs/1769996400")
        check("1", "video.m3u8", "video-1769996400-100.m3u8", "timeshift_abs_video-1769999401.m3u8",
            "video-1769999400-100.m3u8", "video-1769996400-4200.m3u8")
        check("2", "index.m3u8", "index-1769996400-100.m3u8", "timeshift_abs-1769999401.m3u8",
            "index-1769999400-100.m3u8", "index-1769996400-4200.m3u8")
    }

    @Test fun onlyReplaceFinalLiveFilename() {
        val prefix = "https://index.m3u8.test/index.m3u8/ch/"
        val tail = "?next=/index.m3u8&x=%2F&x=1#index.m3u8|User-Agent=index.m3u8"
        val stream = prefix + "index.m3u8" + tail
        assertEquals(prefix + "mpegts" + tail, OperatorStreams.only4Live(stream, ""))
        assertEquals(prefix + "video.m3u8" + tail, OperatorStreams.only4Live(stream, "1"))
        assertEquals(stream, OperatorStreams.only4Live(stream, "2"))
        assertEquals(prefix + "index-10-60.m3u8" + tail, OperatorStreams.archive(stream, 10, 70, 610))
        assertEquals(base + "mpegts", OperatorStreams.only4Live(base + "index.m3u8", "0"))
        for (line in listOf("# $stream", "#EXTINF:-1,$stream", "index.m3u8", "https://index.m3u8",
            base + "alt-index.m3u8", base + "index.m3u8/sub", base + "film.ts?next=/index.m3u8")) {
            assertEquals(line, OperatorStreams.only4Live(line, "0"))
        }
    }

    @Test fun cachedPlaylistKeepsMetadataAndAppliesModeOnlyForOnly4() {
        val ctx = object : ContextWrapper(null) { override fun getFilesDir(): File = folder.root }
        val list = """
            #EXTM3U url-tvg="https://guide.test/index.m3u8"
            #EXTINF:-1 group-title="index.m3u8" tvg-logo="https://logo.test/index.m3u8" catchup-days="3" catchup="shift",News index.m3u8
            #EXTVLCOPT:http-referrer=https://ref.test/index.m3u8
              $raw&name=index.m3u8
            #EXTINF:-1,Live
            https://video.test/other/index.m3u8
        """.trimIndent()
        fun load(id: String, mode: String): Channel {
            val prefs = ProfilePrefs(FakePrefs(), id)
            val playlist = "https://list.test/playlist.m3u"
            val address = if (id == "only4") Provider.address(id, mapOf("access" to "test")) else playlist
            prefs.edit().putString("access", "test").putString("mode", mode)
                .putString("playlist", playlist).putInt("savedFor", address.hashCode()).apply()
            val cache = File(folder.root, "playlist-$id.m3u")
            cache.writeText(list)
            val parsed = checkNotNull(Source(ctx, prefs).load())
            assertEquals(list, cache.readText())
            assertEquals(listOf("https://guide.test/index.m3u8"), parsed.epgUrls)
            val library = Library(prefs, Options(prefs)).apply { set(parsed) }
            assertNull(library.all.last().archiveUrl(100, 200, 900))
            return library.all.first().also {
                assertEquals(id, it.origin)
                assertEquals("News index.m3u8", it.name)
                assertEquals("index.m3u8", it.group)
                assertEquals("https://logo.test/index.m3u8", it.logo)
                assertEquals("https://ref.test/index.m3u8", it.headers["Referer"])
            }
        }
        val tail = query + "&name=index.m3u8"
        val variants = listOf("mpegts", "video.m3u8", "index.m3u8")
        val archives = listOf("timeshift_abs/100", "video-100-100.m3u8", "index-100-100.m3u8")
        for (i in variants.indices) {
            val channel = load("only4", "$i")
            assertEquals(base + variants[i] + tail, channel.url)
            assertEquals(base + archives[i] + tail, channel.archiveUrl(100, 200, 900))
        }
        val m3u = load("m3u1", "0")
        assertEquals(raw + "&name=index.m3u8", m3u.url)
        assertEquals(m3u.url + "&utc=100&lutc=900", m3u.archiveUrl(100, 200, 900))
    }

    @Test fun restoredChannelUsesProfileEvenWithMissingOrStaleCatchupAttributes() {
        val url = base + "mpegts" + query
        for (type in listOf(null, "shift", "flussonic", "append")) {
            val saved = ch("News", days = 3, url = url, catchup = type, src = "?start={utc}")
            saved.origin = "only4"
            assertEquals(base + "timeshift_abs/100" + query, saved.archiveUrl(100, 300, 150))
            saved.origin = "m3u1"
            assertNotEquals(base + "timeshift_abs/100" + query, saved.archiveUrl(100, 300, 150))
        }
    }
}
