package ru.e2tv

import android.content.ContextWrapper
import java.io.ByteArrayInputStream
import java.io.File
import org.json.JSONObject
import org.junit.Assert.*
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder

class AuditRoundThreeTest {
    @get:Rule val folder = TemporaryFolder()
    private val base = FakePrefs().also(Parental::initialize)
    private val first = ProfilePrefs(base)
    private val ctx = object : ContextWrapper(null) {
        override fun getFilesDir() = folder.root
        override fun getCacheDir() = folder.root
        override fun getDatabasePath(name: String) = File(folder.root, name)
        override fun getExternalFilesDir(type: String?) = null
    }

    private fun source(id: String) = Source(ctx, ProfilePrefs(base, id))
    private fun install(id: String, title: String, url: String = "https://example.test/$id") {
        val s = source(id)
        when (id) {
            "xtream" -> { s.set("xtServer", url); s.set("xtUser", "demo") }
            "itv" -> s.set("access", "demo")
            else -> s.set("playlist", url)
        }
        val tmp = folder.newFile()
        tmp.writeText("#EXTM3U\n#EXTINF:-1,$title\nhttps://example.test/stream\n")
        s.Prepared(tmp).use { it.install() }
    }

    @Test fun repeatedInstallsAndReopensAreIsolatedAcrossSources() {
        val expected = mutableMapOf<String,String>()
        for (id in listOf("m3u2","m3u1","xtream","itv","m3u15","m3u1")) {
            repeat(3) { i ->
                val title = "$id-$i"
                install(id,title)
                expected[id] = title
                for ((slot, saved) in expected) assertEquals("$slot after $title", saved,
                    source(slot).load()?.channels?.single()?.name)
            }
        }
    }

    @Test fun legacyOperatorDoesNotControlM3uCache() {
        base.edit().putString("legacy", "xtream").apply()
        install("xtream","one")
        install("m3u1","two")
        assertEquals("two", source("m3u1").load()?.channels?.single()?.name)
        install("xtream","three")
        assertEquals("two", source("m3u1").load()?.channels?.single()?.name)
    }

    @Test fun delayedDeleteCannotClearAReusedSlot() {
        install("m3u2","old")
        val stale = source("m3u2")
        install("m3u2","new","https://example.test/replacement")
        assertThrows(IllegalStateException::class.java) { stale.deleteSlot() }
        assertEquals("new", source("m3u2").load()?.channels?.single()?.name)
    }

    private fun stream(path: String, guide: String = "x", adult: Boolean = false) =
        Channel(1,"Two","https://example.test/$path","Live",null,guide,null,0,null,null,1,emptyMap())
            .apply { restricted = adult }
    private fun library(vararg channels: Channel, p: ProfilePrefs = first) =
        Library(p, Options(p), Parental(p) { 0L }).apply { set(Playlist(channels.toList(), emptyList())) }
    private fun toggle(l: Library, c: Channel) {
        l.access.grant()
        l.access.toggle(c, l.flagged(c))
        l.access.revoke()
    }

    @Test fun guideCorrectionsCannotMoveALockOrFavorite() {
        val a = stream("a")
        val initial = library(a,stream("b"))
        initial.toggleFav(a)
        toggle(initial,a)
        val edited = stream("a","y")
        val next = library(stream("b"),edited)
        assertTrue(next.locked(edited))
        assertSame(edited, next.channelsOf(Library.FAV).single())
        val swapped = stream("a","x")
        val last = library(stream("b","y"),swapped)
        assertTrue(last.locked(swapped))
        assertSame(swapped, last.channelsOf(Library.FAV).single())
    }

