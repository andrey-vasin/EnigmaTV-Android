package ru.e2tv

import android.util.Log
import android.view.Display
import android.view.Window

/** Use only modes advertised for the display hosting this window. No system settings are written. */
internal class WindowRefreshRate(private val window: Window) : AutoFrameRate.Output {
    private fun Display.Mode.asMode() = AutoFrameRate.Mode(modeId, physicalWidth, physicalHeight, refreshRate)

    override fun screen(): AutoFrameRate.Screen? = try {
        window.decorView.display?.let { display ->
            AutoFrameRate.Screen(display.mode.asMode(), display.supportedModes.map { it.asMode() },
                window.attributes.preferredDisplayModeId)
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
}
