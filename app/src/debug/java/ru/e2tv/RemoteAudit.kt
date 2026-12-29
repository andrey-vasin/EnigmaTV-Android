package ru.e2tv

import android.util.Log
import android.view.KeyEvent
import android.view.KeyEvent.*

/** Run with --es audit remote on a fresh isolated debug installation. No provider required. */
internal class RemoteAudit(private val core: Core, private val osd: Osd) {
    private val nav = core.nav
    private val host = core.host as MainActivity
    private fun hit(vararg codes: Int) {
        for (code in codes) for (action in listOf(ACTION_DOWN, ACTION_UP))
            host.dispatchKeyEvent(KeyEvent(action, code))
    }
    private fun screen(name: String): Scr = checkNotNull(nav.keyTarget).also {
        check(it.name == name) { "Expected $name, got " + it.name }
    }
    private fun position() = checkNotNull(core.watch.arcEvent).start + core.watch.arcPos()
    private fun offset(expected: String) {
        screen("Seek")
        check(core.controls.preview?.offset == expected) { "Expected $expected, got " + core.controls.preview }
    }

    fun run() {
        if (host.packageName == "ru.e2tv" || core.prov.ready) return
        nav.closeAll()
        check(host.loadSkin("Crystal"))
        host.applyOptions()
        val left = KEYCODE_DPAD_LEFT
        val up = KEYCODE_DPAD_UP
        val down = KEYCODE_DPAD_DOWN
        for (back in listOf(KEYCODE_BACK, left, KEYCODE_ESCAPE)) {
            hit(KEYCODE_MENU, up, up)
            val root = screen("Menu")
            val row = root.list.sel
            hit(OK)
            val settings = screen("Menu")
            check(root !== settings)
            hit(OK)
            val providers = screen("ChoiceBox")
            check(providers.list.sel == 0) // M3U
            hit(OK, down, OK)
            screen("Setup")
            hit(back)
            check(screen("ChoiceBox").list.sel == 1)
            hit(back)
            check(screen("ChoiceBox") === providers)
            hit(back)
            check(screen("Menu") === settings && settings.list.sel == 0)
            repeat(5) { hit(down) } // appearance
            hit(OK)
            val page = screen("Setup")
            hit(OK)
            screen("SkinSelector")
            hit(back, down, OK)
            screen("ChoiceBox")
            val before = core.opt["font"]
            hit(down, back)
            check(screen("Setup") === page && page.list.sel == 1)
            hit(back)
            check(core.opt["font"] == before)
            check(screen("Menu") === settings && settings.list.sel == 5)
            repeat(6) { hit(down) } // parental controls
            hit(OK)
            val pin = screen("ParentalPin") as PinScreen
            hit(left) // the PIN digit strip owns the arrows until cancelled
            check(nav.keyTarget === pin && pin.cursor == 0)
            hit(if (back == left) KEYCODE_BACK else back)
            check(screen("Menu") === settings && settings.list.sel == 11)
            hit(back)
            check(screen("Menu") === root && root.list.sel == row)
            hit(back)
            check(nav.keyTarget == null)
        }
        val channel = Channel(1, "Fixture", "file:///android_asset/fixture.ts", "Test",
            null, null, null, 0, null, null, 7, emptyMap())
        val start = now - 7200
        core.watch.playArchive(channel, Event(start, start + 3600, "Test", ""), 900)
        val before = position()
        for ((key, expected) in listOf(up to "+1:00", down to "−1:00",
            left to "−0:10", KEYCODE_DPAD_RIGHT to "+0:10")) {
            hit(key); offset(expected)
            hit(KEYCODE_BACK)
            check(position() == before && nav.keyTarget == null)
        }
        hit(down, KEYCODE_DPAD_RIGHT); offset("−0:50")
        hit(up, OK)
        check(position() == before + 10 && nav.keyTarget == null)
        hit(KEYCODE_MEDIA_REWIND); offset("−1:00")
        hit(KEYCODE_MEDIA_FAST_FORWARD); offset("+0:00")
        hit(KEYCODE_BACK)
        check(position() == before + 10 && core.watch.cur === channel)
        val channels = (1..40).map { Channel(it, "Tile $it", "file:///android_asset/$it.ts",
            "Grid", null, null, null, 0, null, null, 0, emptyMap()) }
        core.lib.set(Playlist(channels, emptyList()))
        core.lib.setGroup("Grid")
        for ((name, lines, capacity) in listOf(Triple("Mosaic", 4, 12), Triple("Deck", 3, 15))) {
            check(host.loadSkin(name))
            val tiles = core.channels.ChannelScr()
            nav.open(tiles)
            check(tiles.list.items.size == 40)
            hit(KEYCODE_DPAD_RIGHT)
            check(tiles.list.sel == 1)
            repeat(lines) { hit(down) }
            check(tiles.list.sel == capacity + 1)
            hit(up)
            check(tiles.list.sel == capacity - capacity / lines + 1)
            repeat(lines) { hit(up) }
            check(tiles.list.sel == if (name == "Mosaic") 37 else 36)
            hit(KEYCODE_BACK)
        }
        Log.i("RemoteAudit", "PASS menu stack, archive and media keys, Mosaic and Deck paging")
    }
}
