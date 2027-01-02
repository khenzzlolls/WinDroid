package com.windroid.app

import android.app.Activity
import android.app.AlertDialog
import android.content.Intent
import android.content.pm.ActivityInfo
import android.content.pm.PackageManager
import android.os.Build
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.view.View
import android.widget.Button
import android.widget.ProgressBar
import android.widget.TextView
import java.util.Locale

class DownloadActivity : Activity() {
    private val handler = Handler(Looper.getMainLooper())
    private var openedVmScreen = false

    override fun onCreate(savedInstanceState: Bundle?) {
        requestedOrientation = ActivityInfo.SCREEN_ORIENTATION_LANDSCAPE
        super.onCreate(savedInstanceState)
        setContentView(R.layout.activity_download)
        Launcher.bind(this)
        ResumableEsdDownloader.restoreCompletedIfPresent(this)
        requestNotificationPermission()
        findViewById<Button>(R.id.continueButton).setOnClickListener { finish() }
        findViewById<Button>(R.id.isoDownloadButton).setOnClickListener { startOrResumeDownload() }
        findViewById<Button>(R.id.pauseDownloadButton).setOnClickListener {
            sendDownloadAction(DownloadService.ACTION_PAUSE)
            updateDownloadUi()
        }
        findViewById<Button>(R.id.resumeDownloadButton).setOnClickListener {
            if (!hasEnoughStorage()) showMessage("Ruang penyimpanan kurang", "Sediakan minimal 30 GB ruang kosong.")
            else sendDownloadAction(DownloadService.ACTION_RESUME)
            updateDownloadUi()
        }
        findViewById<Button>(R.id.openVmScreenButton).setOnClickListener {
            startActivity(Intent(this, WindowsActivity::class.java))
        }
        checkRequirements()
        updateDownloadUi()

        // Mulai otomatis setelah intro pertama; unduhan parsial tetap dilanjutkan.
        if (ResumableEsdDownloader.state == ResumableEsdDownloader.State.IDLE ||
            ResumableEsdDownloader.state == ResumableEsdDownloader.State.CANCELLED) {
            handler.post { startOrResumeDownload() }
        } else if (ResumableEsdDownloader.state == ResumableEsdDownloader.State.PAUSED) {
            handler.post { startOrResumeDownload() }
        }
        handler.post(pollRunnable)
    }

    private fun requestNotificationPermission() {
        if (Build.VERSION.SDK_INT >= 33 &&
            checkSelfPermission(android.Manifest.permission.POST_NOTIFICATIONS) != PackageManager.PERMISSION_GRANTED) {
            requestPermissions(arrayOf(android.Manifest.permission.POST_NOTIFICATIONS), 4103)
        }
    }

