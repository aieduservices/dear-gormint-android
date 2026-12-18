package com.app.deargovernment.model

enum class Severity(val title: String, val amount: Int) {
    MINOR("Minor", 10),
    MAJOR("Major", 50),
    SEVERE("Severe", 200);

    companion object {
        fun fromScore(score: Int): Severity = when {
            score < 55 -> MINOR
            score < 78 -> MAJOR
            else -> SEVERE
        }
    }
}

data class ImpactEvent(
    val id: String,
    val elapsed: Double,
    val severity: Severity,
    val score: Int,
    val verticalAccel: Double,
    val verticalJerk: Double,
    val lat: Double?,
    val lon: Double?,
    val speed: Double?,
    val detectorVersion: String,
)

data class RoutePoint(val elapsed: Double, val lat: Double, val lon: Double)

/** A pothole marked by hand during a ride. [t] is epoch ms; [photo] is relative to filesDir. */
data class ManualMark(val id: String, val t: Long, val lat: Double?, val lon: Double?, val photo: String? = null)

/** A pothole reported from Home without a ride. [photo] is relative to filesDir. */
data class PotholeReport(
    val id: String,
    val t: Long,
    val lat: Double,
    val lon: Double,
    val note: String = "",
    val severity: Severity = Severity.MAJOR,
    val photo: String? = null,
    val queued: Boolean = false,
    val uploaded: Boolean = false,
)

data class RideSummary(
    val id: String,
    val startedAt: Long,
    val endedAt: Long,
    val duration: Double,
    val distanceMeters: Double,
    val events: List<ImpactEvent>,
    val route: List<RoutePoint>,
    val motionSamples: Int,
    val locationSamples: Int,
    val motionCsv: String,
    val locationCsv: String,
    val detectorVersion: String,
    val marks: List<ManualMark> = emptyList(),
) {
    val total: Int = RateCard.total(events)
    val minorCount: Int get() = events.count { it.severity == Severity.MINOR }
    val majorCount: Int get() = events.count { it.severity == Severity.MAJOR }
    val severeCount: Int get() = events.count { it.severity == Severity.SEVERE }
}

object RateCard {
    const val SURCHARGE = 250

    fun total(events: List<ImpactEvent>): Int {
        var sum = 0
        var serious = false
        for (e in events) {
            sum += e.severity.amount
            if (e.severity != Severity.MINOR) serious = true
        }
        return sum + if (serious) SURCHARGE else 0
    }
}

/** Immutable live state published by the recording engine. */
data class LiveSnapshot(
    val startedAtElapsedMs: Long,
    val sampleTime: Double = 0.0,
    val distanceMeters: Double = 0.0,
    val events: List<ImpactEvent> = emptyList(),
    val sampleRate: Double = 0.0,
    val verticalAccel: Double = 0.0,
    val locationAccuracy: Double? = null,
    val calibrating: Boolean = true,
    val gpsStatus: String = "Starting GPS",
    val gpsEco: Boolean = false,
    val batched: Boolean = false,
    val lat: Double? = null,
    val lon: Double? = null,
) {
    val total: Int get() = RateCard.total(events)
}
