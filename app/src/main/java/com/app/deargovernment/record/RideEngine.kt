package com.app.deargovernment.record

import android.Manifest
import android.annotation.SuppressLint
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.content.pm.PackageManager
import android.hardware.Sensor
import android.hardware.SensorEvent
import android.hardware.SensorEventListener2
import android.hardware.SensorManager
import android.location.Location
import android.location.LocationListener
import android.location.LocationManager
import android.os.Bundle
import android.os.Handler
import android.os.PowerManager
import android.os.SystemClock
import androidx.core.content.ContextCompat
import com.app.deargovernment.data.LastPlace
import com.app.deargovernment.detect.ImpactDetector
import com.app.deargovernment.model.ImpactEvent
import com.app.deargovernment.model.LiveSnapshot
import com.app.deargovernment.model.RideSummary
import com.app.deargovernment.model.RoutePoint
import java.io.BufferedWriter
import java.io.File
import java.io.FileWriter
import java.io.IOException
import java.io.Writer
import kotlin.math.abs
import kotlin.math.max
import kotlin.math.sqrt

/**
 * Records one ride. Every callback (sensor, GPS, control) runs on the single [handler] thread,
 * so the engine needs no locks and the hot path does no allocation.
 *
 * Battery strategy:
 *  - Raw accelerometer only (no gyro/fusion). Gravity is tracked with a low-pass filter.
 *  - Hardware batching: samples stay in the sensor FIFO and the CPU sleeps between batches.
 *    A wake-up accelerometer is preferred so batches are delivered with the screen off without
 *    holding a wake lock; a partial wake lock is used only when the phone has no such sensor.
 *  - Adaptive GPS: 1 s fixes while moving, eco interval when stopped, instant wake on road vibration.
 *  - UI snapshots are only published at a high rate while the app is on screen.
 */
