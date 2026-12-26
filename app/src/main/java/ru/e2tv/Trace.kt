package ru.e2tv

import android.os.Process
import android.os.SystemClock
import android.util.Log
import android.view.KeyEvent
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

// Shared utilities.

/** Log tag. Never log stream URLs or keys. */
const val TAG = "E2TV"

/** Normalize remote OK keys. */
const val OK = KeyEvent.KEYCODE_DPAD_CENTER

/** Current time in seconds. */
val now: Long get() = System.currentTimeMillis() / 1000

/** Uptime in ms for measurements. */
fun clock() = SystemClock.elapsedRealtime()

/** Log time since app startup. */
fun lap(what: String) = Log.i(TAG, "$what: ${clock() - Process.getStartElapsedRealtime()} мс от запуска")

private val RU = Locale("ru")

/** «Вт 08.12» */
fun day(t: Long) = SimpleDateFormat("EE dd.MM", RU).format(Date(t * 1000)).replaceFirstChar { it.uppercase(RU) }

/** «18:30» */
fun hm(t: Long): String = SimpleDateFormat("HH:mm", RU).format(Date(t * 1000))
