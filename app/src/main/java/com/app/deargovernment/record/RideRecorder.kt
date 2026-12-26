package com.app.deargovernment.record

import android.Manifest
import android.annotation.SuppressLint
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.location.Location
import android.location.LocationManager
import androidx.core.content.ContextCompat
import com.app.deargovernment.data.LastPlace
import com.app.deargovernment.model.LiveSnapshot
import com.app.deargovernment.model.ManualMark
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.getAndUpdate
import kotlinx.coroutines.flow.update
import java.util.UUID

/** Process-wide bridge between the UI and [RideService]. */
object RideRecorder {
    enum class Phase { IDLE, RECORDING, SAVING }

    internal val phaseFlow = MutableStateFlow(Phase.IDLE)
    internal val liveFlow = MutableStateFlow<LiveSnapshot?>(null)
    internal val messageFlow = MutableStateFlow<String?>(null)
    internal val marksFlow = MutableStateFlow<List<ManualMark>>(emptyList())

    val phase: StateFlow<Phase> = phaseFlow
    val live: StateFlow<LiveSnapshot?> = liveFlow
    val message: StateFlow<String?> = messageFlow
    val marks: StateFlow<List<ManualMark>> = marksFlow

    @Volatile
    var uiVisible = false
        private set

    @Volatile
    internal var visibilityListener: ((Boolean) -> Unit)? = null

    @Volatile
    internal var locationListener: (() -> Unit)? = null

    /** The UI saw location permission or location services change; a running ride starts GPS if it now can. */
    fun locationSettingsChanged() {
        locationListener?.invoke()
    }

    fun setUiVisible(visible: Boolean) {
        uiVisible = visible
        visibilityListener?.invoke(visible)
    }

    fun start(context: Context) {
        if (phaseFlow.value != Phase.IDLE) return
        marksFlow.value = emptyList()
        phaseFlow.value = Phase.RECORDING
        ContextCompat.startForegroundService(
            context,
            Intent(context, RideService::class.java).setAction(RideService.ACTION_START),
        )
    }

    fun stop(context: Context) {
        if (phaseFlow.value != Phase.RECORDING) return
        context.startService(Intent(context, RideService::class.java).setAction(RideService.ACTION_STOP))
    }

    fun clearMessage() {
        messageFlow.value = null
    }

    /** Pins a pothole at the latest fix. With [withPhoto] the mark reserves files/marks/<id>.jpg for the camera. */
    fun addMark(context: Context, withPhoto: Boolean): ManualMark {
        val s = liveFlow.value
        var lat = s?.lat
        var lon = s?.lon
        if (lat == null || lon == null) {
            lastKnown(context)?.let { lat = it.latitude; lon = it.longitude }
        }
        val id = UUID.randomUUID().toString()
        val mark = ManualMark(id, System.currentTimeMillis(), lat, lon, if (withPhoto) "marks/$id.jpg" else null)
        marksFlow.update { it + mark }
        return mark
    }

    fun setMarkPhoto(id: String, photo: String?) {
        marksFlow.update { list -> list.map { if (it.id == id) it.copy(photo = photo) else it } }
    }

    internal fun takeMarks(): List<ManualMark> = marksFlow.getAndUpdate { emptyList() }

    @SuppressLint("MissingPermission")
    fun lastKnown(context: Context): Location? {
        if (context.checkSelfPermission(Manifest.permission.ACCESS_FINE_LOCATION) != PackageManager.PERMISSION_GRANTED &&
            context.checkSelfPermission(Manifest.permission.ACCESS_COARSE_LOCATION) != PackageManager.PERMISSION_GRANTED
        ) return null
        val lm = context.getSystemService(LocationManager::class.java)
        return runCatching {
            lm.getProviders(true).mapNotNull { lm.getLastKnownLocation(it) }.maxByOrNull { it.elapsedRealtimeNanos }
        }.getOrNull()?.also(LastPlace::save)
    }
}
