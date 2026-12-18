package com.app.deargovernment.ui

import android.Manifest
import android.app.Activity
import android.content.Intent
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.net.Uri
import android.provider.Settings
import android.widget.Toast
import androidx.activity.compose.BackHandler
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.automirrored.filled.KeyboardArrowRight
import androidx.compose.material.icons.filled.Email
import androidx.compose.material.icons.filled.Place
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.OutlinedTextFieldDefaults
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TopAppBar
import androidx.compose.material3.TopAppBarDefaults
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.core.content.FileProvider
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.app.deargovernment.R
import com.app.deargovernment.data.Api
import com.app.deargovernment.data.Outbox
import com.app.deargovernment.data.Prefs
import com.app.deargovernment.data.ReportStore
import com.app.deargovernment.data.RideStore
import com.app.deargovernment.model.PotholeReport
import com.app.deargovernment.model.Severity
import com.app.deargovernment.record.LocationFix
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.util.Locale
import java.util.UUID

private enum class Fix { LOCATING, READY, DENIED, OFF, FAILED }

private sealed interface ReportMail {
    data object Loading : ReportMail
    class Ready(val prepared: PreparedMail) : ReportMail
}

private const val NOTE_MAX = 280
private const val NOT_CONFIGURED = "Backend not configured in this build."

private fun backendReady() = Api.BASE_URL.isNotBlank()

