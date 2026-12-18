package com.app.deargovernment.ui

import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.util.LruCache
import com.app.deargovernment.model.RideSummary
import java.io.File
import java.net.HttpURLConnection
import java.net.URL
import kotlin.math.PI
import kotlin.math.atan
import kotlin.math.cos
import kotlin.math.exp
import kotlin.math.floor
import kotlin.math.ln
import kotlin.math.max
import kotlin.math.min
import kotlin.math.pow
import kotlin.math.tan

/** Web Mercator viewport: a ride fitted into a w×h pixel canvas at an integer tile zoom. */
class MapView(val zoom: Int, val tilePx: Float, val cx: Double, val cy: Double, val w: Float, val h: Float) {
    val scale = tilePx * 2.0.pow(zoom)

    fun x(lon: Double) = (w / 2 + (mx(lon) - cx) * scale).toFloat()
    fun y(lat: Double) = (h / 2 + (my(lat) - cy) * scale).toFloat()

    fun lat(py: Float): Double {
        val n = PI * (1 - 2 * (cy + (py - h / 2) / scale))
        return Math.toDegrees(atan(0.5 * (exp(n) - exp(-n))))
    }

    fun metersPerPx(lat: Double) = cos(Math.toRadians(lat)) * EARTH_CIRCUMFERENCE / scale

    /** Tiles (x, y) covering the canvas at [zoom]. */
    fun tiles(): List<Pair<Int, Int>> {
        val n = 1 shl zoom
        val x0 = max(0, floor((cx - w / 2 / scale) * n).toInt())
        val x1 = min(n - 1, floor((cx + w / 2 / scale) * n).toInt())
        val y0 = max(0, floor((cy - h / 2 / scale) * n).toInt())
        val y1 = min(n - 1, floor((cy + h / 2 / scale) * n).toInt())
        return (y0..y1).flatMap { ty -> (x0..x1).map { tx -> tx to ty } }
    }

    fun tileLeft(tx: Int) = (w / 2 + (tx.toDouble() / (1 shl zoom) - cx) * scale).toFloat()
    fun tileTop(ty: Int) = (h / 2 + (ty.toDouble() / (1 shl zoom) - cy) * scale).toFloat()

    companion object {
        const val EARTH_CIRCUMFERENCE = 40_075_016.686
        const val MIN_ZOOM = 3
        const val MAX_ZOOM = 17

        fun mx(lon: Double) = (lon + 180.0) / 360.0
        fun my(lat: Double): Double {
            val r = Math.toRadians(lat.coerceIn(-85.0, 85.0))
            return (1 - ln(tan(r) + 1 / cos(r)) / PI) / 2
        }

        /** Highest zoom that fits all ride points with [pad] px margin and needs at most [maxTiles] tiles. */
        fun fit(ride: RideSummary, w: Float, h: Float, tilePx: Float, pad: Float, maxTiles: Int, zoomCap: Int = MAX_ZOOM): MapView? {
            val lats = ride.route.map { it.lat } + ride.events.mapNotNull { it.lat } + ride.marks.mapNotNull { it.lat }
            val lons = ride.route.map { it.lon } + ride.events.mapNotNull { it.lon } + ride.marks.mapNotNull { it.lon }
            if (lats.isEmpty() || w <= 0 || h <= 0) return null
            val x0 = mx(lons.min()); val x1 = mx(lons.max())
            val y0 = my(lats.max()); val y1 = my(lats.min())
            val cx = (x0 + x1) / 2; val cy = (y0 + y1) / 2
            val sx = max(x1 - x0, 1e-9); val sy = max(y1 - y0, 1e-9)
            val fitScale = min((w - 2 * pad) / sx, (h - 2 * pad) / sy) / tilePx
            var z = floor(ln(max(fitScale, 1.0)) / ln(2.0)).toInt().coerceIn(MIN_ZOOM, min(MAX_ZOOM, zoomCap))
            while (true) {
                val v = MapView(z, tilePx, cx, cy, w, h)
                if (z <= MIN_ZOOM || v.tiles().size <= maxTiles) return v
                z--
            }
        }
    }
}

enum class Basemap(val label: String, val service: String) {
    STREETS("Streets", "World_Street_Map"),
    SATELLITE("Satellite", "World_Imagery"),
}

/** Free, keyless Esri raster tiles with a memory + disk cache (cacheDir/tiles). Blocking; call off the main thread. */
object TileCache {
    private val memory = object : LruCache<String, Bitmap>(24 * 1024 * 1024) {
        override fun sizeOf(key: String, value: Bitmap) = value.byteCount
    }
    private const val DISK_LIMIT = 40L * 1024 * 1024
    @Volatile private var trimmed = false

    fun url(map: Basemap, z: Int, x: Int, y: Int) =
        "https://server.arcgisonline.com/ArcGIS/rest/services/${map.service}/MapServer/tile/$z/$y/$x"

    fun get(context: Context, map: Basemap, z: Int, x: Int, y: Int, network: Boolean = true): Bitmap? {
        val key = "${map.name}/$z/$x/$y"
        memory.get(key)?.let { return it }
        val root = File(context.cacheDir, "tiles")
        if (!trimmed) trim(root)
        val file = File(root, "$key.img")
        val bytes = if (file.exists() && file.length() > 0) {
            file.readBytes()
        } else if (network) {
            download(url(map, z, x, y))?.also { b ->
                file.parentFile?.mkdirs()
                runCatching { file.writeBytes(b) }
            }
        } else {
            null
        } ?: return null
        val bmp = BitmapFactory.decodeByteArray(bytes, 0, bytes.size) ?: return null
        memory.put(key, bmp)
        return bmp
    }

    private fun download(url: String): ByteArray? = try {
        val conn = URL(url).openConnection() as HttpURLConnection
        try {
            conn.connectTimeout = 8_000
            conn.readTimeout = 8_000
            conn.setRequestProperty("User-Agent", "DearGovernment-Android/1.1 (+https://deargormint.com)")
            if (conn.responseCode == 200) conn.inputStream.use { it.readBytes() } else null
        } finally {
            conn.disconnect()
        }
    } catch (e: Exception) {
        null
    }

    private fun trim(root: File) {
        trimmed = true
        val files = root.walkTopDown().filter { it.isFile }.sortedByDescending { it.lastModified() }.toList()
        var total = 0L
        files.forEach { f -> total += f.length(); if (total > DISK_LIMIT) f.delete() }
    }
}
