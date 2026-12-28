package ru.e2tv

import java.text.SimpleDateFormat
import java.util.Calendar
import java.util.Date
import java.util.Locale
import java.util.SimpleTimeZone
import java.util.TimeZone
import kotlin.math.abs

/** Local to the TV interface. Never change device time, EPG epochs or provider URL formatting. */
class DisplayTime {
    companion object {
        // The fixed offsets offered by OTT-play FOSS, in menu order.
        private val minutes = ((-12..14).map { it * 60 } + listOf(
            -570, -210, -150, 210, 270, 330, 345, 390, 525, 570, 630, 765, 825
        )).sorted()
        val choices = listOf("Системный") + minutes.map {
            "UTC%s%02d:%02d".format(Locale.ROOT, if (it < 0) "−" else "+", abs(it) / 60, abs(it) % 60)
        }
    }

    private val locale = UiLanguage.locale
    private var selected = 0
    var zone: TimeZone = TimeZone.getDefault()
        private set

    fun select(index: Int): Boolean {
        if (index == selected && index != 0) return false
        selected = index
        val next = if (index == 0) TimeZone.getDefault() else SimpleTimeZone(minutes[index - 1] * 60000, choices[index])
        if (zone == next) return false
        zone = next
        cal.timeZone = zone
        named.clear()
        return true
    }

    fun refreshSystemZone() = selected == 0 && select(0)

    private fun formatter(pattern: String) = SimpleDateFormat(pattern, locale).apply { timeZone = zone }
    fun day(t: Long) = strftime("%a %d.%m", t).replaceFirstChar { it.uppercase(locale) }

    private val cal = Calendar.getInstance()
    private val named = HashMap<Char, SimpleDateFormat>()
    private val sb = StringBuilder()

    private fun two(n: Int) { if (n < 10) sb.append('0'); sb.append(n) }

    /** Format digits directly. SimpleDateFormat is too slow for many on-screen times. */
    fun strftime(f: String, t: Long): String {
        cal.timeInMillis = t * 1000
        sb.setLength(0)
        var i = 0
        while (i < f.length) {
            if (f[i] != '%' || i + 1 >= f.length) { sb.append(f[i++]); continue }
            if (f[i + 1] == '-' && i + 2 < f.length) i++
            when (val ch = f[i + 1]) {
                'H' -> two(cal.get(Calendar.HOUR_OF_DAY))
                'M' -> two(cal.get(Calendar.MINUTE))
                'S' -> two(cal.get(Calendar.SECOND))
                'd' -> two(cal.get(Calendar.DAY_OF_MONTH))
                'e' -> sb.append(cal.get(Calendar.DAY_OF_MONTH))
                'm' -> two(cal.get(Calendar.MONTH) + 1)
                'Y' -> sb.append(cal.get(Calendar.YEAR))
                'y' -> two(cal.get(Calendar.YEAR) % 100)
                'R' -> { two(cal.get(Calendar.HOUR_OF_DAY)); sb.append(':'); two(cal.get(Calendar.MINUTE)) }
                'T' -> { two(cal.get(Calendar.HOUR_OF_DAY)); sb.append(':'); two(cal.get(Calendar.MINUTE)); sb.append(':'); two(cal.get(Calendar.SECOND)) }
                'h' -> sb.append(named.getOrPut('b') { formatter("MMM") }.format(Date(t * 1000)))
                'A', 'a', 'B', 'b' -> sb.append(named.getOrPut(ch) { formatter(when (ch) { 'A' -> "EEEE"; 'a' -> "EEE"; 'B' -> "MMMM"; else -> "MMM" }) }.format(Date(t * 1000)))
                else -> sb.append(ch)
            }
            i += 2
        }
        return sb.toString()
    }

    fun hm(t: Long) = strftime("%H:%M", t)
}
