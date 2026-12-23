package com.app.deargovernment.ui

import android.widget.Toast
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowForward
import androidx.compose.material.icons.automirrored.filled.KeyboardArrowRight
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.Delete
import androidx.compose.material.icons.filled.Info
import androidx.compose.material.icons.filled.LocationOn
import androidx.compose.material.icons.filled.Warning
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.SwipeToDismissBox
import androidx.compose.material3.SwipeToDismissBoxValue
import androidx.compose.material3.Switch
import androidx.compose.material3.SwitchDefaults
import androidx.compose.material3.Text
import androidx.compose.material3.rememberSwipeToDismissBoxState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalUriHandler
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.unit.dp
import com.app.deargovernment.data.Api
import com.app.deargovernment.data.Prefs
import com.app.deargovernment.model.PotholeReport
import com.app.deargovernment.model.RideSummary
import com.app.deargovernment.record.RideRecorder

@Composable
private fun VideoActions() {
    val browser = LocalUriHandler.current
    val context = LocalContext.current
    fun open(url: String) {
        try {
            browser.openUri(url)
        } catch (_: IllegalArgumentException) {
            Toast.makeText(context, "No browser available", Toast.LENGTH_SHORT).show()
        }
    }

    Card {
        Text("Incident videos", style = Type.Headline, color = Palette.Ink)
        Text("Sign in through your browser to record a video or choose a file.", style = Type.Caption, color = Palette.Muted)
        OutlinedButton(
            onClick = { open("https://deargormint.com/next#/report-video") },
            modifier = Modifier.fillMaxWidth().testTag("reportVideo"),
        ) { Text("Report via video") }
        OutlinedButton(
            onClick = { open("https://deargormint.com/next#/videos") },
            modifier = Modifier.fillMaxWidth().testTag("videoFeed"),
        ) { Text("View video feed") }
    }
}

@Composable
fun HomeScreen(
    rides: List<RideSummary>,
    canStart: Boolean,
    contentPadding: PaddingValues,
    onStart: () -> Unit,
    onOpen: (String) -> Unit,
    contribute: Boolean = false,
    onContribute: (Boolean) -> Unit = {},
    showContributeInfo: Boolean = false,
    reports: List<PotholeReport> = emptyList(),
    onReport: () -> Unit = {},
) {
    val context = LocalContext.current
    var showPrivacy by rememberSaveable { mutableStateOf(false) }
    val total = rides.sumOf { it.total }
    val jolts = rides.sumOf { it.events.size }
    LazyColumn(
        Modifier.fillMaxSize().background(Palette.Canvas),
        contentPadding = PaddingValues(
            start = Layout.Inset, end = Layout.Inset,
            top = contentPadding.calculateTopPadding() + Layout.Inset,
            bottom = contentPadding.calculateBottomPadding() + Layout.Inset,
        ),
        verticalArrangement = Arrangement.spacedBy(Layout.Section),
    ) {
        item { Brand("The bump bill", "Bengaluru roads. My lower back says thanks.") }
        item {
            Card {
                ImpactCost("ESTIMATED TOTAL", total)
                Text("${plural(rides.size, "ride")} · $jolts jhatkas", style = Type.Caption, color = Palette.Ink)
                HorizontalDivider(color = Palette.Line)
                if (rides.isEmpty()) {
                    Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
                        Text("No rides yet", style = Type.SubMedium, color = Palette.Ink)
                        Text("Take the road you usually warn people about.", style = Type.Caption, color = Palette.Muted)
                    }
                } else {
                    Column {
                        val recent = rides.take(3)
                        recent.forEachIndexed { i, ride ->
                            RideRow(ride, Modifier.heightIn(min = 44.dp).clickable { onOpen(ride.id) }) {
                                Icon(Icons.AutoMirrored.Filled.KeyboardArrowRight, null, tint = Palette.Muted)
                            }
                            if (i < recent.lastIndex) HorizontalDivider(color = Palette.Line)
                        }
                    }
                }
                Text("Estimated from the bumps your phone recorded.", style = Type.Footnote, color = Palette.Muted)
            }
        }
        item {
            Row(
                Modifier
                    .fillMaxWidth()
                    .background(if (canStart) Palette.Ink else Palette.Muted, RoundedCornerShape(Layout.Radius))
                    .clickable(enabled = canStart, onClick = onStart)
                    .padding(horizontal = 16.dp, vertical = 14.dp)
                    .testTag("start"),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Icon(Icons.Filled.LocationOn, null, tint = Color.White, modifier = Modifier.size(20.dp))
                Spacer(Modifier.width(8.dp))
                Text("Start Ride", style = Type.Headline, color = Color.White, modifier = Modifier.weight(1f))
                Icon(Icons.AutoMirrored.Filled.ArrowForward, null, tint = Color.White)
            }
        }
        item {
            Row(
                Modifier
                    .fillMaxWidth()
                    .heightIn(min = 52.dp)
                    .background(Palette.Paper, RoundedCornerShape(Layout.Radius))
                    .border(2.dp, Palette.Rec, RoundedCornerShape(Layout.Radius))
                    .clickable(enabled = canStart, onClick = onReport)
                    .padding(horizontal = 16.dp)
                    .testTag("reportPothole"),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.Center,
            ) {
                Text("Report a pothole 📷", style = Type.HeadlineBold, color = Palette.Rec)
            }
        }
        item { VideoActions() }
        item {
            MapsLocationRow { RideRecorder.lastKnown(context).let { it?.latitude to it?.longitude } }
        }
        if (reports.isNotEmpty()) {
            item { MyReportsCard(reports, limit = 3) }
        }
        if (showContributeInfo) {
            item { ContributeInfoCard() }
        }
        item {
            Card {
                Text("Settings", style = Type.Headline, color = Palette.Ink)
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
                        Text("Contribute to India’s pothole map", style = Type.SubMedium, color = Palette.Ink)
                        Text("Anonymous jolt locations, shown on deargormint.com/map. On by default.", style = Type.Caption, color = Palette.Muted)
                    }
                    Switch(
                        checked = contribute,
                        onCheckedChange = onContribute,
                        modifier = Modifier.testTag("contribute"),
                        colors = SwitchDefaults.colors(checkedTrackColor = Palette.Ink),
                    )
                }
                Text(
                    if (showPrivacy) "Hide what’s shared" else "What’s shared?",
                    style = Type.Footnote,
                    color = Palette.Ink,
                    modifier = Modifier.clickable { showPrivacy = !showPrivacy },
                )
                if (showPrivacy) {
                    Text(
                        "On by default — turn it off here anytime and nothing more is uploaded. " +
                            "While on, after each ride we upload each detected jolt’s coordinates, time, severity, score and speed, " +
                            "plus pothole marks with optional photos and notes, tagged only with a random install ID. " +
                            "No name, account, phone number or full route. They appear on the public map at ${Api.MAP_URL}. " +
                            "“Send mail to authorities” also sends the jolt coordinates to look up who maintains each road. " +
                            "“Report a pothole” uploads only when you tap Upload, even with this switch off. " +
                            "Ride maps load free map tiles from Esri, which sees the map area you view.",
                        style = Type.Caption, color = Palette.Muted,
                    )
                }
            }
        }
        item {
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                Icon(Icons.Filled.Warning, null, tint = Palette.Muted, modifier = Modifier.size(16.dp))
                Text(
                    "Use a vibration-dampening mount. Mount before moving. Recording runs in the background — " +
                        "lock the phone and ride; stop it from the notification.",
                    style = Type.Caption, color = Palette.Muted,
                )
            }
        }
        item {
            Text(
                "Satire. Not affiliated with, endorsed by, or connected to any government or government body. " +
                    "Amounts are humorous estimates, not real claims.",
                style = Type.Caption, color = Palette.Muted,
            )
        }
    }
}

