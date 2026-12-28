package ru.e2tv

import java.io.ByteArrayInputStream
import java.io.ByteArrayOutputStream
import java.util.zip.GZIPInputStream
import java.util.zip.GZIPOutputStream
import org.json.JSONObject
import org.junit.Assert.*
import org.junit.Test

class FollowUpTest {
    private val base = FakePrefs().also(Parental::initialize)
    private val prefs = ProfilePrefs(base)
    private fun library(vararg channels: Channel) =
        Library(prefs, Options(prefs)).apply { set(Playlist(channels.toList(), emptyList())) }

    private fun stream(path: String, id: String? = null) =
        Channel(1, "Two", "https://example.test/$path?token=sample", "Live",
            null, id, null, 0, null, null, 0, emptyMap())

    private fun lock(lib: Library, c: Channel) {
        lib.access.grant()
        lib.access.toggle(c, false)
        lib.access.revoke()
    }

    @Test fun uniqueThenReorderedDuplicatesThenUniqueAfterRestart() {
        val c = stream("original")
        val initial = library(ch("One"), c)
        initial.toggleFav(c)
        initial.add(c, "Home")
        lock(initial, c)
        val event = Event(1000, 1100, "One | Two", "")
        Reminders(prefs).toggle(c, event)
        assertFalse(prefs.getString("favorites","")!!.contains("sample"))
        for (paths in listOf(listOf("backup","original"), listOf("original","backup"), listOf("original"))) {
            val rows = paths.map { stream(it) }
            val lib = library(ch("One"), *rows.toTypedArray())
            val original = rows[paths.indexOf("original")]
            assertTrue(lib.locked(original))
            assertSame(original, lib.find(c.savedKey))
            assertSame(original, lib.channelsOf(Library.FAV).single())
            assertSame(original, lib.channelsOf("Home").single())
            assertTrue(Reminders(prefs).has(original, event))
        }
        val last = stream("original")
        library(last)
        assertEquals(last to event.title, Reminders(prefs).due(1001, listOf(last)))
    }

    @Test fun manualLockTracksSharedGuideIdAcrossReorderAndRemoval() {
        val c = stream("two", "shared")
        val initial = library(stream("one", "shared"), c)
        lock(initial, c)
        initial.toggleFav(c)
        val a = stream("one","shared")
        val b = stream("two","shared")
        val after = library(b, a)
        assertTrue(after.locked(b))
        assertFalse(after.locked(a))
        assertSame(b, after.channelsOf(Library.FAV).single())
        val only = stream("two","shared")
        val single = library(only)
        assertTrue(single.locked(only))
        assertSame(only, single.channelsOf(Library.FAV).single())
    }

    @Test fun olderOrdinalLocksCannotBeAssignedByRowOrderAlone() {
        val a = stream("one")
        val b = stream("two")
        prefs.edit().putStringSet("locks",hashSetOf(a.keyFor("1:"))).apply()
        val after = library(b,a)
        assertTrue(after.locked(a))
        assertTrue(after.locked(b))
        assertSame(a, after.find(a.keyFor("1:")))
    }

    @Test fun tokenOnlyDifferencesCannotMoveALockToAnUnrelatedStream() {
        val c = stream("same?a")
        val initial = library(c,stream("same?b"))
        lock(initial,c)
        val a = stream("same?b")
        val b = stream("same?a")
        val after = library(a,b)
        assertTrue(after.locked(a))
        assertTrue(after.locked(b))
    }

    @Test fun oldGuideIdMatchesWhenStreamsChange() {
        val a = stream("first","a")
        val b = stream("second","b")
        prefs.edit().putStringSet("locks",hashSetOf(a.keyFor("0:b"))).apply()
        val after = library(b,a)
        assertTrue(after.locked(b))
        assertFalse(after.locked(a))
        assertSame(b,after.find(a.keyFor("0:b")))
    }

