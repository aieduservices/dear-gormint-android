package com.app.deargovernment.detect

import com.app.deargovernment.model.ImpactEvent
import com.app.deargovernment.model.Severity
import java.util.UUID
import kotlin.math.abs
import kotlin.math.max
import kotlin.math.roundToInt
import kotlin.math.sqrt

class DetectorConfig(
    val version: String = "motorcycle-rule-v0.1-android",
    val calibrationSeconds: Double = 3.0,
    val smoothingAlpha: Double = 0.35,
    val minAccelThreshold: Double = 6.5,
    val minJerkThreshold: Double = 55.0,
    val accelNoiseMultiplier: Double = 5.0,
    val jerkNoiseMultiplier: Double = 5.0,
    val refractorySeconds: Double = 0.65,
    val minMovingSpeed: Double = 1.5,
    val maxLocationAgeForCoords: Double = 5.0,
    val maxLocationAgeForStationary: Double = 15.0,
)

/**
 * Adaptive-threshold jolt detector. Allocation-free on the hot path: it only allocates
 * when an impact is actually detected. All inputs are primitives; NaN means "unknown".
 */
class ImpactDetector(private val c: DetectorConfig = DetectorConfig()) {
    private var prevTime = Double.NaN
    private var prevFiltered = 0.0
    private val accelNoise = NoiseEstimate()
    private val jerkNoise = NoiseEstimate()
    private var lastEventTime = Double.NEGATIVE_INFINITY

    val version: String get() = c.version
    val calibrationSeconds: Double get() = c.calibrationSeconds

    /**
     * @param t seconds since ride start
     * @param vertical gravity-aligned acceleration, m/s², gravity removed
     * @param speed last GPS speed in m/s, NaN if unknown
     * @param locationTime ride time of last GPS fix, NaN if none
     */
    fun process(
        t: Double,
        vertical: Double,
        speed: Double = Double.NaN,
        lat: Double = Double.NaN,
        lon: Double = Double.NaN,
        locationTime: Double = Double.NaN,
    ): ImpactEvent? {
        if (prevTime.isNaN()) {
            prevTime = t
            prevFiltered = vertical
            return null
        }
        val dt = t - prevTime
        prevTime = t
        if (dt <= 0.002 || dt >= 0.1) {
            prevFiltered = vertical
            return null
        }

        val filtered = c.smoothingAlpha * vertical + (1 - c.smoothingAlpha) * prevFiltered
        val jerk = (filtered - prevFiltered) / dt
        prevFiltered = filtered

        val accelMag = abs(filtered)
        val jerkMag = abs(jerk)
        val accelThreshold = max(c.minAccelThreshold, accelNoise.mean + c.accelNoiseMultiplier * accelNoise.std)
        val jerkThreshold = max(c.minJerkThreshold, jerkNoise.mean + c.jerkNoiseMultiplier * jerkNoise.std)

        val locationAge = if (locationTime.isNaN()) Double.POSITIVE_INFINITY else abs(t - locationTime)
        val calibrating = t < c.calibrationSeconds
        val refractory = t - lastEventTime < c.refractorySeconds
        val stationary = !speed.isNaN() && speed < c.minMovingSpeed && locationAge <= c.maxLocationAgeForStationary

        val candidate = !calibrating && !refractory && !stationary &&
            accelMag >= accelThreshold && jerkMag >= jerkThreshold

        if (!candidate) {
            val baseline = accelMag < accelThreshold && jerkMag < jerkThreshold
            if (baseline || calibrating) {
                accelNoise.add(accelMag)
                jerkNoise.add(jerkMag)
            }
            return null
        }

        lastEventTime = t
        val raw = 25 * (accelMag / accelThreshold) + 20 * (jerkMag / jerkThreshold)
        val score = raw.roundToInt().coerceIn(1, 100)
        val hasCoords = locationAge <= c.maxLocationAgeForCoords && !lat.isNaN()

        return ImpactEvent(
            id = UUID.randomUUID().toString(),
            elapsed = t,
            severity = Severity.fromScore(score),
            score = score,
            verticalAccel = filtered,
            verticalJerk = jerk,
            lat = if (hasCoords) lat else null,
            lon = if (hasCoords) lon else null,
            speed = if (hasCoords && !speed.isNaN()) speed else null,
            detectorVersion = c.version,
        )
    }

    private class NoiseEstimate {
        var mean = 0.0
            private set
        private var variance = 1.0
        private var hasValue = false

        val std: Double get() = sqrt(max(variance, 0.01))

        fun add(value: Double) {
            if (!hasValue) {
                mean = value
                variance = 1.0
                hasValue = true
                return
            }
            val diff = value - mean
            mean += ALPHA * diff
            variance = (1 - ALPHA) * (variance + ALPHA * diff * diff)
        }

        private companion object {
            const val ALPHA = 0.015
        }
    }
}
