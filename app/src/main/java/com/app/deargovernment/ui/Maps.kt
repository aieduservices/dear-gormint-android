package com.app.deargovernment.ui

import com.app.deargovernment.R
import androidx.compose.ui.res.painterResource
import android.Manifest
import android.app.Activity
import android.content.ActivityNotFoundException
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.content.pm.PackageManager
import android.location.LocationManager
import android.net.Uri
import android.os.Build
import android.provider.Settings
import android.widget.Toast
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.CheckCircle
import androidx.compose.material.icons.filled.LocationOn
import androidx.compose.material.icons.filled.Place
import androidx.compose.material.icons.filled.Settings
import androidx.compose.material3.Icon
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.core.content.ContextCompat
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import androidx.lifecycle.compose.LocalLifecycleOwner
import com.app.deargovernment.data.Prefs
import com.app.deargovernment.model.RideSummary
import com.app.deargovernment.record.RideRecorder
import java.util.Locale

val Green = Color(0xFF1E8E3E)

object Maps {
    private const val PACKAGE = "com.google.android.apps.maps"

    fun open(context: Context, lat: Double?, lon: Double?) {
        val center = if (lat != null && lon != null) "&center=${c(lat)},${c(lon)}&zoom=16" else ""
        openUrl(context, "https://www.google.com/maps/@?api=1&map_action=map$center")
    }

    fun pin(context: Context, lat: Double, lon: Double) = openUrl(context, "https://maps.google.com/?q=${c(lat)},${c(lon)}")

    /** Prefers the Google Maps app; falls back to any browser. */
    fun openUrl(context: Context, url: String) {
        val view = Intent(Intent.ACTION_VIEW, Uri.parse(url))
        try {
            context.startActivity(Intent(view).setPackage(PACKAGE))
        } catch (e: ActivityNotFoundException) {
            try {
                context.startActivity(view)
            } catch (e: ActivityNotFoundException) {
                Toast.makeText(context, "No app can open maps", Toast.LENGTH_SHORT).show()
            }
        }
    }

    /** Directions over the ride: origin, destination and up to 8 waypoints (sampled route + worst jolts). */
    fun routeUrl(ride: RideSummary): String? {
        data class P(val t: Double, val lat: Double, val lon: Double)
        val jolts = ride.events.mapNotNull { e -> if (e.lat != null && e.lon != null) P(e.elapsed, e.lat, e.lon) else null }
        val track = ride.route.map { P(it.elapsed, it.lat, it.lon) }.ifEmpty { jolts.sortedBy { it.t } }
        if (track.size < 2) return null
        val inner = track.subList(1, track.size - 1)
        val worst = ride.events.sortedByDescending { it.score }
            .mapNotNull { e -> if (e.lat != null && e.lon != null) P(e.elapsed, e.lat, e.lon) else null }
            .take(3)
        val sampleCount = minOf(inner.size, 8 - worst.size)
        val sampled = (0 until sampleCount).map { i -> inner[((i + 1) * inner.size) / (sampleCount + 1)] }
        val waypoints = (sampled + worst).distinct().sortedBy { it.t }.take(8)
        val sb = StringBuilder("https://www.google.com/maps/dir/?api=1")
            .append("&origin=").append(c(track.first().lat)).append(',').append(c(track.first().lon))
            .append("&destination=").append(c(track.last().lat)).append(',').append(c(track.last().lon))
        if (waypoints.isNotEmpty()) sb.append("&waypoints=").append(waypoints.joinToString("%7C") { "${c(it.lat)},${c(it.lon)}" })
        return sb.append("&travelmode=two-wheeler").toString()
    }

    /** Directions through the pothole points: marks first, then the worst jolts (max 9 waypoints), in ride order. */
    fun joltsUrl(ride: RideSummary): String? {
        data class P(val t: Double, val lat: Double, val lon: Double)
        val marks = ride.marks.mapNotNull { m -> if (m.lat != null && m.lon != null) P((m.t - ride.startedAt) / 1000.0, m.lat, m.lon) else null }
        val jolts = ride.events.sortedByDescending { it.score }
            .mapNotNull { e -> if (e.lat != null && e.lon != null) P(e.elapsed, e.lat, e.lon) else null }
        val points = (marks + jolts).distinctBy { c(it.lat) + c(it.lon) }.take(9).sortedBy { it.t }
        if (points.isEmpty()) return null
        val origin = ride.route.firstOrNull()?.let { P(it.elapsed, it.lat, it.lon) } ?: points.first()
        val destination = ride.route.lastOrNull()?.let { P(it.elapsed, it.lat, it.lon) } ?: points.last()
        return StringBuilder("https://www.google.com/maps/dir/?api=1")
            .append("&origin=").append(c(origin.lat)).append(',').append(c(origin.lon))
            .append("&destination=").append(c(destination.lat)).append(',').append(c(destination.lon))
            .append("&waypoints=").append(points.joinToString("%7C") { "${c(it.lat)},${c(it.lon)}" })
            .append("&travelmode=two-wheeler")
            .toString()
    }

    private fun c(v: Double) = String.format(Locale.US, "%.6f", v)
}

enum class LocState { ENABLED, OFF, DENIED }

