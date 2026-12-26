package com.app.deargovernment.data

import android.content.Context
import android.content.SharedPreferences
import com.app.deargovernment.BuildConfig
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import java.io.File
import java.net.HttpURLConnection
import java.net.URL
import java.util.concurrent.atomic.AtomicBoolean

/**
 * The published [AppConfig] (https://deargormint.com/app-config.json): fetched off the main thread on first start and
 * then at most every 6 hours, the last good copy kept in SharedPreferences, built-in defaults when there is none.
 */
object AppConfigStore {
    internal const val REFRESH_MS = 6 * 60 * 60_000L
    internal const val RETRY_MS = 30 * 60_000L
    private const val MAX_BYTES = 256_000

    /** Debug builds only: `run-as <app id>` can drop a config here to try short durations without publishing. */
    private const val DEBUG_FILE = "debug-app-config.json"

    private var sp: SharedPreferences? = null
    private val busy = AtomicBoolean(false)
    private val state = MutableStateFlow(AppConfig.DEFAULT)
    val config: StateFlow<AppConfig> get() = state

    fun init(context: Context) {
        val s = context.applicationContext.getSharedPreferences("app_config", Context.MODE_PRIVATE)
        sp = s
        state.value = debugConfig(context) ?: AppConfig.parse(s.getString("json", null)) ?: AppConfig.DEFAULT
    }

    /** With a good copy, try again after 6 hours; without one (first start offline), after 30 minutes. */
    internal fun due(now: Long, lastTry: Long, hasCopy: Boolean): Boolean =
        lastTry == 0L || now < lastTry || now - lastTry >= if (hasCopy) REFRESH_MS else RETRY_MS

    fun refreshIfDue(context: Context) {
        val s = sp ?: return
        if (debugConfig(context)?.also { state.value = it } != null) return
        if (!due(System.currentTimeMillis(), s.getLong("lastTry", 0L), s.contains("json"))) return
        if (!busy.compareAndSet(false, true)) return
        Thread {
            try {
                s.edit().putLong("lastTry", System.currentTimeMillis()).apply()
                val text = download(AppConfig.URL)
                val parsed = AppConfig.parse(text)
                if (parsed != null) {
                    s.edit().putString("json", text).apply()
                    state.value = parsed
                }
            } catch (_: Exception) {
                // Offline or a bad answer: keep the cached copy or the defaults.
            } finally {
                busy.set(false)
            }
        }.apply { isDaemon = true }.start()
    }

    /** The promo shown last, so the next window shows a different one. */
    var lastPromoId: String?
        get() = sp?.getString("lastPromo", null)
        set(v) {
            sp?.edit()?.putString("lastPromo", v)?.apply()
        }

    private fun debugConfig(context: Context): AppConfig? {
        if (!BuildConfig.DEBUG) return null
        val f = File(context.filesDir, DEBUG_FILE)
        return if (f.isFile) AppConfig.parse(runCatching { f.readText() }.getOrNull()) else null
    }

    private fun download(url: String): String? {
        val conn = URL(url).openConnection() as HttpURLConnection
        try {
            conn.connectTimeout = 10_000
            conn.readTimeout = 15_000
            conn.instanceFollowRedirects = true
            conn.setRequestProperty("Accept", "application/json")
            if (conn.responseCode != 200) return null
            val bytes = conn.inputStream.use { input ->
                val out = java.io.ByteArrayOutputStream()
                val buf = ByteArray(8192)
                while (true) {
                    val n = input.read(buf)
                    if (n < 0) break
                    out.write(buf, 0, n)
                    if (out.size() > MAX_BYTES) return null
                }
                out.toByteArray()
            }
            return String(bytes, Charsets.UTF_8)
        } finally {
            conn.disconnect()
        }
    }
}
