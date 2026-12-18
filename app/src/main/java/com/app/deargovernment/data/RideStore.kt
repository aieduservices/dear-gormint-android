package com.app.deargovernment.data

import android.content.Context
import com.app.deargovernment.model.ImpactEvent
import com.app.deargovernment.model.ManualMark
import com.app.deargovernment.model.RideSummary
import com.app.deargovernment.model.RoutePoint
import com.app.deargovernment.model.Severity
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import org.json.JSONArray
import org.json.JSONObject
import java.io.File
import java.util.concurrent.Executors

/** Ride summaries in one JSON file; raw CSVs per ride. All disk I/O on one background thread. */
object RideStore {
    private lateinit var filesDir: File
    private val io = Executors.newSingleThreadExecutor { r -> Thread(r, "ride-store") }
    private val ridesFlow = MutableStateFlow<List<RideSummary>>(emptyList())
    val rides: StateFlow<List<RideSummary>> = ridesFlow
    val loadError = MutableStateFlow<String?>(null)

    private val indexFile get() = File(filesDir, "rides/rides.json")

    fun init(context: Context) {
        filesDir = context.filesDir
        File(filesDir, "rides").mkdirs()
        io.execute(::load)
    }

    fun rideDir(id: String) = File(filesDir, "rides/$id")

    fun file(relativePath: String) = File(filesDir, relativePath)

    fun add(ride: RideSummary) = io.execute {
        ridesFlow.value = listOf(ride) + ridesFlow.value.filterNot { it.id == ride.id }
        save()
    }

    fun delete(id: String) = io.execute {
        ridesFlow.value.firstOrNull { it.id == id }?.marks?.forEach { m -> m.photo?.let { File(filesDir, it).delete() } }
        ridesFlow.value = ridesFlow.value.filterNot { it.id == id }
        rideDir(id).deleteRecursively()
        save()
    }

    private fun load() {
        val f = indexFile
        if (!f.exists()) return
        try {
            val arr = JSONArray(f.readText())
            ridesFlow.value = (0 until arr.length()).map { rideFromJson(arr.getJSONObject(it)) }
                .sortedByDescending { it.startedAt }
        } catch (e: Exception) {
            loadError.value = "Could not load ride history: ${e.message}"
        }
    }

    private fun save() {
        try {
            val arr = JSONArray()
            ridesFlow.value.forEach { arr.put(rideToJson(it)) }
            val tmp = File(indexFile.parentFile, "rides.json.tmp")
            tmp.writeText(arr.toString())
            if (!tmp.renameTo(indexFile)) {
                indexFile.delete()
                tmp.renameTo(indexFile)
            }
        } catch (e: Exception) {
            loadError.value = "Could not save ride history: ${e.message}"
        }
    }

    internal fun rideToJson(r: RideSummary): JSONObject = JSONObject()
        .put("id", r.id)
        .put("startedAt", r.startedAt)
        .put("endedAt", r.endedAt)
        .put("duration", r.duration)
        .put("distanceMeters", r.distanceMeters)
        .put("motionSamples", r.motionSamples)
        .put("locationSamples", r.locationSamples)
        .put("motionCsv", r.motionCsv)
        .put("locationCsv", r.locationCsv)
        .put("detectorVersion", r.detectorVersion)
        .put("events", JSONArray().apply {
            r.events.forEach { e ->
                put(
                    JSONObject()
                        .put("id", e.id)
                        .put("t", e.elapsed)
                        .put("severity", e.severity.name)
                        .put("score", e.score)
                        .put("accel", e.verticalAccel)
                        .put("jerk", e.verticalJerk)
                        .putOpt("lat", e.lat)
                        .putOpt("lon", e.lon)
                        .putOpt("speed", e.speed)
                        .put("detector", e.detectorVersion),
                )
            }
        })
        .put("route", JSONArray().apply {
            r.route.forEach { p -> put(JSONArray().put(p.elapsed).put(p.lat).put(p.lon)) }
        })
        .put("marks", JSONArray().apply {
            r.marks.forEach { m ->
                put(JSONObject().put("id", m.id).put("t", m.t).putOpt("lat", m.lat).putOpt("lon", m.lon).putOpt("photo", m.photo))
            }
        })

    internal fun rideFromJson(o: JSONObject): RideSummary {
        val ev = o.optJSONArray("events") ?: JSONArray()
        val rt = o.optJSONArray("route") ?: JSONArray()
        val mk = o.optJSONArray("marks") ?: JSONArray()
        return RideSummary(
            id = o.getString("id"),
            startedAt = o.getLong("startedAt"),
            endedAt = o.getLong("endedAt"),
            duration = o.getDouble("duration"),
            distanceMeters = o.getDouble("distanceMeters"),
            events = (0 until ev.length()).map {
                val e = ev.getJSONObject(it)
                ImpactEvent(
                    id = e.getString("id"),
                    elapsed = e.getDouble("t"),
                    severity = Severity.valueOf(e.getString("severity")),
                    score = e.getInt("score"),
                    verticalAccel = e.getDouble("accel"),
                    verticalJerk = e.getDouble("jerk"),
                    lat = if (e.has("lat")) e.getDouble("lat") else null,
                    lon = if (e.has("lon")) e.getDouble("lon") else null,
                    speed = if (e.has("speed")) e.getDouble("speed") else null,
                    detectorVersion = e.optString("detector"),
                )
            },
            route = (0 until rt.length()).map {
                val p = rt.getJSONArray(it)
                RoutePoint(p.getDouble(0), p.getDouble(1), p.getDouble(2))
            },
            motionSamples = o.optInt("motionSamples"),
            locationSamples = o.optInt("locationSamples"),
            motionCsv = o.optString("motionCsv"),
            locationCsv = o.optString("locationCsv"),
            detectorVersion = o.optString("detectorVersion"),
            marks = (0 until mk.length()).map {
                val m = mk.getJSONObject(it)
                ManualMark(
                    id = m.getString("id"),
                    t = m.getLong("t"),
                    lat = if (m.has("lat")) m.getDouble("lat") else null,
                    lon = if (m.has("lon")) m.getDouble("lon") else null,
                    photo = if (m.has("photo")) m.getString("photo") else null,
                )
            },
        )
    }
}
