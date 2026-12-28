package ru.e2tv

import org.json.JSONObject
import org.junit.Assert.*
import org.junit.Test

class ProfilesTest {
    private val raw = FakePrefs()
    private val one = ProfilePrefs(raw)
    private val two = ProfilePrefs(raw,"m3u2")
    private fun library(p: ProfilePrefs) = Library(p, Options(p)).apply {
        set(Playlist(listOf(ch("One","Sports"), ch("Two","News")), emptyList()))
    }

    @Test fun menuCatalogsHaveTheSameKeys() {
        val dir = java.io.File("src/main/assets/ui")
        fun catalog(name: String) = JSONObject(dir.resolve("$name.json").readText())
        val languages = catalog("languages")
        assertEquals(15,languages.length())
        val reference = catalog("_eng")
        for (code in languages.keys()) {
            if (code == "_rus") continue // Original UI labels
            val translations = catalog(code)
            assertEquals(reference.keySet(), translations.keySet())
            for (key in translations.keys()) assertTrue("$code $key",translations.getString(key).isNotBlank())
        }
    }

    @Test fun providerMembershipAndPrivateUrlsAreScoped() {
        val x = library(one)
        val y = library(two)
        x.setGroup("Sports")
        val key = x.channelId(x.all.first())
        x.tv.setStream(key, 0, "https://example.invalid/backup?token=sample")
        x.add(x.all.last(), "Sports")
        x.drop(x.all.first())
        x.add(x.all.first(), Library.FAV)
        x.nameFavorite("second", false)
        assertEquals("Two", library(one).view().single().name)
        assertEquals("One", y.channelsOf("Sports").single().name)
        assertTrue(y.tv.streams(key).isEmpty())
        one.forgetPlaylist()
        assertTrue(one.let { TvStore(it).streams(key).isEmpty() })
        assertTrue(library(two).tv.get("fav/set/Избранное").isEmpty())
        assertEquals("One", library(one).channelsOf("Sports").single().name)
    }

    @Test fun legacyAndIsolation() {
        val old = FakePrefs()
        old.edit().putString("provider","EDEM").putString("group","Sports")
            .putString("playlist","first").putString("xtServer","legacy").apply()
        val edem = ProfilePrefs(old)
        assertEquals("edem", edem.id)
        assertEquals("Sports",edem.getString("group",null))
        assertEquals("first",ProfilePrefs(old,"m3u1").getString("playlist",null))
        assertEquals("legacy",ProfilePrefs(old,"xtream").getString("xtServer",null))
        Profiles.activate(old,"m3u2")
        edem.edit().putString("epgFor","late").putLong("epgTime",9).apply()
        val active = ProfilePrefs(old)
        assertNull(active.getString("group",null))
        assertNull(active.getString("epgFor",null))
        assertEquals(0L, active.getLong("epgTime",0))
        assertEquals(15, Profiles.slots.size)
        assertEquals(34, Profiles.operators.size)
        Profiles.activate(old,"itv")
        Profiles.activate(old,"edem")
        Profiles.activate(old,"itv")
        assertEquals(listOf("itv","edem"),Profiles.recent(old))
    }

    @Test fun providerCategoryChangesSurviveRefresh() {
        val a = library(one)
        a.moveGroup(a.groups().indexOf("Sports"),-1)
        a.rename("Sports","Live")
        a.copy("Sports","Extra")
        a.remove("News")
        val b = library(one)
        assertEquals("Live",b.shownGroup("Sports"))
        assertTrue(b.groups().indexOf("Sports") < b.groups().indexOf(Library.FAV))
        assertTrue("News" !in b.groups())
        assertEquals("One",b.channelsOf("Extra").single().name)
        assertTrue("News" in library(two).groups())
        assertEquals("Sports",library(two).shownGroup("Sports"))
        b.restore()
        assertTrue("News" in library(one).groups())
    }

