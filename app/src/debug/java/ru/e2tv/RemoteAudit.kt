package ru.e2tv

import android.graphics.Bitmap
import android.graphics.Canvas
import android.media.AudioManager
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

    private val audio = host.getSystemService(AudioManager::class.java)
    private fun volume() = audio.getStreamVolume(AudioManager.STREAM_MUSIC)
    private fun noVolumeChange(vararg keys: Int) {
        val before = volume()
        for (key in keys) {
            hit(key)
            check(volume() == before) { "Key $key changed media volume" }
        }
    }

    private fun liveArrows(channels: List<Channel>) {
        check(core.watch.arcEvent == null && nav.keyTarget == null)
        nav.hideBar()
        noVolumeChange(KEYCODE_DPAD_LEFT)
        check(screen("Menu").title == tr("Главное меню"))
        noVolumeChange(KEYCODE_BACK, KEYCODE_DPAD_RIGHT)
        check(nav.bar?.name == "InfoBar" && nav.keyTarget == null)
        noVolumeChange(KEYCODE_DPAD_RIGHT)
        check(nav.bar == null && nav.keyTarget == null)
        noVolumeChange(KEYCODE_DPAD_UP)
        check(core.watch.cur === channels[1] && nav.bar != null)
        noVolumeChange(KEYCODE_DPAD_DOWN)
        check(core.watch.cur === channels[0] && nav.bar != null)
        noVolumeChange(KEYCODE_DPAD_LEFT)
        screen("Menu")
        check(nav.bar == null)
        hit(KEYCODE_BACK)
    }

    private fun listKeys(setting: String, previous: Int, next: Int) {
        val original = core.opt[setting]
        for (mode in Options.ALL.getValue(setting).values.indices) {
            core.opt.set(setting, mode)
            hit(OK)
            val list = screen("ChannelSelection").list
            check(list.sel == 0)
            list.rows = 6
            when (if (setting == "listLR") listOf(1, 0, 4, 2)[mode] else mode) {
                0 -> {
                    noVolumeChange(next)
                    check(list.sel == 6)
                    noVolumeChange(previous)
                    check(list.sel == 0)
                }
                1 -> {
                    noVolumeChange(previous)
                    check(screen("ChoiceBox").categories)
                    noVolumeChange(KEYCODE_BACK, next)
                    screen("EPGSelection")
                    hit(KEYCODE_BACK)
                }
                2 -> {
                    val group = core.lib.group
                    noVolumeChange(next)
                    check(core.lib.group != group)
                    noVolumeChange(previous)
                    check(core.lib.group == group)
                }
                3 -> {
                    noVolumeChange(next)
                    check(list.sel == list.items.lastIndex)
                    noVolumeChange(previous)
                    check(list.sel == 0)
                }
                4 -> {
                    // Only exercise intentional system-volume actions on an emulator.
                    if (android.os.Build.HARDWARE in setOf("ranchu", "goldfish") && !audio.isVolumeFixed) {
                        val before = volume()
                        val quieter = before > 1
                        hit(if (quieter) previous else next)
                        val changed = volume()
                        hit(if (quieter) next else previous)
                        check(changed == before + (if (quieter) -1 else 1) && volume() == before)
                    }
                    check(list.sel == 0)
                }
            }
            check(screen("ChannelSelection").list === list)
            hit(KEYCODE_BACK)
            check(nav.keyTarget == null)
        }
        core.opt.set(setting, original)
    }

    private fun holdOk() {
        host.dispatchKeyEvent(KeyEvent(ACTION_DOWN, OK))
        host.dispatchKeyEvent(KeyEvent(0L, 600L, ACTION_DOWN, OK, 1))
        host.dispatchKeyEvent(KeyEvent(ACTION_UP, OK))
    }

    private fun moveChannel(digits: Int) {
        hit(OK)
        val channels = screen("ChannelSelection")
        val original = core.lib.view().toList()
        val selected = original.first()
        check(channels.list.cur?.data === selected)
        if (digits == 1) hit(KEYCODE_0) else holdOk()
        val actions = screen("ChoiceBox")
        val down = if (digits == 1) KEYCODE_7 else KEYCODE_DPAD_DOWN
        val up = if (digits == 1) KEYCODE_1 else KEYCODE_DPAD_UP
        fun verify(index: Int) {
            if (digits == 1) check(nav.keyTarget === actions)
            else check(nav.keyTarget === channels && osd.stack.none { it.dialog })
            check((channels.moveLegend != null) == (digits == 0))
            val expected = original.drop(1).toMutableList().apply { add(index, selected) }
            check(core.lib.view() == expected)
            check(channels.list.items.map { it.data } == expected)
            check(channels.list.sel == index && channels.list.cur?.data === selected)
        }
        fun step(key: Int, index: Int) {
            hit(key)
            verify(index)
        }
        step(down, 1)
        if (digits == 0) {
            val bitmap = Bitmap.createBitmap(osd.width, osd.height, Bitmap.Config.ARGB_8888)
            val visible = mutableSetOf<String>()
            osd.probe = { bounds, drawn, full, _, kind, _ ->
                check(kind != "dim")
                if (drawn.isNotBlank() && bounds.intersects(0, 0, bitmap.width, bitmap.height)) visible.add(full)
            }
            try {
                osd.draw(Canvas(bitmap))
                check(visible.any { selected.name in it } && actions.title !in visible) { "Move hidden: $visible" }
            } finally {
                osd.probe = null
                bitmap.recycle()
            }
        }
        step(down, 2)
        step(up, 1)
        step(up, 0)
        step(up, original.lastIndex)
        step(down, 0)
        hit(KEYCODE_BACK)
        check(nav.keyTarget === channels)
        if (digits == 0) {
            // Start with Up and keep the same physical key down across the dialog close.
            holdOk()
            screen("ChoiceBox")
            for (repeat in 0..2) {
                host.dispatchKeyEvent(KeyEvent(0L, repeat * 600L, ACTION_DOWN, up, repeat))
                verify(original.lastIndex - repeat)
            }
            host.dispatchKeyEvent(KeyEvent(ACTION_UP, up))
            step(down, original.lastIndex - 1)
            step(down, original.lastIndex)
            step(down, 0)
            hit(KEYCODE_BACK)
            check(nav.keyTarget === channels)
        }
        hit(if (osd.design?.tiled == true) KEYCODE_DPAD_RIGHT else KEYCODE_DPAD_DOWN)
        check(channels.list.sel == 1 && core.lib.view() == original)
        if (digits == 0) {
            // Move a channel other than the one playing. OK must not tune or preview it.
            val playing = core.watch.cur
            check(playing !== original[1] && channels.moveLegend == null)
            holdOk()
            hit(down)
            check(channels.moveLegend != null && channels.list.sel == 2)
            hit(OK)
            check(nav.keyTarget === channels && channels.moveLegend == null)
            check(core.watch.cur === playing && core.watch.previewChannel == null)
            check(channels.list.cur?.data === original[1] && core.lib.view()[2] === original[1])
            hit(if (osd.design?.tiled == true) KEYCODE_DPAD_LEFT else up)
            check(channels.list.sel == 1 && core.lib.view()[2] === original[1])
            holdOk()
            hit(down, KEYCODE_BACK)
            check(nav.keyTarget === channels && channels.moveLegend == null && core.lib.view() == original)
        }
        hit(KEYCODE_BACK)
        check(nav.keyTarget == null)
    }

    private fun moveLegends() {
        val saved = osd.skin.name
        val font = osd.look.font
        val names = SkinStore(host).names()
        UiLanguage.init(host.assets, "_rus")
        val bitmap = Bitmap.createBitmap(osd.width, osd.height, Bitmap.Config.ARGB_8888)
        val canvas = Canvas(bitmap)
        hit(OK)
        val channels = screen("ChannelSelection")
        val title = channels.title
        holdOk()
        hit(KEYCODE_DPAD_DOWN)
        val legend = checkNotNull(channels.moveLegend)
        val hints = listOf("↑   Переместить вверх", "↓   Переместить вниз", "OK   Закончить", "←   Назад — закончить")
        check(legend.side && legend.list.items.map { it.cols.first() } == hints)
        check(legend !in osd.stack && nav.keyTarget === channels && channels.title == title)
        var frames = 0
        val issues = linkedMapOf<String, String>()
        try {
            for (name in names) {
                check(host.loadSkin(name))
                for (scale in 70..130 step 10) {
                    osd.look.font = Look.BASE * scale / 100f
                    osd.relayout()
                    val visible = StringBuilder()
                    val labels = mutableListOf<android.graphics.Rect>()
                    val rows = mutableListOf<android.graphics.Rect>()
                    osd.probe = { bounds, drawn, full, _, kind, _ ->
                        check(kind != "dim" && "ОК / Назад — конец" !in full)
                        if (full.startsWith("Tile ") && full != "Tile 1") rows.add(bounds)
                        // Classic draws buttons separately and XML may wrap captions.
                        // Ignore unrelated OK labels in the normal footer drawn before the legend.
                        if ((visible.isNotEmpty() || full.startsWith("↑")) && full.isNotBlank() && hints.any { full in it }) {
                            if (drawn != full || bounds.top < 0 || bounds.bottom > bitmap.height ||
                                bounds.left < 0 || bounds.right > bitmap.width || bounds.isEmpty) {
                                issues[name] = "Clipped move legend: $scale $drawn $bounds"
                            }
                            labels.add(bounds)
                            visible.append(drawn)
                        }
                    }
                    osd.draw(canvas)
                    if (visible.toString().replace(" ", "") != hints.joinToString("").replace(" ", "")) {
                        issues[name] = "$scale move legend: $visible"
                    }
                    if (rows.any { row -> labels.any { android.graphics.Rect.intersects(row, it) } }) {
                        issues[name] = "$scale move legend obscured a channel"
                    }
                    frames++
                }
            }
            check(issues.isEmpty()) { issues.toString() }
            hit(KEYCODE_DPAD_UP, OK)
            check(nav.keyTarget === channels && channels.moveLegend == null && channels.title == title)
            osd.probe = { _, _, full, _, _, _ -> check(full !in hints) }
            osd.draw(canvas)
            hit(KEYCODE_BACK)
            Log.i("RemoteAudit", "PASS move legend: ${names.size} skins, $frames frames")
        } finally {
            osd.probe = null
            bitmap.recycle()
            osd.look.font = font
            UiLanguage.init(host.assets, core.prefs.getString("language", "").orEmpty())
            check(host.loadSkin(saved))
        }
    }

    private fun remoteLayouts(channels: List<Channel>) {
        core.watch.play(channels.first(), false)
        for (digits in 0..1) for (colors in 0..1) {
            core.opt.set("digits", digits)
            core.opt.set("colors", colors)
            host.applyOptions()
            check(osd.look.digits == (digits == 1) && osd.look.noButtons == (colors == 0))
            liveArrows(channels)
            moveChannel(digits)
            hit(OK, KEYCODE_DPAD_LEFT)
            val categories = screen("ChoiceBox")
            check(categories.categories)
            if (digits == 1) hit(KEYCODE_0) else holdOk()
            val actions = screen("ChoiceBox")
            check(actions !== categories && actions.list.items.isNotEmpty())
            // XML skins use their normal choice dialog for a remote without digits.
            check(actions.side == (digits == 1 || osd.design != null))
            check(actions.list.items.all { it.cols.first().firstOrNull()?.isDigit() == (digits == 1) })
            hit(KEYCODE_BACK)
            check(nav.keyTarget === categories)
            hit(KEYCODE_BACK, KEYCODE_BACK)
            check(nav.keyTarget == null)
            listKeys("listLR", KEYCODE_DPAD_LEFT, KEYCODE_DPAD_RIGHT)
            listKeys("listRW", KEYCODE_MEDIA_REWIND, KEYCODE_MEDIA_FAST_FORWARD)
            listKeys("listPN", KEYCODE_MEDIA_PREVIOUS, KEYCODE_MEDIA_NEXT)
            val start = now - 7200
            core.watch.playArchive(channels.first(), Event(start, start + 3600, "Test", ""), 900)
            if (osd.skin.name == "Default-FHD") {
                core.watch.showInfo(true)
                val info = checkNotNull(nav.bar)
                check(info.hint == core.opt.archiveHint(osd.skin.name))
                check(("8" in info.hint) == (digits == 1))
                for (binding in Options.COLORS) {
                    val old = core.opt[binding.key]
                    try {
                        core.opt.set(binding.key, Action.NONE.ordinal)
                        check(info.text("key_" + binding.key) == null)
                        core.opt.set(binding.key, Action.SUBS.ordinal)
                        check(info.text("key_" + binding.key) == Action.SUBS.title)
                    } finally { core.opt.set(binding.key, old) }
                }
                nav.hideBar()
                hit(KEYCODE_MENU)
                val menu = screen("Menu")
                val caption = tr(if (digits == 1) Options.RETURN_LIVE else "Прямой эфир")
                val returnRow = menu.list.items.indexOfFirst { it.cols.first() == caption }
                check(returnRow >= 0)
                repeat(returnRow) { hit(KEYCODE_DPAD_DOWN) }
                hit(OK)
                check(core.watch.arcEvent == null && nav.keyTarget == null)
                core.watch.playArchive(channels.first(), Event(start, start + 3600, "Test", ""), 900)
            }
            val before = position()
            for ((key, expected) in listOf(KEYCODE_DPAD_UP to "+1:00", KEYCODE_DPAD_DOWN to "−1:00",
                KEYCODE_DPAD_LEFT to "−0:10", KEYCODE_DPAD_RIGHT to "+0:10")) {
                noVolumeChange(key)
                offset(expected)
                hit(KEYCODE_BACK)
                check(position() == before && nav.keyTarget == null)
            }
            hit(KEYCODE_MEDIA_STOP)
            check(core.watch.arcEvent == null && core.watch.cur === channels.first())
            Log.i("RemoteAudit", "Verified live, lists and archive digits=$digits colors=$colors skin=${osd.skin.name}")
        }
        nav.hideBar()
        core.opt.set("left", Action.INFO.ordinal)
        core.opt.set("right", Action.MENU.ordinal)
        noVolumeChange(KEYCODE_DPAD_LEFT)
        check(nav.bar?.name == "InfoBar")
        noVolumeChange(KEYCODE_DPAD_RIGHT)
        screen("Menu")
        hit(KEYCODE_BACK)
        core.prefs.edit().remove("o_left").remove("o_right").apply()
    }

    private fun providerPicker(): Scr {
        val picker = screen("ChoiceBox")
        val expected = (Profiles.basic.values + Profiles.operators.values).map { tr(it) }
        check(picker.title == tr("Сменить провайдера") && picker.list.sel == 0)
        check(expected.size == 37 && expected[4] == tr("Эдем / iLookTV"))
        check(picker.list.items.map { it.cols.first() } == expected)
        return picker
    }

    // Exercise the dialog opened by MainActivity itself, before replacing the initial skin.
    private fun firstRunProviders() {
        val picker = providerPicker()
        val model = picker.list
        val bitmap = Bitmap.createBitmap(osd.width, osd.height, Bitmap.Config.ARGB_8888)
        val canvas = Canvas(bitmap)
        val visible = mutableSetOf<String>()
        osd.probe = { bounds, drawn, full, _, _, _ ->
            if (drawn.isNotBlank() && bounds.intersects(0, 0, canvas.width, canvas.height)) visible.add(full)
        }
        try {
            for ((i, label) in (Profiles.basic.values + Profiles.operators.values).withIndex()) {
                check(model.sel == i) { "Cannot reach provider row $i" }
                if (i == 0 || i >= model.top + model.rows || i == model.items.lastIndex) {
                    visible.clear()
                    osd.draw(canvas)
                }
                check(tr(label) in visible) { "Provider row $i missing from rendered list" }
                hit(OK)
                if (i == 0) {
                    val slots = screen("ChoiceBox")
                    check(slots.title == tr("Выберите плейлист") && slots.list.items.size == 15)
                } else {
                    check(screen("Setup").title == label) { "Wrong editor for provider row $i" }
                }
                hit(KEYCODE_BACK)
                check(screen("ChoiceBox") === picker && model.sel == i)
                hit(KEYCODE_DPAD_DOWN)
            }
            check(model.sel == 0)
        } finally {
            osd.probe = null
            bitmap.recycle()
        }
    }

    /** Use the remote and the real SetupScr, including the two different ways to change a value. */
    private fun motionSettings() {
        val down = KEYCODE_DPAD_DOWN
        val right = KEYCODE_DPAD_RIGHT
        hit(KEYCODE_MENU, KEYCODE_DPAD_UP, KEYCODE_DPAD_UP, OK)
        val menu = screen("Menu")
        val item = menu.list.items.indexOfFirst { it.cols.first() == tr("Просмотр") }
        check(item >= 0)
        repeat(item) { hit(down) }
        hit(OK)
        val page = screen("Setup")
        check(page.title == tr("Просмотр"))
        fun row(key: String) = page.list.items.single { (it.data as? Opt)?.key == key }
        fun checkValue(key: String, expected: Int) {
            val o = Options.ALL.getValue(key)
            check(Options(core.prefs)[key] == expected)
            check(row(key).cols == listOf(tr(o.title), tr(o.values[expected])))
        }
        val index = page.list.items.indexOf(row("afr"))
        repeat(index) { hit(down) }
        check(page.list.cur === row("afr"))
        val oldFont = osd.look.font
        val bitmap = Bitmap.createBitmap(osd.width, osd.height, Bitmap.Config.ARGB_8888)
        val canvas = Canvas(bitmap)
        val visible = mutableSetOf<String>()
        try {
            osd.probe = { bounds, drawn, full, _, _, _ ->
                if (drawn.isNotBlank() && bounds.intersects(0,0,canvas.width,canvas.height)) visible.add(full)
            }
            for (scale in listOf(.7f, 1f, 1.3f)) {
                osd.look.font = Look.BASE * scale
                for (key in listOf("afr","afrRate","smooth")) {
                    if (key != "afr") hit(down)
                    visible.clear()
                    osd.draw(canvas)
                    check(page.list.cur === row(key) && row(key).cols.first() in visible) {
                        "Missing $key in playback settings at $scale"
                    }
                }
                hit(KEYCODE_DPAD_UP, KEYCODE_DPAD_UP)
            }
        } finally {
            osd.look.font = oldFont
            osd.probe = null
            bitmap.recycle()
        }
        checkValue("afr", 0)
        checkValue("smooth", 0)
        checkValue("afrRate", 1)
        hit(right)
        checkValue("afr", 1)
        hit(down, OK)
        check(screen("ChoiceBox").list.sel == 1)
        hit(down, OK)
        checkValue("afrRate", 2)
        hit(down, right)
        checkValue("afr", 0)
        checkValue("smooth", 1)
        hit(KEYCODE_DPAD_UP, KEYCODE_DPAD_UP, OK, down, OK)
        checkValue("afr", 1)
        checkValue("smooth", 0)
        hit(right, down, OK, KEYCODE_DPAD_UP, OK)
        checkValue("afr", 0)
        checkValue("afrRate", 1)
        hit(KEYCODE_BACK)
        check(screen("Menu") === menu)
        nav.closeAll()
        Log.i("RemoteAudit", "PASS AFR and Sber TV menu, fallback, mutual exclusion and persistence")
    }

    fun run() {
        if (host.packageName == "ru.e2tv" || core.prov.ready) return
        firstRunProviders()
        nav.closeAll()
        check(host.loadSkin("Crystal"))
        host.applyOptions()
        motionSettings()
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
            val providers = providerPicker()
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
        val channels = (1..40).map { Channel(it, "Tile $it", "file:///android_asset/$it.ts",
            "Grid", null, null, null, 0, null, null, 7, emptyMap()) }
        core.lib.set(Playlist(channels, emptyList()))
        core.lib.setGroup("Grid")
        remoteLayouts(channels)
        check(host.loadSkin("Default-FHD"))
        host.applyOptions()
        // A size callback can outlive the stream. An empty player must not light the next bar.
        host.onVideoSize(1920, 1080, 1f)
        check(host.videoSize == null && host.detail("Bitrate").isEmpty())
        check(listOf("IsWidescreen", "IsHD", "Is4K", "IsHDR", "IsMultichannel").none(host::info))
        remoteLayouts(channels)
        val channel = channels.first()
        val start = now - 7200
        core.watch.playArchive(channel, Event(start, start + 3600, "Test", ""), 900)
        val before = position()
        hit(down, KEYCODE_DPAD_RIGHT); offset("−0:50")
        hit(up, OK)
        check(position() == before + 10 && nav.keyTarget == null)
        hit(KEYCODE_MEDIA_REWIND); offset("−1:00")
        hit(KEYCODE_MEDIA_FAST_FORWARD); offset("+0:00")
        hit(KEYCODE_BACK)
        check(position() == before + 10 && core.watch.cur === channel)
        hit(KEYCODE_MEDIA_STOP)
        for ((name, lines, capacity) in listOf(Triple("Mosaic", 4, 12), Triple("Deck", 3, 15))) {
            check(host.loadSkin(name))
            core.opt.set("digits", 0)
            host.applyOptions()
            liveArrows(channels)
            moveChannel(0)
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
        moveLegends()
        Log.i("RemoteAudit", "PASS first-run providers, settings, live arrows and volume, list modes, archive, tiles")
    }
}