/** Report a pothole without a ride: one location fix, optional photo/note, upload and/or mail the authority. */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun ReportScreen(onClose: () -> Unit) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val id = rememberSaveable { UUID.randomUUID().toString() }
    val t = rememberSaveable { System.currentTimeMillis() }
    var lat by rememberSaveable { mutableStateOf<Double?>(null) }
    var lon by rememberSaveable { mutableStateOf<Double?>(null) }
    var fix by rememberSaveable { mutableStateOf(Fix.LOCATING) }
    var attempt by rememberSaveable { mutableIntStateOf(0) }
    var asked by rememberSaveable { mutableStateOf(false) }
    var hasPhoto by rememberSaveable { mutableStateOf(false) }
    var photoVersion by rememberSaveable { mutableIntStateOf(0) }
    var note by rememberSaveable { mutableStateOf("") }
    var severity by rememberSaveable { mutableStateOf(Severity.MAJOR) }
    var mail by remember { mutableStateOf<ReportMail?>(null) }
    var info by rememberSaveable { mutableStateOf<String?>(null) }
    val reports by ReportStore.reports.collectAsStateWithLifecycle()
    val saved = reports.firstOrNull { it.id == id }
    val photoPath = "marks/$id.jpg"
    val shotPath = "marks/$id.shot.jpg"

    val permission = rememberLauncherForActivityResult(ActivityResultContracts.RequestMultiplePermissions()) { attempt++ }
    LaunchedEffect(attempt) {
        if (lat != null) return@LaunchedEffect
        fix = when (locationState(context)) {
            LocState.DENIED -> {
                if (!asked) {
                    asked = true
                    Prefs.locationAsked = true
                    permission.launch(arrayOf(Manifest.permission.ACCESS_FINE_LOCATION, Manifest.permission.ACCESS_COARSE_LOCATION))
                    Fix.LOCATING
                } else {
                    Fix.DENIED
                }
            }
            LocState.OFF -> Fix.OFF
            LocState.ENABLED -> {
                fix = Fix.LOCATING
                val l = LocationFix.current(context)
                if (l != null) {
                    lat = l.latitude
                    lon = l.longitude
                    Fix.READY
                } else {
                    Fix.FAILED
                }
            }
        }
    }

    val camera = rememberLauncherForActivityResult(ActivityResultContracts.TakePicture()) { ok ->
        val shot = RideStore.file(shotPath)
        if (!ok) {
            shot.delete()
            return@rememberLauncherForActivityResult
        }
        scope.launch {
            val kept = withContext(Dispatchers.IO) {
                Outbox.shrinkPhoto(shot) && shot.renameTo(RideStore.file(photoPath).also { it.delete() })
            }
            shot.delete()
            if (kept) {
                hasPhoto = true
                photoVersion++
            } else {
                Toast.makeText(context, "Couldn’t read that photo", Toast.LENGTH_SHORT).show()
            }
        }
    }

    fun current(): PotholeReport? {
        val la = lat ?: return null
        val lo = lon ?: return null
        return PotholeReport(
            id, t, la, lo, note.trim(), severity, if (hasPhoto) photoPath else null,
            queued = saved?.queued ?: false, uploaded = saved?.uploaded ?: false,
        )
    }

    val close = {
        if (saved != null) {
            val photo = if (hasPhoto) photoPath else null
            ReportStore.update(id) { it.copy(note = note.trim(), severity = severity, photo = photo) }
        } else if (hasPhoto) {
            RideStore.file(photoPath).delete()
        }
        onClose()
    }
    BackHandler(onBack = close)

    Scaffold(
        containerColor = Palette.Canvas,
        topBar = {
            TopAppBar(
                title = { Text("Report a pothole", style = Type.Headline) },
                navigationIcon = { IconButton(onClick = close) { Icon(Icons.AutoMirrored.Filled.ArrowBack, "Back") } },
                colors = TopAppBarDefaults.topAppBarColors(containerColor = Palette.Canvas),
            )
        },
    ) { padding ->
        Column(
            Modifier.fillMaxSize().padding(padding).imePadding().verticalScroll(rememberScrollState()).padding(Layout.Inset),
            verticalArrangement = Arrangement.spacedBy(Layout.Section),
        ) {
            Card {
                Text("Location", style = Type.Headline, color = Palette.Ink)
                when (fix) {
                    Fix.LOCATING -> Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                        CircularProgressIndicator(color = Palette.Ink, modifier = Modifier.size(20.dp), strokeWidth = 2.dp)
                        Text("Getting your location…", style = Type.Sub, color = Palette.Ink, modifier = Modifier.testTag("locating"))
                    }
                    Fix.READY -> {
                        val la = lat ?: 0.0
                        val lo = lon ?: 0.0
                        Text(String.format(Locale.US, "%.5f, %.5f", la, lo), style = Type.SubMedium, color = Palette.Ink, modifier = Modifier.testTag("reportLocation"))
                        OutlinedButton(
                            onClick = { Maps.pin(context, la, lo) },
                            modifier = Modifier.fillMaxWidth(),
                            shape = RoundedCornerShape(Layout.Radius),
                            border = BorderStroke(1.dp, Palette.Ink),
                        ) {
                            Icon(painterResource(R.drawable.ic_google_maps), null, tint = Color.Unspecified, modifier = Modifier.size(18.dp))
                            Text("  Open in Google Maps", color = Palette.Ink, modifier = Modifier.weight(1f))
                        }
                    }
                    Fix.DENIED -> {
                        Text("Location permission is needed to pin the pothole.", style = Type.Sub, color = Palette.Rec)
                        TextButton(onClick = {
                            val activity = context as? Activity
                            val blocked = activity != null && !activity.shouldShowRequestPermissionRationale(Manifest.permission.ACCESS_FINE_LOCATION)
                            if (blocked) {
                                runCatching {
                                    context.startActivity(
                                        Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS, Uri.fromParts("package", context.packageName, null)),
                                    )
                                }
                            } else {
                                permission.launch(arrayOf(Manifest.permission.ACCESS_FINE_LOCATION, Manifest.permission.ACCESS_COARSE_LOCATION))
                            }
                        }) { Text("Allow location", color = Palette.Ink) }
                        TextButton(onClick = { attempt++ }) { Text("Try again", color = Palette.Ink) }
                    }
                    Fix.OFF -> {
                        Text("Location is turned off.", style = Type.Sub, color = Palette.Rec)
                        Row {
                            TextButton(onClick = { runCatching { context.startActivity(Intent(Settings.ACTION_LOCATION_SOURCE_SETTINGS)) } }) {
                                Text("Turn on location", color = Palette.Ink)
                            }
                            TextButton(onClick = { attempt++ }) { Text("Try again", color = Palette.Ink) }
                        }
                    }
                    Fix.FAILED -> {
                        Text("Couldn’t get a location fix. Step outside or near a window and try again.", style = Type.Sub, color = Palette.Rec)
                        TextButton(onClick = { attempt++ }) { Text("Try again", color = Palette.Ink) }
                    }
                }
            }

            Card {
                Text("Photo", style = Type.Headline, color = Palette.Ink)
                if (hasPhoto) PhotoThumb(photoPath, 160.dp, photoVersion)
                OutlinedButton(
                    onClick = {
                        try {
                            val shot = RideStore.file(shotPath).apply { parentFile?.mkdirs() }
                            camera.launch(FileProvider.getUriForFile(context, "${context.packageName}.files", shot))
                        } catch (e: Exception) {
                            Toast.makeText(context, "No camera app found", Toast.LENGTH_SHORT).show()
                        }
                    },
                    modifier = Modifier.fillMaxWidth().testTag("takePhoto"),
                    shape = RoundedCornerShape(Layout.Radius),
                    border = BorderStroke(1.dp, Palette.Ink),
                ) { Text(if (hasPhoto) "Retake photo 📷" else "Take photo 📷", color = Palette.Ink) }
                Text("Optional, but a photo makes the complaint hard to ignore.", style = Type.Caption, color = Palette.Muted)
            }

            Card {
                Text("Details", style = Type.Headline, color = Palette.Ink)
                Text("Severity", style = Type.CaptionBold, color = Palette.Muted)
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    Severity.entries.forEach { s ->
                        val selected = s == severity
                        Box(
                            Modifier
                                .weight(1f)
                                .heightIn(min = 44.dp)
                                .background(if (selected) s.tint() else Palette.Paper, RoundedCornerShape(Layout.Radius))
                                .border(1.dp, if (selected) s.tint() else Palette.Line, RoundedCornerShape(Layout.Radius))
                                .clickable { severity = s }
                                .testTag("severity${s.title}"),
                            contentAlignment = Alignment.Center,
                        ) { Text(s.title, style = Type.SubMedium, color = if (selected) Color.White else Palette.Ink) }
                    }
                }
                OutlinedTextField(
                    value = note,
                    onValueChange = { note = it.take(NOTE_MAX) },
                    modifier = Modifier.fillMaxWidth().testTag("note"),
                    label = { Text("Note (optional)") },
                    placeholder = { Text("e.g. deep pothole in the left lane near the bus stop") },
                    supportingText = { Text("${note.length}/$NOTE_MAX") },
                    maxLines = 4,
                    colors = OutlinedTextFieldDefaults.colors(focusedBorderColor = Palette.Ink, focusedLabelColor = Palette.Ink, cursorColor = Palette.Ink),
                )
            }

            Card {
                val ready = fix == Fix.READY
                val uploadText = when {
                    saved?.uploaded == true -> "Uploaded to the pothole map ✓"
                    saved?.queued == true -> "Queued — uploads when online"
                    else -> "Upload to pothole map (public, anonymous)"
                }
                Button(
                    onClick = {
                        val r = current() ?: return@Button
                        if (!backendReady()) {
                            info = NOT_CONFIGURED
                            return@Button
                        }
                        val queued = r.copy(queued = true)
                        ReportStore.upsert(queued)
                        Outbox.submitReport(queued)
                        Toast.makeText(context, "Uploading to the public pothole map", Toast.LENGTH_SHORT).show()
                    },
                    enabled = ready && saved?.queued != true && saved?.uploaded != true,
                    modifier = Modifier.fillMaxWidth().heightIn(min = 48.dp).testTag("upload"),
                    shape = RoundedCornerShape(Layout.Radius),
                    colors = ButtonDefaults.buttonColors(containerColor = Palette.Ink),
                ) { Text(uploadText, modifier = Modifier.weight(1f)) }
                Text(
                    "Shows the location, photo, note and severity on ${Api.MAP_URL}, tagged only with a random install ID. " +
                        "Uploads even if Contribute is off.",
                    style = Type.Caption, color = Palette.Muted,
                )
                OutlinedButton(
                    onClick = {
                        val r = current() ?: return@OutlinedButton
                        ReportStore.upsert(r)
                        mail = ReportMail.Loading
                        scope.launch {
                            val prepared = withContext(Dispatchers.IO) { prepareReportMail(context, r) }
                            mail = ReportMail.Ready(prepared)
                        }
                    },
                    enabled = ready && mail == null,
                    modifier = Modifier.fillMaxWidth().heightIn(min = 48.dp).testTag("sendAuthority"),
                    shape = RoundedCornerShape(Layout.Radius),
                    border = BorderStroke(1.dp, Palette.Ink),
                ) {
                    Icon(Icons.Filled.Email, null, tint = Palette.Ink)
                    Text("  Send to authority", color = Palette.Ink, modifier = Modifier.weight(1f))
                }
                Text("We look up who maintains this road and draft a short complaint with the photo attached.", style = Type.Caption, color = Palette.Muted)
                if (!backendReady()) Text(NOT_CONFIGURED, style = Type.Caption, color = Palette.Rec, modifier = Modifier.testTag("noBackend"))
            }
        }
    }

    ReportMailDialogs(mail, onDone = { mail = null })
    info?.let { InfoDialog(it) { info = null } }
}