    @Test fun sameNameAcrossSources() {
        one.edit().putStringSet("favs",hashSetOf("One|Sports")).apply()
        val a = library(one)
        assertTrue(a.isFav(a.all.first()))
        val b = library(two)
        assertFalse(b.isFav(b.all.first()))
        b.toggleFav(b.all.first())
        val refs = b.channelsOf(Library.FAV)
        assertEquals(listOf("m3u1","m3u2"),refs.map { it.origin })
        b.toggleFav(refs.first())
        assertEquals("m3u2",library(one).channelsOf(Library.FAV).single().origin)
    }

    @Test fun exportWithoutCredentialsAndAtomicImport() {
        one.edit().putString("pin","SENSITIVE").putString("playlist","https://example.test/SENSITIVE")
            .putString("lastChannel","SENSITIVE").putString("epgFor","SENSITIVE").apply()
        two.edit().putString("xtPass","SENSITIVE").apply()
        library(two).apply { rename("News","World"); remove("Sports"); toggleFav(all.first()) }
        val text = SettingsFile.export(one)
        assertFalse("SENSITIVE" in text)
        val dest = ProfilePrefs(FakePrefs())
        val changed = SettingsFile.prepare(dest,text)
        val other = ProfilePrefs(dest.base,"m3u2")
        assertEquals("News",library(other).shownGroup("News"))
        changed.apply()
        assertEquals("World",library(other).shownGroup("News"))
        assertTrue("Sports" !in library(other).groups())
        assertEquals("m3u2",library(dest).channelsOf(Library.FAV).single().origin)
        val bad = JSONObject(text)
        bad.getJSONObject("options").put("adult",0)
        assertTrue(runCatching { SettingsFile.prepare(one,bad.toString()) }.isFailure)
        assertEquals("SENSITIVE",one.getString("pin",null))
    }

    @Test fun playlistHoursKeepSubDayPrecision() {
        val pl = M3u.parse("#EXTM3U\n#EXTINF:-1,Demo\nhttps://tv.test/live", 5)
        assertEquals(18000L,pl.channels.single().archiveSeconds)
        assertTrue(pl.channels.single().hasArchive)
    }

    @Test fun xtreamApiWithArchive() {
        val pl = Provider.xtream(mapOf("xtServer" to "https://tv.test", "xtUser" to "demo", "xtPass" to "p")) {
            if (it.endsWith("categories")) """[{"category_id":3,"category_name":"Sports"}]"""
            else """[{"category_id":"3","stream_id":5,"name":"Match","tv_archive":1,"tv_archive_duration":2}]"""
        }
        val c = M3u.parse(pl).channels.single()
        assertEquals("Sports",c.group)
        assertEquals("https://tv.test/live/demo/p/5.ts",c.url)
        assertEquals(172800L,c.archiveSeconds)
        assertTrue(c.archiveUrl(10,130,1000)!!.startsWith("https://tv.test/timeshift/demo/p/2/"))
    }

    @Test fun requestAndCatalogFixtures() {
        val a = mapOf("xtServer" to "https://tv.test","xtUser" to "a/b","xtPass" to "a & b")
        assertTrue(Provider.address("xtream",a).contains("username=a%2Fb&password=a%20%26%20b"))
        assertEquals("https://tv.test/pl/playlist.m3u8",Provider.address("tvteam",mapOf("playlist" to "https://tv.test/pl/")))
        assertFalse(Provider.ready("stalker",mapOf("host" to "https://test","mac" to "bad")))
        val club = Provider.catalog("ottclub",mapOf("host" to "test.invalid","access" to "demo"),
            """{"a":{"ch_id":"a","name":"One","category":{"name":"News"},"rec":true}}""")
        val ch = M3u.parse(club).channels.single()
        assertEquals("News",ch.group)
        assertEquals("http://test.invalid/stream/demo/a.m3u8",ch.url)
        assertEquals(168 * 3600L,ch.archiveSeconds)
        val itv = Provider.catalog("itv",emptyMap(),
            """{"channels":[{"ch_id":"a","channel_name":"One","cat_name":"News","rec_time":24,"server_cdn":"cdn.test","token":"demo"}]}""")
        assertEquals("http://cdn.test/a/index.m3u8?token=demo",M3u.parse(itv).channels.single().url)
    }
}