class RideEngine(
    private val context: Context,
    val rideId: String,
    rideDir: File,
    private val handler: Handler,
    private val publish: (LiveSnapshot) -> Unit,
) : SensorEventListener2, LocationListener {

    val startedAtWallMs = System.currentTimeMillis()
    private val startNanos = SystemClock.elapsedRealtimeNanos()
    val startedAtElapsedMs = startNanos / 1_000_000

    private val sensorManager = context.getSystemService(SensorManager::class.java)
    private val locationManager = context.getSystemService(LocationManager::class.java)
    private val detector = ImpactDetector()

    private val motionCsv = File(rideDir, "motion.csv")
    private val locationCsv = File(rideDir, "location.csv")
    private val motionOut: Writer = BufferedWriter(FileWriter(motionCsv), 64 * 1024)
    private val locationOut: Writer = BufferedWriter(FileWriter(locationCsv), 8 * 1024)
    private val line = StringBuilder(128)
    private var writeWarning: String? = null

    private var sensor: Sensor? = null
    private var usingWakeupSensor = false
    private var wakeLock: PowerManager.WakeLock? = null
    private var uiVisible = false
    private var sensorClockOffsetNanos = 0L
    private var sensorClockChecked = false

    // Gravity estimate (m/s²) and motion state.
    private var gx = 0.0
    private var gy = 0.0
    private var gz = 0.0
    private var gravityReady = false
    private var lastSampleTime = 0.0
    private var lastVertical = 0.0
    private var vibration = 0.0
    private var motionSamples = 0

    // Location state; NaN = unknown.
    private var locTime = Double.NaN
    private var locLat = Double.NaN
    private var locLon = Double.NaN
    private var locSpeed = Double.NaN
    private var locAccuracy: Double? = null
    private var distLat = Double.NaN
    private var distLon = Double.NaN
    private var distanceMeters = 0.0
    private var locationSamples = 0
    private val route = ArrayList<RoutePoint>(512)
    private var lastRoute: RoutePoint? = null
    private val distanceScratch = FloatArray(1)

    private var gpsAllowed = false
    private var gpsRegistered = false
    private var gpsProvider: String? = null
    private var lastGpsCheck = 0.0
    private var gpsFast = true
    private var gpsStatus = "Starting GPS"
    private var lastMovingTime = 0.0
    private var lastPolicyCheck = 0.0

    private var events: List<ImpactEvent> = emptyList()
    private val pending = ArrayList<ImpactEvent>(4)
    private var pendingSince = 0.0
    private var lastPublishTime = Double.NEGATIVE_INFINITY
    private var finished = false
    private var pendingFinish: ((RideSummary, String?) -> Unit)? = null

    val motionCsvRelative = "rides/$rideId/motion.csv"
    val locationCsvRelative = "rides/$rideId/location.csv"

    /** Called on the engine thread when GPS starts after the ride began (permission granted / location turned on). */
    var onGpsStarted: () -> Unit = {}

    /** @return an error message, or null on success. */
    fun start(visible: Boolean): String? {
        uiVisible = visible
        val wakeup = sensorManager.getDefaultSensor(Sensor.TYPE_ACCELEROMETER, true)
        val chosen = wakeup ?: sensorManager.getDefaultSensor(Sensor.TYPE_ACCELEROMETER)
            ?: return "This phone has no accelerometer."
        sensor = chosen
        usingWakeupSensor = wakeup != null
        if (!usingWakeupSensor) {
            val pm = context.getSystemService(PowerManager::class.java)
            wakeLock = pm.newWakeLock(PowerManager.PARTIAL_WAKE_LOCK, "DearGormint:ride").apply {
                setReferenceCounted(false)
                acquire(MAX_RIDE_MS)
            }
        }

        write(motionOut, "elapsed_s,accel_x_m_s2,accel_y_m_s2,accel_z_m_s2,gravity_x_m_s2,gravity_y_m_s2,gravity_z_m_s2,vertical_accel_m_s2\n")
        write(locationOut, "elapsed_s,latitude,longitude,altitude_m,horizontal_accuracy_m,speed_m_s,course_degrees\n")

        registerSensor()
        ContextCompat.registerReceiver(
            context, providersReceiver, IntentFilter(LocationManager.PROVIDERS_CHANGED_ACTION), null, handler,
            ContextCompat.RECEIVER_NOT_EXPORTED,
        )
        requestGps()
        publishSnapshot()
        return null
    }

    /** Re-checks permission and location services; starts GPS as soon as both allow it. Engine thread only. */
    fun recheckGps() {
        if (finished) return
        if (gpsRegistered && hasLocationPermission() && bestProvider() == gpsProvider) return
        val was = gpsRegistered
        if (gpsRegistered) runCatching { locationManager.removeUpdates(this) }
        gpsRegistered = false
        if (!was) {
            gpsFast = true
            lastMovingTime = lastSampleTime
        }
        requestGps()
        if (gpsRegistered && !was) onGpsStarted()
        publishSnapshot()
    }

    private val providersReceiver = object : BroadcastReceiver() {
        override fun onReceive(c: Context, i: Intent) = recheckGps()
    }

    fun setUiVisible(visible: Boolean) {
        if (finished || visible == uiVisible) return
        uiVisible = visible
        registerSensor()
        if (visible) publishSnapshot()
    }

    /** Drains the sensor FIFO, then stops everything and hands back the summary. */
    fun finish(onDone: (RideSummary, String?) -> Unit) {
        if (finished) return
        pendingFinish = onDone
        val s = sensor
        if (s != null && s.fifoMaxEventCount > 0 && sensorManager.flush(this)) {
            handler.postDelayed({ completeFinish() }, FLUSH_TIMEOUT_MS)
        } else {
            completeFinish()
        }
    }

    override fun onFlushCompleted(sensor: Sensor) {
        if (pendingFinish != null) completeFinish()
    }

    private fun completeFinish() {
        val callback = pendingFinish ?: return
        pendingFinish = null
        finished = true
        if (pending.isNotEmpty()) commitPending(Double.NaN, Double.NaN)
        sensorManager.unregisterListener(this)
        runCatching { context.unregisterReceiver(providersReceiver) }
        runCatching { locationManager.removeUpdates(this) }
        wakeLock?.let { if (it.isHeld) it.release() }
        try {
            motionOut.close()
            locationOut.close()
        } catch (e: IOException) {
            captureWarning(e)
        }
        val now = SystemClock.elapsedRealtimeNanos()
        val summary = RideSummary(
            id = rideId,
            startedAt = startedAtWallMs,
            endedAt = System.currentTimeMillis(),
            duration = max(lastSampleTime, (now - startNanos) / 1e9),
            distanceMeters = distanceMeters,
            events = events,
            route = route.toList(),
            motionSamples = motionSamples,
            locationSamples = locationSamples,
            motionCsv = motionCsvRelative,
            locationCsv = locationCsvRelative,
            detectorVersion = detector.version,
        )
        callback(summary, writeWarning)
    }

    // ---- Accelerometer -------------------------------------------------------------------

    private fun registerSensor() {
        val s = sensor ?: return
        sensorManager.unregisterListener(this)
        val latencyUs = if (uiVisible) 0 else BATCH_LATENCY_US
        sensorManager.registerListener(this, s, SAMPLE_PERIOD_US, latencyUs, handler)
    }

    override fun onSensorChanged(e: SensorEvent) {
        if (!sensorClockChecked) {
            // Sensor timestamps are elapsedRealtimeNanos on almost all devices; correct the rare exception.
            val skew = SystemClock.elapsedRealtimeNanos() - e.timestamp
            if (abs(skew) > CLOCK_SKEW_LIMIT_NS) sensorClockOffsetNanos = skew
            sensorClockChecked = true
        }
        val t = (e.timestamp + sensorClockOffsetNanos - startNanos) * 1e-9
        if (t < 0) return

        val x = e.values[0].toDouble()
        val y = e.values[1].toDouble()
        val z = e.values[2].toDouble()
        if (!gravityReady) {
            gx = x; gy = y; gz = z
            gravityReady = true
        } else {
            val dt = t - lastSampleTime
            val k = if (dt > 0 && dt < 1) dt / (GRAVITY_TAU_S + dt) else 1.0
            gx += k * (x - gx)
            gy += k * (y - gy)
            gz += k * (z - gz)
        }
        lastSampleTime = t

        val gNorm = sqrt(gx * gx + gy * gy + gz * gz)
        val vertical = if (gNorm > 1e-3) ((x - gx) * gx + (y - gy) * gy + (z - gz) * gz) / gNorm else 0.0
        lastVertical = vertical
        motionSamples++
        vibration += VIBRATION_ALPHA * (abs(vertical) - vibration)

        line.setLength(0)
        appendFixed(line, t, 4).append(',')
        appendFixed(line, x, 4).append(',')
        appendFixed(line, y, 4).append(',')
        appendFixed(line, z, 4).append(',')
        appendFixed(line, gx, 4).append(',')
        appendFixed(line, gy, 4).append(',')
        appendFixed(line, gz, 4).append(',')
        appendFixed(line, vertical, 4).append('\n')
        write(motionOut, line)

        // A stationary verdict is only trusted from a fresh fix. With a stale one (GPS eco, tunnel)
        // the jolt is held as pending and resolved by the next fix, so eco mode never drops real jolts.
        val staleStationary = !locSpeed.isNaN() && locSpeed < MOVING_SPEED && !(t - locTime <= FRESH_FIX_S)
        val event = detector.process(t, vertical, if (staleStationary) Double.NaN else locSpeed, locLat, locLon, locTime)
        var changed = false
        if (event != null) {
            if (staleStationary) {
                if (pending.isEmpty()) pendingSince = t
                pending.add(event)
                lastMovingTime = t
                if (!gpsFast) {
                    gpsFast = true
                    requestGps()
                }
            } else {
                events = events + event
                changed = true
            }
        }
        if (pending.isNotEmpty() && t - pendingSince > PENDING_TIMEOUT_S) {
            commitPending(Double.NaN, Double.NaN)
            changed = true
        }

        if (t - lastPolicyCheck >= 1.0) {
            lastPolicyCheck = t
            updateGpsPolicy(t)
        }
        val interval = if (uiVisible) UI_PUBLISH_S else BACKGROUND_PUBLISH_S
        if (changed || t - lastPublishTime >= interval) {
            lastPublishTime = t
            publishSnapshot()
        }
    }

    override fun onAccuracyChanged(sensor: Sensor, accuracy: Int) = Unit

    // ---- GPS -----------------------------------------------------------------------------

    private fun hasLocationPermission(): Boolean =
        context.checkSelfPermission(Manifest.permission.ACCESS_FINE_LOCATION) == PackageManager.PERMISSION_GRANTED ||
            context.checkSelfPermission(Manifest.permission.ACCESS_COARSE_LOCATION) == PackageManager.PERMISSION_GRANTED

    private fun bestProvider(): String? = when {
        locationManager.isProviderEnabled(LocationManager.GPS_PROVIDER) -> LocationManager.GPS_PROVIDER
        locationManager.isProviderEnabled(LocationManager.NETWORK_PROVIDER) -> LocationManager.NETWORK_PROVIDER
        else -> null
    }

    /** Registers for fixes if permission and location services allow it; otherwise records why not. */
    @SuppressLint("MissingPermission")
    private fun requestGps() {
        gpsAllowed = hasLocationPermission()
        if (!gpsAllowed) {
            gpsRegistered = false
            gpsStatus = "GPS denied — motion only"
            return
        }
        val provider = bestProvider()
        if (provider == null) {
            gpsRegistered = false
            gpsStatus = "Location is off — motion only"
            return
        }
        try {
            locationManager.removeUpdates(this)
            val interval = if (gpsFast) GPS_FAST_MS else GPS_ECO_MS
            locationManager.requestLocationUpdates(provider, interval, 0f, this, handler.looper)
            gpsProvider = provider
            gpsRegistered = true
            gpsStatus = if (gpsFast) "GPS recording" else "GPS eco · stopped"
        } catch (e: SecurityException) {
            gpsAllowed = false
            gpsRegistered = false
            gpsStatus = "GPS denied — motion only"
        } catch (e: IllegalArgumentException) {
            gpsRegistered = false
            gpsStatus = "GPS unavailable: ${e.message}"
        }
    }

    private fun updateGpsPolicy(t: Double) {
        if (finished) return
        if (!gpsRegistered) {
            if (t - lastGpsCheck >= GPS_RECHECK_S) {
                lastGpsCheck = t
                recheckGps()
            }
            return
        }
        val moving = t - lastMovingTime < STILL_BEFORE_ECO_S || vibration > VIBRATION_WAKE
        if (gpsFast != moving) {
            gpsFast = moving
            requestGps()
            publishSnapshot()
        }
    }

    override fun onLocationChanged(location: Location) {
        if (finished) return
        if (location.hasAccuracy() && location.accuracy > 100f) return
        val nowNanos = SystemClock.elapsedRealtimeNanos()
        if (nowNanos - location.elapsedRealtimeNanos > 10_000_000_000L) return

        val t = max(0.0, (location.elapsedRealtimeNanos - startNanos) / 1e9)
        locTime = t
        locLat = location.latitude
        locLon = location.longitude
        LastPlace.save(location)
        locSpeed = if (location.hasSpeed()) location.speed.toDouble() else Double.NaN
        locAccuracy = if (location.hasAccuracy()) location.accuracy.toDouble() else null
        locationSamples++
        // Unknown speed is treated as moving so detection is never wrongly suppressed.
        val moving = locSpeed.isNaN() || locSpeed >= MOVING_SPEED
        if (moving) lastMovingTime = t
        if (pending.isNotEmpty()) {
            if (moving) commitPending(locLat, locLon) else pending.clear()
            publishSnapshot()
        }

        line.setLength(0)
        appendFixed(line, t, 3).append(',')
        appendFixed(line, location.latitude, 7).append(',')
        appendFixed(line, location.longitude, 7).append(',')
        appendFixed(line, location.altitude, 1).append(',')
        locAccuracy?.let { appendFixed(line, it, 1) }
        line.append(',')
        if (!locSpeed.isNaN()) appendFixed(line, locSpeed, 2)
        line.append(',')
        if (location.hasBearing()) appendFixed(line, location.bearing.toDouble(), 1)
        line.append('\n')
        write(locationOut, line)

        if ((locAccuracy ?: 0.0) <= 50.0) {
            if (!distLat.isNaN()) {
                Location.distanceBetween(distLat, distLon, locLat, locLon, distanceScratch)
                val inc = distanceScratch[0].toDouble()
                if (inc in 1.0..200.0) distanceMeters += inc
            }
            distLat = locLat
            distLon = locLon
        }

        val last = lastRoute
        val addRoute = last == null || t - last.elapsed >= 2.0 || run {
            Location.distanceBetween(last.lat, last.lon, locLat, locLon, distanceScratch)
            distanceScratch[0] >= 10f
        }
        if (addRoute) {
            val p = RoutePoint(t, locLat, locLon)
            route.add(p)
            lastRoute = p
        }

        updateGpsPolicy(t)
        if (uiVisible) publishSnapshot()
    }

    override fun onProviderEnabled(provider: String) = recheckGps()

    override fun onProviderDisabled(provider: String) = recheckGps()

    @Deprecated("Required on API < 29")
    override fun onStatusChanged(provider: String?, status: Int, extras: Bundle?) = Unit

    // ---- Helpers -------------------------------------------------------------------------

    private fun commitPending(lat: Double, lon: Double) {
        val hasFix = !lat.isNaN()
        events = events + pending.map { e ->
            if (hasFix && e.lat == null) e.copy(lat = lat, lon = lon, speed = locSpeed.takeUnless { it.isNaN() }) else e
        }
        pending.clear()
    }

    private fun publishSnapshot() {
        publish(
            LiveSnapshot(
                startedAtElapsedMs = startedAtElapsedMs,
                sampleTime = lastSampleTime,
                distanceMeters = distanceMeters,
                events = events,
                sampleRate = if (lastSampleTime > 0) motionSamples / lastSampleTime else 0.0,
                verticalAccel = lastVertical,
                locationAccuracy = locAccuracy,
                calibrating = lastSampleTime < detector.calibrationSeconds,
                gpsStatus = gpsStatus,
                gpsEco = gpsRegistered && !gpsFast,
                batched = !uiVisible && (sensor?.fifoMaxEventCount ?: 0) > 0,
                lat = locLat.takeUnless { it.isNaN() },
                lon = locLon.takeUnless { it.isNaN() },
            ),
        )
    }

    private fun write(out: Writer, text: CharSequence) {
        if (writeWarning != null) return
        try {
            out.append(text)
        } catch (e: IOException) {
            captureWarning(e)
        }
    }

    private fun captureWarning(e: Exception) {
        if (writeWarning == null) {
            writeWarning = "The ride was saved, but raw CSV export may be incomplete: ${e.message}"
        }
    }

    companion object {
        const val SAMPLE_PERIOD_US = 10_000            // 100 Hz, same as the iOS recorder
        const val BATCH_LATENCY_US = 5_000_000         // up to 5 s in the hardware FIFO
        const val GPS_FAST_MS = 1_000L
        const val GPS_ECO_MS = 15_000L
        const val GPS_RECHECK_S = 3.0
        const val STILL_BEFORE_ECO_S = 45.0
        const val FRESH_FIX_S = 3.0
        const val PENDING_TIMEOUT_S = 10.0
        const val MOVING_SPEED = 1.5
        const val VIBRATION_ALPHA = 0.01
        const val VIBRATION_WAKE = 0.6                 // m/s² rolling |vertical| ≈ riding on a road
        const val GRAVITY_TAU_S = 1.0
        const val UI_PUBLISH_S = 0.25
        const val BACKGROUND_PUBLISH_S = 5.0
        const val FLUSH_TIMEOUT_MS = 1_500L
        const val MAX_RIDE_MS = 12L * 60 * 60 * 1000
        private const val CLOCK_SKEW_LIMIT_NS = 30_000_000_000L

        private val POW10 = longArrayOf(1, 10, 100, 1_000, 10_000, 100_000, 1_000_000, 10_000_000)

        /** Fixed-point, locale-independent, allocation-free number formatting for CSV. */
        fun appendFixed(sb: StringBuilder, value: Double, decimals: Int): StringBuilder {
            if (value.isNaN() || value.isInfinite()) return sb
            val scale = POW10[decimals]
            var scaled = Math.round(value * scale)
            if (scaled < 0) {
                sb.append('-')
                scaled = -scaled
            }
            sb.append(scaled / scale)
            if (decimals > 0) {
                sb.append('.')
                val frac = scaled % scale
                var pad = scale / 10
                while (pad > 1 && frac < pad) {
                    sb.append('0')
                    pad /= 10
                }
                sb.append(frac)
            }
            return sb
        }
    }
}
