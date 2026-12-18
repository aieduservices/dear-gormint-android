package com.app.deargovernment.data

import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.Matrix
import android.media.ExifInterface
import android.util.Base64
import com.app.deargovernment.model.ManualMark
import com.app.deargovernment.model.PotholeReport
import com.app.deargovernment.model.RideSummary
import org.json.JSONArray
import org.json.JSONObject
import java.io.ByteArrayOutputStream
import java.io.File
import java.io.IOException
import java.util.concurrent.Executors
import java.util.concurrent.atomic.AtomicInteger
import kotlin.math.max

/**
 * Uploads to the pothole map. Each request is a small JSON file in files/outbox, sent oldest first on one
 * background thread. Failed sends stay on disk and are retried on the next app start or the next enqueue —
 * no polling, no wake-ups.
 */
object Outbox {
    const val JOLT_CHUNK = 500
    private const val PHOTO_MAX_PX = 1600
    private const val PHOTO_MAX_BYTES = 1_500_000

    private lateinit var dir: File
    private val io = Executors.newSingleThreadExecutor { r -> Thread(r, "outbox").apply { priority = Thread.MIN_PRIORITY } }
    private val seq = AtomicInteger()

    fun init(context: Context) {
        dir = File(context.filesDir, "outbox").apply { mkdirs() }
        io.execute {
            drain()
            cacheDefaultAuthority()
        }
    }

    fun enqueueRide(ride: RideSummary) = io.execute {
        joltPayloads(ride).forEach { write("/v1/jolts", it) }
        drain()
    }

    /** Shrinks the photo in place, then queues the mark if the user contributes. [done] gets the kept photo path. */
    fun submitMark(mark: ManualMark, photo: File?, upload: Boolean, done: (String?) -> Unit = {}) = io.execute {
        val jpeg = photo?.takeIf { it.exists() && it.length() > 0 }?.let { f ->
            runCatching { shrinkJpeg(f) }.getOrNull().also { if (it == null) f.delete() }
        }
        if (jpeg == null) photo?.delete()
        done(if (jpeg != null) mark.photo else null)
        if (upload && mark.lat != null && mark.lon != null) {
            write("/v1/marks", markPayload(mark, jpeg?.let { Base64.encodeToString(it, Base64.NO_WRAP) }))
            drain()
        }
    }

    /** Queues a Home report for the map. An explicit user action, so it is sent even when Contribute is off. */
    fun submitReport(report: PotholeReport) = io.execute {
        val photo = report.photo?.let { File(dir.parentFile, it) }?.takeIf { it.exists() && it.length() > 0 }
        val b64 = photo?.let { runCatching { Base64.encodeToString(it.readBytes(), Base64.NO_WRAP) }.getOrNull() }
        write("/v1/marks", reportPayload(report, b64), tag = report.id)
        drain()
    }

    /** Shrinks a camera photo in place to the upload size. Call off the main thread; false if it is not an image. */
    fun shrinkPhoto(f: File): Boolean = runCatching { shrinkJpeg(f) }.isSuccess

    fun flush() = io.execute(::drain)

    private fun write(path: String, body: JSONObject, tag: String? = null) {
        val name = "${System.currentTimeMillis()}-${"%04d".format(seq.incrementAndGet() % 10_000)}.json"
        val tmp = File(dir, "$name.tmp")
        tmp.writeText(entry(path, body, tag))
        tmp.renameTo(File(dir, name))
    }

    private fun drain() {
        if (!Api.online()) return
        val files = dir.listFiles { f -> f.name.endsWith(".json") }?.sortedBy { it.name } ?: return
        for (f in files) {
            val text = runCatching { f.readText() }.getOrNull() ?: continue
            val (path, body) = try {
                parseEntry(text)
            } catch (e: Exception) {
                f.delete()
                continue
            }
            val code = try {
                Api.request("POST", path, body).code
            } catch (e: IOException) {
                return
            }
            if (code in 200..299 || (code in 400..499 && code != 408 && code != 429)) {
                f.delete()
                entryTag(text)?.let { id -> ReportStore.update(id) { it.copy(queued = false, uploaded = code in 200..299) } }
            } else {
                return
            }
        }
    }