fun locationState(context: Context): LocState {
    val granted = context.checkSelfPermission(Manifest.permission.ACCESS_FINE_LOCATION) == PackageManager.PERMISSION_GRANTED ||
        context.checkSelfPermission(Manifest.permission.ACCESS_COARSE_LOCATION) == PackageManager.PERMISSION_GRANTED
    if (!granted) return LocState.DENIED
    val lm = context.getSystemService(LocationManager::class.java)
    val on = if (Build.VERSION.SDK_INT >= 28) {
        lm.isLocationEnabled
    } else {
        lm.isProviderEnabled(LocationManager.GPS_PROVIDER) || lm.isProviderEnabled(LocationManager.NETWORK_PROVIDER)
    }
    return if (on) LocState.ENABLED else LocState.OFF
}

/** Live location status: re-checked on resume and whenever location providers change. */
@Composable
fun rememberLocationState(): Pair<LocState, () -> Unit> {
    val context = LocalContext.current
    val owner = LocalLifecycleOwner.current
    var state by remember { mutableStateOf(locationState(context)) }
    val refresh = {
        val now = locationState(context)
        if (now != state) RideRecorder.locationSettingsChanged()
        state = now
    }
    DisposableEffect(owner) {
        val observer = LifecycleEventObserver { _, e -> if (e == Lifecycle.Event.ON_RESUME) refresh() }
        val receiver = object : BroadcastReceiver() {
            override fun onReceive(c: Context, i: Intent) = refresh()
        }
        owner.lifecycle.addObserver(observer)
        ContextCompat.registerReceiver(
            context, receiver, IntentFilter(LocationManager.PROVIDERS_CHANGED_ACTION), ContextCompat.RECEIVER_NOT_EXPORTED,
        )
        onDispose {
            owner.lifecycle.removeObserver(observer)
            runCatching { context.unregisterReceiver(receiver) }
        }
    }
    return state to refresh
}

/** "Open Google Maps" + location status. [where] supplies the map centre when tapped. */
@Composable
fun MapsLocationRow(where: () -> Pair<Double?, Double?>) {
    val context = LocalContext.current
    val (state, refresh) = rememberLocationState()
    val permission = rememberLauncherForActivityResult(ActivityResultContracts.RequestMultiplePermissions()) { refresh() }
    Row(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalAlignment = Alignment.CenterVertically) {
        OutlinedButton(
            onClick = { val (lat, lon) = where(); Maps.open(context, lat, lon) },
            modifier = Modifier.weight(1f).heightIn(min = 44.dp).testTag("openMaps"),
            shape = RoundedCornerShape(Layout.Radius),
            border = BorderStroke(1.dp, Palette.Ink),
            contentPadding = PaddingValues(horizontal = 10.dp),
        ) {
            Icon(painterResource(R.drawable.ic_google_maps), null, tint = Color.Unspecified, modifier = Modifier.size(18.dp))
            Spacer(Modifier.width(6.dp))
            Text("Open Google Maps", style = Type.Footnote, color = Palette.Ink, maxLines = 1, overflow = TextOverflow.Ellipsis)
        }
        when (state) {
            LocState.ENABLED -> Row(
                Modifier
                    .weight(1f)
                    .heightIn(min = 44.dp)
                    .background(Green.copy(alpha = 0.08f), RoundedCornerShape(Layout.Radius))
                    .border(1.dp, Green.copy(alpha = 0.4f), RoundedCornerShape(Layout.Radius))
                    .padding(horizontal = 10.dp)
                    .testTag("locationStatus"),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.Center,
            ) {
                Icon(Icons.Filled.CheckCircle, null, tint = Green, modifier = Modifier.size(18.dp))
                Spacer(Modifier.width(6.dp))
                Text("Location enabled", style = Type.Footnote, color = Green, maxLines = 1)
            }
            LocState.OFF -> OutlinedButton(
                onClick = { runCatching { context.startActivity(Intent(Settings.ACTION_LOCATION_SOURCE_SETTINGS)) } },
                modifier = Modifier.weight(1f).heightIn(min = 44.dp).testTag("locationStatus"),
                shape = RoundedCornerShape(Layout.Radius),
                border = BorderStroke(1.dp, Palette.Rec),
                contentPadding = PaddingValues(horizontal = 10.dp),
            ) {
                Icon(Icons.Filled.Settings, null, tint = Palette.Rec, modifier = Modifier.size(18.dp))
                Spacer(Modifier.width(6.dp))
                Text("Turn on location", style = Type.Footnote, color = Palette.Rec, maxLines = 1)
            }
            LocState.DENIED -> OutlinedButton(
                onClick = {
                    val activity = context as? Activity
                    val blocked = Prefs.locationAsked && activity != null &&
                        !activity.shouldShowRequestPermissionRationale(Manifest.permission.ACCESS_FINE_LOCATION)
                    if (blocked) {
                        runCatching {
                            context.startActivity(
                                Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS, Uri.fromParts("package", context.packageName, null)),
                            )
                        }
                    } else {
                        Prefs.locationAsked = true
                        permission.launch(arrayOf(Manifest.permission.ACCESS_FINE_LOCATION, Manifest.permission.ACCESS_COARSE_LOCATION))
                    }
                },
                modifier = Modifier.weight(1f).heightIn(min = 44.dp).testTag("locationStatus"),
                shape = RoundedCornerShape(Layout.Radius),
                border = BorderStroke(1.dp, Palette.Rec),
                contentPadding = PaddingValues(horizontal = 10.dp),
            ) {
                Icon(Icons.Filled.LocationOn, null, tint = Palette.Rec, modifier = Modifier.size(18.dp))
                Spacer(Modifier.width(6.dp))
                Text("Allow location", style = Type.Footnote, color = Palette.Rec, maxLines = 1)
            }
        }
    }
}
