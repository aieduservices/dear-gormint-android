package com.app.deargovernment.ui

import com.app.deargovernment.R
import androidx.compose.ui.res.painterResource
import android.content.Context
import android.content.Intent
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import androidx.activity.compose.BackHandler
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.filled.Email
import androidx.compose.material.icons.filled.Place
import androidx.compose.material.icons.filled.Share
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TopAppBar
import androidx.compose.material3.TopAppBarDefaults
import androidx.compose.runtime.Composable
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
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.core.content.FileProvider
import com.app.deargovernment.data.RideStore
import com.app.deargovernment.model.ManualMark
import com.app.deargovernment.model.RateCard
import com.app.deargovernment.model.RideSummary
import com.app.deargovernment.model.Severity
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

private sealed interface MailUi {
    data object Loading : MailUi
    class Ready(val prepared: PreparedMail) : MailUi
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun RideDetailScreen(ride: RideSummary, onBack: () -> Unit, onDelete: () -> Unit) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    var confirmDelete by rememberSaveable { mutableStateOf(false) }
    var mail by remember { mutableStateOf<MailUi?>(null) }
    val scroll = rememberScrollState()
    var basemap by rememberSaveable { mutableStateOf(Basemap.STREETS) }
    var fullMap by rememberSaveable { mutableStateOf(false) }
    var cardZoom by rememberSaveable { mutableIntStateOf(MapView.MAX_ZOOM - 1) }