    @Test fun missingSiblingDoesNotOverwriteFavoritesGroupsOrReminders() {
        val a = stream("a","x")
        val b = stream("b","y")
        val l = library(a,b)
        l.toggleFav(a)
        l.toggleFav(b)
        l.copy(Library.FAV, "Home")
        val event = Event(1000,1200,"Reminder","")
        Reminders(first).toggle(a,event)
        val one = library(b)
        assertNull(one.find(a.savedKey))
        assertEquals(listOf(b),one.channelsOf("Home"))
        assertFalse(Reminders(first).has(b,event))
        val both = library(b,a)
        assertEquals(listOf(a,b),both.channelsOf(Library.FAV))
        assertEquals(listOf(a,b),both.channelsOf("Home"))
        assertEquals(a, Reminders(first).due(1001,both.all)?.first)
    }

    @Test fun sameGuideIdCannotCollapseTwoFavorites() {
        val a = stream("a")
        val b = stream("b")
        val l = library(a,b)
        l.toggleFav(a)
        l.toggleFav(b)
        l.copy(Library.FAV,"Home")
        val one = library(b)
        assertEquals(listOf(b),one.channelsOf("Home"))
        val restored = library(a,b)
        assertEquals(listOf(a,b), restored.channelsOf(Library.FAV))
        assertEquals(listOf(a,b), restored.channelsOf("Home"))
    }

    @Test fun ambiguousRotatedPathsDoNotSelectFirstDuplicate() {
        val b = stream("old/b")
        val l = library(stream("old/a"), b)
        l.toggleFav(b)
        val next = library(stream("new/a"), stream("new/b"))
        assertNull(next.find(b.savedKey))
        assertTrue(next.channelsOf(Library.FAV).isEmpty())
        assertSame(b, library(stream("old/a"),b).channelsOf(Library.FAV).single())
    }

    @Test fun foreignFavoriteCanShowAndRemoveAnExistingLock() {
        val other = ProfilePrefs(base,"m3u2")
        val a = stream("a")
        val two = library(a,p=other)
        two.toggleFav(a)
        toggle(two,a)
        val one = library(stream("local"))
        val ref = one.channelsOf(Library.FAV).single()
        assertTrue(one.locked(ref))
        toggle(one,ref)
        assertFalse(library(a,p=other).locked(a))
        toggle(one,ref)
        assertTrue(library(a,p=other).locked(a))
    }

    @Test fun unlockDoesNotTransferToReplacementOrAmbiguousStreams() {
        val a = stream("a",adult=true)
        toggle(library(a),a)
        assertFalse(library(a).locked(a))
        val replacement = stream("b",adult=true)
        assertTrue(library(replacement).locked(replacement))
        val x = stream("p?x",adult=true)
        val y = stream("p?y",adult=true)
        toggle(library(x,y),x)
        val after = library(y,x)
        assertTrue(after.locked(x))
        assertTrue(after.locked(y))
    }

    @Test fun exportOmitsStreamFingerprintsFromBothLists() {
        val a = stream("private/path")
        val l = library(a)
        l.toggleFav(a)
        l.add(a,"Home")
        val exported = SettingsFile.export(first)
        assertFalse(exported.contains(a.savedVariant.substringBefore(':')))
        assertEquals(1, JSONObject(exported).getJSONArray("favorites").length())
    }

    @Test fun ratingsAreNotSubstringsOfOrdinaryWordsOrTimeshifts() {
        val l = library()
        for (title in listOf("Спорные темы","Упорный","TV 21 +1","TV 18 +2")) assertFalse(title,l.adult(title))
        for (title in listOf("Порно","HD Порно","18 +","21+","FSK 18")) assertTrue(title,l.adult(title))
    }

    @Test fun jsonCannotHideNestingBehindAnUnquotedLiteral() {
        assertThrows(IllegalArgumentException::class.java) { PlaylistIO.checked("[a',"+ "[".repeat(60)) }
        val valid = """{"name":"O'Brien","text":"${"[".repeat(100)}"}"""
        assertEquals(valid,PlaylistIO.checked(valid))
    }

