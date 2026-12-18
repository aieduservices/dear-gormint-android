package com.app.deargovernment.record

import android.Manifest
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.app.Service
import android.content.Intent
import android.content.pm.PackageManager
import android.content.pm.ServiceInfo
import android.os.Build
import android.os.Handler
import android.os.HandlerThread
import android.os.IBinder
import android.os.Looper
import android.os.Process
import android.os.SystemClock
import androidx.core.app.NotificationCompat
import androidx.core.app.ServiceCompat
import com.app.deargovernment.MainActivity
import com.app.deargovernment.R
import com.app.deargovernment.data.Outbox
import com.app.deargovernment.data.Prefs
import com.app.deargovernment.data.RideStore
import com.app.deargovernment.model.LiveSnapshot
import com.app.deargovernment.model.RideSummary
import com.app.deargovernment.ui.Fmt
import java.util.UUID

/**
 * Foreground service that owns a ride. Recording keeps going with the screen off or the app
 * swiped away; the notification shows the running bill and a Stop action.
 */
class RideService : Service() {
    private val main = Handler(Looper.getMainLooper())
    private var thread: HandlerThread? = null
    private var engineHandler: Handler? = null
    private var engine: RideEngine? = null
    private var stopping = false
    private var startedAtWallMs = 0L
    private var notifiedEvents = -1
    private var lastNotifyMs = 0L
    private var fgsType = 0

