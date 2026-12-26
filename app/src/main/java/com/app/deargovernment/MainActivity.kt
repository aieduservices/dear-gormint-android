package com.app.deargovernment

import com.app.deargovernment.R
import androidx.compose.ui.res.stringResource
import android.Manifest
import android.content.Intent
import android.content.pm.PackageManager
import com.app.deargovernment.notify.PostUpdates
import com.app.deargovernment.notify.PostWatch
import android.os.Build
import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.BackHandler
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Home
import androidx.compose.material.icons.filled.Place
import androidx.compose.runtime.key
import com.app.deargovernment.ui.CREATE_POST_URL
import com.app.deargovernment.ui.MAP_URL
import com.app.deargovernment.ui.REPORTER_URL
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
import com.app.deargovernment.data.AppConfigStore
import com.app.deargovernment.data.Outbox
import com.app.deargovernment.data.Prefs
import com.app.deargovernment.data.ReportStore
import com.app.deargovernment.data.RideStore
import com.app.deargovernment.record.RideRecorder
import androidx.compose.foundation.layout.Column
import com.app.deargovernment.ui.AdBanner
import com.app.deargovernment.ui.PromoAfterAd
import com.app.deargovernment.ui.DearTheme
import com.app.deargovernment.ui.startAds
import com.app.deargovernment.ui.HistoryScreen
import com.app.deargovernment.ui.HomeScreen
import com.app.deargovernment.ui.Palette
import com.app.deargovernment.ui.RecordingScreen
import com.app.deargovernment.ui.ReportScreen
import com.app.deargovernment.ui.ReporterScreen
import com.app.deargovernment.ui.ReporterState
import com.app.deargovernment.ui.RideDetailScreen
import androidx.compose.material.icons.filled.PlayArrow
import androidx.compose.material3.Badge
import androidx.compose.material3.BadgedBox
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.compose.LifecycleEventEffect

// Three tabs: Home (rides and bump reports), the pothole map of India, and the citizen feed.
// History has no tab of its own; it opens from Home.
private const val TAB_HOME = 0
private const val TAB_MAP = 1
private const val TAB_REPORTER = 2
private const val TAB_HISTORY = 3

class MainActivity : ComponentActivity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        enableEdgeToEdge()
        startAds(this)
        if (savedInstanceState == null) openFromNotification(intent)
        setContent { DearTheme { AppRoot() } }
    }

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        setIntent(intent)
        openFromNotification(intent)
    }

    /** A tapped "Post updates" notification carries only a post id; the URL is always built here. */
    private fun openFromNotification(intent: Intent?) {
        val id = intent?.getStringExtra(PostUpdates.EXTRA_POST) ?: return
        intent.removeExtra(PostUpdates.EXTRA_POST)
        if (PostWatch.validId(id)) PostUpdates.openPost.value = id
    }

    override fun onStart() {
        super.onStart()
        RideRecorder.setUiVisible(true)
        AppConfigStore.refreshIfDue(this)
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
    val reporterSeen by Prefs.reporterSeen.collectAsStateWithLifecycle()
    // Each web tab keeps its page for the life of the activity, so switching tabs never reloads it.
    val reporter = remember { ReporterState(REPORTER_URL, "the feed") }
    val map = remember { ReporterState(MAP_URL, "the pothole map") }
    DisposableEffect(Unit) { onDispose { reporter.destroy(); map.destroy() } }
    val openReporter = {
        Prefs.markReporterSeen()
        tab = TAB_REPORTER
    }
    val createPost = {
        reporter.go(CREATE_POST_URL)
        openReporter()
    }
    val openPost by PostUpdates.openPost.collectAsStateWithLifecycle()
    LaunchedEffect(openPost) {
        val id = openPost ?: return@LaunchedEffect
        PostUpdates.openPost.value = null
        reporting = false
        openRideId = null
        reporter.go(PostWatch.postUrl(id))
        openReporter()
    }
    val idle = phase == RideRecorder.Phase.IDLE && !reporting && openRideId == null
    var started by remember { mutableStateOf(true) }
    LifecycleEventEffect(Lifecycle.Event.ON_START) { started = true }
    LifecycleEventEffect(Lifecycle.Event.ON_STOP) { started = false }
    LaunchedEffect(tab, idle, started) {
        if (tab == TAB_REPORTER && idle && started) reporter.resume() else reporter.pause()
        if (tab == TAB_MAP && idle && started) map.resume() else map.pause()
    }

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
                Column {
                // Ads only on Home and History; never while recording or in the web tabs.
                if (tab == TAB_HOME || tab == TAB_HISTORY) {
                    AdBanner()
                    PromoAfterAd()
                }
                NavigationBar(containerColor = Palette.Paper) {
                    val colors = NavigationBarItemDefaults.colors(indicatorColor = Palette.Canvas)
                    NavigationBarItem(
                        tab == TAB_HOME || tab == TAB_HISTORY, { tab = TAB_HOME }, { Icon(Icons.Filled.Home, null) }, label = { Text("Home") },
                        colors = colors, modifier = Modifier.testTag("tabHome"),
                    )
                    NavigationBarItem(
                        tab == TAB_MAP, { tab = TAB_MAP }, { Icon(Icons.Filled.Place, null) }, label = { Text("Map") },
                        colors = colors, modifier = Modifier.testTag("tabMap"),
                    )
                    NavigationBarItem(
                        tab == TAB_REPORTER,
                        openReporter,
                        {
                            BadgedBox(badge = { if (!reporterSeen) Badge(containerColor = Palette.Rec) }) {
                                Icon(Icons.Filled.PlayArrow, null)
                            }
                        },
                        label = { Text("Feed") },
                        colors = NavigationBarItemDefaults.colors(
                            indicatorColor = Palette.Canvas,
                            selectedIconColor = Palette.Rec,
                            selectedTextColor = Palette.Rec,
                            unselectedIconColor = Palette.Rec,
                            unselectedTextColor = Palette.Rec,
                        ),
                        modifier = Modifier.testTag("tabReporter"),
                    )
                }
                }
            },
        ) { padding ->
            when (tab) {
                TAB_HOME -> HomeScreen(
                    rides, canStart = phase == RideRecorder.Phase.IDLE, contentPadding = padding, onStart = startRide, onOpen = { openRideId = it },
                    contribute = contribute, onContribute = { Prefs.contribute = it; if (it) Outbox.flush() },
                    showContributeInfo = contribute && !infoSeen,
                    reports = reports, onReport = { reporting = true },
                    onCitizen = createPost, showReporterNew = !reporterSeen,
                    onAllRides = { tab = TAB_HISTORY },
                )
                TAB_MAP -> {
                    BackHandler { if (!map.back()) tab = TAB_HOME }
                    // key() gives each tab its own AndroidView, so the two WebViews never swap places.
                    key(TAB_MAP) { ReporterScreen(map, contentPadding = padding, onBack = { tab = TAB_HOME }) }
                }
                TAB_REPORTER -> {
                    BackHandler { if (!reporter.back()) tab = TAB_HOME }
                    key(TAB_REPORTER) { ReporterScreen(reporter, contentPadding = padding, onBack = { tab = TAB_HOME }) }
                }
                else -> {
                    BackHandler { tab = TAB_HOME }
                    HistoryScreen(rides, contentPadding = padding, onOpen = { openRideId = it }, onDelete = { RideStore.delete(it) }, reports = reports)
                }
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
