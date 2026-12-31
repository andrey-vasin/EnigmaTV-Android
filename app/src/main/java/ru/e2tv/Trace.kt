package ru.e2tv

import android.os.Process
import android.os.SystemClock
import android.util.Log
import android.view.KeyEvent

// Shared utilities.

/** Log tag. Never log stream URLs or keys. */
const val TAG = "E2TV"

/** Normalize remote OK keys. */
const val OK = KeyEvent.KEYCODE_DPAD_CENTER

/** Current time in seconds. */
@Volatile internal var auditEpoch: Long? = null
val now: Long get() = auditEpoch ?: System.currentTimeMillis() / 1000

/** Uptime in ms for measurements. */
fun clock() = SystemClock.elapsedRealtime()

/** Log time since app startup. */
fun lap(what: String) = Log.i(TAG, "$what: ${clock() - Process.getStartElapsedRealtime()} мс от запуска")