@Composable
private fun ReportMailDialogs(mail: ReportMail?, onDone: () -> Unit) {
    val context = LocalContext.current
    when (mail) {
        ReportMail.Loading -> MailProgressDialog()
        is ReportMail.Ready -> MailPreviewDialog(
            mail.prepared,
            onSend = { onDone(); launchMail(context, mail.prepared) },
            onDismiss = onDone,
        )
        null -> Unit
    }
}

@Composable
private fun InfoDialog(text: String, onDismiss: () -> Unit) {
    AlertDialog(
        onDismissRequest = onDismiss,
        text = { Text(text) },
        confirmButton = { TextButton(onClick = onDismiss) { Text("OK", color = Palette.Ink) } },
        containerColor = Palette.Paper,
    )
}

@Composable
fun PhotoThumb(path: String?, size: Dp, version: Int = 0) {
    val bitmap by produceState<Bitmap?>(null, path, version) {
        value = withContext(Dispatchers.IO) {
            path?.let { RideStore.file(it) }?.takeIf { it.exists() }?.let { f ->
                runCatching { BitmapFactory.decodeFile(f.path, BitmapFactory.Options().apply { inSampleSize = if (size > 100.dp) 2 else 8 }) }.getOrNull()
            }
        }
    }
    Box(Modifier.size(size).clip(RoundedCornerShape(Layout.Radius)).background(Palette.Canvas), contentAlignment = Alignment.Center) {
        val b = bitmap
        if (b != null) {
            Image(b.asImageBitmap(), "Pothole photo", contentScale = ContentScale.Crop, modifier = Modifier.fillMaxSize())
        } else {
            Icon(Icons.Filled.Place, null, tint = Color(0xFF1A73E8))
        }
    }
}

