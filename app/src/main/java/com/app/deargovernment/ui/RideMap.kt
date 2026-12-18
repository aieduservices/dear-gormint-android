package com.app.deargovernment.ui

import android.content.Context
import android.graphics.Bitmap
import android.graphics.Paint
import android.graphics.Path
import android.graphics.RectF
import android.graphics.Typeface
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.systemBarsPadding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Close
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.clipToBounds
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.drawscope.drawIntoCanvas
import androidx.compose.ui.graphics.nativeCanvas
import androidx.compose.ui.graphics.toArgb
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.unit.dp
import androidx.core.content.res.ResourcesCompat
import com.app.deargovernment.R
import com.app.deargovernment.data.Api
import com.app.deargovernment.data.RideStore
import com.app.deargovernment.model.RideSummary
import com.app.deargovernment.model.Severity
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.io.File
import java.io.FileOutputStream
import kotlin.math.hypot
import kotlin.math.max

/**
 * Draws the ride (route, jolts, marks) in Web Mercator over Esri raster tiles when available, else on a
 * plain grid. Shared by the screen and the email PNG.
 */
object RideMapRenderer {
    private val NICE = intArrayOf(10, 20, 50, 100, 200, 500, 1000, 2000, 5000, 10_000, 20_000, 50_000, 100_000)
    private const val WHITE = 0xFFFFFFFF.toInt()
    val MARK = 0xFF1A73E8.toInt()

    fun hasGeo(ride: RideSummary) =
        ride.route.isNotEmpty() || ride.events.any { it.lat != null } || ride.marks.any { it.lat != null }

    fun typeface(context: Context): Typeface? = runCatching { ResourcesCompat.getFont(context, R.font.plex_medium) }.getOrNull()

    /** Tile size on screen: 256 px at 2× density so labels stay readable. */
    fun tilePx(density: Float) = max(256f, 128f * density)

    fun draw(
        c: android.graphics.Canvas,
        w: Float,
        h: Float,
        density: Float,
        ride: RideSummary,
        v: MapView?,
        tiles: Map<Pair<Int, Int>, Bitmap>,
        tf: Typeface?,
    ) {
        fun dp(x: Float) = x * density
        val paint = Paint(Paint.ANTI_ALIAS_FLAG)
        val text = Paint(Paint.ANTI_ALIAS_FLAG).apply { typeface = tf; textSize = dp(11f); color = Palette.Ink.toArgb() }
        val halo = Paint(text).apply { style = Paint.Style.STROKE; strokeWidth = dp(3f); color = WHITE }
        c.drawColor(Palette.Paper.toArgb())

        paint.color = 0x12202124
        paint.strokeWidth = dp(1f)
        val cell = dp(32f)
        var gx = cell
        while (gx < w) { c.drawLine(gx, 0f, gx, h, paint); gx += cell }
        var gy = cell
        while (gy < h) { c.drawLine(0f, gy, w, gy, paint); gy += cell }
        if (v == null) return

        val tilePaint = Paint(Paint.FILTER_BITMAP_FLAG)
        val dst = RectF()
        tiles.forEach { (k, bmp) ->
            val l = v.tileLeft(k.first); val t = v.tileTop(k.second)
            dst.set(l, t, l + v.tilePx + 0.5f, t + v.tilePx + 0.5f)
            c.drawBitmap(bmp, null, dst, tilePaint)
        }

        if (ride.route.size >= 2) {
            val path = Path()
            ride.route.forEachIndexed { i, p -> if (i == 0) path.moveTo(v.x(p.lon), v.y(p.lat)) else path.lineTo(v.x(p.lon), v.y(p.lat)) }
            paint.style = Paint.Style.STROKE
            paint.strokeCap = Paint.Cap.ROUND
            paint.strokeJoin = Paint.Join.ROUND
            paint.color = WHITE
            paint.strokeWidth = dp(7f)
            c.drawPath(path, paint)
            paint.color = Palette.Ink.toArgb()
            paint.strokeWidth = dp(4f)
            c.drawPath(path, paint)
        }

        paint.style = Paint.Style.FILL
        ride.events.filter { it.lat != null && it.lon != null }.sortedBy { it.score }.forEach { e ->
            val r = dp(4f + 6f * e.score.coerceIn(0, 100) / 100f)
            paint.color = WHITE
            c.drawCircle(v.x(e.lon!!), v.y(e.lat!!), r + dp(2f), paint)
            paint.color = e.severity.tint().toArgb()
            c.drawCircle(v.x(e.lon), v.y(e.lat), r, paint)
        }
        ride.marks.filter { it.lat != null && it.lon != null }.forEach { m ->
            val px = v.x(m.lon!!); val py = v.y(m.lat!!)
            val s = dp(7f)
            val d = Path().apply { moveTo(px, py - s); lineTo(px + s, py); lineTo(px, py + s); lineTo(px - s, py); close() }
            paint.color = WHITE
            c.save(); c.scale(1.35f, 1.35f, px, py); c.drawPath(d, paint); c.restore()
            paint.color = MARK
            c.drawPath(d, paint)
        }

        fun label(s: String, x: Float, y: Float, color: Int, align: Paint.Align = Paint.Align.LEFT) {
            text.textAlign = align; halo.textAlign = align
            text.color = color
            c.drawText(s, x, y, halo)
            c.drawText(s, x, y, text)
        }
        fun endpoint(lat: Double, lon: Double, color: Int, name: String) {
            paint.color = WHITE
            c.drawCircle(v.x(lon), v.y(lat), dp(8f), paint)
            paint.color = color
            c.drawCircle(v.x(lon), v.y(lat), dp(6f), paint)
            val tx = (v.x(lon) + dp(10f)).coerceAtMost(w - text.measureText(name) - dp(4f))
            label(name, tx, v.y(lat) - dp(8f), color)
        }
        val first = ride.route.firstOrNull()
        val last = ride.route.lastOrNull()
        if (first != null && last != null) {
            if (ride.route.size > 1) endpoint(last.lat, last.lon, Palette.Ink.toArgb(), "End")
            endpoint(first.lat, first.lon, Green.toArgb(), "Start")
        }

        val chip = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = 0xE6FFFFFF.toInt() }
        val nx = w - dp(22f); val ny = dp(14f)
        c.drawRoundRect(nx - dp(13f), ny - dp(6f), nx + dp(13f), ny + dp(36f), dp(6f), dp(6f), chip)
        val arrow = Path().apply { moveTo(nx, ny); lineTo(nx + dp(7f), ny + dp(16f)); lineTo(nx, ny + dp(12f)); lineTo(nx - dp(7f), ny + dp(16f)); close() }
        paint.color = Palette.Ink.toArgb()
        c.drawPath(arrow, paint)
        text.color = Palette.Ink.toArgb()
        text.textAlign = Paint.Align.CENTER
        c.drawText("N", nx, ny + dp(30f), text)

