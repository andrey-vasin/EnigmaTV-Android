package ru.e2tv

import android.content.SharedPreferences

/**
 * Assemble components once at startup. Windows access their dependencies here
 * and use this object to open one another (channels → guide → menu).
 */
class Core(
    val prefs: SharedPreferences, val opt: Options, val prov: Source, val epg: Epg, val lib: Library, val reminders: Reminders,
    val updater: Updater, val player: Player, val store: SkinStore, val nav: Nav, val host: Host,
) {
    /** Operations exclusive to the Activity. */
    interface Host {
        /** Propagate changed settings to their consumers. */
        fun applyOptions()
        fun editClock()
        fun restart()
        fun deletePlaylist(slot: String)
        fun pickPlaylist(draft: Source, accept: (String) -> Unit)
        fun transfer(export: Boolean)
        /** Activate a skin. Return false on load failure. */
        fun loadSkin(name: String): Boolean
        /** Rebuild the channel list after appearance changes. */
        fun warmUp()
        /** Локальный текст из APK, доступный без сети. */
        fun assetText(name: String): String
        fun finish()
    }

    val parental = ParentalWindows(this)
    val watch = Watch(player, lib, epg, opt, prefs, prov, nav, parental)
    val channels = ChannelWindows(this)
    val guide = GuideWindows(this)
    val controls = Controls(this)
    internal val input = WindowInput(this)
    val setup = SetupWindows(this)
    val sources = SourceWindows(this)
}
