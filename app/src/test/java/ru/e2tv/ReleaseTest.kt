package ru.e2tv

import org.json.JSONArray
import org.json.JSONObject
import org.junit.Assert.*
import org.junit.Test

class ReleaseTest {
    private val base = FakePrefs().also(Parental::initialize)
    private val p = ProfilePrefs(base, "m3u1")
    private fun library(prefs: ProfilePrefs, list: Playlist) =
        Library(prefs, Options(prefs), Parental(prefs) { 0L }).apply { set(list) }

    private fun list(ids: String, group: String = "Live", prefs: ProfilePrefs = p): Library {
        val text = ids.map { "#EXTINF:-1 tvg-id=\"common\" group-title=\"$group\",News\nhttps://example.test/$it" }
        return library(prefs, M3u.parse(text.joinToString("\n","#EXTM3U\n")))
    }

    private fun toggle(l: Library, c: Channel) {
        l.access.grant()
        l.access.toggle(c, l.flagged(c))
        l.access.revoke()
    }

    @Test fun ratingWithResolutionYearOrCompoundNameRequiresPin() {
        for (name in listOf("18+", "18+4K", "18+ 4K", "Кино 18+ 2024", "21+ 3D", "18 +", "FSK 18",
            "ХХХ", "XХX", "XXX", "Взрослые", "Фотопорно", "Ретропорно", "HDPorn", "Freeporn", "Adults")) {
            val l = list("a",name)
            assertTrue(name,l.locked(l.all.single()))
        }
        for (name in listOf("118+", "TV 21 +1", "TV 18 +2", "Спорные темы", "Упорный",
            "Спорно", "Упорно", "Adult Swim", "Acaporn", "Pornic", "Кино 4K")) {
            val l = list("a",name)
            assertFalse(name,l.locked(l.all.single()))
        }
    }

    @Test fun hideModeAlsoHidesRatedGroupWithYear() {
        p.edit().putInt("o_adult",2).apply()
        val l = list("a","Кино 18+ 2024")
        assertTrue(l.hiddenChannel(l.all.single()))
        assertFalse(l.groups().contains("Кино 18+ 2024"))
    }

    private val xt = ProfilePrefs(base,"xtream")
    private fun xtream(pass: String, order: List<Int> = (1..6).toList()): Library {
        val rows = JSONArray()
        for (i in order) rows.put(JSONObject().put("stream_id",i).put("name",when (i) {
            1,2 -> "News"
            3,4 -> "Music"
            else -> "Live$i"
        }).put("category_id",1).put("epg_channel_id",if (i <= 2) "shared" else "guide$i")
            .put("is_adult",if (i == 6) 1 else 0))
        val data = mapOf("xtServer" to "https://example.test","xtUser" to "demo","xtPass" to pass)
        val text = Provider.xtream(data) { when {
            it.endsWith("categories") -> """[{"category_id":1,"category_name":"Live"}]"""
            it.endsWith("streams") -> rows.toString()
            else -> "{}"
        } }
        return library(xt,M3u.parse(text))
    }

    @Test fun passwordRotationReorderAndRestartKeepSixLinksAndTheirProtection() {
        val initial = xtream("first")
        fun event(i: Int) = Event(1000L+i,1200L+i,"Title $i","")
        initial.all.forEachIndexed { index,c ->
            initial.toggleFav(c)
            Reminders(xt).toggle(c,event(index))
        }
        initial.copy(Library.FAV,"Home")
        toggle(initial,initial.all.first())
        toggle(initial,initial.all.last())
        repeat(2) {
            val after = xtream("second",(6 downTo 1).toList())
            val expected = after.all.reversed()
            assertEquals(expected,after.channelsOf(Library.FAV))
            assertEquals(expected,after.channelsOf("Home"))
            assertEquals(listOf(expected.first()),expected.filter(after::locked))
            for ((i,c) in expected.withIndex()) assertTrue(Reminders(xt).has(c,event(i)))
        }
        val again = xtream("third")
        for ((i,c) in again.all.withIndex()) {
            assertEquals(c to event(i).title,Reminders(xt).due(1000L+i,again.all))
        }
    }

    @Test fun providerIdsSurvivePortableExportWithoutAccountData() {
        val l = xtream("secret-fixture")
        l.all.forEach(l::toggleFav)
        val exported = SettingsFile.export(xt)
        assertFalse("secret-fixture" in exported || "example.test" in exported)
        val prefs = ProfilePrefs(FakePrefs(),"xtream")
        SettingsFile.prepare(prefs,exported).apply()
        val after = library(prefs,Playlist(xtream("different",(6 downTo 1).toList()).all,emptyList()))
        assertEquals(after.all.reversed(),after.channelsOf(Library.FAV))
    }