/** "My reports" list with per-report actions; shown on Home and History when there are reports. */
@Composable
fun MyReportsCard(reports: List<PotholeReport>, limit: Int = Int.MAX_VALUE) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    var selected by rememberSaveable { mutableStateOf<String?>(null) }
    var mail by remember { mutableStateOf<ReportMail?>(null) }
    var info by rememberSaveable { mutableStateOf<String?>(null) }
    Card {
        Text("My reports · ${reports.size}", style = Type.Headline, color = Palette.Ink)
        val shown = reports.take(limit)
        Column {
            shown.forEachIndexed { i, r ->
                Row(
                    Modifier.fillMaxWidth().heightIn(min = 56.dp).clickable { selected = r.id }.padding(vertical = 6.dp).testTag("report"),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    PhotoThumb(r.photo, 48.dp)
                    Spacer(Modifier.width(Layout.Item))
                    Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
                        Text(Fmt.date(r.t), style = Type.SubMedium, color = Palette.Ink)
                        Text(
                            "${r.severity.title} · " + when {
                                r.uploaded -> "Uploaded ✓"
                                r.queued -> "Queued"
                                else -> "Not uploaded"
                            },
                            style = Type.Caption, color = if (r.uploaded) Green else Palette.Muted,
                        )
                        if (r.note.isNotBlank()) Text(r.note, style = Type.Caption, color = Palette.Muted, maxLines = 1)
                    }
                    Icon(Icons.AutoMirrored.Filled.KeyboardArrowRight, null, tint = Palette.Muted)
                }
                if (i < shown.lastIndex) HorizontalDivider(color = Palette.Line)
            }
        }
        if (reports.size > shown.size) Text("See all in History", style = Type.Footnote, color = Palette.Muted)
    }

    val r = selected?.let { id -> reports.firstOrNull { it.id == id } }
    if (r != null) {
        AlertDialog(
            onDismissRequest = { selected = null },
            title = { Text("Pothole · ${Fmt.date(r.t)}", style = Type.Headline) },
            text = {
                Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
                    Text(String.format(Locale.US, "%.5f, %.5f · %s", r.lat, r.lon, r.severity.title), style = Type.Footnote, color = Palette.Ink)
                    if (r.note.isNotBlank()) Text(r.note, style = Type.Footnote, color = Palette.Muted)
                    TextButton(onClick = { selected = null; Maps.pin(context, r.lat, r.lon) }) {
                        Icon(painterResource(R.drawable.ic_google_maps), null, tint = Color.Unspecified, modifier = Modifier.size(18.dp))
                        Text("  Open in Google Maps", color = Palette.Ink, modifier = Modifier.weight(1f))
                    }
                    TextButton(onClick = {
                        selected = null
                        mail = ReportMail.Loading
                        scope.launch {
                            val prepared = withContext(Dispatchers.IO) { prepareReportMail(context, r) }
                            mail = ReportMail.Ready(prepared)
                        }
                    }) {
                        Icon(Icons.Filled.Email, null, tint = Palette.Ink, modifier = Modifier.size(18.dp))
                        Text("  Send to authority", color = Palette.Ink, modifier = Modifier.weight(1f))
                    }
                    if (!r.uploaded && !r.queued) {
                        TextButton(onClick = {
                            selected = null
                            if (!backendReady()) {
                                info = NOT_CONFIGURED
                            } else {
                                val queued = r.copy(queued = true)
                                ReportStore.upsert(queued)
                                Outbox.submitReport(queued)
                            }
                        }) { Text("Upload to pothole map (public, anonymous)", color = Palette.Ink, modifier = Modifier.weight(1f)) }
                    }
                    TextButton(onClick = { selected = null; ReportStore.delete(r.id) }) {
                        Text("Delete", color = Palette.Rec, modifier = Modifier.weight(1f))
                    }
                }
            },
            confirmButton = { TextButton(onClick = { selected = null }) { Text("Close", color = Palette.Muted) } },
            containerColor = Palette.Paper,
        )
    }
    ReportMailDialogs(mail, onDone = { mail = null })
    info?.let { InfoDialog(it) { info = null } }
}
