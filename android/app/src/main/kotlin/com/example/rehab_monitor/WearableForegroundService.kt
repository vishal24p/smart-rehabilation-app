package com.example.rehab_monitor

import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.app.Service
import android.content.Context
import android.content.Intent
import android.content.pm.ServiceInfo
import android.net.wifi.WifiManager
import android.os.Build
import android.os.IBinder
import android.os.PowerManager
import androidx.core.app.NotificationCompat
import androidx.core.app.ServiceCompat
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.launch
import org.json.JSONObject

class WearableForegroundService : Service() {

    private val serviceScope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)
    private var metricsCollectorJob: Job? = null

    private var wakeLock: PowerManager.WakeLock? = null
    private var wifiLock: WifiManager.WifiLock? = null
    private var lastNotificationUpdateMs = 0L
    private var lastRepCount: Int? = null

    override fun onBind(intent: Intent?): IBinder? = null

    override fun onCreate() {
        super.onCreate()
        createNotificationChannel()
        acquireLocks()
        startForegroundWithNotification("Initializing rehabilitation workout…")
        observeLiveMetrics()
    }

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        when (intent?.action) {
            ACTION_STOP_WORKOUT -> {
                WearableConnectionManager.getInstance(applicationContext).disconnect("user_stopped_via_notification")
                stopSelf()
                return START_NOT_STICKY
            }
        }
        return START_STICKY
    }

    private fun createNotificationChannel() {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            val channel = NotificationChannel(
                CHANNEL_ID,
                "Active Rehabilitation Session",
                NotificationManager.IMPORTANCE_LOW
            ).apply {
                description = "Live metrics for ongoing wearable rehabilitation exercises"
                setShowBadge(false)
            }
            val manager = getSystemService(NotificationManager::class.java)
            manager?.createNotificationChannel(channel)
        }
    }

    private fun startForegroundWithNotification(contentText: String) {
        val notification = buildNotification(contentText)
        val foregroundServiceType = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
            ServiceInfo.FOREGROUND_SERVICE_TYPE_CONNECTED_DEVICE
        } else {
            0
        }
        ServiceCompat.startForeground(this, NOTIFICATION_ID, notification, foregroundServiceType)
    }

    private fun buildNotification(contentText: String): Notification {
        val launchIntent = packageManager?.getLaunchIntentForPackage(packageName)?.apply {
            flags = Intent.FLAG_ACTIVITY_SINGLE_TOP or Intent.FLAG_ACTIVITY_CLEAR_TOP
        }
        val contentPendingIntent = if (launchIntent != null) {
            PendingIntent.getActivity(
                this,
                0,
                launchIntent,
                PendingIntent.FLAG_UPDATE_CURRENT or (if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.M) PendingIntent.FLAG_IMMUTABLE else 0)
            )
        } else null

        val stopIntent = Intent(this, WearableForegroundService::class.java).apply {
            action = ACTION_STOP_WORKOUT
        }
        val stopPendingIntent = PendingIntent.getService(
            this,
            1,
            stopIntent,
            PendingIntent.FLAG_UPDATE_CURRENT or (if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.M) PendingIntent.FLAG_IMMUTABLE else 0)
        )

        val builder = NotificationCompat.Builder(this, CHANNEL_ID)
            .setContentTitle("Rehabilitation Workout Active")
            .setContentText(contentText)
            .setSmallIcon(R.mipmap.ic_launcher)
            .setOngoing(true)
            .setOnlyAlertOnce(true)
            .addAction(android.R.drawable.ic_menu_close_clear_cancel, "Stop Workout", stopPendingIntent)
            .setPriority(NotificationCompat.PRIORITY_LOW)

        if (contentPendingIntent != null) {
            builder.setContentIntent(contentPendingIntent)
        }

        return builder.build()
    }

    private fun observeLiveMetrics() {
        metricsCollectorJob = serviceScope.launch {
            WearableConnectionManager.getInstance(applicationContext).eventFlow.collectLatest { eventJson ->
                val now = System.currentTimeMillis()
                val json = runCatching { JSONObject(eventJson) }.getOrNull() ?: return@collectLatest
                if (json.optString("type") == "analytics") {
                    val analytics = json.optJSONObject("analytics") ?: return@collectLatest
                    val thigh = analytics.optJSONObject("thigh")
                    val gait = analytics.optJSONObject("gait")

                    var repsChanged = false
                    val text = when {
                        thigh != null -> {
                            val reps = thigh.optInt("repetitions", 0)
                            if (lastRepCount != null && lastRepCount != reps) {
                                repsChanged = true
                            }
                            lastRepCount = reps
                            val state = thigh.optString("state", "active")
                            val tilt = thigh.optDouble("tilt_deg", 0.0)
                            "Reps: $reps | State: $state | Tilt: ${tilt.toInt()}°"
                        }
                        gait != null -> {
                            val steps = gait.optInt("steps", 0)
                            val cadence = gait.optDouble("cadence_spm", 0.0)
                            "Steps: $steps | Cadence: ${cadence.toInt()} spm"
                        }
                        else -> "Wearable connected and streaming"
                    }

                    if (repsChanged || now - lastNotificationUpdateMs >= 1000L) {
                        lastNotificationUpdateMs = now
                        val manager = getSystemService(NotificationManager::class.java)
                        manager?.notify(NOTIFICATION_ID, buildNotification(text))
                    }
                }
            }
        }
    }

    @Suppress("DEPRECATION")
    private fun acquireLocks() {
        if (wakeLock == null) {
            val powerManager = getSystemService(Context.POWER_SERVICE) as? PowerManager
            wakeLock = powerManager?.newWakeLock(PowerManager.PARTIAL_WAKE_LOCK, "RehabMonitor:WorkoutWakeLock")?.apply {
                setReferenceCounted(false)
                runCatching { acquire(4 * 60 * 60 * 1000L) }
            }
        }
        if (wifiLock == null) {
            val wifiManager = applicationContext.getSystemService(Context.WIFI_SERVICE) as? WifiManager
            wifiLock = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
                wifiManager?.createWifiLock(WifiManager.WIFI_MODE_FULL_LOW_LATENCY, "RehabMonitor:WorkoutWifiLock")
            } else {
                wifiManager?.createWifiLock(WifiManager.WIFI_MODE_FULL_HIGH_PERF, "RehabMonitor:WorkoutWifiLock")
            }?.apply {
                setReferenceCounted(false)
                runCatching { acquire() }
            }
        }
    }

    private fun releaseLocks() {
        wakeLock?.let {
            if (it.isHeld) runCatching { it.release() }
        }
        wakeLock = null
        wifiLock?.let {
            if (it.isHeld) runCatching { it.release() }
        }
        wifiLock = null
    }

    override fun onDestroy() {
        metricsCollectorJob?.cancel()
        serviceScope.cancel()
        releaseLocks()
        super.onDestroy()
    }

    companion object {
        const val CHANNEL_ID = "rehab_wearable_workout_channel"
        const val NOTIFICATION_ID = 9001
        const val ACTION_STOP_WORKOUT = "com.example.rehab_monitor.action.STOP_WORKOUT"

        fun start(context: Context) {
            val intent = Intent(context, WearableForegroundService::class.java)
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
                context.startForegroundService(intent)
            } else {
                context.startService(intent)
            }
        }

        fun stop(context: Context) {
            context.stopService(Intent(context, WearableForegroundService::class.java))
        }
    }
}
