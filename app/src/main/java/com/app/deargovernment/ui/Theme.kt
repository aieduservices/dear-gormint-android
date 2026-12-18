package com.app.deargovernment.ui

import androidx.compose.ui.res.stringResource
import androidx.compose.ui.res.painterResource
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.RowScope
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Place
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.Typography
import androidx.compose.material3.lightColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.Font
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.app.deargovernment.R
import com.app.deargovernment.model.ImpactEvent
import com.app.deargovernment.model.RideSummary
import com.app.deargovernment.model.Severity
import java.text.NumberFormat
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

object Palette {
    val Canvas = Color(0xFFF2F3F5)
    val Paper = Color(0xFFFFFEFA)
    val Ink = Color(0xFF202124)
    val Muted = Color(0xFF565B66)
    val Line = Color(0x24202124)
    val Rec = Color(0xFFD93025)
}

fun Severity.tint(): Color = when (this) {
    Severity.MINOR -> Color(0xFFE8710A)
    Severity.MAJOR -> Color(0xFFD93025)
    Severity.SEVERE -> Color(0xFF8E24AA)
}

val Plex = FontFamily(
    Font(R.font.plex_regular, FontWeight.Normal),
    Font(R.font.plex_medium, FontWeight.Medium),
    Font(R.font.plex_bold, FontWeight.Bold),
)

object Type {
    private fun s(size: Int, w: FontWeight = FontWeight.Normal) = TextStyle(fontFamily = Plex, fontSize = size.sp, fontWeight = w)
    val LargeTitle = s(34, FontWeight.Medium)
    val Amount = s(34, FontWeight.Bold)
    val Title2 = s(22, FontWeight.Bold)
    val Title3 = s(20, FontWeight.Bold)
    val Headline = s(17, FontWeight.Medium)
    val HeadlineBold = s(17, FontWeight.Bold)
    val Body = s(17)
    val Sub = s(15)
    val SubMedium = s(15, FontWeight.Medium)
    val SubBold = s(15, FontWeight.Bold)
    val Footnote = s(13)
    val Caption = s(12)
    val CaptionBold = s(12, FontWeight.Bold)
}

object Layout {
    val Inset = 16.dp
    val Section = 24.dp
    val Item = 12.dp
    val Radius = 6.dp
}

@Composable
fun DearTheme(content: @Composable () -> Unit) {
    val base = Typography()
    MaterialTheme(
        colorScheme = lightColorScheme(
            primary = Palette.Ink,
            onPrimary = Color.White,
            secondary = Palette.Muted,
            background = Palette.Canvas,
            onBackground = Palette.Ink,
            surface = Palette.Paper,
            onSurface = Palette.Ink,
            surfaceContainer = Palette.Paper,
            secondaryContainer = Palette.Canvas,
            onSurfaceVariant = Palette.Muted,
            error = Palette.Rec,
        ),
        typography = Typography(
            titleLarge = base.titleLarge.copy(fontFamily = Plex),
            titleMedium = base.titleMedium.copy(fontFamily = Plex),
            titleSmall = base.titleSmall.copy(fontFamily = Plex),
            bodyLarge = base.bodyLarge.copy(fontFamily = Plex),
            bodyMedium = base.bodyMedium.copy(fontFamily = Plex),
            bodySmall = base.bodySmall.copy(fontFamily = Plex),
            labelLarge = base.labelLarge.copy(fontFamily = Plex),
            labelMedium = base.labelMedium.copy(fontFamily = Plex),
            labelSmall = base.labelSmall.copy(fontFamily = Plex),
            headlineSmall = base.headlineSmall.copy(fontFamily = Plex),
        ),
        content = content,
    )
}

object Fmt {
    private val inr = NumberFormat.getCurrencyInstance(Locale("en", "IN")).apply {
        maximumFractionDigits = 0
        minimumFractionDigits = 0
    }
    private val dateFmt = SimpleDateFormat("d MMM yyyy, h:mm a", Locale.getDefault())
    private val yearFmt = SimpleDateFormat("yyyy", Locale.US)

    @Synchronized
    fun rupees(amount: Int): String = inr.format(amount)

    fun distance(m: Double): String =
        if (m >= 1000) String.format(Locale.US, "%.1f km", m / 1000) else "${Math.round(m)} m"