    @Test fun stalkerUsesTheChannelIdEvenWhenTheCommandChanges() {
        val prefs = ProfilePrefs(base,"stalker")
        fun portal(id: Int, cmd: String) = library(prefs,M3u.parse(
            "#EXTM3U\n#EXTINF:-1 tvg-id=\"$id\" group-title=\"Live\",News\nportal:ffmpeg https://example.test/$cmd"))
        val old = portal(42,"one")
        val e = Event(100,200,"start","")
        old.toggleFav(old.all.single())
        Reminders(prefs).toggle(old.all.single(),e)
        val next = portal(42,"two")
        assertTrue(Reminders(prefs).has(next.all.single(),e))
        assertEquals(next.all,next.channelsOf(Library.FAV))
        assertTrue(portal(43,"two").channelsOf(Library.FAV).isEmpty())
    }

    @Test fun unlockingSurvivorKeepsOriginalLockAfterRestart() {
        val l = list("ab")
        toggle(l,l.all[0])
        val b = list("b")
        assertTrue(b.locked(b.all.single()))
        toggle(b,b.all.single())
        val only = list("b")
        assertFalse(only.locked(only.all.single()))
        val restored = list("ba")
        assertFalse(restored.locked(restored.all[0]))
        assertTrue(restored.locked(restored.all[1]))
    }

    @Test fun exportRetainsThreeIdenticalGuideIdsWithAnyOneMissing() {
        val l = list("abc")
        l.all.forEach(l::toggleFav)
        l.copy(Library.FAV,"Home")
        for (ids in listOf("bc","ca","ab")) {
            list(ids)
            val prefs = ProfilePrefs(FakePrefs(),"m3u1")
            SettingsFile.prepare(prefs,SettingsFile.export(p)).apply()
            val restored = list("xyz",prefs=prefs)
            assertEquals(ids,restored.all,restored.channelsOf(Library.FAV))
            assertEquals(ids,restored.all,restored.channelsOf("Home"))
        }
    }

    @Test fun emptyImportCannotReportSuccessEvenWhenTheOldGuideIsVisible() {
        assertEquals("Не удалось обновить программу передач",guideFailure(0,null))
        assertEquals("network",guideFailure(0,"network"))
        assertEquals("partial",guideFailure(20,"partial"))
        assertNull(guideFailure(20,null))
    }

    @Test fun oldXtreamPathLinksMigrateBeforeTheNextPasswordChange() {
        val existing = xtream("first").all[0]
        val tag = existing.legacyTag
        val before = existing.keyFor(tag)
        xt.edit().putString("favorites",JSONArray().put(ChannelRef.encode(existing,"xtream",tag)).toString())
            .putStringSet("remind",hashSetOf("1500|$before|Show"))
            .putStringSet("locks",hashSetOf(before)).apply()
        xtream("first")
        val after = xtream("next",listOf(2,1))
        val one = after.all[1]
        assertEquals(listOf(one),after.channelsOf(Library.FAV))
        assertTrue(after.locked(one))
        assertFalse(after.locked(after.all[0]))
        assertEquals(one to "Show",Reminders(xt).due(1500,after.all))
    }

    @Test fun providerIdCannotBeReplacedByAnotherWithTheSameName() {
        val original = xtream("first",listOf(1))
        val c = original.all.single()
        original.toggleFav(c)
        val e = Event(1000,1200,"Example","")
        Reminders(xt).toggle(c,e)
        val replacement = xtream("second",listOf(2))
        assertTrue(replacement.channelsOf(Library.FAV).isEmpty())
        assertFalse(Reminders(xt).has(replacement.all.single(),e))
        val restored = xtream("third",listOf(1))
        assertEquals(restored.all,restored.channelsOf(Library.FAV))
        assertTrue(Reminders(xt).has(restored.all.single(),e))
    }

    @Test fun deletingASlotRemovesTemporarilyAbsentLocks() {
        val l = list("ab")
        toggle(l,l.all[0])
        list("b")
        assertTrue(p.getStringSet("absentLocks",null).orEmpty().isNotEmpty())
        p.forgetPlaylist()
        assertFalse(p.contains("absentLocks"))
        val next = list("ab")
        assertFalse(next.all.any(next::locked))
    }

    @Test fun depthGuardRejectsBalancedBareValueWithQuote() {
        val nested = "[a'," + "[".repeat(60) + "0" + "]".repeat(60) + ",1']"
        assertThrows(IllegalArgumentException::class.java) { PlaylistIO.checked(nested) }
    }
}
