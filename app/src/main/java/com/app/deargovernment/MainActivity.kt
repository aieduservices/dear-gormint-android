package com.app.deargovernment

import com.app.deargovernment.R
import androidx.compose.ui.res.stringResource
import android.Manifest
import android.content.pm.PackageManager
import android.os.Build
import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.BackHandler
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.List
import androidx.compose.material.icons.filled.Home
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Icon
import androidx.compose.material3.NavigationBar
import androidx.compose.material3.NavigationBarItem
import androidx.compose.material3.NavigationBarItemDefaults
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.platform.LocalContext
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.app.deargovernment.data.Outbox
import com.app.deargovernment.data.Prefs
import com.app.deargovernment.data.ReportStore
import com.app.deargovernment.data.RideStore
import com.app.deargovernment.record.RideRecorder
import com.app.deargovernment.ui.DearTheme
import com.app.deargovernment.ui.HistoryScreen
import com.app.deargovernment.ui.HomeScreen
import com.app.deargovernment.ui.Palette
import com.app.deargovernment.ui.RecordingScreen
import com.app.deargovernment.ui.ReportScreen
import com.app.deargovernment.ui.RideDetailScreen

class MainActivity : ComponentActivity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        enableEdgeToEdge()
        setContent { DearTheme { AppRoot() } }
    }

    override fun onStart() {
        super.onStart()
        RideRecorder.setUiVisible(true)
    }

    override fun onStop() {
        RideRecorder.setUiVisible(false)
        super.onStop()
    }
}

@Composable
private fun AppRoot() {
    val context = LocalContext.current
    val phase by RideRecorder.phase.collectAsStateWithLifecycle()
    val live by RideRecorder.live.collectAsStateWithLifecycle()
    val message by RideRecorder.message.collectAsStateWithLifecycle()
    val storeError by RideStore.loadError.collectAsStateWithLifecycle()
    val rides by RideStore.rides.collectAsStateWithLifecycle()
    var tab by rememberSaveable { mutableIntStateOf(0) }
    var openRideId by rememberSaveable { mutableStateOf<String?>(null) }

    val permissionLauncher = rememberLauncherForActivityResult(ActivityResultContracts.RequestMultiplePermissions()) {
        // Recording works without GPS (motion only), so start regardless of the answer.
        RideRecorder.start(context)
    }
    val startRide = {
        fun missing(p: String) = context.checkSelfPermission(p) != PackageManager.PERMISSION_GRANTED
        val needed = buildList {
            if (missing(Manifest.permission.ACCESS_FINE_LOCATION)) {
                add(Manifest.permission.ACCESS_FINE_LOCATION)
                add(Manifest.permission.ACCESS_COARSE_LOCATION)
            }
            if (Build.VERSION.SDK_INT >= 33 && missing(Manifest.permission.POST_NOTIFICATIONS)) {
                add(Manifest.permission.POST_NOTIFICATIONS)
            }
        }
        if (needed.contains(Manifest.permission.ACCESS_FINE_LOCATION)) Prefs.locationAsked = true
        if (needed.isEmpty()) RideRecorder.start(context) else permissionLauncher.launch(needed.toTypedArray())
    }
    val contribute by Prefs.contributeState.collectAsStateWithLifecycle()
    val infoSeen by Prefs.contributeInfoSeen.collectAsStateWithLifecycle()
    val marks by RideRecorder.marks.collectAsStateWithLifecycle()
    val reports by ReportStore.reports.collectAsStateWithLifecycle()
    var reporting by rememberSaveable { mutableStateOf(false) }

    val openRide = openRideId?.let { id -> rides.firstOrNull { it.id == id } }
    when {
        phase != RideRecorder.Phase.IDLE -> {
            BackHandler { (context as? ComponentActivity)?.moveTaskToBack(true) }
            RecordingScreen(
                live, marks, saving = phase == RideRecorder.Phase.SAVING, onStop = { RideRecorder.stop(context) },
                showContributeInfo = contribute && !infoSeen,
            )
        }
        reporting -> ReportScreen(onClose = { reporting = false })
        openRide != null -> {
            BackHandler { openRideId = null }
            RideDetailScreen(
                openRide,
                onBack = { openRideId = null },
                onDelete = {
                    openRideId = null
                    RideStore.delete(openRide.id)
                },
            )
        }
        else -> Scaffold(
            containerColor = Palette.Canvas,
            bottomBar = {
                NavigationBar(containerColor = Palette.Paper) {
                    val colors = NavigationBarItemDefaults.colors(indicatorColor = Palette.Canvas)
                    NavigationBarItem(tab == 0, { tab = 0 }, { Icon(Icons.Filled.Home, null) }, label = { Text("Home") }, colors = colors)
                    NavigationBarItem(tab == 1, { tab = 1 }, { Icon(Icons.AutoMirrored.Filled.List, null) }, label = { Text("History") }, colors = colors)
                }
            },
        ) { padding ->
            if (tab == 0) {
                HomeScreen(
                    rides, canStart = phase == RideRecorder.Phase.IDLE, contentPadding = padding, onStart = startRide, onOpen = { openRideId = it },
                    contribute = contribute, onContribute = { Prefs.contribute = it; if (it) Outbox.flush() },
                    showContributeInfo = contribute && !infoSeen,
                    reports = reports, onReport = { reporting = true },
                )
            } else {
                HistoryScreen(rides, contentPadding = padding, onOpen = { openRideId = it }, onDelete = { RideStore.delete(it) }, reports = reports)
            }
        }
    }

    val shown = message ?: storeError
    if (shown != null) {
        AlertDialog(
            onDismissRequest = { RideRecorder.clearMessage(); RideStore.loadError.value = null },
            title = { Text(stringResource(R.string.app_name)) },
            text = { Text(shown) },
            confirmButton = { TextButton(onClick = { RideRecorder.clearMessage(); RideStore.loadError.value = null }) { Text("OK") } },
            containerColor = Palette.Paper,
        )
    }
}
