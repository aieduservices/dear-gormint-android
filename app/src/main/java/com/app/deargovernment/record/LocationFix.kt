package com.app.deargovernment.record

import android.annotation.SuppressLint
import android.content.Context
import android.location.Location
import android.location.LocationListener
import android.location.LocationManager
import android.os.Build
import android.os.Bundle
import android.os.CancellationSignal
import android.os.Looper
import android.os.SystemClock
import com.app.deargovernment.data.LastPlace
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlinx.coroutines.withTimeoutOrNull
import kotlin.coroutines.resume

/** One location fix for a report: a fresh last-known fix if there is one, else a single update. No listeners stay registered. */
object LocationFix {
    private const val FRESH_NS = 60_000_000_000L

    suspend fun current(context: Context, timeoutMs: Long = 20_000): Location? {
        val last = RideRecorder.lastKnown(context)
        if (last != null && SystemClock.elapsedRealtimeNanos() - last.elapsedRealtimeNanos < FRESH_NS) return last
        val lm = context.getSystemService(LocationManager::class.java) ?: return last
        val enabled = runCatching { lm.getProviders(true) }.getOrDefault(emptyList())
        val provider = listOf(LocationManager.GPS_PROVIDER, LocationManager.NETWORK_PROVIDER).firstOrNull { it in enabled }
            ?: return last
        return (withTimeoutOrNull(timeoutMs) { single(lm, provider) } ?: RideRecorder.lastKnown(context))?.also(LastPlace::save)
    }

    @SuppressLint("MissingPermission")
    private suspend fun single(lm: LocationManager, provider: String): Location? = suspendCancellableCoroutine { cont ->
        try {
            if (Build.VERSION.SDK_INT >= 30) {
                val cancel = CancellationSignal()
                cont.invokeOnCancellation { cancel.cancel() }
                lm.getCurrentLocation(provider, cancel, { it.run() }) { loc -> if (cont.isActive) cont.resume(loc) }
            } else {
                val listener = object : LocationListener {
                    override fun onLocationChanged(location: Location) {
                        if (cont.isActive) cont.resume(location)
                    }

                    @Deprecated("Deprecated in Java")
                    override fun onStatusChanged(provider: String?, status: Int, extras: Bundle?) = Unit
                    override fun onProviderEnabled(provider: String) = Unit
                    override fun onProviderDisabled(provider: String) = Unit
                }
                cont.invokeOnCancellation { lm.removeUpdates(listener) }
                @Suppress("DEPRECATION")
                lm.requestSingleUpdate(provider, listener, Looper.getMainLooper())
            }
        } catch (e: Exception) {
            if (cont.isActive) cont.resume(null)
        }
    }
}
