package com.app.deargovernment.data

import android.content.Context
import android.content.SharedPreferences
import android.location.Location

/**
 * The last place the app already had a fix for (a ride, a pothole report, "use my current location"), rounded to
 * 2 decimals (about 1 km). Kept on the phone only, to pick the state for house promos; never requested for that
 * purpose and never sent anywhere.
 */
object LastPlace {
    data class Place(val lat: Double, val lon: Double, val at: Long)

    private const val SAME_PLACE_MS = 15 * 60_000L
    private var sp: SharedPreferences? = null
    private var saved: Place? = null

    fun init(context: Context) {
        sp = context.applicationContext.getSharedPreferences("last_place", Context.MODE_PRIVATE)
        saved = read()
    }

    internal fun round2(v: Double) = Math.round(v * 100) / 100.0

    fun save(location: Location?) {
        if (location != null) save(location.latitude, location.longitude)
    }

    @Synchronized
    fun save(lat: Double, lon: Double, now: Long = System.currentTimeMillis()) {
        if (!lat.isFinite() || !lon.isFinite() || lat !in -90.0..90.0 || lon !in -180.0..180.0) return
        if (lat == 0.0 && lon == 0.0) return
        val p = Place(round2(lat), round2(lon), now)
        val prev = saved
        // Rides deliver a fix every second; write only when the rounded place changes or now and then.
        if (prev != null && prev.lat == p.lat && prev.lon == p.lon && now - prev.at in 0 until SAME_PLACE_MS) return
        saved = p
        sp?.edit()?.putString("lat", p.lat.toString())?.putString("lon", p.lon.toString())?.putLong("at", p.at)?.apply()
    }

    fun get(): Place? = saved

    private fun read(): Place? {
        val s = sp ?: return null
        val lat = s.getString("lat", null)?.toDoubleOrNull() ?: return null
        val lon = s.getString("lon", null)?.toDoubleOrNull() ?: return null
        return Place(lat, lon, s.getLong("at", 0L))
    }
}