    @Test fun copiedChannelsRemainRemovableAfterFlagChange() {
        val c = stream("one")
        library(c).add(c, "Home")
        val updated = stream("one").apply { restricted = true }
        val after = library(updated)
        after.setGroup("Home")
        assertTrue(after.locked(updated))
        assertTrue(after.ownWithout(updated).isEmpty())
        assertTrue(after.drop(updated))
        assertTrue(library(updated).channelsOf("Home").isEmpty())
    }

    @Test fun adultMarkersIncludeAccentsAndDoNotMatchUnrelatedNumbers() {
        val l = library()
        for (name in listOf("Порно","Porno","PORN","18 +","FSK 18","ab 18","Еротика","Эротыка",
                "Dorosłe","Erótico","21+","Adults","Dospělí","Dospelí","Yetişkin","Pentru adulți",
                "За възрастни","Érotique","Adulti","Adultos")) assertTrue(name, l.adult(name))
        for (name in listOf("118+","121+","Adult Swim","Sports HD","Kids")) assertFalse(name, l.adult(name))
    }

    @Test fun malformedForeignCategoryDoesNotPreventDeletion() {
        val other = ProfilePrefs(base,"m3u2")
        val ref = ChannelRef.encode(stream("one"),prefs.id)
        val groups = JSONObject().put("bad",12).put("valid",org.json.JSONArray(listOf(ref)))
        other.edit().putString("own",groups.toString()).apply()
        prefs.edit().putString("playlist","local").putBoolean("cacheAlt",true).apply()
        prefs.forgetPlaylist()
        assertFalse(prefs.contains("playlist"))
        assertFalse(prefs.contains("cacheAlt"))
        val result = JSONObject(other.getString("own",null)!!)
        assertEquals(12,result.getInt("bad"))
        assertEquals(0,result.getJSONArray("valid").length())
    }

    @Test fun jsonCommentsCannotHideDeepNesting() {
        for (prefix in listOf("/*\"*/","//\"\n","#\"\n")) {
            assertThrows(IllegalArgumentException::class.java) { PlaylistIO.checked(prefix + "[".repeat(1000)) }
        }
        val quoted = """{"url":"https://example.test/#/*x*/"}"""
        assertEquals(quoted, PlaylistIO.checked(quoted))
    }

    @Test fun malformedShuraRowsDoNotLoseWorkingStations() {
        val catalog = """channels([null,1,{},{"name":"broken"},{"name":"OK","id":9}])"""
        val parsed = M3u.parse(Provider.shura(emptyMap()) { if ("jsonp" in it) catalog else "" })
        assertEquals("OK",parsed.channels.single().name)
    }

    @Test fun remindersAllowPipesBracketsAndQuotedTextInNamesAndTitles() {
        val c = ch("A]|B","C | D")
        val l = library(c)
        val event = Event(3000,3500,"[a]|b","")
        val r = Reminders(prefs)
        r.toggle(c,event)
        l.set(Playlist(listOf(c),emptyList()))
        assertEquals(c to event.title, r.due(3000,l.all))
    }

    @Test fun expiredPortalLinksBackOffUntilReady() {
        assertEquals(listOf(1000L,2000L,4000L,8000L,16000L,30000L,30000L), (1..7).map(::portalRetryMs))
        assertEquals(30000L,portalRetryMs(500))
    }

    @Test fun guideLimitsApplyAfterInflationAndAcrossReadBoundaries() {
        val xml = "<tv>" + "<c/>".repeat(5000) + "</tv>"
        val data = ByteArrayOutputStream()
        GZIPOutputStream(data).use { it.write(xml.toByteArray()) }
        fun stream(limit: Long) = GuideInput(GZIPInputStream(ByteArrayInputStream(data.toByteArray())),limit,32)
        assertEquals(xml,stream(xml.length.toLong()).use { it.readBytes().decodeToString() })
        assertThrows(GuideInput.Limit::class.java) { stream(xml.length - 1L).use { it.readBytes() } }
        GuideInput(ByteArrayInputStream("<name>abcdefghijk".toByteArray()),100,12).use {
            assertThrows(GuideInput.Limit::class.java) { while (it.read() != -1) Unit }
        }
    }
}