@Composable
fun HistoryScreen(
    rides: List<RideSummary>,
    contentPadding: PaddingValues,
    onOpen: (String) -> Unit,
    onDelete: (String) -> Unit,
    reports: List<PotholeReport> = emptyList(),
) {
    LazyColumn(
        Modifier.fillMaxSize().background(Palette.Canvas),
        contentPadding = PaddingValues(
            start = Layout.Inset, end = Layout.Inset,
            top = contentPadding.calculateTopPadding() + Layout.Inset,
            bottom = contentPadding.calculateBottomPadding() + Layout.Inset,
        ),
        verticalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        item { Brand("History") }
        item {
            Spacer(Modifier.size(16.dp))
            Card {
                ImpactCost("ALL-TIME BUMP BILL", rides.sumOf { it.total })
                Text("${plural(rides.size, "ride")} · ${rides.sumOf { it.events.size }} jhatkas", style = Type.Caption, color = Palette.Ink)
                if (rides.isEmpty()) {
                    HorizontalDivider(color = Palette.Line)
                    Text("No saved rides", style = Type.SubMedium, color = Palette.Ink)
                    Text("Maybe the roads are fine. We haven’t checked.", style = Type.Caption, color = Palette.Muted)
                }
            }
            Spacer(Modifier.size(16.dp))
        }
        if (reports.isNotEmpty()) {
            item {
                MyReportsCard(reports)
                Spacer(Modifier.size(16.dp))
            }
        }
        if (rides.isNotEmpty()) {
            item { Text("Saved rides · swipe left to delete", style = Type.Headline, color = Palette.Ink) }
        }
        items(rides, key = { it.id }) { ride ->
            val state = rememberSwipeToDismissBoxState(confirmValueChange = {
                if (it == SwipeToDismissBoxValue.EndToStart) {
                    onDelete(ride.id)
                    true
                } else {
                    false
                }
            })
            SwipeToDismissBox(
                state = state,
                enableDismissFromStartToEnd = false,
                backgroundContent = {
                    Row(
                        Modifier.fillMaxSize().background(Palette.Rec, RoundedCornerShape(Layout.Radius)).padding(16.dp),
                        horizontalArrangement = Arrangement.End,
                        verticalAlignment = Alignment.CenterVertically,
                    ) { Icon(Icons.Filled.Delete, "Delete", tint = Color.White) }
                },
            ) {
                RideRow(
                    ride,
                    Modifier
                        .background(Palette.Paper, RoundedCornerShape(Layout.Radius))
                        .clickable { onOpen(ride.id) }
                        .padding(horizontal = Layout.Inset, vertical = 4.dp)
                        .heightIn(min = 44.dp),
                )
            }
        }
    }
}

/** One-time note that sharing is on by default; dismissed for good with the ×. */
@Composable
fun ContributeInfoCard() {
    Row(
        Modifier.card().testTag("contributeInfo"),
        verticalAlignment = Alignment.Top,
    ) {
        Icon(Icons.Filled.Info, null, tint = Palette.Ink, modifier = Modifier.size(18.dp))
        Spacer(Modifier.width(8.dp))
        Text(
            "Your anonymous jolt locations help map India’s potholes. Turn off anytime in Settings (Contribute toggle).",
            style = Type.Footnote, color = Palette.Ink, modifier = Modifier.weight(1f),
        )
        Icon(
            Icons.Filled.Close, "Dismiss", tint = Palette.Muted,
            modifier = Modifier.size(28.dp).clickable { Prefs.dismissContributeInfo() }.padding(4.dp),
        )
    }
}

private fun plural(n: Int, word: String) = if (n == 1) "1 $word" else "$n ${word}s"
