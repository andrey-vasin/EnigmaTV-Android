package ru.e2tv

import android.os.Handler
import android.os.Looper
import java.net.InetSocketAddress
import java.net.Socket
import java.util.concurrent.Executors

/**
 * Test actual connectivity. Wi-Fi can stay connected through provider outages.
 * Try known hosts on port 443 since providers block 53. One successful response is sufficient.
 */
object Net {
    private val ui = Handler(Looper.getMainLooper())
    private val io = Executors.newCachedThreadPool()
    private val hosts = listOf("77.88.8.8", "8.8.8.8", "1.1.1.1")

    /** Offline at last check. */
    @Volatile var down = false
    private var waiter: (() -> Unit)? = null

    private fun reach(): Boolean {
        val jobs = hosts.map { h -> io.submit<Boolean> { try { Socket().use { it.connect(InetSocketAddress(h, 443), 2000); true } } catch (e: Exception) { false } } }
        return jobs.any { try { it.get() } catch (e: Exception) { false } }
    }

    /** Check and report on main thread within two seconds. */
    fun check(done: (Boolean) -> Unit) = io.execute { val ok = reach(); down = !ok; ui.post { done(ok) } }

    /** Invoke once when connectivity returns. A new request replaces the previous one. */
    fun whenBack(f: () -> Unit) { waiter = f; ui.removeCallbacks(poll); ui.postDelayed(poll, 1500) }

    fun forget() { waiter = null; ui.removeCallbacks(poll) }

    private val poll: Runnable = object : Runnable {
        override fun run() {
            val w = waiter ?: return
            check { ok -> if (waiter !== w) return@check; if (ok) { waiter = null; w() } else ui.postDelayed(this, 1500) }
        }
    }
}
