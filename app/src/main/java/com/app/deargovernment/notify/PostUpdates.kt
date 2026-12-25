package com.app.deargovernment.notify

import android.Manifest
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.net.Uri
import android.os.Build
import androidx.core.app.NotificationCompat
import androidx.core.app.NotificationManagerCompat
import androidx.work.BackoffPolicy
import androidx.work.Constraints
import androidx.work.ExistingPeriodicWorkPolicy
import androidx.work.NetworkType
import androidx.work.PeriodicWorkRequestBuilder
import androidx.work.WorkManager
import com.app.deargovernment.MainActivity
import com.app.deargovernment.R
import kotlinx.coroutines.flow.MutableStateFlow
import java.util.concurrent.TimeUnit

/**
 * Android side of post-update notifications: the followed posts and what was last seen (SharedPreferences),
 * the periodic digest check (WorkManager) and the "Post updates" notifications that open the post in the Feed tab.
 */
object PostUpdates {
    const val EXTRA_POST = "com.app.deargovernment.extra.POST"
    private const val PREFS = "post_watch"
    private const val KEY = "watch"
    private const val KEY_ASKED = "notifyAsked"
    private const val WORK = "post-updates"
    private const val CHANNEL = "posts"
    private const val GROUP = "com.app.deargovernment.POSTS"
    private const val SUMMARY_ID = 0x3fffffff

    /** Post id a tapped notification asked to open; MainActivity shows it in the Feed tab, then clears it. */
    val openPost = MutableStateFlow<String?>(null)

    private val lock = Any()

    private fun prefs(context: Context) = context.applicationContext.getSharedPreferences(PREFS, Context.MODE_PRIVATE)

    fun load(context: Context): PostWatch.Watch? = synchronized(lock) { PostWatch.decode(prefs(context).getString(KEY, null)) }

    /**
     * Called by the page (DGApp.watch). Stores the followed ids and seen state (newer state wins over what the worker
     * already notified), then starts or stops the periodic check. Returns true when at least one post is followed.
     */
    fun watch(context: Context, json: String?): Boolean {
        val page = PostWatch.parseWatch(json) ?: return false
        val merged = synchronized(lock) {
            PostWatch.merge(load(context), page).also { prefs(context).edit().putString(KEY, PostWatch.encode(it)).apply() }
        }
        if (merged.ids.isEmpty()) cancel(context) else schedule(context)
        return merged.ids.isNotEmpty()
    }

    /** Saves what the worker has looked at; posts unfollowed meanwhile are not brought back. */
    fun commit(context: Context, seen: Map<String, PostWatch.Seen>) = synchronized(lock) {
        val stored = load(context) ?: return@synchronized
        val next = stored.copy(seen = stored.ids.mapNotNull { id ->
            PostWatch.newer(stored.seen[id], seen[id])?.let { id to it }
        }.toMap())
        prefs(context).edit().putString(KEY, PostWatch.encode(next)).apply()
    }

    private fun schedule(context: Context) {
        val request = PeriodicWorkRequestBuilder<DigestWorker>(15, TimeUnit.MINUTES)
            .setConstraints(Constraints.Builder().setRequiredNetworkType(NetworkType.CONNECTED).build())
            .setBackoffCriteria(BackoffPolicy.EXPONENTIAL, 1, TimeUnit.MINUTES)
            .build()
        WorkManager.getInstance(context).enqueueUniquePeriodicWork(WORK, ExistingPeriodicWorkPolicy.KEEP, request)
    }

    private fun cancel(context: Context) {
        WorkManager.getInstance(context).cancelUniqueWork(WORK)
    }

    /** Asks for the notification permission once (Android 13+), the first time the page follows something. */
    fun shouldAskPermission(context: Context): Boolean {
        if (Build.VERSION.SDK_INT < 33) return false
        if (context.checkSelfPermission(Manifest.permission.POST_NOTIFICATIONS) == PackageManager.PERMISSION_GRANTED) return false
        val p = prefs(context)
        if (p.getBoolean(KEY_ASKED, false)) return false
        p.edit().putBoolean(KEY_ASKED, true).apply()
        return true
    }

    private fun canNotify(context: Context): Boolean {
        if (Build.VERSION.SDK_INT >= 33 &&
            context.checkSelfPermission(Manifest.permission.POST_NOTIFICATIONS) != PackageManager.PERMISSION_GRANTED
        ) return false
        return NotificationManagerCompat.from(context).areNotificationsEnabled()
    }

    private fun ensureChannel(context: Context) {
        val nm = context.getSystemService(NotificationManager::class.java)
        if (nm.getNotificationChannel(CHANNEL) == null) {
            nm.createNotificationChannel(
                NotificationChannel(CHANNEL, context.getString(R.string.post_channel_name), NotificationManager.IMPORTANCE_DEFAULT).apply {
                    description = context.getString(R.string.post_channel_description)
                },
            )
        }
    }

    private fun openIntent(context: Context, id: String?, requestCode: Int): PendingIntent {
        val intent = Intent(context, MainActivity::class.java)
            .setAction(Intent.ACTION_VIEW)
            .addFlags(Intent.FLAG_ACTIVITY_SINGLE_TOP or Intent.FLAG_ACTIVITY_CLEAR_TOP)
        if (id != null) intent.putExtra(EXTRA_POST, id).setData(Uri.parse(PostWatch.postUrl(id)))
        return PendingIntent.getActivity(context, requestCode, intent, PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT)
    }

    /** One notification per post (replacing that post's previous one), grouped under a summary. */
    fun show(context: Context, updates: List<PostWatch.Update>) {
        if (updates.isEmpty() || !canNotify(context)) return
        ensureChannel(context)
        val nm = NotificationManagerCompat.from(context)
        try {
            for (u in updates) {
                val nid = PostWatch.notificationId(u.id)
                val n = NotificationCompat.Builder(context, CHANNEL)
                    .setSmallIcon(R.drawable.ic_stat_post)
                    .setContentTitle(u.title)
                    .setContentText(u.lines.firstOrNull())
                    .setStyle(NotificationCompat.BigTextStyle().bigText(u.lines.joinToString("\n")))
                    .setCategory(NotificationCompat.CATEGORY_SOCIAL)
                    .setPriority(NotificationCompat.PRIORITY_DEFAULT)
                    .setGroup(GROUP)
                    .setAutoCancel(true)
                    .setContentIntent(openIntent(context, u.id, nid))
                    .build()
                nm.notify(nid, n)
            }
            val summary = NotificationCompat.Builder(context, CHANNEL)
                .setSmallIcon(R.drawable.ic_stat_post)
                .setContentTitle(context.getString(R.string.post_channel_name))
                .setStyle(NotificationCompat.InboxStyle().also { s -> updates.take(5).forEach { s.addLine(it.title) } })
                .setGroup(GROUP)
                .setGroupSummary(true)
                .setAutoCancel(true)
                .setContentIntent(openIntent(context, updates.singleOrNull()?.id, SUMMARY_ID))
                .build()
            nm.notify(SUMMARY_ID, summary)
        } catch (_: SecurityException) {
            // Permission revoked between the check and notify(); nothing to show.
        }
    }
}