    if (fullMap) {
        BackHandler { fullMap = false }
        FullScreenRideMap(ride, basemap, { basemap = it }, zoomCap = cardZoom + 1, onClose = { fullMap = false })
    } else Scaffold(
        containerColor = Palette.Canvas,
        topBar = {
            TopAppBar(
                title = { Text("Ride Details", style = Type.Headline) },
                navigationIcon = { IconButton(onClick = onBack) { Icon(Icons.AutoMirrored.Filled.ArrowBack, "Back") } },
                actions = { TextButton(onClick = { confirmDelete = true }) { Text("Delete", color = Palette.Rec) } },
                colors = TopAppBarDefaults.topAppBarColors(containerColor = Palette.Canvas),
            )
        },
    ) { padding ->
        Column(
            Modifier.fillMaxSize().padding(padding).verticalScroll(scroll).padding(Layout.Inset),
            verticalArrangement = Arrangement.spacedBy(Layout.Section),
        ) {
            Card {
                Text("The bike’s fine. Thanks for asking.", style = Type.Title2, color = Palette.Ink)
                ImpactCost("THE BUMP BILL", ride.total)
                Text("Estimated from the bumps your phone recorded.", style = Type.Footnote, color = Palette.Muted)
                Text("Report ID ${Fmt.reportId(ride)}", style = Type.Caption, color = Palette.Muted)
            }
            Row(horizontalArrangement = Arrangement.spacedBy(Layout.Item)) {
                MetricTile("Distance", Fmt.distance(ride.distanceMeters), Modifier.weight(1f))
                MetricTile("Duration", Fmt.duration(ride.duration), Modifier.weight(1f))
                MetricTile("Jhatkas", "${ride.events.size}", Modifier.weight(1f))
            }
            Card {
                Text("Ride map", style = Type.Headline, color = Palette.Ink)
                if (RideMapRenderer.hasGeo(ride)) {
                    RideMapSection(ride, basemap, { basemap = it }, { cardZoom = it }, { fullMap = true })
                    Legend(ride.marks.isNotEmpty())
                    val route = remember(ride.id) { Maps.routeUrl(ride) }
                    val jolts = remember(ride.id) { Maps.joltsUrl(ride) }
                    val single = ride.route.firstOrNull()?.let { it.lat to it.lon }
                        ?: ride.events.firstOrNull { it.lat != null }?.let { it.lat!! to it.lon!! }
                    OutlinedButton(
                        onClick = {
                            if (route != null) Maps.openUrl(context, route) else single?.let { Maps.pin(context, it.first, it.second) }
                        },
                        modifier = Modifier.fillMaxWidth(),
                        shape = RoundedCornerShape(Layout.Radius),
                        border = BorderStroke(1.dp, Palette.Ink),
                    ) {
                        Icon(painterResource(R.drawable.ic_google_maps), null, tint = Color.Unspecified, modifier = Modifier.size(18.dp))
                        Text("  Open route in Google Maps", color = Palette.Ink, modifier = Modifier.weight(1f))
                    }
                    if (jolts != null) {
                        OutlinedButton(
                            onClick = { Maps.openUrl(context, jolts) },
                            modifier = Modifier.fillMaxWidth().testTag("openJolts"),
                            shape = RoundedCornerShape(Layout.Radius),
                            border = BorderStroke(1.dp, Palette.Ink),
                        ) {
                            Icon(painterResource(R.drawable.ic_google_maps), null, tint = Color.Unspecified, modifier = Modifier.size(18.dp))
                            Text("  Open jhatkas in Google Maps", color = Palette.Ink, modifier = Modifier.weight(1f))
                        }
                    }
                    Text("Map tiles © Esri. Exact route stays on this phone until you export it.", style = Type.Footnote, color = Palette.Muted)
                } else {
                    Column(
                        Modifier.fillMaxWidth().background(Palette.Canvas, RoundedCornerShape(Layout.Radius)).padding(24.dp),
                        horizontalAlignment = Alignment.CenterHorizontally,
                        verticalArrangement = Arrangement.spacedBy(6.dp),
                    ) {
                        Icon(Icons.Filled.Place, null, tint = Palette.Muted)
                        Text("No GPS route for this ride", style = Type.SubMedium, color = Palette.Ink)
                        Text(
                            "Turn on location before the next ride and the jhatkas will show up on the map.",
                            style = Type.Caption, color = Palette.Muted,
                        )
                    }
                }
            }
            Card {
                Text("Jolt intensity", style = Type.Headline, color = Palette.Ink)
                if (ride.events.isEmpty()) {
                    Text("Nothing to chart. Smooth ride, or a very good mount.", style = Type.Sub, color = Palette.Muted)
                } else {
                    JoltChart(ride)
                    Text("Score 0–100 per jhatka over ride time.", style = Type.Footnote, color = Palette.Muted)
                }
            }
            Card {
                Text("Where that number came from", style = Type.Headline, color = Palette.Ink)
                InvoiceLine("Minor impacts × ${ride.minorCount}", ride.minorCount * Severity.MINOR.amount)
                InvoiceLine("Major impacts × ${ride.majorCount}", ride.majorCount * Severity.MAJOR.amount)
                InvoiceLine("Severe impacts × ${ride.severeCount}", ride.severeCount * Severity.SEVERE.amount)
                if (ride.majorCount + ride.severeCount > 0) InvoiceLine("Bad stretch surcharge", RateCard.SURCHARGE)
                HorizontalDivider(color = Palette.Line)
                InvoiceLine("Estimated total", ride.total, bold = true)
            }
            if (ride.marks.isNotEmpty()) {
                Card {
                    Text("Marked potholes · ${ride.marks.size}", style = Type.Headline, color = Palette.Ink)
                    Row(Modifier.horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        ride.marks.forEach { m -> MarkThumb(ride, m) }
                    }
                }
            }
            Card {
                Text("Recorded jhatkas", style = Type.Headline, color = Palette.Ink)
                if (ride.events.isEmpty()) {
                    Text("No jhatkas recorded. Same route tomorrow?", style = Type.Sub, color = Palette.Muted)
                } else {
                    ride.events.forEachIndexed { i, e ->
                        val pin = if (e.lat != null && e.lon != null) ({ Maps.pin(context, e.lat, e.lon) }) else null
                        ImpactRow(e, pin)
                        if (i < ride.events.lastIndex) HorizontalDivider(color = Palette.Line)
                    }
                }
            }
            Card {
                Text("Share & Export", style = Type.Headline, color = Palette.Ink)
                Button(
                    onClick = {
                        mail = MailUi.Loading
                        scope.launch {
                            val prepared = withContext(Dispatchers.IO) { prepareMail(context, ride) }
                            mail = MailUi.Ready(prepared)
                        }
                    },
                    enabled = mail == null,
                    modifier = Modifier.fillMaxWidth().heightIn(min = 48.dp).testTag("sendMail"),
                    shape = RoundedCornerShape(Layout.Radius),
                    colors = ButtonDefaults.buttonColors(containerColor = Palette.Ink),
                ) {
                    Icon(Icons.Filled.Email, null)
                    Text("  Send mail to authorities", modifier = Modifier.weight(1f))
                }
                Text(
                    "We look up who maintains each road and draft the bump bill with the worst spots, map and CSVs attached.",
                    style = Type.Caption, color = Palette.Muted,
                )
                OutlinedButton(
                    onClick = { shareText(context, shareSummary(ride, context.getString(R.string.app_name))) },
                    modifier = Modifier.fillMaxWidth(),
                    shape = RoundedCornerShape(Layout.Radius),
                ) {
                    Icon(Icons.Filled.Share, null, tint = Palette.Ink)
                    Text("  Share Ride Summary", color = Palette.Ink, modifier = Modifier.weight(1f))
                }
                OutlinedButton(
                    onClick = { shareFile(context, ride.motionCsv, "Motion CSV") },
                    modifier = Modifier.fillMaxWidth(),
                    shape = RoundedCornerShape(Layout.Radius),
                ) { Text("Share Motion CSV", color = Palette.Ink, modifier = Modifier.weight(1f)) }
                OutlinedButton(
                    onClick = { shareFile(context, ride.locationCsv, "Location CSV") },
                    modifier = Modifier.fillMaxWidth(),
                    shape = RoundedCornerShape(Layout.Radius),
                ) { Text("Share Location CSV", color = Palette.Ink, modifier = Modifier.weight(1f)) }
            }
            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                Text("How impacts are measured", style = Type.SubMedium, color = Palette.Ink)
                Text(
                    "Phone sensors detect road impacts. Confirming a pothole requires a visual check. " +
                        "Detector ${ride.detectorVersion} recorded ${ride.motionSamples} motion samples and " +
                        "${ride.locationSamples} GPS samples.",
                    style = Type.Caption, color = Palette.Muted,
                )
            }
        }
    }

    when (val m = mail) {
        MailUi.Loading -> MailProgressDialog()
        is MailUi.Ready -> MailPreviewDialog(
            m.prepared,
            onSend = { mail = null; launchMail(context, m.prepared) },
            onDismiss = { mail = null },
        )
        null -> Unit
    }

    if (confirmDelete) {
        AlertDialog(
            onDismissRequest = { confirmDelete = false },
            title = { Text("Delete this ride and its raw CSV files?") },
            confirmButton = {
                TextButton(onClick = { confirmDelete = false; onDelete() }) { Text("Delete Ride", color = Palette.Rec) }
            },
            dismissButton = { TextButton(onClick = { confirmDelete = false }) { Text("Cancel") } },
            containerColor = Palette.Paper,
        )
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun Legend(marks: Boolean) {
    FlowRow(horizontalArrangement = Arrangement.spacedBy(12.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
        LegendDot(Green, "Start")
        LegendDot(Palette.Ink, "End")
        Severity.entries.forEach { LegendDot(it.tint(), it.title) }
        if (marks) LegendDot(Color(0xFF1A73E8), "Marked")
    }
}

@Composable
private fun LegendDot(color: Color, label: String) {
    Row(verticalAlignment = Alignment.CenterVertically) {
        Box(Modifier.size(8.dp).background(color, CircleShape))
        Spacer(Modifier.width(4.dp))
        Text(label, style = Type.Caption, color = Palette.Muted)
    }
}

@Composable
private fun MarkThumb(ride: RideSummary, m: ManualMark) {
    val context = LocalContext.current
    val bitmap by produceState<Bitmap?>(null, m.photo) {
        value = withContext(Dispatchers.IO) {
            m.photo?.let { RideStore.file(it) }?.takeIf { it.exists() }?.let { f ->
                runCatching { BitmapFactory.decodeFile(f.path, BitmapFactory.Options().apply { inSampleSize = 8 }) }.getOrNull()
            }
        }
    }
    Column(
        Modifier.width(96.dp).clickable(enabled = m.lat != null && m.lon != null) { Maps.pin(context, m.lat!!, m.lon!!) },
        verticalArrangement = Arrangement.spacedBy(4.dp),
    ) {
        Box(
            Modifier.size(96.dp).clip(RoundedCornerShape(Layout.Radius)).background(Palette.Canvas),
            contentAlignment = Alignment.Center,
        ) {
            val b = bitmap
            if (b != null) {
                Image(b.asImageBitmap(), "Marked pothole", contentScale = ContentScale.Crop, modifier = Modifier.fillMaxSize())
            } else {
                Icon(Icons.Filled.Place, null, tint = Color(0xFF1A73E8))
            }
        }
        Text(Fmt.duration((m.t - ride.startedAt) / 1000.0) + if (m.lat == null) " · no GPS" else "", style = Type.Caption, color = Palette.Muted)
    }
}

@Composable
private fun InvoiceLine(title: String, amount: Int, bold: Boolean = false) {
    val style = if (bold) Type.HeadlineBold else Type.Sub
    Row(Modifier.fillMaxWidth()) {
        Text(title, style = style, color = Palette.Ink, modifier = Modifier.weight(1f))
        Text(Fmt.rupees(amount), style = style.copy(fontWeight = if (bold) FontWeight.Bold else FontWeight.Normal), color = Palette.Ink)
    }
}

private fun shareSummary(r: RideSummary, appName: String) = """
    $appName · Ride Summary
    Report ID ${Fmt.reportId(r)}

    ${Fmt.distance(r.distanceMeters)} ridden · ${r.events.size} sensor-detected road impacts
    Estimated impact cost: ${Fmt.rupees(r.total)}

    The estimate uses $appName’s impact rates. Phone sensors detect road impacts. Confirming a pothole requires a visual check.
""".trimIndent()

private fun shareText(context: Context, text: String) {
    val send = Intent(Intent.ACTION_SEND).setType("text/plain").putExtra(Intent.EXTRA_TEXT, text)
    context.startActivity(Intent.createChooser(send, "Share ride summary"))
}

private fun shareFile(context: Context, relativePath: String, title: String) {
    val file = RideStore.file(relativePath)
    if (!file.exists()) return
    val uri = FileProvider.getUriForFile(context, "${context.packageName}.files", file)
    val send = Intent(Intent.ACTION_SEND)
        .setType("text/csv")
        .putExtra(Intent.EXTRA_STREAM, uri)
        .addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
    context.startActivity(Intent.createChooser(send, "Share $title"))
}
