package com.app.deargovernment.notify

import android.content.Context
import androidx.work.CoroutineWorker
import androidx.work.WorkerParameters
import com.app.deargovernment.BuildConfig
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.io.IOException
import java.net.HttpURLConnection
import java.net.URL

/**
 * Every 15 minutes (with network): reads the public digest for the followed posts and notifies about anything
 * newer than what the reader last saw. The digest request carries no device or account identity.
 */
class DigestWorker(context: Context, params: WorkerParameters) : CoroutineWorker(context, params) {
    override suspend fun doWork(): Result = withContext(Dispatchers.IO) {
        val watch = PostUpdates.load(applicationContext)
        if (watch == null || watch.ids.isEmpty() || BuildConfig.API_BASE.isBlank()) return@withContext Result.success()
        val (code, body) = try {
            fetch(BuildConfig.API_BASE + "/v2/digest?ids=" + watch.ids.joinToString(","))
        } catch (e: IOException) {
            return@withContext Result.retry()
        }
        if (code == 429 || code >= 500) return@withContext Result.retry()
        if (code !in 200..299) return@withContext Result.success()

        val updates = mutableListOf<PostWatch.Update>()
        val seen = mutableMapOf<String, PostWatch.Seen>()
        for (item in PostWatch.parseDigest(body)) {
            if (item.id !in watch.ids) continue
            val before = watch.seen[item.id]
            PostWatch.diff(before, item)?.let(updates::add)
            seen[item.id] = PostWatch.seenOf(item, before)
        }
        // Remember first, so a crash while notifying never repeats the same notification.
        PostUpdates.commit(applicationContext, seen)
        PostUpdates.show(applicationContext, updates)
        Result.success()
    }

    private fun fetch(url: String): Pair<Int, String> {
        val conn = URL(url).openConnection() as HttpURLConnection
        try {
            conn.connectTimeout = 15_000
            conn.readTimeout = 15_000
            conn.setRequestProperty("Accept", "application/json")
            val code = conn.responseCode
            val stream = if (code in 200..299) conn.inputStream else conn.errorStream
            return code to (stream?.bufferedReader(Charsets.UTF_8)?.use { it.readText() } ?: "")
        } finally {
            conn.disconnect()
        }
    }
}
