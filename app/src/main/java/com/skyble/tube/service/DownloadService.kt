package com.skyble.tube.service

import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.app.Service
import android.content.Context
import android.content.Intent
import android.content.pm.ServiceInfo
import android.os.Build
import android.os.IBinder
import androidx.core.app.NotificationCompat
import androidx.core.app.ServiceCompat
import androidx.core.content.ContextCompat
import com.skyble.tube.MainActivity
import com.skyble.tube.R
import com.skyble.tube.data.DownloadCoordinator
import com.skyble.tube.data.MuxerEngine
import com.skyble.tube.data.SettingsStore
import com.skyble.tube.model.DownloadJob
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.launch

/**
 * Foreground Service keeping active downloads running reliably in the background
 * with a live notification bar progress indicator and Cancel action.
 */
class DownloadService : Service() {

    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)
    private var collectorJob: Job? = null
    private var lastUpdateMs = 0L

    override fun onBind(intent: Intent?): IBinder? = null

    override fun onCreate() {
        super.onCreate()
        ensureChannels(this)
        DownloadCoordinator.init(applicationContext)
    }

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        if (intent?.action == ACTION_CANCEL_ALL) {
            DownloadCoordinator.cancelAll(applicationContext)
            stopSelfCleanly()
            return START_NOT_STICKY
        }

        val initial = buildProgressNotification(DownloadCoordinator.activeJobs.value)
        startAsForeground(initial)

        if (collectorJob == null) {
            collectorJob = scope.launch {
                DownloadCoordinator.activeJobs.collect { active ->
                    if (active.isEmpty()) {
                        stopSelfCleanly()
                    } else {
                        val now = System.currentTimeMillis()
                        if (now - lastUpdateMs >= 450L) {
                            lastUpdateMs = now
                            updateProgressNotification(active)
                        }
                    }
                }
            }
        }
        return START_STICKY
    }

    private fun startAsForeground(notification: Notification) {
        if (Build.VERSION.SDK_INT >= 29) {
            ServiceCompat.startForeground(
                this,
                NOTIF_PROGRESS_ID,
                notification,
                ServiceInfo.FOREGROUND_SERVICE_TYPE_DATA_SYNC
            )
        } else {
            startForeground(NOTIF_PROGRESS_ID, notification)
        }
    }

    private fun updateProgressNotification(active: List<DownloadJob>) {
        if (!SettingsStore.init(this).showNotifications) return
        val nm = getSystemService(Context.NOTIFICATION_SERVICE) as? NotificationManager ?: return
        nm.notify(NOTIF_PROGRESS_ID, buildProgressNotification(active))
    }

    private fun buildProgressNotification(active: List<DownloadJob>): Notification {
        val openAppIntent = Intent(this, MainActivity::class.java).apply {
            putExtra(EXTRA_OPEN_DOWNLOADS, true)
            flags = Intent.FLAG_ACTIVITY_SINGLE_TOP or Intent.FLAG_ACTIVITY_CLEAR_TOP
        }
        val piFlags = if (Build.VERSION.SDK_INT >= 23) {
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
        } else {
            PendingIntent.FLAG_UPDATE_CURRENT
        }
        val contentPi = PendingIntent.getActivity(this, 100, openAppIntent, piFlags)

        val cancelIntent = Intent(this, DownloadService::class.java).apply {
            action = ACTION_CANCEL_ALL
        }
        val cancelPi = PendingIntent.getService(this, 101, cancelIntent, piFlags)

        val primary = active.firstOrNull()
        val title = when {
            active.size > 1 -> "Downloading ${active.size} files…"
            primary != null -> primary.title.ifEmpty { primary.name }
            else -> "Cryndal Tube Download"
        }

        val (pct, indeterminate, subText) = if (primary != null && primary.progressPercent in 0..99) {
            val parts = buildString {
                if (primary.message.isNotEmpty()) append(primary.message).append(" · ")
                else if (primary.quality.isNotEmpty()) append(primary.quality).append(" · ")
                append("${primary.progressPercent}%")
                if (primary.speedText.isNotEmpty()) append(" · ").append(primary.speedText)
                if (primary.threadCount > 1) append(" · ${primary.threadCount}x")
            }
            Triple(primary.progressPercent, false, parts)
        } else if (primary != null && primary.total > 0L) {
            val shown = primary.done.coerceAtMost(primary.total)
            val percent = ((shown * 100) / primary.total).toInt().coerceIn(0, 99)
            val parts = buildString {
                if (primary.quality.isNotEmpty()) append(primary.quality).append(" · ")
                append("$percent%")
                if (primary.speedText.isNotEmpty()) append(" · ").append(primary.speedText)
                if (primary.threadCount > 1) append(" · ${primary.threadCount}x")
            }
            Triple(percent, false, parts)
        } else if (primary != null) {
            val parts = buildString {
                append(primary.message.ifEmpty { "Downloading" })
                if (primary.done > 0L) append(" · ").append(MuxerEngine.sizeText(primary.done))
                if (primary.speedText.isNotEmpty()) append(" · ").append(primary.speedText)
            }
            Triple(0, true, parts)
        } else {
            Triple(0, true, "Preparing download…")
        }

        return NotificationCompat.Builder(this, CHANNEL_PROGRESS)
            .setSmallIcon(R.drawable.ic_download)
            .setContentTitle(title)
            .setContentText(subText)
            .setOngoing(true)
            .setOnlyAlertOnce(true)
            .setSilent(true)
            .setPriority(NotificationCompat.PRIORITY_LOW)
            .setProgress(100, pct, indeterminate)
            .setContentIntent(contentPi)
            .addAction(0, "Cancel", cancelPi)
            .build()
    }

    private fun stopSelfCleanly() {
        ServiceCompat.stopForeground(this, ServiceCompat.STOP_FOREGROUND_REMOVE)
        stopSelf()
    }

    override fun onDestroy() {
        collectorJob?.cancel()
        scope.cancel()
        super.onDestroy()
    }

    companion object {
        const val EXTRA_OPEN_DOWNLOADS = "open_downloads"
        private const val ACTION_CANCEL_ALL = "com.skyble.tube.ACTION_CANCEL_ALL"
        private const val CHANNEL_PROGRESS = "cryndal_download_progress"
        private const val CHANNEL_ALERTS = "cryndal_download_alerts"
        private const val NOTIF_PROGRESS_ID = 4101

        fun start(context: Context) {
            val appCtx = context.applicationContext
            ensureChannels(appCtx)
            val intent = Intent(appCtx, DownloadService::class.java)
            try {
                ContextCompat.startForegroundService(appCtx, intent)
            } catch (_: Exception) {
                try {
                    appCtx.startService(intent)
                } catch (_: Exception) {
                }
            }
        }

        fun notifyCompletion(context: Context, title: String, success: Boolean, detail: String) {
            val appCtx = context.applicationContext
            if (!SettingsStore.init(appCtx).showNotifications) return
            ensureChannels(appCtx)
            val nm = appCtx.getSystemService(Context.NOTIFICATION_SERVICE) as? NotificationManager
                ?: return

            val openIntent = Intent(appCtx, MainActivity::class.java).apply {
                putExtra(EXTRA_OPEN_DOWNLOADS, true)
                flags = Intent.FLAG_ACTIVITY_SINGLE_TOP or Intent.FLAG_ACTIVITY_CLEAR_TOP
            }
            val piFlags = if (Build.VERSION.SDK_INT >= 23) {
                PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
            } else {
                PendingIntent.FLAG_UPDATE_CURRENT
            }
            val pi = PendingIntent.getActivity(appCtx, 102, openIntent, piFlags)

            val notif = NotificationCompat.Builder(appCtx, CHANNEL_ALERTS)
                .setSmallIcon(R.drawable.ic_download)
                .setContentTitle(if (success) "Download complete" else "Download failed")
                .setContentText("$title · $detail")
                .setAutoCancel(true)
                .setPriority(NotificationCompat.PRIORITY_DEFAULT)
                .setContentIntent(pi)
                .build()

            nm.notify((System.currentTimeMillis() % 100_000).toInt() + 5000, notif)
        }

        private fun ensureChannels(context: Context) {
            if (Build.VERSION.SDK_INT < 26) return
            val nm = context.getSystemService(Context.NOTIFICATION_SERVICE) as? NotificationManager
                ?: return

            if (nm.getNotificationChannel(CHANNEL_PROGRESS) == null) {
                val progressChannel = NotificationChannel(
                    CHANNEL_PROGRESS,
                    "Active Downloads",
                    NotificationManager.IMPORTANCE_LOW
                ).apply {
                    description = "Shows live download progress while running in the background"
                    setShowBadge(false)
                }
                nm.createNotificationChannel(progressChannel)
            }

            if (nm.getNotificationChannel(CHANNEL_ALERTS) == null) {
                val alertChannel = NotificationChannel(
                    CHANNEL_ALERTS,
                    "Completed & Failed Downloads",
                    NotificationManager.IMPORTANCE_DEFAULT
                ).apply {
                    description = "Notifies when downloads finish or fail"
                }
                nm.createNotificationChannel(alertChannel)
            }
        }
    }
}