    override fun onBind(intent: android.content.Intent?): IBinder? = null

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        when (intent?.action) {
            ACTION_STOP -> stopRide()
            else -> startRide()
        }
        return START_NOT_STICKY
    }

    private fun startRide() {
        if (engine != null || thread != null) return
        createChannel()
        startedAtWallMs = System.currentTimeMillis()

        val hasLocation = checkSelfPermission(Manifest.permission.ACCESS_FINE_LOCATION) == PackageManager.PERMISSION_GRANTED ||
            checkSelfPermission(Manifest.permission.ACCESS_COARSE_LOCATION) == PackageManager.PERMISSION_GRANTED
        val type = when {
            hasLocation -> ServiceInfo.FOREGROUND_SERVICE_TYPE_LOCATION
            Build.VERSION.SDK_INT >= 34 -> ServiceInfo.FOREGROUND_SERVICE_TYPE_HEALTH
            else -> ServiceInfo.FOREGROUND_SERVICE_TYPE_LOCATION
        }
        try {
            ServiceCompat.startForeground(this, NOTIFICATION_ID, buildNotification(null), type)
            fgsType = type
        } catch (e: Exception) {
            fail("Could not start background recording: ${e.message}")
            return
        }

        val rideId = UUID.randomUUID().toString()
        val dir = RideStore.rideDir(rideId).apply { mkdirs() }
        val t = HandlerThread("ride-engine", Process.THREAD_PRIORITY_DEFAULT).also { it.start() }
        val h = Handler(t.looper)
        thread = t
        engineHandler = h
        RideRecorder.liveFlow.value = LiveSnapshot(startedAtElapsedMs = SystemClock.elapsedRealtime())

        h.post {
            val e = try {
                RideEngine(applicationContext, rideId, dir, h, ::onSnapshot)
            } catch (ex: Exception) {
                main.post { fail("Could not create the ride recording: ${ex.message}") }
                return@post
            }
            val error = e.start(RideRecorder.uiVisible)
            if (error != null) {
                e.finish { _, _ -> }
                dir.deleteRecursively()
                main.post { fail(error) }
                return@post
            }
            engine = e
            e.onGpsStarted = { main.post(::upgradeToLocationService) }
            RideRecorder.visibilityListener = { visible -> h.post { engine?.setUiVisible(visible) } }
            RideRecorder.locationListener = { h.post { engine?.recheckGps() } }
        }
    }

    /** Started without location permission (health type only)? Add the location type so GPS keeps running in the background. */
    private fun upgradeToLocationService() {
        if (stopping || fgsType and ServiceInfo.FOREGROUND_SERVICE_TYPE_LOCATION != 0) return
        if (checkSelfPermission(Manifest.permission.ACCESS_FINE_LOCATION) != PackageManager.PERMISSION_GRANTED &&
            checkSelfPermission(Manifest.permission.ACCESS_COARSE_LOCATION) != PackageManager.PERMISSION_GRANTED
        ) return
        val type = ServiceInfo.FOREGROUND_SERVICE_TYPE_LOCATION or
            (if (Build.VERSION.SDK_INT >= 34) ServiceInfo.FOREGROUND_SERVICE_TYPE_HEALTH else 0)
        try {
            ServiceCompat.startForeground(this, NOTIFICATION_ID, buildNotification(RideRecorder.liveFlow.value), type)
            fgsType = type
        } catch (e: Exception) {
            // Not allowed right now (e.g. app in background): GPS still works while the app is on screen.
        }
    }

    private fun onSnapshot(s: LiveSnapshot) {
        RideRecorder.liveFlow.value = s
        val now = SystemClock.elapsedRealtime()
        if (s.events.size != notifiedEvents || now - lastNotifyMs >= NOTIFY_REFRESH_MS) {
            notifiedEvents = s.events.size
            lastNotifyMs = now
            main.post {
                if (!stopping) getSystemService(NotificationManager::class.java).notify(NOTIFICATION_ID, buildNotification(s))
            }
        }
    }

    private fun stopRide() {
        if (stopping) return
        val h = engineHandler ?: run { stopSelf(); return }
        stopping = true
        RideRecorder.phaseFlow.value = RideRecorder.Phase.SAVING
        h.post {
            val e = engine
            if (e == null) {
                main.post { finishService(null, null) }
            } else {
                e.finish { ride, warning -> main.post { finishService(ride, warning) } }
            }
        }
    }

    private fun finishService(ride: RideSummary?, warning: String?) {
        if (ride != null) save(ride)
        if (warning != null) RideRecorder.messageFlow.value = warning
        engine = null
        teardown()
        RideRecorder.liveFlow.value = null
        RideRecorder.phaseFlow.value = RideRecorder.Phase.IDLE
        ServiceCompat.stopForeground(this, ServiceCompat.STOP_FOREGROUND_REMOVE)
        stopSelf()
    }

    private fun save(ride: RideSummary) {
        val full = ride.copy(marks = RideRecorder.takeMarks())
        RideStore.add(full)
        if (Prefs.contribute) Outbox.enqueueRide(full)
    }

    private fun fail(message: String) {
        RideRecorder.messageFlow.value = message
        RideRecorder.liveFlow.value = null
        RideRecorder.phaseFlow.value = RideRecorder.Phase.IDLE
        teardown()
        ServiceCompat.stopForeground(this, ServiceCompat.STOP_FOREGROUND_REMOVE)
        stopSelf()
    }

    private fun teardown() {
        RideRecorder.visibilityListener = null
        RideRecorder.locationListener = null
        thread?.quitSafely()
        thread = null
        engineHandler = null
    }

    override fun onDestroy() {
        // System-initiated stop: still save whatever was recorded.
        val e = engine
        val h = engineHandler
        if (e != null && h != null && !stopping) {
            stopping = true
            h.post { e.finish { ride, _ -> save(ride) } }
            RideRecorder.liveFlow.value = null
            RideRecorder.phaseFlow.value = RideRecorder.Phase.IDLE
        }
        teardown()
        super.onDestroy()
    }

    private fun createChannel() {
        if (Build.VERSION.SDK_INT < 26) return
        val nm = getSystemService(NotificationManager::class.java)
        if (nm.getNotificationChannel(CHANNEL_ID) == null) {
            nm.createNotificationChannel(
                NotificationChannel(CHANNEL_ID, getString(R.string.channel_name), NotificationManager.IMPORTANCE_LOW).apply {
                    setShowBadge(false)
                },
            )
        }
    }

    private fun buildNotification(s: LiveSnapshot?): android.app.Notification {
        val open = PendingIntent.getActivity(
            this, 0,
            Intent(this, MainActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_SINGLE_TOP),
            PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT,
        )
        val stop = PendingIntent.getService(
            this, 1,
            Intent(this, RideService::class.java).setAction(ACTION_STOP),
            PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT,
        )
        val total = s?.total ?: 0
        val jolts = s?.events?.size ?: 0
        val text = if (s == null) {
            "Starting sensors…"
        } else {
            "$jolts jhatkas · ${Fmt.distance(s.distanceMeters)} · ${s.gpsStatus}"
        }
        return NotificationCompat.Builder(this, CHANNEL_ID)
            .setSmallIcon(R.drawable.ic_stat_ride)
            .setContentTitle("Bump bill ${Fmt.rupees(total)}")
            .setContentText(text)
            .setOngoing(true)
            .setOnlyAlertOnce(true)
            .setSilent(true)
            .setShowWhen(true)
            .setWhen(startedAtWallMs)
            .setUsesChronometer(true)
            .setCategory(NotificationCompat.CATEGORY_SERVICE)
            .setForegroundServiceBehavior(NotificationCompat.FOREGROUND_SERVICE_IMMEDIATE)
            .setContentIntent(open)
            .addAction(0, "Stop & save", stop)
            .build()
    }

    companion object {
        const val ACTION_START = "com.app.deargovernment.START"
        const val ACTION_STOP = "com.app.deargovernment.STOP"
        private const val CHANNEL_ID = "ride"
        private const val NOTIFICATION_ID = 7
        private const val NOTIFY_REFRESH_MS = 15_000L
    }
}