        val metersPerPx = v.metersPerPx(v.lat(h / 2))
        val meters = NICE.lastOrNull { it / metersPerPx <= w * 0.3 } ?: NICE.first()
        val bar = (meters / metersPerPx).toFloat()
        val bx = dp(14f); val by = h - dp(12f)
        c.drawRoundRect(bx - dp(6f), by - dp(24f), bx + max(bar, dp(40f)) + dp(6f), by + dp(6f), dp(6f), dp(6f), chip)
        paint.strokeWidth = dp(2f)
        paint.style = Paint.Style.STROKE
        c.drawLine(bx, by, bx + bar, by, paint)
        c.drawLine(bx, by - dp(5f), bx, by, paint)
        c.drawLine(bx + bar, by - dp(5f), bx + bar, by, paint)
        paint.style = Paint.Style.FILL
        text.textAlign = Paint.Align.LEFT
        c.drawText(if (meters >= 1000) "${meters / 1000} km" else "$meters m", bx, by - dp(8f), text)

        if (tiles.isNotEmpty()) {
            val small = Paint(text).apply { textSize = dp(9f); textAlign = Paint.Align.RIGHT; color = Palette.Muted.toArgb() }
            val tw = small.measureText("© Esri")
            c.drawRect(w - tw - dp(8f), h - dp(14f), w, h, chip)
            c.drawText("© Esri", w - dp(4f), h - dp(4f), small)
        }
    }

    /** Nearest jolt or mark within [radius] px of (px, py). */
    fun hit(ride: RideSummary, v: MapView, px: Float, py: Float, radius: Float): Pair<Double, Double>? {
        val points = ride.events.mapNotNull { e -> if (e.lat != null && e.lon != null) e.lat to e.lon else null } +
            ride.marks.mapNotNull { m -> if (m.lat != null && m.lon != null) m.lat to m.lon else null }
        return points.map { it to hypot(v.x(it.second) - px, v.y(it.first) - py) }
            .filter { it.second <= radius }
            .minByOrNull { it.second }?.first
    }

    /** Renders files/rides/<id>/map.png for email attachments, over street tiles when they can be loaded. */
    fun renderPng(context: Context, ride: RideSummary): File? {
        if (!hasGeo(ride)) return null
        val w = 1200; val h = 900
        val density = 2.5f
        val v = MapView.fit(ride, w.toFloat(), h.toFloat(), tilePx(density), 40f * density, maxTiles = 30)
        var network = Api.online()
        val tiles = HashMap<Pair<Int, Int>, Bitmap>()
        v?.tiles()?.forEach { t ->
            val bmp = TileCache.get(context, Basemap.STREETS, v.zoom, t.first, t.second, network)
            if (bmp != null) tiles[t] = bmp else network = false
        }
        val bmp = Bitmap.createBitmap(w, h, Bitmap.Config.ARGB_8888)
        val c = android.graphics.Canvas(bmp)
        val tf = typeface(context)
        draw(c, w.toFloat(), h.toFloat(), density, ride, v, tiles, tf)
        val chip = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = 0xE6FFFFFF.toInt() }
        val text = Paint(Paint.ANTI_ALIAS_FLAG).apply { typeface = tf; textSize = 30f; color = Palette.Ink.toArgb() }
        val title = "Report ${Fmt.reportId(ride)} · ${Fmt.date(ride.startedAt)} · ${ride.events.size} jolts"
        c.drawRoundRect(14f, 14f, 46f + text.measureText(title), 70f, 14f, 14f, chip)
        c.drawText(title, 30f, 52f, text)
        val legend = listOf(Severity.SEVERE, Severity.MAJOR, Severity.MINOR)
        val legendW = legend.sumOf { (text.measureText(it.title) + 56f).toDouble() }.toFloat()
        val ly = h - 90f
        c.drawRoundRect(w - legendW - 30f, ly - 34f, w - 14f, ly + 16f, 14f, 14f, chip)
        var lx = w - 30f
        text.textAlign = Paint.Align.RIGHT
        val p = Paint(Paint.ANTI_ALIAS_FLAG)
        legend.forEach { s ->
            c.drawText(s.title, lx, ly, text)
            lx -= text.measureText(s.title) + 22f
            p.color = s.tint().toArgb()
            c.drawCircle(lx, ly - 10f, 10f, p)
            lx -= 34f
        }
        val file = File(RideStore.rideDir(ride.id).apply { mkdirs() }, "map.png")
        return try {
            FileOutputStream(file).use { bmp.compress(Bitmap.CompressFormat.PNG, 100, it) }
            file
        } catch (e: Exception) {
            null
        } finally {
            bmp.recycle()
        }
    }
}

