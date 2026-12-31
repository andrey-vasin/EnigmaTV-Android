package ru.e2tv

import android.view.KeyEvent

/** Input is shared by all skins. A grid changes navigation geometry only. */
internal class WindowInput(private val core: Core) {
    private val nav get() = core.nav
    private val osd get() = nav.osd
    private val opt get() = core.opt

    /** Let the open window handle the key first, then apply common scrolling and dismissal. */
    fun dispatch(s: Scr, code: Int): Boolean {
        if (s is ChannelWindows.ChannelScr && s.moveKey(code)) return true
        if (s.channels && osd.tiledChannels) {
            val m = s.list
            val grid = osd.geometry(s)
            val next = when (code) {
                KeyEvent.KEYCODE_DPAD_LEFT -> grid.horizontal(m.sel, m.items.size, -1)
                KeyEvent.KEYCODE_DPAD_RIGHT -> grid.horizontal(m.sel, m.items.size, 1)
                KeyEvent.KEYCODE_DPAD_UP -> grid.vertical(m.sel, m.items.size, -1)
                KeyEvent.KEYCODE_DPAD_DOWN -> grid.vertical(m.sel, m.items.size, 1)
                else -> null
            }
            if (next != null) {
                if (next != m.sel) { m.sel = next; s.moved() }
                return true
            }
        }
        val local = shortcut(s, code, opt.on("digits"))
        if (s.key(local)) return true
        if (s.channels || s.guide || s is ChannelWindows.CatScr) {
            val delta = when (code) {
                KeyEvent.KEYCODE_DPAD_LEFT, KeyEvent.KEYCODE_MEDIA_REWIND, KeyEvent.KEYCODE_MEDIA_PREVIOUS -> -1
                KeyEvent.KEYCODE_DPAD_RIGHT, KeyEvent.KEYCODE_MEDIA_FAST_FORWARD, KeyEvent.KEYCODE_MEDIA_NEXT -> 1
                else -> 0
            }
            if (delta != 0) {
                val mode = when (code) {
                    KeyEvent.KEYCODE_MEDIA_REWIND, KeyEvent.KEYCODE_MEDIA_FAST_FORWARD -> opt["listRW"]
                    KeyEvent.KEYCODE_MEDIA_NEXT, KeyEvent.KEYCODE_MEDIA_PREVIOUS -> opt["listPN"]
                    else -> listOf(1,0,4,2)[opt["listLR"]]
                }
                when (mode) {
                    1 -> when (s) {
                        is ChannelWindows.ChannelScr -> if (delta < 0) s.groups() else s.key(KeyEvent.KEYCODE_GUIDE)
                        is ChannelWindows.CatScr -> if (delta > 0) s.key(OK) else { nav.closeAll(); core.controls.menu() }
                        else -> s.key(if (delta < 0) KeyEvent.KEYCODE_PROG_YELLOW else KeyEvent.KEYCODE_INFO)
                    }
                    2 -> if (s is ChannelWindows.ChannelScr) s.cycle(delta) else { s.list.move(delta * s.list.rows, false); s.moved() }
                    3 -> { s.list.sel = if (delta < 0) 0 else maxOf(0, s.list.items.lastIndex); s.moved() }
                    4 -> core.player.volume(delta)
                    else -> { s.list.move(delta * s.list.rows, false); s.moved() }
                }
                return true
            }
        }
        val was = s.list.sel
        when (code) {
            KeyEvent.KEYCODE_DPAD_UP -> s.list.move(-1, true)
            KeyEvent.KEYCODE_DPAD_DOWN -> s.list.move(1, true)
            KeyEvent.KEYCODE_DPAD_LEFT, KeyEvent.KEYCODE_PAGE_UP, KeyEvent.KEYCODE_CHANNEL_UP -> s.list.move(-s.list.rows, false)
            KeyEvent.KEYCODE_DPAD_RIGHT, KeyEvent.KEYCODE_PAGE_DOWN, KeyEvent.KEYCODE_CHANNEL_DOWN -> s.list.move(s.list.rows, false)
            KeyEvent.KEYCODE_BACK, KeyEvent.KEYCODE_ESCAPE -> nav.close(s)
            KeyEvent.KEYCODE_MENU -> if (!s.long()) nav.closeAll()
            else -> return false
        }
        if (s.list.sel != was) s.moved()
        return true
    }

    companion object {
        /** List shortcuts are local to the two lists. */
        fun shortcut(screen: Scr, code: Int, digits: Boolean): Int {
            if (!screen.channels && (!screen.guide || screen.text("key_red") == null)) return code
            if (code == KeyEvent.KEYCODE_MEDIA_PLAY_PAUSE || code == KeyEvent.KEYCODE_MEDIA_PLAY ||
                code == KeyEvent.KEYCODE_MEDIA_PAUSE) return KeyEvent.KEYCODE_PROG_BLUE
            if (screen.guide && code == KeyEvent.KEYCODE_MEDIA_STOP) return KeyEvent.KEYCODE_PROG_RED
            if (screen.guide && code == KeyEvent.KEYCODE_MENU && !screen.text("key_green").isNullOrEmpty())
                return KeyEvent.KEYCODE_PROG_GREEN
            if (!digits) return code
            return when {
                code == KeyEvent.KEYCODE_2 -> KeyEvent.KEYCODE_INFO
                screen.guide && code == KeyEvent.KEYCODE_0 -> KeyEvent.KEYCODE_PROG_RED
                screen.guide && code == KeyEvent.KEYCODE_1 -> KeyEvent.KEYCODE_PROG_BLUE
                screen.guide && code == KeyEvent.KEYCODE_3 -> KeyEvent.KEYCODE_PROG_YELLOW
                else -> code
            }
        }
    }
}