    @Test fun xmlLimitsHoldInsideCommentsAndCdata() {
        val large = "<>".repeat(128)
        for (body in listOf("<!--$large-->","<![CDATA[$large]]>","<!DOCTYPE tv [<!ENTITY x 'test'>]>")) {
            assertThrows(GuideInput.Limit::class.java) {
                GuideInput(ByteArrayInputStream(body.toByteArray()),4096,64).use { it.readBytes() }
            }
        }
    }

    @Test fun liveReloadChangesUrlButTheArchiveKeepsItsPosition() {
        val old = stream("token1/42")
        val next = stream("token2/42")
        library(old)
        val current = library(next)
        val archive = current.playbackBinding(old.savedKey, old, true)
        assertSame(next, archive.channel)
        assertFalse(archive.stop)
        assertFalse(archive.startLive)
        val live = current.playbackBinding(old.savedKey, old, false)
        assertTrue(live.startLive)
        assertSame(next, live.channel)
    }

    @Test fun missingPlayingDuplicateStopsInsteadOfTuningItsNeighbor() {
        val old = stream("a")
        library(old,stream("b"))
        val next = library(stream("b"))
        val decision = next.playbackBinding(old.savedKey, old, false)
        assertTrue(decision.stop)
        assertFalse(decision.startLive)
        assertNull(decision.channel)
        assertNull(next.playbackBinding(old.savedKey, null, false).channel)
    }

    @Test fun bothFavoritesSurviveAlternatingPartialLists() {
        val a = stream("a")
        val b = stream("b")
        val l = library(a,b)
        l.toggleFav(a)
        l.toggleFav(b)
        for (c in listOf(b,a,b)) assertEquals(listOf(c),library(c).channelsOf(Library.FAV))
        assertEquals(listOf(a,b),library(b,a).channelsOf(Library.FAV))
    }

    @Test fun duplicateLockSurvivesSeveralRefreshesWhileMissing() {
        val a = stream("a")
        val b = stream("b")
        toggle(library(a,b), a)
        repeat(3) { library(b) }
        assertTrue(library(b,a).locked(a))
    }

    @Test fun remoteFavoriteForDuplicateAndAdultExceptionMatchOrigin() {
        val a = stream("a")
        val b = stream("b",adult=true)
        val p = ProfilePrefs(base,"m3u2")
        val l = library(a,b,p=p)
        l.toggleFav(a)
        l.toggleFav(b)
        toggle(l,a)
        toggle(l,b)
        val remote = library(stream("local"))
        val refs = remote.channelsOf(Library.FAV)
        assertTrue(remote.locked(refs[0]))
        assertFalse(remote.locked(refs[1]))
        toggle(remote,refs[0])
        toggle(remote,refs[1])
        val after = library(a,b,p=p)
        assertFalse(after.locked(a))
        assertTrue(after.locked(b))
    }

    @Test fun exportedDuplicatesRetainOrdinalsAcrossAccounts() {
        val a = stream("a")
        val b = stream("b")
        val l = library(a,b)
        l.toggleFav(b)
        l.toggleFav(a)
        l.copy(Library.FAV,"Home")
        val exported = SettingsFile.export(first)
        assertFalse(exported.contains(a.tag.substringBefore(':')))
        assertFalse(exported.contains(b.tag.substringBefore(':')))
        val other = ProfilePrefs(FakePrefs())
        SettingsFile.prepare(other,exported).apply()
        val x = stream("otherAccount/a")
        val y = stream("otherAccount/b")
        val restored = library(x,y,p=other)
        assertEquals(listOf(y,x),restored.channelsOf(Library.FAV))
        assertEquals(listOf(y,x),restored.channelsOf("Home"))
    }

    @Test fun exportDuringPartialRefreshDoesNotMergeMissingAndPresentFavorite() {
        val a = stream("a")
        val b = stream("b")
        val l = library(a,b)
        l.toggleFav(a)
        l.toggleFav(b)
        l.copy(Library.FAV,"Home")
        library(b)
        val other = ProfilePrefs(FakePrefs())
        SettingsFile.prepare(other,SettingsFile.export(first)).apply()
        val x = stream("otherAccount/a")
        val y = stream("otherAccount/b")
        val restored = library(x,y,p=other)
        assertEquals(listOf(x,y),restored.channelsOf(Library.FAV))
        assertEquals(listOf(x,y),restored.channelsOf("Home"))
    }

