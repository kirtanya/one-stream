package com.kirtanya.reel.net

import android.content.Context
import android.net.ConnectivityManager
import android.net.NetworkCapabilities
import android.util.Log
import com.kirtanya.reel.ReelApp
import com.kirtanya.reel.core.net.LineSpeed
import com.kirtanya.reel.core.net.SpeedResult
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import okhttp3.Request
import java.util.concurrent.TimeUnit

/**
 * The internet speed check (docs/WATCH_AND_DOWNLOAD_PLAN.md B1): one timed HTTPS download from Cloudflare's speed-test
 * endpoint, so it measures the line, not a torrent. The result sets how many downloads run at once (B3) and shows on
 * Settings, the Downloads page and the player's buffering card (B2).
 */
class LineSpeedMeter(private val app: ReelApp) {
    private val prefs = app.getSharedPreferences("line_speed", Context.MODE_PRIVATE)
    private val _last = MutableStateFlow(load())
    val last: StateFlow<SpeedResult?> = _last.asStateFlow()
    private val _testing = MutableStateFlow(false)
    val testing: StateFlow<Boolean> = _testing.asStateFlow()
    private val _failed = MutableStateFlow(false)
    /** The last test could not finish (no internet, the endpoint refused): Settings says so instead of "Not tested yet". */
    val failed: StateFlow<Boolean> = _failed.asStateFlow()
    private val mutex = Mutex()
    private val client by lazy {
        app.http.newBuilder().connectTimeout(5, TimeUnit.SECONDS).readTimeout(5, TimeUnit.SECONDS).callTimeout(20, TimeUnit.SECONDS).build()
    }

    /** Downloads at once for the last measured speed (the fixed default until the first test). */
    fun parallelDownloads(): Int = LineSpeed.parallelDownloads(_last.value?.mbps, app.isTv)

    /** "wifi:123": the transport and Android's id for the network (a new connection gets a new id). */
    fun networkKey(): String {
        val cm = app.getSystemService(ConnectivityManager::class.java) ?: return "none"
        val n = cm.activeNetwork ?: return "none"
        val caps = cm.getNetworkCapabilities(n)
        val kind = when {
            caps == null -> "other"
            caps.hasTransport(NetworkCapabilities.TRANSPORT_ETHERNET) -> "eth"
            caps.hasTransport(NetworkCapabilities.TRANSPORT_WIFI) -> "wifi"
            caps.hasTransport(NetworkCapabilities.TRANSPORT_CELLULAR) -> "cell"
            else -> "other"
        }
        return "$kind:$n"
    }

    private fun unmetered(): Boolean {
        val cm = app.getSystemService(ConnectivityManager::class.java) ?: return false
        val caps = cm.activeNetwork?.let { cm.getNetworkCapabilities(it) } ?: return false
        return caps.hasCapability(NetworkCapabilities.NET_CAPABILITY_NOT_METERED)
    }

    /**
     * Measures now ([quick]: 3 s for the player, else 10 s). One test at a time: a second caller waits for the first and
     * gets its result. Null when there is no internet or the endpoint can't be reached.
     */
    suspend fun measure(quick: Boolean = false): SpeedResult? {
        val started = System.currentTimeMillis()
        return mutex.withLock {
            // Someone else measured while we waited: use theirs.
            _last.value?.takeIf { it.at >= started }?.let { return@withLock it }
            _testing.value = true
            try {
                withContext(Dispatchers.IO) { run(quick) }.also { _failed.value = it == null }?.also { save(it) }
            } finally {
                _testing.value = false
            }
        }
    }

    private fun run(quick: Boolean): SpeedResult? = runCatching {
        val network = networkKey()
        if (network == "none") return null
        // The first request also opens the TLS connection: it is left out of the ping.
        val pings = (0 until 4).mapNotNull { i ->
            val t0 = System.nanoTime()
            client.newCall(Request.Builder().url("$BASE?bytes=0").build()).execute().use { if (!it.isSuccessful) return@mapNotNull null }
            ((System.nanoTime() - t0) / 1_000_000).toInt().takeIf { i > 0 }
        }
        val duration = if (quick) LineSpeed.QUICK_TEST_MS else LineSpeed.FULL_TEST_MS
        val samples = ArrayList<Pair<Long, Long>>()
        val buf = ByteArray(64 * 1024)
        val t0 = System.nanoTime()
        var total = 0L
        var lastSample = -LineSpeed.WINDOW_MS
        samples += 0L to 0L
        // The endpoint refuses 100 MB or more (403): a fast line reads several pieces back to back until the time is up.
        var now = 0L
        while (now < duration) {
            val call = client.newCall(Request.Builder().url("$BASE?bytes=$PIECE_BYTES").build())
            call.execute().use { response ->
                if (!response.isSuccessful) return null
                val input = response.body?.byteStream() ?: return null
                while (true) {
                    val n = input.read(buf)
                    now = (System.nanoTime() - t0) / 1_000_000
                    if (n < 0) break
                    total += n
                    if (now - lastSample >= 20) { samples += now to total; lastSample = now }
                    if (now >= duration) break
                }
                call.cancel()
            }
        }
        samples += now to total
        val mbps = LineSpeed.mbps(samples) ?: return null
        SpeedResult(mbps, LineSpeed.median(pings), System.currentTimeMillis(), network).also {
            Log.i(TAG, "line ${LineSpeed.summary(it)} (${if (quick) "quick" else "full"})")
        }
    }.onFailure { Log.w(TAG, "speed test failed: ${it.javaClass.simpleName}") }.getOrNull()

    /**
     * Re-measures by itself when one is due (none yet, a day old, another network): only on Wi-Fi / Ethernet (a full
     * test can read ~100 MB) and never while something plays. Checked every 15 minutes, first a minute after start.
     */
    fun startAuto() {
        app.appScope.launch {
            delay(60_000)
            while (true) {
                val playing = app.engineIfCreated?.torrents?.value?.any { it.streaming } == true || app.startedPlayers.get() > 0
                if (!playing && unmetered() && LineSpeed.due(_last.value, System.currentTimeMillis(), networkKey())) measure()
                delay(15 * 60_000L)
            }
        }
    }

    private fun save(r: SpeedResult) {
        _last.value = r
        prefs.edit().putFloat("mbps", r.mbps.toFloat()).putInt("ping", r.pingMs ?: -1).putLong("at", r.at).putString("network", r.network).apply()
    }

    private fun load(): SpeedResult? {
        if (!prefs.contains("mbps")) return null
        return SpeedResult(
            prefs.getFloat("mbps", 0f).toDouble(), prefs.getInt("ping", -1).takeIf { it >= 0 },
            prefs.getLong("at", 0L), prefs.getString("network", "").orEmpty(),
        )
    }

    companion object {
        private const val TAG = "LineSpeed"
        private const val BASE = "https://speed.cloudflare.com/__down"
        /** Just under the endpoint's 100 MB limit. */
        private const val PIECE_BYTES = 99_000_000L
    }
}