/** The ride over a real basemap. Tiles load only while this is on screen. */
@Composable
fun RideMapView(
    ride: RideSummary,
    basemap: Basemap,
    modifier: Modifier = Modifier,
    maxTiles: Int = 20,
    zoomCap: Int = MapView.MAX_ZOOM,
    onView: (MapView) -> Unit = {},
    onTap: ((Pair<Double, Double>?) -> Unit)? = null,
) {
    val context = LocalContext.current
    val density = LocalDensity.current.density
    val tf = remember { RideMapRenderer.typeface(context) }
    BoxWithConstraints(modifier) {
        val w = constraints.maxWidth.toFloat()
        val h = constraints.maxHeight.toFloat()
        val view = remember(ride.id, w, h, zoomCap) {
            MapView.fit(ride, w, h, RideMapRenderer.tilePx(density), 36f * density, maxTiles, zoomCap)
        }
        LaunchedEffect(view) {
            view?.let(onView)
        }
        val tiles by produceState(emptyMap<Pair<Int, Int>, Bitmap>(), view, basemap) {
            value = emptyMap()
            val v = view ?: return@produceState
            v.tiles().forEach { t ->
                launch {
                    val bmp = withContext(Dispatchers.IO) { TileCache.get(context, basemap, v.zoom, t.first, t.second) }
                    if (bmp != null) value = value + (t to bmp)
                }
            }
        }
        Canvas(
            Modifier
                .fillMaxSize()
                .clipToBounds()
                .pointerInput(view, onTap) {
                    if (onTap != null) {
                        detectTapGestures { o -> onTap(view?.let { RideMapRenderer.hit(ride, it, o.x, o.y, 28f * density) }) }
                    }
                },
        ) {
            drawIntoCanvas { RideMapRenderer.draw(it.nativeCanvas, size.width, size.height, density, ride, view, tiles, tf) }
        }
    }
}

@Composable
private fun BasemapToggle(selected: Basemap, onSelect: (Basemap) -> Unit) {
    Row(
        Modifier.border(1.dp, Palette.Line, RoundedCornerShape(Layout.Radius)).clip(RoundedCornerShape(Layout.Radius)),
    ) {
        Basemap.entries.forEach { b ->
            Text(
                b.label,
                style = Type.CaptionBold,
                color = if (b == selected) Color.White else Palette.Ink,
                modifier = Modifier
                    .background(if (b == selected) Palette.Ink else Palette.Paper)
                    .clickable { onSelect(b) }
                    .padding(horizontal = 12.dp, vertical = 6.dp)
                    .testTag("basemap_${b.name}"),
            )
        }
    }
}

