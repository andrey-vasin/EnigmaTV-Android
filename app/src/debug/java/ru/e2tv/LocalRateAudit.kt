package ru.e2tv

import android.net.Uri
import android.os.Handler
import android.os.Looper
import android.util.Log
import java.io.File

/** Run only on an isolated emulator with the offline MPEG-TS fixture from tools/audit_afr.py. */
internal object LocalRateAudit {
    fun run(core: Core) {
        val activity = core.host as MainActivity
        check(activity.packageName == "ru.e2tv.audit" && !core.prov.ready)
        val ts = File(activity.filesDir, "cadence.ts")
        check(ts.isFile)
        val memory = ChannelRates(core.prov.prefs)
        val channel = "offline-ts"
        val key = memory.key(channel)
        val old = memory[key]
        val handler = Handler(Looper.getMainLooper())
        core.nav.closeAll()
        core.opt.set("afr", 1)
        core.host.applyOptions()
        core.player.play(Uri.fromFile(ts).toString(), emptyMap(), channel = channel)
        val started = android.os.SystemClock.elapsedRealtime()
        fun checkResult() {
            val saved = memory[key]
            val elapsed = android.os.SystemClock.elapsedRealtime() - started
            if (saved != null && saved != old) {
                val metadata = core.player.video?.frameRate
                core.player.stop()
                Log.i("LocalRateAudit","PASS metadata=$metadata previous=$old measured=$saved elapsed=$elapsed")
            } else if (elapsed < 10000) handler.postDelayed({ checkResult() }, 100)
            else {
                core.player.stop()
                Log.e("LocalRateAudit","FAIL no new rate, previous=$old")
            }
        }
        checkResult()
    }
}
