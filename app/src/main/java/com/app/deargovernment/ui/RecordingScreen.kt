package com.app.deargovernment.ui

import com.app.deargovernment.R
import androidx.compose.ui.res.painterResource
import android.os.SystemClock
import android.widget.Toast
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.systemBarsPadding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Close
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.unit.dp
import androidx.core.content.FileProvider
import com.app.deargovernment.data.Outbox
import com.app.deargovernment.data.Prefs
import com.app.deargovernment.data.RideStore
import com.app.deargovernment.model.LiveSnapshot
import com.app.deargovernment.model.ManualMark
import com.app.deargovernment.record.RideRecorder
import kotlinx.coroutines.delay
import kotlin.math.abs

@OptIn(ExperimentalFoundationApi::class)
@Composable
fun RecordingScreen(
    live: LiveSnapshot?,
    marks: List<ManualMark>,
    saving: Boolean,
    onStop: () -> Unit,
    showContributeInfo: Boolean = false,
) {
    val context = LocalContext.current
    var confirm by rememberSaveable { mutableStateOf(false) }
    var showNavPrompt by rememberSaveable { mutableStateOf(true) }
    var pendingPhotoMark by rememberSaveable { mutableStateOf<String?>(null) }
    var nowMs by remember { mutableLongStateOf(SystemClock.elapsedRealtime()) }
    LaunchedEffect(Unit) {
        while (true) {
            nowMs = SystemClock.elapsedRealtime()
            delay(1000 - nowMs % 1000)
        }
    }
    val s = live ?: LiveSnapshot(startedAtElapsedMs = nowMs)
    val elapsed = (nowMs - s.startedAtElapsedMs) / 1000.0

    val camera = rememberLauncherForActivityResult(ActivityResultContracts.TakePicture()) { ok ->
        val id = pendingPhotoMark ?: return@rememberLauncherForActivityResult
        pendingPhotoMark = null
        val mark = RideRecorder.marks.value.firstOrNull { it.id == id } ?: return@rememberLauncherForActivityResult
        val file = mark.photo?.let { RideStore.file(it) }
        if (!ok) file?.delete()
        Outbox.submitMark(mark, if (ok) file else null, Prefs.contribute) { kept -> RideRecorder.setMarkPhoto(id, kept) }
        Toast.makeText(context, if (ok) "Pothole marked with photo" else "Pothole marked", Toast.LENGTH_SHORT).show()
    }
    val proceed = { id: String, withPhoto: Boolean ->
        val mark = RideRecorder.marks.value.firstOrNull { it.id == id }
        if (mark != null) {
            val file = mark.photo?.let { RideStore.file(it) }
            if (withPhoto && file != null) {
                try {
                    file.parentFile?.mkdirs()
                    pendingPhotoMark = id
                    camera.launch(FileProvider.getUriForFile(context, "${context.packageName}.files", file))
                } catch (e: Exception) {
                    pendingPhotoMark = null
                    Outbox.submitMark(mark, null, Prefs.contribute) { kept -> RideRecorder.setMarkPhoto(id, kept) }
                    Toast.makeText(context, "No camera app. Marked without photo.", Toast.LENGTH_SHORT).show()
                }
            } else {
                Outbox.submitMark(mark, null, Prefs.contribute)
                Toast.makeText(context, "Pothole marked", Toast.LENGTH_SHORT).show()
            }
        }
    }
    val markPothole = { withPhoto: Boolean ->
        proceed(RideRecorder.addMark(context, withPhoto).id, withPhoto)
    }

    Box(Modifier.fillMaxSize().background(Palette.Canvas).systemBarsPadding()) {
        Column(Modifier.fillMaxSize()) {
            Column(
                Modifier.weight(1f).verticalScroll(rememberScrollState()).padding(Layout.Inset),
                verticalArrangement = Arrangement.spacedBy(Layout.Section),
            ) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Box(Modifier.size(10.dp).background(Palette.Rec, CircleShape))
                    Spacer(Modifier.width(8.dp))
                    Text(if (s.calibrating) "CALIBRATING" else "RECORDING", style = Type.CaptionBold, color = Palette.Ink, modifier = Modifier.weight(1f))
                    Text(Fmt.duration(elapsed), style = Type.Headline, color = Palette.Ink)
                }
                if (showNavPrompt) {
                    Card {
                        Row(verticalAlignment = Alignment.Top) {
                            Text(
                                "Navigate with Google Maps while we count the jhatkas",
                                style = Type.SubMedium, color = Palette.Ink, modifier = Modifier.weight(1f),
                            )
                            IconButton(onClick = { showNavPrompt = false }, modifier = Modifier.size(32.dp)) {
                                Icon(Icons.Filled.Close, "Dismiss", tint = Palette.Muted, modifier = Modifier.size(18.dp))
                            }
                        }
                        Text("Recording keeps going in the background.", style = Type.Caption, color = Palette.Muted)
                        Button(
                            onClick = { showNavPrompt = false; Maps.open(context, s.lat, s.lon) },
                            modifier = Modifier.fillMaxWidth(),
                            shape = RoundedCornerShape(Layout.Radius),
                            colors = ButtonDefaults.buttonColors(containerColor = Palette.Ink),
                        ) {
                            Icon(painterResource(R.drawable.ic_google_maps), null, tint = Color.Unspecified, modifier = Modifier.size(18.dp))
                            Spacer(Modifier.width(8.dp))
                            Text("Open Google Maps", color = Color.White)
                        }
                    }
                }
                MapsLocationRow {
                    if (s.lat != null) s.lat to s.lon else RideRecorder.lastKnown(context).let { it?.latitude to it?.longitude }
                }
                if (showContributeInfo) ContributeInfoCard()
                Card {
                    ImpactCost("THE BUMP BILL", s.total)
                    Text("My lower back is also keeping count.", style = Type.Footnote, color = Palette.Muted)
                }
                Row(horizontalArrangement = Arrangement.spacedBy(Layout.Item)) {
                    MetricTile("Distance", Fmt.distance(s.distanceMeters), Modifier.weight(1f))
                    MetricTile("Jhatkas", "${s.events.size}", Modifier.weight(1f).testTag("jolts"))
                    MetricTile("Marked", "${marks.size}", Modifier.weight(1f).testTag("marked"))
                }
                Card {
                    Row {
                        Text("Sensor health", style = Type.SubMedium, color = Palette.Ink, modifier = Modifier.weight(1f))
                        val hz = Math.round(s.sampleRate).toInt()
                        Text("$hz Hz", style = Type.Sub, color = if (hz in 70..130) Palette.Ink else Palette.Rec)
                    }
                    LinearProgressIndicator(
                        progress = { (abs(s.verticalAccel) / 15.0).coerceIn(0.0, 1.0).toFloat() },
                        modifier = Modifier.fillMaxWidth(),
                        color = Palette.Ink,
                        trackColor = Palette.Line,
                    )
                    Row {
                        Text(s.gpsStatus, style = Type.Caption, color = Palette.Muted, modifier = Modifier.weight(1f))
                        s.locationAccuracy?.let { Text("±${Math.round(it)} m", style = Type.Caption, color = Palette.Muted) }
                    }
                    Text(
                        "Low-power mode: sensor batching" + (if (s.gpsEco) " · GPS eco while stopped" else "") +
                            ". Lock the phone — recording continues.",
                        style = Type.Caption, color = Palette.Muted,
                    )
                    if (s.calibrating) Text("Stay still for 3 seconds. Idling is fine.", style = Type.Caption, color = Palette.Ink)
                }
                if (s.events.isNotEmpty()) {
                    Column(verticalArrangement = Arrangement.spacedBy(Layout.Item)) {
                        Text("Recent jhatkas", style = Type.Headline, color = Palette.Ink)
                        s.events.takeLast(3).asReversed().forEach { e ->
                            Box(Modifier.card()) { ImpactRow(e) }
                        }
                    }
                }
            }
            Column(
                Modifier.fillMaxWidth().background(Palette.Paper).padding(Layout.Inset),
                horizontalAlignment = Alignment.CenterHorizontally,
                verticalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                Row(
                    Modifier
                        .fillMaxWidth()
                        .heightIn(min = 52.dp)
                        .border(2.dp, Palette.Rec, RoundedCornerShape(Layout.Radius))
                        .combinedClickable(
                            enabled = !saving,
                            onClick = { markPothole(true) },
                            onLongClick = { markPothole(false) },
                        )
                        .padding(horizontal = 16.dp)
                        .testTag("mark"),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.Center,
                ) {
                    Text("Mark pothole 📷", style = Type.HeadlineBold, color = Palette.Rec)
                    if (marks.isNotEmpty()) Text("  · ${marks.size} marked", style = Type.Sub, color = Palette.Rec)
                }
                Text(
                    "Mark without photo",
                    style = Type.Footnote,
                    color = Palette.Muted,
                    modifier = Modifier.clickable(enabled = !saving) { markPothole(false) }.padding(4.dp).testTag("markNoPhoto"),
                )
                Button(
                    onClick = { confirm = true },
                    enabled = !saving,
                    modifier = Modifier.fillMaxWidth().heightIn(min = 48.dp).testTag("stop"),
                    shape = RoundedCornerShape(Layout.Radius),
                    colors = ButtonDefaults.buttonColors(containerColor = Palette.Ink),
                ) { Text("Stop Ride", style = Type.Headline, color = Color.White) }
                Text("Use the phone only when stopped.", style = Type.Footnote, color = Palette.Muted)
            }
        }

        if (saving) {
            Box(Modifier.fillMaxSize().background(Color.Black.copy(alpha = 0.7f)), contentAlignment = Alignment.Center) {
                Column(
                    Modifier.background(Palette.Paper, RoundedCornerShape(Layout.Radius)).padding(24.dp),
                    horizontalAlignment = Alignment.CenterHorizontally,
                    verticalArrangement = Arrangement.spacedBy(12.dp),
                ) {
                    CircularProgressIndicator(color = Palette.Ink)
                    Text("Saving ride…", style = Type.Sub, color = Palette.Ink)
                }
            }
        }
    }

    if (confirm) {
        AlertDialog(
            onDismissRequest = { confirm = false },
            title = { Text("Stop and save this ride?") },
            confirmButton = {
                TextButton(onClick = { confirm = false; onStop() }) { Text("Stop Ride", color = Palette.Rec) }
            },
            dismissButton = { TextButton(onClick = { confirm = false }) { Text("Keep Recording") } },
            containerColor = Palette.Paper,
        )
    }
}
