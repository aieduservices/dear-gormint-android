package com.app.deargovernment.data

import com.app.deargovernment.BuildConfig
import android.content.Context
import android.content.SharedPreferences
import android.net.ConnectivityManager
import kotlinx.coroutines.flow.MutableStateFlow
import org.json.JSONObject
import java.io.IOException
import java.net.HttpURLConnection
import java.net.URL
import java.util.UUID

/** Backend for the national pothole map. Plain HttpURLConnection + org.json, called off the main thread only. */
object Api {
    val BASE_URL: String = BuildConfig.API_BASE
    const val MAP_URL = "https://deargormint.com/map"

    private var appId = ""
    private var version = ""
    private lateinit var connectivity: ConnectivityManager

    fun init(context: Context) {
        appId = context.packageName
        version = runCatching { context.packageManager.getPackageInfo(appId, 0).versionName }.getOrNull() ?: ""
        connectivity = context.getSystemService(ConnectivityManager::class.java)
    }

    fun online(): Boolean = runCatching { connectivity.activeNetwork != null }.getOrDefault(true)

    class Response(val code: Int, val body: String) {
        val ok get() = code in 200..299
        fun json(): JSONObject = JSONObject(body)
    }

    @Throws(IOException::class)
    fun request(method: String, path: String, body: String? = null, timeoutMs: Int = 20_000): Response {
        if (BASE_URL.isBlank()) throw IOException("Backend not configured for this build")
        val conn = URL(BASE_URL + path).openConnection() as HttpURLConnection
        try {
            conn.requestMethod = method
            conn.connectTimeout = timeoutMs
            conn.readTimeout = timeoutMs
            conn.setRequestProperty("Accept", "application/json")
            conn.setRequestProperty("X-App", appId)
            conn.setRequestProperty("X-App-Version", version)
            conn.setRequestProperty("X-Device", Prefs.deviceId)
            if (body != null) {
                val bytes = body.toByteArray(Charsets.UTF_8)
                conn.doOutput = true
                conn.setRequestProperty("Content-Type", "application/json; charset=utf-8")
                conn.setFixedLengthStreamingMode(bytes.size)
                conn.outputStream.use { it.write(bytes) }
            }
            val code = conn.responseCode
            val stream = if (code in 200..299) conn.inputStream else conn.errorStream
            val text = stream?.bufferedReader(Charsets.UTF_8)?.use { it.readText() } ?: ""
            return Response(code, text)
        } finally {
            conn.disconnect()
        }
    }
}

object Prefs {
    private lateinit var sp: SharedPreferences
    val contributeState = MutableStateFlow(true)
    val contributeInfoSeen = MutableStateFlow(true)
    val reporterSeen = MutableStateFlow(true)

    fun init(context: Context) {
        sp = context.getSharedPreferences("settings", Context.MODE_PRIVATE)
        contributeState.value = contribute
        contributeInfoSeen.value = sp.getBoolean("contributeInfoSeen", false)
        reporterSeen.value = sp.getBoolean("reporterSeen", false)
    }

    /** The "NEW" badge on Citizen reporter disappears once the tab has been opened. */
    fun markReporterSeen() {
        if (reporterSeen.value) return
        sp.edit().putBoolean("reporterSeen", true).apply()
        reporterSeen.value = true
    }

    val deviceId: String
        @Synchronized get() = sp.getString("device", null) ?: UUID.randomUUID().toString().also {
            sp.edit().putString("device", it).apply()
        }

    /** Sharing is on by default (opt-out); only an explicit "off" from the user keeps it off. */
    var contribute: Boolean
        get() = resolveContribute(
            stored = if (sp.contains("contribute")) sp.getBoolean("contribute", true) else null,
            declinedMarkShare = sp.getBoolean("markAsked", false),
        )
        set(v) {
            sp.edit().putBoolean("contribute", v).apply()
            contributeState.value = v
        }

    /** v1.1.0 stored an explicit choice under "contribute"; "markAsked" without one meant "keep marks on my phone". */
    internal fun resolveContribute(stored: Boolean?, declinedMarkShare: Boolean): Boolean = stored ?: !declinedMarkShare

    fun dismissContributeInfo() {
        sp.edit().putBoolean("contributeInfoSeen", true).apply()
        contributeInfoSeen.value = true
    }

    var locationAsked: Boolean
        get() = sp.getBoolean("locationAsked", false)
        set(v) = sp.edit().putBoolean("locationAsked", v).apply()

    /** Last `default` authority returned by the backend (JSON), used when a lookup fails. */
    var defaultAuthority: String?
        get() = sp.getString("defaultAuthority", null)
        set(v) = sp.edit().putString("defaultAuthority", v).apply()
}