    private fun cacheDefaultAuthority() {
        if (Prefs.defaultAuthority != null || !Api.online()) return
        runCatching {
            val r = Api.request("GET", "/v1/authority?lat=28.6139&lon=77.2090", timeoutMs = 12_000)
            if (r.ok) r.json().optJSONObject("default")?.let { Prefs.defaultAuthority = it.toString() }
        }
    }

    private fun shrinkJpeg(f: File): ByteArray {
        val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
        BitmapFactory.decodeFile(f.path, bounds)
        if (bounds.outWidth <= 0) throw IOException("not an image")
        var sample = 1
        while (max(bounds.outWidth, bounds.outHeight) / (sample * 2) >= PHOTO_MAX_PX) sample *= 2
        var bmp = BitmapFactory.decodeFile(f.path, BitmapFactory.Options().apply { inSampleSize = sample })
            ?: throw IOException("decode failed")
        val longest = max(bmp.width, bmp.height)
        val rotation = when (ExifInterface(f.path).getAttributeInt(ExifInterface.TAG_ORIENTATION, ExifInterface.ORIENTATION_NORMAL)) {
            ExifInterface.ORIENTATION_ROTATE_90 -> 90f
            ExifInterface.ORIENTATION_ROTATE_180 -> 180f
            ExifInterface.ORIENTATION_ROTATE_270 -> 270f
            else -> 0f
        }
        if (longest > PHOTO_MAX_PX || rotation != 0f) {
            val k = minOf(1f, PHOTO_MAX_PX.toFloat() / longest)
            val m = Matrix().apply { postScale(k, k); postRotate(rotation) }
            val scaled = Bitmap.createBitmap(bmp, 0, 0, bmp.width, bmp.height, m, true)
            if (scaled !== bmp) bmp.recycle()
            bmp = scaled
        }
        var quality = 80
        var bytes: ByteArray
        do {
            val out = ByteArrayOutputStream()
            bmp.compress(Bitmap.CompressFormat.JPEG, quality, out)
            bytes = out.toByteArray()
            quality -= 10
        } while (bytes.size > PHOTO_MAX_BYTES && quality >= 40)
        bmp.recycle()
        f.writeBytes(bytes)
        return bytes
    }

    // ---- Pure, unit-tested serialization -----------------------------------------------------

    internal fun joltPayloads(ride: RideSummary, chunk: Int = JOLT_CHUNK): List<JSONObject> {
        val located = ride.events.filter { it.lat != null && it.lon != null }
        return located.chunked(chunk).map { part ->
            JSONObject()
                .put("rideId", ride.id)
                .put("startedAt", ride.startedAt)
                .put("distanceMeters", ride.distanceMeters)
                .put("events", JSONArray().apply {
                    part.forEach { e ->
                        put(
                            JSONObject()
                                .put("id", e.id)
                                .put("t", ride.startedAt + Math.round(e.elapsed * 1000))
                                .put("lat", e.lat)
                                .put("lon", e.lon)
                                .put("severity", e.severity.name)
                                .put("score", e.score)
                                .put("accel", e.verticalAccel)
                                .put("jerk", e.verticalJerk)
                                .put("speed", e.speed ?: JSONObject.NULL),
                        )
                    }
                })
        }
    }

    internal fun markPayload(mark: ManualMark, photoBase64: String?, note: String = ""): JSONObject = JSONObject()
        .put("id", mark.id)
        .put("t", mark.t)
        .put("lat", mark.lat)
        .put("lon", mark.lon)
        .put("note", note)
        .putOpt("photo", photoBase64)

    internal fun reportPayload(report: PotholeReport, photoBase64: String?): JSONObject = JSONObject()
        .put("id", report.id)
        .put("t", report.t)
        .put("lat", report.lat)
        .put("lon", report.lon)
        .put("note", report.note.take(280))
        .put("severity", report.severity.name)
        .putOpt("photo", photoBase64)

    internal fun entry(path: String, body: JSONObject, tag: String? = null): String =
        JSONObject().put("path", path).put("body", body).putOpt("tag", tag).toString()

    internal fun entryTag(text: String): String? = runCatching { JSONObject(text).optString("tag").ifEmpty { null } }.getOrNull()

    internal fun parseEntry(text: String): Pair<String, String> {
        val o = JSONObject(text)
        return o.getString("path") to o.getJSONObject("body").toString()
    }
}