    @Test fun cancelledDeleteEvenWithSameAddressCannotRunLater() {
        install("m3u2","one")
        val slot = source("m3u2")
        val pending = java.util.concurrent.atomic.AtomicBoolean(true)
        pending.set(false) // Activity destroyed while the provider was blocked
        install("m3u2","two")
        assertFalse(slot.deleteSlot(pending))
        assertEquals("two", source("m3u2").load()?.channels?.single()?.name)
    }

    @Test fun confirmedDeleteRunsOnceAndPreservesOtherSources() {
        install("m3u2","two")
        install("m3u3","three")
        val pending = java.util.concurrent.atomic.AtomicBoolean(true)
        val slot = source("m3u2")
        assertTrue(slot.deleteSlot(pending))
        assertFalse(slot.deleteSlot(pending))
        assertFalse(source("m3u2").ready)
        assertEquals("three",source("m3u3").load()?.channels?.single()?.name)
    }

    @Test fun temporaryFilePatternDoesNotIncludeUserFiles() {
        for (name in listOf("net12.part","net-123.part","list42.tmp")) assertTrue(Source.temporary.matches(name))
        for (name in listOf("net.part","list-old.tmp","playlist.m3u","net15.m3u")) assertFalse(Source.temporary.matches(name))
    }

    @Test fun realDownloadInstallRestartAndRejectedUpdate() {
        val body = java.util.concurrent.atomic.AtomicReference("")
        val server = java.net.ServerSocket(0, 3, java.net.InetAddress.getByName("localhost"))
        val worker = kotlin.concurrent.thread(isDaemon = true) {
            try {
                repeat(3) {
                    server.accept().use { socket ->
                        socket.soTimeout = 5000
                        val input = socket.getInputStream().bufferedReader()
                        while (!input.readLine().isNullOrEmpty()) Unit
                        val bytes = body.get().toByteArray()
                        val headers = "HTTP/1.1 200 OK\r\nContent-Length: ${bytes.size}\r\nConnection: close\r\n\r\n"
                        socket.getOutputStream().apply { write(headers.toByteArray()); write(bytes); flush() }
                    }
                }
            } catch (e: java.net.SocketException) { if (!server.isClosed) throw e }
        }
        try {
            val url = "http://localhost:${server.localPort}/list"
            val draft = source("m3u2")
            draft.set("playlist", url)
            body.set("#EXTM3U\n#EXTINF:-1,First\nhttps://example.test/one\n")
            checkNotNull(draft.prepare(false,true)).use { it.install() }
            assertEquals("First", source("m3u2").load()?.channels?.single()?.name)
            body.set("#EXTM3U\n#EXTINF:-1,Second\nhttps://example.test/two\n")
            assertTrue(source("m3u2").update(true))
            body.set("not a playlist")
            assertThrows(java.io.IOException::class.java) { source("m3u2").update(true) }
            assertEquals("Second", source("m3u2").load()?.channels?.single()?.name)
            assertFalse(folder.root.listFiles()!!.any { Source.temporary.matches(it.name) })
        } finally { server.close(); worker.join(5000) }
    }

    @Test fun markupBoundariesDoNotRejectValidXmltv() {
        val xml = """<?xml version="1.0"?><!DOCTYPE tv SYSTEM "xmltv.dtd"><tv>
            <!-- tiny --> <title><![CDATA[One < Two > Three]]></title></tv>"""
        val input = GuideInput(ByteArrayInputStream(xml.toByteArray()),4096,64)
        val bytes = java.io.ByteArrayOutputStream()
        input.use { while (true) { val c = it.read(); if (c < 0) break; bytes.write(c) } }
        assertEquals(xml,bytes.toString("UTF-8"))
    }
}