    fun duration(seconds: Double): String {
        val total = maxOf(0L, Math.round(seconds))
        val h = total / 3600
        val m = (total % 3600) / 60
        val s = total % 60
        return if (h > 0) String.format(Locale.US, "%d:%02d:%02d", h, m, s) else String.format(Locale.US, "%02d:%02d", m, s)
    }

    @Synchronized
    fun date(epochMs: Long): String = dateFmt.format(Date(epochMs))

    @Synchronized
    fun reportId(r: RideSummary) = "BLR/${yearFmt.format(Date(r.startedAt))}/${r.id.take(6).uppercase()}"
}

fun Modifier.card(): Modifier = this
    .fillMaxWidth()
    .background(Palette.Paper, RoundedCornerShape(Layout.Radius))
    .border(1.dp, Palette.Line, RoundedCornerShape(Layout.Radius))
    .padding(Layout.Inset)

@Composable
fun Card(content: @Composable ColumnScope.() -> Unit) {
    Column(Modifier.card(), verticalArrangement = Arrangement.spacedBy(Layout.Item), content = content)
}

@Composable
fun Brand(title: String, subtitle: String? = null) {
    Column(verticalArrangement = Arrangement.spacedBy(20.dp)) {
        Column {
            Text(stringResource(R.string.app_name), style = Type.HeadlineBold, color = Palette.Ink)
            Text("Bengaluru", style = Type.Caption, color = Palette.Muted)
        }
        Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
            Text(title, style = Type.LargeTitle, color = Palette.Ink)
            if (subtitle != null) Text(subtitle, style = Type.Sub, color = Palette.Muted)
        }
    }
}

@Composable
fun ImpactCost(title: String, amount: Int) {
    Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
        Text(title, style = Type.CaptionBold, color = Palette.Muted)
        Text(Fmt.rupees(amount), style = Type.Amount, color = Palette.Ink, maxLines = 1, overflow = TextOverflow.Ellipsis)
    }
}

@Composable
fun RideRow(ride: RideSummary, modifier: Modifier = Modifier, trailing: @Composable RowScope.() -> Unit = {}) {
    Row(modifier.fillMaxWidth().padding(vertical = 6.dp), verticalAlignment = Alignment.CenterVertically) {
        Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(4.dp)) {
            Text(Fmt.date(ride.startedAt), style = Type.SubMedium, color = Palette.Ink)
            Text(
                "${Fmt.distance(ride.distanceMeters)} · ${Fmt.duration(ride.duration)} · ${ride.events.size} ${if (ride.events.size == 1) "impact" else "impacts"}",
                style = Type.Caption, color = Palette.Muted,
            )
        }
        Spacer(Modifier.width(Layout.Item))
        Text(Fmt.rupees(ride.total), style = Type.SubMedium, color = Palette.Ink)
        trailing()
    }
}

@Composable
fun MetricTile(title: String, value: String, modifier: Modifier = Modifier) {
    Column(
        modifier
            .background(Palette.Paper, RoundedCornerShape(Layout.Radius))
            .border(1.dp, Palette.Line, RoundedCornerShape(Layout.Radius))
            .padding(Layout.Inset),
        verticalArrangement = Arrangement.spacedBy(6.dp),
    ) {
        Text(title, style = Type.Caption, color = Palette.Muted)
        Text(value, style = Type.Title3, color = Palette.Ink, maxLines = 1)
    }
}

@Composable
fun ImpactRow(event: ImpactEvent, onPin: (() -> Unit)? = null) {
    Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
        Box(Modifier.width(28.dp), contentAlignment = Alignment.CenterStart) {
            Box(Modifier.size(12.dp).background(event.severity.tint(), CircleShape))
        }
        Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
            Text("${event.severity.title} impact", style = Type.SubMedium, color = Palette.Ink)
            Text("Score ${event.score} · ${Fmt.duration(event.elapsed)}", style = Type.Caption, color = Palette.Muted)
        }
        if (onPin != null) {
            IconButton(onClick = onPin, modifier = Modifier.size(40.dp)) {
                Icon(painterResource(R.drawable.ic_google_maps), "Open in Google Maps", tint = Color.Unspecified, modifier = Modifier.size(22.dp))
            }
        }
        Text(Fmt.rupees(event.severity.amount), style = Type.SubBold, color = Palette.Ink)
    }
}
