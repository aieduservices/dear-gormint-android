package com.app.deargovernment.data

import android.content.Context
import com.app.deargovernment.model.PotholeReport
import com.app.deargovernment.model.Severity
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import org.json.JSONArray
import org.json.JSONObject
import java.io.File
import java.util.concurrent.Executors

/** Potholes reported without a ride, in files/reports/reports.json. Disk I/O on one background thread. */
object ReportStore {
    private lateinit var filesDir: File
    private val io = Executors.newSingleThreadExecutor { r -> Thread(r, "report-store") }
    private val reportsFlow = MutableStateFlow<List<PotholeReport>>(emptyList())
    val reports: StateFlow<List<PotholeReport>> = reportsFlow

    private val indexFile get() = File(filesDir, "reports/reports.json")

    fun init(context: Context) {
        filesDir = context.filesDir
        File(filesDir, "reports").mkdirs()
        io.execute(::load)
    }

    fun upsert(report: PotholeReport) = io.execute {
        reportsFlow.value = (listOf(report) + reportsFlow.value.filterNot { it.id == report.id }).sortedByDescending { it.t }
        save()
    }

    fun update(id: String, change: (PotholeReport) -> PotholeReport) = io.execute {
        if (reportsFlow.value.none { it.id == id }) return@execute
        reportsFlow.value = reportsFlow.value.map { if (it.id == id) change(it) else it }
        save()
    }

    fun delete(id: String) = io.execute {
        reportsFlow.value.firstOrNull { it.id == id }?.photo?.let { File(filesDir, it).delete() }
        reportsFlow.value = reportsFlow.value.filterNot { it.id == id }
        save()
    }

    private fun load() {
        val f = indexFile
        if (!f.exists()) return
        runCatching { reportsFlow.value = fromJson(f.readText()).sortedByDescending { it.t } }
    }

    private fun save() {
        runCatching {
            val tmp = File(indexFile.parentFile, "reports.json.tmp")
            tmp.writeText(toJson(reportsFlow.value))
            if (!tmp.renameTo(indexFile)) {
                indexFile.delete()
                tmp.renameTo(indexFile)
            }
        }
    }

    internal fun toJson(list: List<PotholeReport>): String = JSONArray().apply {
        list.forEach { r ->
            put(
                JSONObject()
                    .put("id", r.id)
                    .put("t", r.t)
                    .put("lat", r.lat)
                    .put("lon", r.lon)
                    .put("note", r.note)
                    .put("severity", r.severity.name)
                    .putOpt("photoPath", r.photo)
                    .put("queued", r.queued)
                    .put("uploaded", r.uploaded),
            )
        }
    }.toString()

    internal fun fromJson(text: String): List<PotholeReport> {
        val arr = JSONArray(text)
        return (0 until arr.length()).map {
            val o = arr.getJSONObject(it)
            PotholeReport(
                id = o.getString("id"),
                t = o.getLong("t"),
                lat = o.getDouble("lat"),
                lon = o.getDouble("lon"),
                note = o.optString("note"),
                severity = runCatching { Severity.valueOf(o.optString("severity")) }.getOrDefault(Severity.MAJOR),
                photo = if (o.has("photoPath")) o.getString("photoPath") else null,
                queued = o.optBoolean("queued"),
                uploaded = o.optBoolean("uploaded"),
            )
        }
    }
}
