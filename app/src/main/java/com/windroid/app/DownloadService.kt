package com.windroid.app

import com.windroid.R
import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.app.Service
import android.content.Intent
import android.os.Build
import android.os.Handler
import android.os.IBinder
import android.os.Looper
import android.os.PowerManager

class DownloadService : Service() {
    companion object {
        const val ACTION_START = "com.windroid.app.download.START"
        const val ACTION_PAUSE = "com.windroid.app.download.PAUSE"
        const val ACTION_RESUME = "com.windroid.app.download.RESUME"
        const val ACTION_CANCEL = "com.windroid.app.download.CANCEL"
        private const val CHANNEL_ID = "windroid_downloads"
        private const val NOTIFICATION_ID = 4102
    }

    private val handler = Handler(Looper.getMainLooper())
    private var foregroundStarted = false
    private var wakeLock: PowerManager.WakeLock? = null

    override fun onCreate() {
        super.onCreate()
        createChannel()
    }

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        val action = intent?.action ?: ACTION_START
        if (!foregroundStarted) {
            startForeground(NOTIFICATION_ID, buildNotification("Menyiapkan download Windows…", 0, true))
            foregroundStarted = true
        }
        when (action) {
            ACTION_PAUSE -> ResumableEsdDownloader.pause()
            ACTION_RESUME, ACTION_START -> {
                if (ResumableEsdDownloader.state != ResumableEsdDownloader.State.RUNNING &&
                    ResumableEsdDownloader.state != ResumableEsdDownloader.State.COMPLETE) {
                    ResumableEsdDownloader.resume(applicationContext)
                }
            }
            ACTION_CANCEL -> ResumableEsdDownloader.cancel()
        }
        if (action == ACTION_START || action == ACTION_RESUME) acquireWakeLock()
        if (action == ACTION_PAUSE || action == ACTION_CANCEL) releaseWakeLock()
        handler.removeCallbacks(updateRunnable)
        handler.post(updateRunnable)
        return START_STICKY
    }

    private val updateRunnable = object : Runnable {
        override fun run() {
            val state = ResumableEsdDownloader.state
            val total = ResumableEsdDownloader.total.coerceAtLeast(1L)
            val done = ResumableEsdDownloader.downloaded.coerceAtLeast(0L)
            val percent = ((done * 100L) / total).toInt().coerceIn(0, 100)
            if (state != ResumableEsdDownloader.State.RUNNING) releaseWakeLock()
            else acquireWakeLock()
            val text = when (state) {
                ResumableEsdDownloader.State.RUNNING -> "${percent}% · ${ResumableEsdDownloader.phase}"
                ResumableEsdDownloader.State.PAUSED -> "Download dijeda · ${percent}%"
                ResumableEsdDownloader.State.COMPLETE -> "Download selesai · SHA-256 terverifikasi"
                ResumableEsdDownloader.State.FAILED -> "Download gagal: ${ResumableEsdDownloader.error}"
                ResumableEsdDownloader.State.CANCELLED -> "Download dibatalkan"
                else -> "Menyiapkan download Windows…"
            }
            val manager = getSystemService(NotificationManager::class.java)
            manager.notify(NOTIFICATION_ID, buildNotification(text, percent, state == ResumableEsdDownloader.State.RUNNING))
            if (state == ResumableEsdDownloader.State.PAUSED ||
                state == ResumableEsdDownloader.State.COMPLETE ||
                state == ResumableEsdDownloader.State.FAILED ||
                state == ResumableEsdDownloader.State.CANCELLED) {
                stopForeground(STOP_FOREGROUND_DETACH)
                stopSelf()
                return
            }
            handler.postDelayed(this, 1000L)
        }
    }

    private fun createChannel() {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            val channel = NotificationChannel(CHANNEL_ID, "Download WinDroid", NotificationManager.IMPORTANCE_LOW)
            channel.description = "Menampilkan progres download Windows"
            getSystemService(NotificationManager::class.java).createNotificationChannel(channel)
        }
    }

    private fun buildNotification(text: String, progress: Int, ongoing: Boolean): Notification {
        val open = PendingIntent.getActivity(
            this, 0, Intent(this, DownloadActivity::class.java),
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
        )
        val builder = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O)
            Notification.Builder(this, CHANNEL_ID)
        else @Suppress("DEPRECATION") Notification.Builder(this)
        return builder
            .setSmallIcon(android.R.drawable.stat_sys_download)
            .setContentTitle("WinDroid")
            .setContentText(text)
            .setStyle(Notification.BigTextStyle().bigText(text))
            .setContentIntent(open)
            .setOnlyAlertOnce(true)
            .setOngoing(ongoing)
            .setProgress(100, progress, false)
            .build()
    }

    private fun acquireWakeLock() {
        if (wakeLock?.isHeld == true) return
        val power = getSystemService(PowerManager::class.java)
        wakeLock = power.newWakeLock(PowerManager.PARTIAL_WAKE_LOCK, "WinDroid:Download").apply {
            setReferenceCounted(false)
            acquire(6L * 60L * 60L * 1000L)
        }
    }

    private fun releaseWakeLock() {
        try {
            if (wakeLock?.isHeld == true) wakeLock?.release()
        } catch (_: RuntimeException) { }
        wakeLock = null
    }

    override fun onDestroy() {
        handler.removeCallbacks(updateRunnable)
        releaseWakeLock()
        super.onDestroy()
    }

    override fun onBind(intent: Intent?): IBinder? = null
}