package ru.e2tv

import android.hardware.display.DisplayManager
import android.os.Handler
import android.os.Looper
import android.util.Log
import android.view.Display
import android.view.Window

/** Use only modes advertised for the display hosting this window. No system settings are written. */
internal class WindowRefreshRate(private val window: Window) : AutoFrameRate.Output, DisplayManager.DisplayListener {
    private val manager = window.context.getSystemService(DisplayManager::class.java)
    private val handler = Handler(Looper.getMainLooper())
    private var displayId = Display.INVALID_DISPLAY
    private var pending: ModeCheck? = null
    private val timeout = Runnable { checkDisplay(expired = true) }
    private var lastScreen: Pair<AutoFrameRate.Mode, List<AutoFrameRate.Mode>>? = null
    private fun Display.Mode.asMode() = AutoFrameRate.Mode(modeId, physicalWidth, physicalHeight, refreshRate)

    override fun screen(): AutoFrameRate.Screen? = try {
        window.decorView.display?.let { display ->
            val current = display.mode.asMode()
            val modes = display.supportedModes.map { it.asMode() }
            if (lastScreen?.first != current || lastScreen?.second != modes) {
                lastScreen = current to modes
                Log.i("E2TV", "AFR Android: $current, supported=$modes")
            }
            AutoFrameRate.Screen(current, modes, window.attributes.preferredDisplayModeId)
        }
    } catch (e: RuntimeException) {
        Log.w("E2TV", "AFR display unavailable", e)
        null
    }

    override fun request(id: Int): Boolean = try {
        // Work on a copy so a rejected request does not corrupt the window's live attributes.
        val next = android.view.WindowManager.LayoutParams()
        next.copyFrom(window.attributes)
        next.preferredDisplayModeId = id
        window.attributes = next
        Log.i("E2TV", "AFR requested display mode $id")
        true
    } catch (e: RuntimeException) {
        Log.w("E2TV", "AFR request failed for mode $id", e)
        false
    }

    // The window attribute is only a preference. Confirm against Android, never claim HDMI switched.
    override fun watch(target: AutoFrameRate.Mode?) {
        if (pending != null) {
            handler.removeCallbacks(timeout)
            manager?.unregisterDisplayListener(this)
            pending = null
        }
        if (target == null) return
        val display = window.decorView.display ?: return
        displayId = display.displayId
        pending = ModeCheck(target)
        manager?.registerDisplayListener(this, handler)
        handler.postDelayed(timeout, 5000L)
        checkDisplay()
    }

    private fun checkDisplay(expired: Boolean = false) {
        val check = pending ?: return
        val current = if (window.decorView.display?.displayId == displayId) screen()?.current else null
        val result = check.update(current, expired) ?: return
        Log.i("E2TV", "AFR Android $result: target=${check.target}, current=$current")
        // A slow display can confirm after the deadline. A new request or clear() cancels the old check.
        if (result != ModeCheck.Result.UNCONFIRMED) watch(null)
    }

    override fun onDisplayChanged(id: Int) { if (id == displayId) checkDisplay() }
    override fun onDisplayAdded(id: Int) = Unit
    override fun onDisplayRemoved(id: Int) { if (id == displayId) watch(null) }
}

internal class ModeCheck(val target: AutoFrameRate.Mode) {
    enum class Result { CONFIRMED, UNCONFIRMED, CONFIRMED_LATE }
    private var timedOut = false
    fun update(current: AutoFrameRate.Mode?, expired: Boolean): Result? {
        if (current == target) return if (timedOut) Result.CONFIRMED_LATE else Result.CONFIRMED
        if (!expired || timedOut) return null
        timedOut = true
        return Result.UNCONFIRMED
    }
}