    private fun sendDownloadAction(action: String) {
        val intent = Intent(this, DownloadService::class.java).setAction(action)
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) startForegroundService(intent)
        else startService(intent)
    }

    private fun hasEnoughStorage(): Boolean {
        val path = getExternalFilesDir(null) ?: filesDir
        // Bagian yang sudah terunduh ikut dihitung agar unduhan bisa dilanjutkan.
        val req = RequirementsChecker.check(this, path.absolutePath)
        return RequirementsChecker.storageOk(
            req.copy(freeStorageBytes = req.freeStorageBytes + ResumableEsdDownloader.downloaded))
    }

    private fun checkRequirements() {
        val ok = hasEnoughStorage()
        findViewById<Button>(R.id.isoDownloadButton).isEnabled =
            ok && ResumableEsdDownloader.state != ResumableEsdDownloader.State.RUNNING
    }

    private fun startOrResumeDownload() {
        if (!hasEnoughStorage()) {
            showMessage("Ruang penyimpanan kurang", "WinDroid membutuhkan minimal 30 GB ruang kosong.")
            return
        }
        when (ResumableEsdDownloader.state) {
            ResumableEsdDownloader.State.PAUSED -> sendDownloadAction(DownloadService.ACTION_RESUME)
            ResumableEsdDownloader.State.RUNNING, ResumableEsdDownloader.State.COMPLETE -> Unit
            else -> sendDownloadAction(DownloadService.ACTION_START)
        }
        updateDownloadUi()
    }

    private fun showMessage(title: String, message: String) {
        AlertDialog.Builder(this).setTitle(title).setMessage(message)
            .setPositiveButton("Mengerti", null).show()
    }

    private fun formatBytes(value: Long): String {
        val mb = value / 1_000_000.0
        return if (mb >= 1_000.0) {
            String.format(Locale.US, "%.2f GB", value / 1_000_000_000.0)
        } else {
            String.format(Locale.US, "%.1f MB", mb)
        }
    }

    private val pollRunnable = object : Runnable {
        override fun run() {
            ResumableEsdDownloader.restoreCompletedIfPresent(this@DownloadActivity)
            updateDownloadUi()
            checkRequirements()
            if (!openedVmScreen && ResumableEsdDownloader.state == ResumableEsdDownloader.State.COMPLETE) {
                openedVmScreen = true
                startActivity(Intent(this@DownloadActivity, WindowsActivity::class.java))
                finish()
                return
            }
            handler.postDelayed(this, 1000)
        }
    }

    private fun updateDownloadUi() {
        val state = ResumableEsdDownloader.state
        val bytes = ResumableEsdDownloader.downloaded
        val total = ResumableEsdDownloader.total
        val speed = ResumableEsdDownloader.speedBytesPerSecond
        val progress = findViewById<ProgressBar>(R.id.downloadProgress)
        val status = findViewById<TextView>(R.id.isoStatusText)
        val pause = findViewById<Button>(R.id.pauseDownloadButton)
        val resume = findViewById<Button>(R.id.resumeDownloadButton)
        val download = findViewById<Button>(R.id.isoDownloadButton)
        val running = state == ResumableEsdDownloader.State.RUNNING
        progress.isIndeterminate = running && bytes <= 0L
        progress.progress = if (total > 0L) ((bytes * 100L) / total).toInt().coerceIn(0, 100) else 0
        val etaSeconds = if (speed > 0L && total > bytes) (total - bytes) / speed else -1L
        val eta = if (etaSeconds < 0L) "menghitung..." else "${etaSeconds / 60} menit ${etaSeconds % 60} detik"
        val speedText = if (speed > 0L) "${formatBytes(speed)}/s" else "menghitung..."
        status.text = when (state) {
            ResumableEsdDownloader.State.IDLE -> Launcher.savedIsoLabel(this)
            ResumableEsdDownloader.State.RUNNING -> if (bytes == 0L)
                "${ResumableEsdDownloader.phase} · Menunggu data pertama..."
            else "${progress.progress}% · ${formatBytes(bytes)} / ${formatBytes(total)}\nKecepatan: $speedText · Sisa: $eta"
            ResumableEsdDownloader.State.PAUSED -> "Download dijeda · ${progress.progress}%\nFile sementara dipertahankan."
            ResumableEsdDownloader.State.COMPLETE -> "ESD tersimpan · ${formatBytes(bytes)}. ESD belum menjadi ISO bootable."
            ResumableEsdDownloader.State.CANCELLED -> "Download dibatalkan."
            ResumableEsdDownloader.State.FAILED -> "Download gagal: ${ResumableEsdDownloader.error}\nFile parsial dipertahankan bila memungkinkan."
        }
        val canResume = state == ResumableEsdDownloader.State.PAUSED ||
            state == ResumableEsdDownloader.State.FAILED
        pause.visibility = if (running) View.VISIBLE else View.GONE
        resume.visibility = if (canResume) View.VISIBLE else View.GONE
        findViewById<Button>(R.id.continueButton).visibility = if (running) View.GONE else View.VISIBLE
        download.visibility = if (state == ResumableEsdDownloader.State.IDLE ||
            state == ResumableEsdDownloader.State.CANCELLED) View.VISIBLE else View.GONE
        val esdComplete = state == ResumableEsdDownloader.State.COMPLETE
        findViewById<Button>(R.id.openVmScreenButton).text = "Lanjutkan ke daftar VM"
        findViewById<Button>(R.id.openVmScreenButton).visibility =
            if (esdComplete) View.VISIBLE else View.GONE
    }

    override fun onDestroy() {
        handler.removeCallbacks(pollRunnable)
        super.onDestroy()
    }
}