/** Card content: basemap toggle and the map; tapping it asks for the full-screen view. */
@Composable
fun RideMapSection(ride: RideSummary, basemap: Basemap, onBasemap: (Basemap) -> Unit, onZoom: (Int) -> Unit, onFullScreen: () -> Unit) {
    Row(verticalAlignment = Alignment.CenterVertically) {
        Text("Tap the map for full screen", style = Type.Caption, color = Palette.Muted, modifier = Modifier.weight(1f))
        BasemapToggle(basemap, onBasemap)
    }
    Box(
        Modifier
            .fillMaxWidth()
            .height(300.dp)
            .clip(RoundedCornerShape(Layout.Radius))
            .border(1.dp, Palette.Line, RoundedCornerShape(Layout.Radius))
            .testTag("rideMap"),
    ) {
        RideMapView(ride, basemap, Modifier.fillMaxSize(), onView = { onZoom(it.zoom) }, onTap = { onFullScreen() })
        Text(
            "⤢ Full screen",
            style = Type.CaptionBold,
            color = Palette.Ink,
            modifier = Modifier
                .padding(8.dp)
                .background(Color.White.copy(alpha = 0.9f), RoundedCornerShape(Layout.Radius))
                .clickable(onClick = onFullScreen)
                .padding(horizontal = 8.dp, vertical = 4.dp),
        )
    }
}

/** Full-screen ride map one zoom level closer than the card; tapping a jhatka or mark opens it in Google Maps. */
@Composable
fun FullScreenRideMap(ride: RideSummary, basemap: Basemap, onBasemap: (Basemap) -> Unit, zoomCap: Int, onClose: () -> Unit) {
    val context = LocalContext.current
    Column(Modifier.fillMaxSize().background(Palette.Paper).systemBarsPadding()) {
        Row(Modifier.fillMaxWidth().padding(horizontal = 8.dp, vertical = 4.dp), verticalAlignment = Alignment.CenterVertically) {
            IconButton(onClick = onClose) { Icon(Icons.Filled.Close, "Close") }
            Text("Ride map", style = Type.Headline, color = Palette.Ink, modifier = Modifier.weight(1f))
            BasemapToggle(basemap, onBasemap)
            Spacer(Modifier.width(8.dp))
        }
        RideMapView(
            ride, basemap, Modifier.weight(1f).fillMaxWidth().testTag("rideMapFull"),
            maxTiles = 48,
            zoomCap = zoomCap,
            onTap = { p -> p?.let { Maps.pin(context, it.first, it.second) } },
        )
        Text(
            "Tap a jhatka or mark to open it in Google Maps.",
            style = Type.Caption, color = Palette.Muted,
            modifier = Modifier.padding(Layout.Inset),
        )
    }
}

/** Bar per jolt: height = score (0–100), x = time into the ride, colour = severity. */
@Composable
fun JoltChart(ride: RideSummary) {
    val context = LocalContext.current
    val tf = remember { RideMapRenderer.typeface(context) }
    Canvas(Modifier.fillMaxWidth().height(170.dp)) {
        drawIntoCanvas { cv ->
            val c = cv.nativeCanvas
            val d = density
            val text = Paint(Paint.ANTI_ALIAS_FLAG).apply { typeface = tf; textSize = 10f * d; color = Palette.Muted.toArgb() }
            val line = Paint().apply { color = Palette.Line.toArgb(); strokeWidth = d }
            val left = 28f * d; val bottom = size.height - 18f * d; val top = 6f * d; val right = size.width - 4f * d
            val plotH = bottom - top
            for (v in intArrayOf(0, 50, 100)) {
                val y = bottom - plotH * v / 100f
                c.drawLine(left, y, right, y, line)
                text.textAlign = Paint.Align.RIGHT
                c.drawText("$v", left - 4f * d, y + 3.5f * d, text)
            }
            val total = max(ride.duration, (ride.events.maxOfOrNull { it.elapsed } ?: 0.0) + 1.0).coerceAtLeast(1.0)
            val plotW = right - left
            val barW = (plotW / max(ride.events.size, 1) * 0.6f).coerceIn(3f * d, 10f * d)
            val bar = Paint(Paint.ANTI_ALIAS_FLAG)
            ride.events.forEach { e ->
                val x = left + barW / 2 + (plotW - barW) * (e.elapsed / total).toFloat()
                bar.color = e.severity.tint().toArgb()
                c.drawRoundRect(x - barW / 2, bottom - plotH * e.score.coerceIn(2, 100) / 100f, x + barW / 2, bottom, 2f * d, 2f * d, bar)
            }
            text.textAlign = Paint.Align.LEFT
            c.drawText(Fmt.duration(0.0), left, size.height - 2f * d, text)
            text.textAlign = Paint.Align.CENTER
            c.drawText(Fmt.duration(total / 2), left + plotW / 2, size.height - 2f * d, text)
            text.textAlign = Paint.Align.RIGHT
            c.drawText(Fmt.duration(total), right, size.height - 2f * d, text)
        }
    }
}
