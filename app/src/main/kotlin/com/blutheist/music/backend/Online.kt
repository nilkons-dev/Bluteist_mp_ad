package com.blutheist.music.backend

import android.content.Context
import android.net.ConnectivityManager
import android.net.NetworkCapabilities
import android.os.Handler
import android.os.Looper
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.SharedFlow

/** Whether the phone has a connection (src/lib/offline.ts `isOffline`), and the "You're offline" notice the player raises. */
class Online(context: Context) {
    private val cm = context.applicationContext.getSystemService(Context.CONNECTIVITY_SERVICE) as? ConnectivityManager

    /** True while a network with internet is available; true when the state can't be read (let the request fail on its own). */
    fun isOnline(): Boolean = try {
        val c = cm ?: return true
        val caps = c.getNetworkCapabilities(c.activeNetwork ?: return false) ?: return false
        caps.hasCapability(NetworkCapabilities.NET_CAPABILITY_INTERNET)
    } catch (_: Exception) { true }

    fun isOffline(): Boolean = !isOnline()

    /** The connection came back after being lost (the original's `blutheist-reconnected` window event). */
    private val _reconnected = MutableSharedFlow<Unit>(extraBufferCapacity = 1)
    val reconnected: SharedFlow<Unit> = _reconnected

    @Volatile private var lost = false
    private var watching = false
    private val main by lazy { Handler(Looper.getMainLooper()) }
    /** `recovered` in lib/reconnect.ts: a moment for the network to settle, and it must still be there. */
    private val recovered = Runnable { if (lost && isOnline()) { lost = false; _reconnected.tryEmit(Unit) } }

    /** Starts watching the default network. Idempotent; call once at app start. */
    @Synchronized fun startWatching() {
        if (watching) return
        watching = true
        lost = !isOnline()
        try {
            cm?.registerDefaultNetworkCallback(object : ConnectivityManager.NetworkCallback() {
                override fun onLost(network: android.net.Network) { lost = true }
                override fun onAvailable(network: android.net.Network) {
                    if (lost) { main.removeCallbacks(recovered); main.postDelayed(recovered, 250) }
                }
            })
        } catch (_: Exception) { watching = false } // best-effort: without it a failed song is retried by the user
    }

    /** The title of a song that could not start for lack of a connection (the offline bar shows it). */
    private val _notices = MutableSharedFlow<String>(extraBufferCapacity = 8)
    val notices: SharedFlow<String> = _notices
    fun raise(title: String) { _notices.tryEmit(title) }
}
